use crate::config::{CustomStyle, StudioConfig, StudioPaths};
use crate::engine::{self, SharedEngine};
use crate::history::{self, HistoryEntryWithData};
use crate::network::{self, NetworkInfo};
use crate::queue::{QueueSnapshot, RenderQueue};
use crate::server::{self, HttpSharedState, PhoneTracker};
use crate::styles::{self, StyleInfo};
use crate::telemetry::{self, TelemetrySnapshot};
use crate::udp;
use base64::{engine::general_purpose::STANDARD as B64, Engine};
use chrono::Local;
use parking_lot::Mutex;
use serde::{Deserialize, Serialize};
use std::collections::VecDeque;
use std::os::windows::process::CommandExt;
use std::process::Command;
use std::sync::Arc;
use tauri::{AppHandle, Emitter, State};
use tokio::sync::watch;

const CREATE_NO_WINDOW: u32 = 0x08000000;

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct LogLine {
    pub ts: String,
    pub text: String,
    pub level: String, // "info", "http", "udp", "studio", "error"
}

pub struct ServerRuntime {
    pub running: bool,
    pub shutdown_tx: Option<watch::Sender<bool>>,
}

pub struct AppState {
    pub paths: StudioPaths,
    pub config: Arc<Mutex<StudioConfig>>,
    pub engine: SharedEngine,
    pub queue: Arc<RenderQueue>,
    pub phone_tracker: Arc<Mutex<PhoneTracker>>,
    pub server_rt: Arc<Mutex<ServerRuntime>>,
    pub logs: Arc<Mutex<VecDeque<LogLine>>>,
    pub app_handle: Arc<Mutex<Option<AppHandle>>>,
}

impl AppState {
    pub fn new(paths: StudioPaths) -> Self {
        let cfg = StudioConfig::load(&paths.config_path);
        let engine = Arc::new(parking_lot::Mutex::new(engine::EngineState::new(&paths)));
        Self {
            paths,
            config: Arc::new(Mutex::new(cfg)),
            engine,
            queue: Arc::new(RenderQueue::new()),
            phone_tracker: Arc::new(Mutex::new(PhoneTracker::default())),
            server_rt: Arc::new(Mutex::new(ServerRuntime {
                running: false,
                shutdown_tx: None,
            })),
            logs: Arc::new(Mutex::new(VecDeque::with_capacity(500))),
            app_handle: Arc::new(Mutex::new(None)),
        }
    }

    pub fn push_log(&self, text: &str) {
        let level = if text.contains("[ERROR]") || text.contains("failed") {
            "error"
        } else if text.contains("[HTTP]") {
            "http"
        } else if text.contains("[UDP]") {
            "udp"
        } else if text.contains("[STUDIO]") || text.contains("[QUEUE]") {
            "studio"
        } else {
            "info"
        };
        let entry = LogLine {
            ts: Local::now().format("%H:%M:%S").to_string(),
            text: text.to_string(),
            level: level.to_string(),
        };
        {
            let mut logs = self.logs.lock();
            logs.push_back(entry.clone());
            while logs.len() > 500 {
                logs.pop_front();
            }
        }
        let handle_opt = self.app_handle.lock().clone();
        if let Some(handle) = handle_opt {
            let _ = handle.emit("studio-log", entry);
        }
    }

    pub fn emit_queue_update(&self) {
        let handle_opt = self.app_handle.lock().clone();
        if let Some(handle) = handle_opt {
            let snap = self.queue.state.lock().snapshot();
            let _ = handle.emit("queue-updated", snap);
        }
    }

    pub fn emit_server_status(&self) {
        let handle_opt = self.app_handle.lock().clone();
        if let Some(handle) = handle_opt {
            let running = self.server_rt.lock().running;
            let _ = handle.emit("server-status", running);
        }
    }

    pub fn emit_theme_changed(&self, theme_id: &str) {
        let handle_opt = self.app_handle.lock().clone();
        if let Some(handle) = handle_opt {
            let _ = handle.emit("theme-changed", theme_id);
        }
    }
}

