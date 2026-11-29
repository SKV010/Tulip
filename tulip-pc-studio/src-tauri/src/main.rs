#![cfg_attr(not(debug_assertions), windows_subsystem = "windows")]

mod commands;
mod config;
mod engine;
mod history;
mod network;
mod queue;
mod server;
mod styles;
mod telemetry;
mod udp;

use commands::AppState;
use config::StudioPaths;
use std::sync::Arc;
use tauri::{
    menu::{Menu, MenuItem},
    tray::{MouseButton, MouseButtonState, TrayIconBuilder, TrayIconEvent},
    Emitter, Manager, WindowEvent,
};

fn acquire_single_instance_or_focus() -> Option<isize> {
    const ERROR_ALREADY_EXISTS: u32 = 183;
    const SW_SHOW: i32 = 5;
    const SW_RESTORE: i32 = 9;

    extern "system" {
        fn CreateMutexW(lp_mutex_attributes: *const std::ffi::c_void, b_initial_owner: i32, lp_name: *const u16) -> isize;
        fn GetLastError() -> u32;
        fn FindWindowW(lp_class_name: *const u16, lp_window_name: *const u16) -> isize;
        fn ShowWindow(h_wnd: isize, n_cmd_show: i32) -> i32;
        fn SetForegroundWindow(h_wnd: isize) -> i32;
    }

    let mutex_name: Vec<u16> = "Global\\TulipStudioSingleInstance\0".encode_utf16().collect();
    let handle = unsafe { CreateMutexW(std::ptr::null(), 0, mutex_name.as_ptr()) };
    if handle != 0 && unsafe { GetLastError() } == ERROR_ALREADY_EXISTS {
        let title: Vec<u16> = "Tulip PC Studio\0".encode_utf16().collect();
        let hwnd = unsafe { FindWindowW(std::ptr::null(), title.as_ptr()) };
        if hwnd != 0 {
            unsafe {
                ShowWindow(hwnd, SW_SHOW);
                ShowWindow(hwnd, SW_RESTORE);
                SetForegroundWindow(hwnd);
            }
        }
        return None;
    }
    Some(handle)
}

fn cleanup_orphaned_engines() {
    use std::os::windows::process::CommandExt;
    const CREATE_NO_WINDOW: u32 = 0x08000000;
    for exe in ["sd-server.exe", "sd-cli.exe"] {
        let _ = std::process::Command::new("taskkill")
            .args(["/F", "/IM", exe])
            .creation_flags(CREATE_NO_WINDOW)
            .output();
    }
    std::thread::sleep(std::time::Duration::from_millis(300));
}