pub fn start_servers_internal(state: &Arc<AppState>) -> Result<(), String> {
    let mut rt = state.server_rt.lock();
    if rt.running {
        return Ok(());
    }
    let missing = state.paths.validate();
    if !missing.is_empty() {
        return Err(format!("Missing files: {}", missing.join("; ")));
    }

    let (tx, rx) = watch::channel(false);
    rt.shutdown_tx = Some(tx);
    rt.running = true;
    drop(rt);

    let st_http = state.clone();
    let http_state = HttpSharedState {
        queue: state.queue.clone(),
        engine: state.engine.clone(),
        config: state.config.clone(),
        config_path: state.paths.config_path.clone(),
        phone_tracker: state.phone_tracker.clone(),
        log_fn: Arc::new(move |msg| st_http.push_log(msg)),
        emit_queue: {
            let st_q = state.clone();
            Arc::new(move || st_q.emit_queue_update())
        },
        emit_theme: {
            let st_t = state.clone();
            Arc::new(move |theme_id| st_t.emit_theme_changed(theme_id))
        },
    };

    let rx_http = rx.clone();
    let st_err = state.clone();
    tauri::async_runtime::spawn(async move {
        if let Err(e) = server::run_http_server(http_state, rx_http).await {
            st_err.push_log(&format!("[ERROR] {}", e));
            st_err.server_rt.lock().running = false;
            st_err.emit_server_status();
        }
    });

    let rx_udp = rx;
    let st_udp = state.clone();
    std::thread::spawn(move || {
        udp::run_udp_discovery(rx_udp, Arc::new(move |msg| st_udp.push_log(msg)));
    });

    state.push_log("[STUDIO] Server started (HTTP :8765, UDP :8766)");
    state.emit_server_status();
    Ok(())
}

pub fn stop_servers_internal(state: &Arc<AppState>) {
    let tx_opt = {
        let mut rt = state.server_rt.lock();
        rt.running = false;
        rt.shutdown_tx.take()
    };
    if let Some(tx) = tx_opt {
        let _ = tx.send(true);
    }
    engine::cancel_active_process(&state.engine);
    engine::stop_sd_server(&state.engine, false);
    state.push_log("[STUDIO] Server stopped");
    state.emit_server_status();
}

#[derive(Debug, Serialize)]
pub struct DashboardStatus {
    pub server_running: bool,
    pub sd_server_alive: bool,
    pub cuda_disabled: bool,
    pub sd_server_disabled: bool,
    pub config: StudioConfig,
    pub missing_paths: Vec<String>,
    pub phone_ip: Option<String>,
    pub phone_last_seen: Option<String>,
    pub firewall_ok: bool,
    pub network: NetworkInfo,
    pub telemetry: TelemetrySnapshot,
}

#[tauri::command]
pub fn get_status(state: State<'_, Arc<AppState>>) -> DashboardStatus {
    let st = state.inner();
    let cfg = st.config.lock().clone();
    let pt = st.phone_tracker.lock().clone();
    let eng = st.engine.lock();
    let cuda_dis = eng.cuda_disabled;
    let srv_dis = eng.sd_server_disabled;
    drop(eng);

    DashboardStatus {
        server_running: st.server_rt.lock().running,
        sd_server_alive: engine::is_sd_server_alive(&st.engine),
        cuda_disabled: cuda_dis,
        sd_server_disabled: srv_dis,
        config: cfg,
        missing_paths: st.paths.validate(),
        phone_ip: pt.last_ip,
        phone_last_seen: pt.last_seen,
        firewall_ok: network::check_firewall_rules(),
        network: network::get_network_info(),
        telemetry: telemetry::poll_telemetry(),
    }
}

#[tauri::command]
pub fn get_theme(state: State<'_, Arc<AppState>>) -> String {
    state.config.lock().theme_id.clone()
}

#[tauri::command]
pub fn start_server(state: State<'_, Arc<AppState>>) -> Result<(), String> {
    start_servers_internal(state.inner())
}

#[tauri::command]
pub fn stop_server(state: State<'_, Arc<AppState>>) {
    stop_servers_internal(state.inner());
}

#[tauri::command]
pub fn unload_gpu(state: State<'_, Arc<AppState>>) -> bool {
    let stopped = engine::stop_sd_server(&state.engine, true);
    state.push_log("[STUDIO] GPU unloaded & engine circuit-breakers reset");
    stopped
}

#[tauri::command]
pub fn update_config(state: State<'_, Arc<AppState>>, config: StudioConfig) -> Result<(), String> {
    let backend_changed = {
        let mut cfg = state.config.lock();
        let changed = cfg.backend != config.backend;
        *cfg = config.clone();
        changed
    };
    if backend_changed {
        let mut eng = state.engine.lock();
        eng.sd_server_disabled = false;
        eng.cuda_disabled = false;
        state.push_log(&format!(
            "[STUDIO] Backend changed to '{}'; reset CUDA circuit-breakers",
            config.backend
        ));
    }
    config.save(&state.paths.config_path)?;
    state.push_log(&format!(
        "[STUDIO] Config saved (backend={}, res={}, steps={})",
        config.backend, config.resolution, config.steps
    ));
    Ok(())
}

#[tauri::command]
pub fn get_styles(state: State<'_, Arc<AppState>>) -> Vec<StyleInfo> {
    let cfg = state.config.lock();
    styles::get_styles_info(&cfg)
}

#[tauri::command]
pub fn save_style_prompt(
    state: State<'_, Arc<AppState>>,
    style_id: String,
    prompt: String,
) -> Result<Vec<StyleInfo>, String> {
    let mut cfg = state.config.lock();
    if let Some(cs) = cfg.custom_styles.iter_mut().find(|c| c.id == style_id) {
        if !prompt.trim().is_empty() {
            cs.prompt = prompt.trim().to_string();
        }
    } else if prompt.trim().is_empty() {
        cfg.custom_prompts.remove(&style_id);
    } else {
        cfg.custom_prompts.insert(style_id.clone(), prompt);
    }
    cfg.save(&state.paths.config_path)?;
    state.push_log(&format!("[STUDIO] Updated prompt for {}", style_id));
    Ok(styles::get_styles_info(&cfg))
}

#[tauri::command]
pub fn reset_style_prompt(
    state: State<'_, Arc<AppState>>,
    style_id: Option<String>,
) -> Result<Vec<StyleInfo>, String> {
    let mut cfg = state.config.lock();
    match style_id {
        Some(id) => {
            cfg.custom_prompts.remove(&id);
            state.push_log(&format!("[STUDIO] Reset prompt for {}", id));
        }
        None => {
            cfg.custom_prompts.clear();
            cfg.disabled_styles.clear();
            for cs in &mut cfg.custom_styles {
                cs.enabled = true;
            }
            state.push_log("[STUDIO] Reset all built-in style prompts and visibility");
        }
    }
    cfg.save(&state.paths.config_path)?;
    Ok(styles::get_styles_info(&cfg))
}

#[tauri::command]
pub fn toggle_style_enabled(
    state: State<'_, Arc<AppState>>,
    style_id: String,
    enabled: bool,
) -> Result<Vec<StyleInfo>, String> {
    let mut cfg = state.config.lock();
    if let Some(cs) = cfg.custom_styles.iter_mut().find(|c| c.id == style_id) {
        cs.enabled = enabled;
    } else if enabled {
        cfg.disabled_styles.retain(|id| id != &style_id);
    } else if !cfg.disabled_styles.contains(&style_id) {
        cfg.disabled_styles.push(style_id.clone());
    }
    cfg.save(&state.paths.config_path)?;
    state.push_log(&format!(
        "[STUDIO] Style {} {}",
        style_id,
        if enabled { "enabled in Tulip" } else { "hidden from Tulip" }
    ));
    Ok(styles::get_styles_info(&cfg))
}

#[tauri::command]
pub fn create_custom_style(
    state: State<'_, Arc<AppState>>,
    name: String,
    short_code: String,
    prompt: String,
) -> Result<Vec<StyleInfo>, String> {
    let clean_name = name.trim().to_string();
    if clean_name.is_empty() {
        return Err("Style name cannot be empty".to_string());
    }
    let clean_prompt = prompt.trim().to_string();
    if clean_prompt.is_empty() {
        return Err("Style prompt cannot be empty".to_string());
    }
    let mut clean_code: String = short_code
        .trim()
        .chars()
        .filter(|c| c.is_ascii_alphanumeric())
        .take(2)
        .collect::<String>()
        .to_uppercase();
    if clean_code.is_empty() {
        clean_code = clean_name
            .chars()
            .filter(|c| c.is_ascii_alphanumeric())
            .take(2)
            .collect::<String>()
            .to_uppercase();
    }
    if clean_code.is_empty() {
        clean_code = "CS".to_string();
    }

    let mut cfg = state.config.lock();
    let id = styles::slugify_custom_style_id(&clean_name, &cfg.custom_styles);
    cfg.custom_styles.push(CustomStyle {
        id: id.clone(),
        name: clean_name.clone(),
        short_code: clean_code,
        prompt: clean_prompt,
        enabled: true,
    });
    cfg.save(&state.paths.config_path)?;
    state.push_log(&format!("[STUDIO] Created custom style '{}' ({})", clean_name, id));
    Ok(styles::get_styles_info(&cfg))
}