fn main() {
    let _single_instance_guard = match acquire_single_instance_or_focus() {
        Some(h) => h,
        None => return,
    };
    cleanup_orphaned_engines();
    let paths = StudioPaths::resolve();
    let app_state = Arc::new(AppState::new(paths.clone()));

    let state_for_setup = app_state.clone();
    let state_for_exit = app_state.clone();

    let app = tauri::Builder::default()
        .manage(app_state.clone())
        .invoke_handler(tauri::generate_handler![
            commands::get_status,
            commands::get_theme,
            commands::start_server,
            commands::stop_server,
            commands::unload_gpu,
            commands::update_config,
            commands::get_styles,
            commands::save_style_prompt,
            commands::reset_style_prompt,
            commands::toggle_style_enabled,
            commands::create_custom_style,
            commands::update_custom_style,
            commands::delete_style,
            commands::restore_deleted_styles,
            commands::get_queue,
            commands::enqueue_local_files,
            commands::enqueue_local_paths,
            commands::pause_queue,
            commands::cancel_job,
            commands::clear_queue,
            commands::clear_recent_jobs,
            commands::move_queue_job,
            commands::retry_job,
            commands::get_history,
            commands::delete_history_item,
            commands::open_folder,
            commands::get_logs,
            commands::clear_logs,
            commands::add_firewall_rules,
        ])
        .setup(move |app| {
            *state_for_setup.app_handle.lock() = Some(app.handle().clone());

            // Build System Tray
            let show_item = MenuItem::with_id(app, "show", "Show Tulip PC Studio", true, None::<&str>)?;
            let start_item = MenuItem::with_id(app, "start", "Start Server", true, None::<&str>)?;
            let stop_item = MenuItem::with_id(app, "stop", "Stop Server", true, None::<&str>)?;
            let quit_item = MenuItem::with_id(app, "quit", "Quit", true, None::<&str>)?;
            let menu = Menu::with_items(app, &[&show_item, &start_item, &stop_item, &quit_item])?;

            let state_tray = state_for_setup.clone();
            let _tray = TrayIconBuilder::with_id("tulip-tray")
                .icon(app.default_window_icon().unwrap().clone())
                .tooltip("Tulip PC Studio")
                .menu(&menu)
                .on_menu_event(move |app, event| match event.id.as_ref() {
                    "show" => {
                        if let Some(w) = app.get_webview_window("main") {
                            let _ = w.show();
                            let _ = w.set_focus();
                        }
                    }
                    "start" => {
                        let _ = commands::start_servers_internal(&state_tray);
                    }
                    "stop" => {
                        commands::stop_servers_internal(&state_tray);
                    }
                    "quit" => {
                        commands::stop_servers_internal(&state_tray);
                        app.exit(0);
                    }
                    _ => {}
                })
                .on_tray_icon_event(|tray, event| {
                    if let TrayIconEvent::Click {
                        button: MouseButton::Left,
                        button_state: MouseButtonState::Up,
                        ..
                    } = event
                    {
                        let app = tray.app_handle();
                        if let Some(w) = app.get_webview_window("main") {
                            let _ = w.show();
                            let _ = w.set_focus();
                        }
                    }
                })
                .build(app)?;

            // Start FIFO queue worker
            let st_q = state_for_setup.clone();
            let st_log = state_for_setup.clone();
            let st_emit = state_for_setup.clone();
            tauri::async_runtime::spawn(async move {
                queue::run_queue_worker(
                    st_q.queue.clone(),
                    st_q.engine.clone(),
                    st_q.paths.clone(),
                    st_q.config.clone(),
                    move |msg| st_log.push_log(msg),
                    move || st_emit.emit_queue_update(),
                )
                .await;
            });

            // Background telemetry + active timer push every 1.5s
            let st_tel = state_for_setup.clone();
            tauri::async_runtime::spawn(async move {
                loop {
                    tokio::time::sleep(std::time::Duration::from_millis(1500)).await;
                    let handle_opt = st_tel.app_handle.lock().clone();
                    if let Some(handle) = handle_opt {
                        if let Ok(snap) = tokio::task::spawn_blocking(telemetry::poll_telemetry).await {
                            let _ = handle.emit("telemetry-tick", snap);
                        }
                        let has_active = st_tel.queue.state.lock().active_view.is_some();
                        if has_active {
                            st_tel.emit_queue_update();
                        }
                    }
                }
            });

            // Auto-start HTTP & UDP servers if configured
            let auto_start = state_for_setup.config.lock().auto_start_server;
            if auto_start {
                if let Err(e) = commands::start_servers_internal(&state_for_setup) {
                    state_for_setup.push_log(&format!("[ERROR] Auto-start failed: {}", e));
                }
            }

            Ok(())
        })
        .on_window_event(move |window, event| {
            if let WindowEvent::CloseRequested { api, .. } = event {
                let min_to_tray = app_state.config.lock().minimize_to_tray;
                if min_to_tray {
                    api.prevent_close();
                    let _ = window.hide();
                } else {
                    commands::stop_servers_internal(&app_state);
                }
            }
        })
        .build(tauri::generate_context!())
        .expect("error while building Tulip PC Studio");

    app.run(move |_app_handle, event| {
        if let tauri::RunEvent::Exit = event {
            commands::stop_servers_internal(&state_for_exit);
        }
    });
}