#[tauri::command]
pub fn update_custom_style(
    state: State<'_, Arc<AppState>>,
    style_id: String,
    name: String,
    short_code: String,
    prompt: String,
) -> Result<Vec<StyleInfo>, String> {
    let clean_name = name.trim().to_string();
    let clean_prompt = prompt.trim().to_string();
    if clean_name.is_empty() || clean_prompt.is_empty() {
        return Err("Name and prompt cannot be empty".to_string());
    }
    let clean_code: String = short_code
        .trim()
        .chars()
        .filter(|c| c.is_ascii_alphanumeric())
        .take(2)
        .collect::<String>()
        .to_uppercase();

    let mut cfg = state.config.lock();
    let cs = cfg
        .custom_styles
        .iter_mut()
        .find(|c| c.id == style_id)
        .ok_or_else(|| format!("Custom style '{}' not found", style_id))?;
    cs.name = clean_name;
    if !clean_code.is_empty() {
        cs.short_code = clean_code;
    }
    cs.prompt = clean_prompt;
    cfg.save(&state.paths.config_path)?;
    state.push_log(&format!("[STUDIO] Updated custom style {}", style_id));
    Ok(styles::get_styles_info(&cfg))
}

#[tauri::command]
pub fn delete_style(
    state: State<'_, Arc<AppState>>,
    style_id: String,
) -> Result<Vec<StyleInfo>, String> {
    let mut cfg = state.config.lock();
    let before = cfg.custom_styles.len();
    cfg.custom_styles.retain(|c| c.id != style_id);
    if cfg.custom_styles.len() != before {
        cfg.custom_prompts.remove(&style_id);
        cfg.save(&state.paths.config_path)?;
        state.push_log(&format!("[STUDIO] Deleted custom style {}", style_id));
        return Ok(styles::get_styles_info(&cfg));
    }

    let is_builtin = styles::default_styles_list()
        .iter()
        .any(|(id, _, _)| *id == style_id);
    if !is_builtin {
        return Err(format!("Style '{}' not found", style_id));
    }

    if !cfg.deleted_styles.contains(&style_id) {
        cfg.deleted_styles.push(style_id.clone());
    }
    cfg.disabled_styles.retain(|id| id != &style_id);
    cfg.custom_prompts.remove(&style_id);
    cfg.save(&state.paths.config_path)?;
    state.push_log(&format!("[STUDIO] Deleted built-in style {}", style_id));
    Ok(styles::get_styles_info(&cfg))
}

#[tauri::command]
pub fn restore_deleted_styles(state: State<'_, Arc<AppState>>) -> Result<Vec<StyleInfo>, String> {
    let mut cfg = state.config.lock();
    let count = cfg.deleted_styles.len();
    cfg.deleted_styles.clear();
    cfg.save(&state.paths.config_path)?;
    state.push_log(&format!("[STUDIO] Restored {} deleted built-in style(s)", count));
    Ok(styles::get_styles_info(&cfg))
}

#[tauri::command]
pub fn get_queue(state: State<'_, Arc<AppState>>) -> QueueSnapshot {
    state.queue.state.lock().snapshot()
}

#[derive(Debug, Deserialize)]
pub struct LocalDropFile {
    pub name: String,
    pub data_b64: String,
}

#[tauri::command]
pub fn enqueue_local_files(
    state: State<'_, Arc<AppState>>,
    files: Vec<LocalDropFile>,
    style_id: String,
    resolution: u32,
) -> Result<usize, String> {
    let mut added = 0;
    for f in files {
        let bytes = B64
            .decode(f.data_b64.trim())
            .map_err(|e| format!("Invalid image data for {}: {}", f.name, e))?;
        if bytes.is_empty() {
            continue;
        }
        state
            .queue
            .enqueue_local(style_id.clone(), format!("PC: {}", f.name), bytes, resolution);
        added += 1;
    }
    state.push_log(&format!("[QUEUE] Enqueued {} local file(s)", added));
    state.emit_queue_update();
    Ok(added)
}

#[tauri::command]
pub fn enqueue_local_paths(
    state: State<'_, Arc<AppState>>,
    paths: Vec<String>,
    style_id: String,
    resolution: u32,
) -> Result<usize, String> {
    let mut added = 0;
    for raw_path in paths {
        let p = std::path::Path::new(&raw_path);
        if !p.is_file() {
            continue;
        }
        let ext_ok = p
            .extension()
            .and_then(|e| e.to_str())
            .map(|e| matches!(e.to_ascii_lowercase().as_str(), "png" | "jpg" | "jpeg" | "webp"))
            .unwrap_or(false);
        if !ext_ok {
            continue;
        }
        let bytes = std::fs::read(p)
            .map_err(|e| format!("Failed to read {}: {}", raw_path, e))?;
        if bytes.is_empty() {
            continue;
        }
        let name = p
            .file_name()
            .and_then(|n| n.to_str())
            .unwrap_or("image");
        state
            .queue
            .enqueue_local(style_id.clone(), format!("PC: {}", name), bytes, resolution);
        added += 1;
    }
    if added > 0 {
        state.push_log(&format!("[QUEUE] Enqueued {} local file(s)", added));
        state.emit_queue_update();
    }
    Ok(added)
}

#[tauri::command]
pub fn pause_queue(state: State<'_, Arc<AppState>>, paused: bool) {
    state.queue.set_paused(paused);
    state.push_log(if paused {
        "[QUEUE] Queue paused"
    } else {
        "[QUEUE] Queue resumed"
    });
    state.emit_queue_update();
}

#[tauri::command]
pub fn cancel_job(state: State<'_, Arc<AppState>>, job_id: String) -> bool {
    let ok = state.queue.cancel_job(&job_id, &state.engine);
    state.emit_queue_update();
    ok
}

#[tauri::command]
pub fn clear_queue(state: State<'_, Arc<AppState>>) -> usize {
    let n = state.queue.clear_pending();
    state.push_log(&format!("[QUEUE] Cleared {} queued job(s)", n));
    state.emit_queue_update();
    n
}

#[tauri::command]
pub fn clear_recent_jobs(state: State<'_, Arc<AppState>>) -> usize {
    let n = state.queue.clear_recent();
    state.push_log(&format!("[QUEUE] Cleared {} recent job(s)", n));
    state.emit_queue_update();
    n
}

#[tauri::command]
pub fn move_queue_job(state: State<'_, Arc<AppState>>, job_id: String, direction: i32) -> bool {
    let ok = state.queue.move_job(&job_id, direction);
    state.emit_queue_update();
    ok
}

#[tauri::command]
pub fn retry_job(state: State<'_, Arc<AppState>>, job_id: String) -> bool {
    let ok = state.queue.retry_job(&job_id);
    if ok {
        state.push_log("[QUEUE] Retrying failed job");
    }
    state.emit_queue_update();
    ok
}

#[tauri::command]
pub fn get_history(state: State<'_, Arc<AppState>>) -> Vec<HistoryEntryWithData> {
    history::list_history(&state.paths.history_dir, 40)
}

#[tauri::command]
pub fn delete_history_item(state: State<'_, Arc<AppState>>, id: String) -> Result<(), String> {
    history::delete_history_item(&state.paths.history_dir, &id)
}

#[tauri::command]
pub fn open_folder(state: State<'_, Arc<AppState>>, which: String) -> Result<(), String> {
    let dir = match which.as_str() {
        "models" => state.paths.base_dir.join("models"),
        "history" => state.paths.history_dir.clone(),
        _ => state.paths.base_dir.clone(),
    };
    Command::new("explorer")
        .arg(dir)
        .creation_flags(CREATE_NO_WINDOW)
        .spawn()
        .map_err(|e| e.to_string())?;
    Ok(())
}

#[tauri::command]
pub fn get_logs(state: State<'_, Arc<AppState>>) -> Vec<LogLine> {
    state.logs.lock().iter().cloned().collect()
}

#[tauri::command]
pub fn clear_logs(state: State<'_, Arc<AppState>>) {
    state.logs.lock().clear();
}

#[tauri::command]
pub fn add_firewall_rules(state: State<'_, Arc<AppState>>) -> Result<bool, String> {
    network::add_firewall_rules_elevated()?;
    let ok = network::check_firewall_rules();
    state.push_log(if ok {
        "[STUDIO] Windows Firewall rules added for TCP 8765 & UDP 8766"
    } else {
        "[ERROR] Firewall rules could not be verified"
    });
    Ok(ok)
}
