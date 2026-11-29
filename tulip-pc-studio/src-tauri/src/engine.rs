use crate::config::{StudioConfig, StudioPaths};
use base64::{engine::general_purpose::STANDARD as B64, Engine};
use parking_lot::Mutex;
use std::collections::VecDeque;
use std::fs;
use std::io::{BufRead, BufReader};
use std::net::TcpStream;
use std::os::windows::process::CommandExt;
use std::path::Path;
use std::process::{Child, Command, Stdio};
use std::sync::Arc;
use std::time::{Duration, Instant};
use tokio::io::{AsyncReadExt, AsyncWriteExt};
use tokio::net::TcpStream as TokioTcpStream;
use uuid::Uuid;

const CREATE_NO_WINDOW: u32 = 0x08000000;
pub const SD_SERVER_PORT: u16 = 8767;

#[derive(Debug, Clone)]
pub struct RenderOutput {
    pub png_bytes: Vec<u8>,
    pub width: u32,
    pub height: u32,
    pub elapsed_secs: f32,
    pub backend_used: String,
}

#[derive(Debug, Clone)]
pub enum RenderError {
    Cancelled,
    Failed(String),
}

pub struct EngineState {
    pub sd_server_proc: Option<Child>,
    pub sd_server_logs: Arc<Mutex<VecDeque<String>>>,
    pub active_cli_pid: Option<u32>,
    pub sd_server_disabled: bool,
    pub cuda_disabled: bool,
    pub cancel_requested: bool,
    pub server_running_for_cfg: Option<(u32, String)>, // (steps, cfg_str)
}

impl EngineState {
    pub fn new(paths: &StudioPaths) -> Self {
        Self {
            sd_server_proc: None,
            sd_server_logs: Arc::new(Mutex::new(VecDeque::with_capacity(40))),
            active_cli_pid: None,
            sd_server_disabled: !paths.cuda_sd_server.exists(),
            cuda_disabled: !paths.cuda_sd_cli.exists(),
            cancel_requested: false,
            server_running_for_cfg: None,
        }
    }
}

impl Drop for EngineState {
    fn drop(&mut self) {
        if let Some(ref mut proc) = self.sd_server_proc {
            let _ = proc.kill();
            let _ = proc.wait();
        }
    }
}

pub type SharedEngine = Arc<Mutex<EngineState>>;

pub fn parse_image_dimensions(data: &[u8]) -> Option<(u32, u32)> {
    // PNG IHDR
    if data.len() >= 24
        && &data[..8] == b"\x89PNG\r\n\x1a\n"
        && &data[12..16] == b"IHDR"
    {
        let w = u32::from_be_bytes([data[16], data[17], data[18], data[19]]);
        let h = u32::from_be_bytes([data[20], data[21], data[22], data[23]]);
        if w > 0 && h > 0 {
            return Some((w, h));
        }
    }
    // JPEG SOF0..SOF15
    if data.len() >= 4 && data[0] == 0xFF && data[1] == 0xD8 {
        let mut i = 2usize;
        let n = data.len();
        while i + 4 < n {
            if data[i] != 0xFF {
                i += 1;
                continue;
            }
            let marker = data[i + 1];
            if marker == 0xD8
                || marker == 0xD9
                || (0xD0..=0xD7).contains(&marker)
                || marker == 0x01
            {
                i += 2;
                continue;
            }
            if i + 4 > n {
                break;
            }
            let seg_len = u16::from_be_bytes([data[i + 2], data[i + 3]]) as usize;
            if seg_len < 2 || i + 2 + seg_len > n {
                break;
            }
            if matches!(
                marker,
                0xC0 | 0xC1
                    | 0xC2
                    | 0xC3
                    | 0xC5
                    | 0xC6
                    | 0xC7
                    | 0xC9
                    | 0xCA
                    | 0xCB
                    | 0xCD
                    | 0xCE
                    | 0xCF
            ) && i + 9 <= n
            {
                let h = u16::from_be_bytes([data[i + 5], data[i + 6]]) as u32;
                let w = u16::from_be_bytes([data[i + 7], data[i + 8]]) as u32;
                if w > 0 && h > 0 {
                    return Some((w, h));
                }
            }
            i += 2 + seg_len;
        }
    }
    None
}

pub fn compute_studio_dimensions(src_w: u32, src_h: u32, max_long_edge: u32) -> (u32, u32) {
    if src_w == 0 || src_h == 0 {
        return (max_long_edge, max_long_edge);
    }
    let long_edge = src_w.max(src_h) as f64;
    let scale = (max_long_edge as f64) / long_edge;
    let raw_w = (src_w as f64 * scale).max(256.0);
    let raw_h = (src_h as f64 * scale).max(256.0);

    let round_mult = |val: f64| -> u32 {
        let rounded = ((val / 32.0).round() as u32).saturating_mul(32);
        rounded.clamp(256, max_long_edge)
    };

    (round_mult(raw_w), round_mult(raw_h))
}

pub fn stop_sd_server(engine: &SharedEngine, reset_circuit_breakers: bool) -> bool {
    let mut proc_opt = {
        let mut st = engine.lock();
        if reset_circuit_breakers {
            st.sd_server_disabled = false;
            st.cuda_disabled = false;
        }
        st.server_running_for_cfg = None;
        st.sd_server_proc.take()
    };

    let mut stopped = false;
    if let Some(ref mut proc) = proc_opt {
        let _ = proc.kill();
        let _ = proc.wait();
        stopped = true;
    }
    // Ensure entire process tree is dead and CUDA/VRAM is released
    let _ = Command::new("taskkill")
        .args(["/F", "/T", "/IM", "sd-server.exe"])
        .creation_flags(CREATE_NO_WINDOW)
        .output();
    stopped
}

fn read_sd_server_log_tail(engine: &SharedEngine, max_lines: usize) -> String {
    let logs_arc = engine.lock().sd_server_logs.clone();
    let logs = logs_arc.lock();
    let skip = logs.len().saturating_sub(max_lines);
    logs.iter().skip(skip).cloned().collect::<Vec<_>>().join("\n")
}

pub fn is_sd_server_alive(engine: &SharedEngine) -> bool {
    let mut st = engine.lock();
    if let Some(ref mut proc) = st.sd_server_proc {
        match proc.try_wait() {
            Ok(None) => return true,
            _ => {
                st.sd_server_proc = None;
                st.server_running_for_cfg = None;
                return false;
            }
        }
    }
    false
}

pub fn cancel_active_process(engine: &SharedEngine) -> bool {
    let mut was_running = false;
    let (cli_pid, srv_proc) = {
        let mut st = engine.lock();
        let pid = st.active_cli_pid.take();
        // If sd-server is running, terminating it aborts an in-flight /v1/images/edits
        let srv = st.sd_server_proc.take();
        if srv.is_some() {
            st.server_running_for_cfg = None;
        }
        st.cancel_requested = pid.is_some() || srv.is_some();
        (pid, srv)
    };

    if let Some(pid) = cli_pid {
        was_running = true;
        let _ = Command::new("taskkill")
            .args(["/F", "/T", "/PID", &pid.to_string()])
            .creation_flags(CREATE_NO_WINDOW)
            .output();
    }

    if let Some(mut proc) = srv_proc {
        was_running = true;
        let _ = proc.kill();
        let _ = proc.wait();
        let _ = Command::new("taskkill")
            .args(["/F", "/T", "/IM", "sd-server.exe"])
            .creation_flags(CREATE_NO_WINDOW)
            .output();
    }

    was_running
}

pub fn force_clean_children(engine: &SharedEngine) {
    let (cli_pid, srv_proc) = {
        let mut st = engine.lock();
        let pid = st.active_cli_pid.take();
        let srv = st.sd_server_proc.take();
        if srv.is_some() {
            st.server_running_for_cfg = None;
        }
        (pid, srv)
    };

    if let Some(pid) = cli_pid {
        let _ = Command::new("taskkill")
            .args(["/F", "/T", "/PID", &pid.to_string()])
            .creation_flags(CREATE_NO_WINDOW)
            .output();
    }

    if let Some(mut proc) = srv_proc {
        let _ = proc.kill();
        let _ = proc.wait();
    }
    let _ = Command::new("taskkill")
        .args(["/F", "/T", "/IM", "sd-server.exe"])
        .creation_flags(CREATE_NO_WINDOW)
        .output();
}

pub async fn wait_for_vram_reclamation<F>(log_fn: &mut F)
where
    F: FnMut(&str) + Send,
{
    tokio::time::sleep(Duration::from_millis(1200)).await;

    let mut prev_free: Option<u64> = None;
    let mut waited_ms = 0u64;
    while waited_ms < 3500 {
        let free_opt = tokio::task::spawn_blocking(crate::telemetry::poll_free_vram_mb)
            .await
            .ok()
            .flatten();
        let Some(free_mb) = free_opt else {
            return;
        };
        if free_mb >= 1600 {
            return;
        }
        if let Some(prev) = prev_free {
            if free_mb.abs_diff(prev) <= 16 {
                log_fn(&format!(
                    "[STUDIO] [VRAM-GATE] Free VRAM stabilized at {} MB after {} ms",
                    free_mb,
                    1200 + waited_ms
                ));
                return;
            }
        }
        prev_free = Some(free_mb);
        tokio::time::sleep(Duration::from_millis(300)).await;
        waited_ms += 300;
    }
}

fn ensure_sd_server_running(
    engine: &SharedEngine,
    paths: &StudioPaths,
    steps: u32,
    cfg_scale: f32,
) -> Result<(), String> {
    let cfg_key = (steps, format!("{:.2}", cfg_scale));
    {
        let mut st = engine.lock();
        let same_cfg = st.server_running_for_cfg.as_ref() == Some(&cfg_key);
        if let Some(ref mut proc) = st.sd_server_proc {
            if matches!(proc.try_wait(), Ok(None)) {
                if same_cfg {
                    return Ok(());
                }
                // Config changed -> restart server
                let _ = proc.kill();
                let _ = proc.wait();
                st.sd_server_proc = None;
                st.server_running_for_cfg = None;
            } else {
                st.sd_server_proc = None;
                st.server_running_for_cfg = None;
            }
        }

        if !paths.cuda_sd_server.exists() {
            return Err("bin_cuda/sd-server.exe not found".to_string());
        }

        let mut child = Command::new(&paths.cuda_sd_server)
            .args([
                "--listen-ip",
                "127.0.0.1",
                "--listen-port",
                &SD_SERVER_PORT.to_string(),
                "--diffusion-model",
                &paths.diffusion_model.to_string_lossy(),
                "--llm",
                &paths.llm_model.to_string_lossy(),
                "--vae",
                &paths.vae_model.to_string_lossy(),
                "--steps",
                &steps.to_string(),
                "--cfg-scale",
                &format!("{}", cfg_scale),
                "--auto-fit",
                "off",
                "--offload-to-cpu",
                "--clip-on-cpu",
                "--mmap",
                "--diffusion-fa",
                "--vae-tiling",
                "--vae-conv-direct",
            ])
            .stdout(Stdio::piped())
            .stderr(Stdio::piped())
            .creation_flags(CREATE_NO_WINDOW)
            .spawn()
            .map_err(|e| format!("Failed to spawn sd-server.exe: {}", e))?;

        let log_buf = st.sd_server_logs.clone();
        log_buf.lock().clear();

        if let Some(stdout) = child.stdout.take() {
            let lb = log_buf.clone();
            std::thread::spawn(move || {
                for line in BufReader::new(stdout).lines().map_while(Result::ok) {
                    let trimmed = line.trim().to_string();
                    if !trimmed.is_empty() {
                        let mut g = lb.lock();
                        if g.len() >= 40 {
                            g.pop_front();
                        }
                        g.push_back(trimmed);
                    }
                }
            });
        }
        if let Some(stderr) = child.stderr.take() {
            let lb = log_buf;
            std::thread::spawn(move || {
                for line in BufReader::new(stderr).lines().map_while(Result::ok) {
                    let trimmed = line.trim().to_string();
                    if !trimmed.is_empty() {
                        let mut g = lb.lock();
                        if g.len() >= 40 {
                            g.pop_front();
                        }
                        g.push_back(trimmed);
                    }
                }
            });
        }

        st.sd_server_proc = Some(child);
        st.server_running_for_cfg = Some(cfg_key);
    }

    let deadline = Instant::now() + Duration::from_secs(20);
    while Instant::now() < deadline {
        {
            let mut st = engine.lock();
            if st.cancel_requested {
                return Err("cancelled".to_string());
            }
            if let Some(ref mut proc) = st.sd_server_proc {
                if !matches!(proc.try_wait(), Ok(None)) {
                    st.sd_server_proc = None;
                    st.server_running_for_cfg = None;
                    return Err("sd-server.exe exited prematurely".to_string());
                }
            } else {
                return Err("sd-server.exe stopped".to_string());
            }
        }
        if TcpStream::connect_timeout(
            &format!("127.0.0.1:{}", SD_SERVER_PORT).parse().unwrap(),
            Duration::from_millis(300),
        )
        .is_ok()
        {
            return Ok(());
        }
        std::thread::sleep(Duration::from_millis(250));
    }

    stop_sd_server(engine, false);
    Err("sd-server.exe timed out waiting to listen".to_string())
}

async fn run_sd_server_edit(
    engine: &SharedEngine,
    paths: &StudioPaths,
    img_bytes: &[u8],
    is_png: bool,
    prompt: &str,
    target_w: u32,
    target_h: u32,
    steps: u32,
    cfg_scale: f32,
) -> Result<(Vec<u8>, f32), (bool, String)> {
    let eng_clone = engine.clone();
    let paths_clone = paths.clone();
    let start_res = tokio::task::spawn_blocking(move || {
        ensure_sd_server_running(&eng_clone, &paths_clone, steps, cfg_scale)
    })
    .await
    .map_err(|e| (false, e.to_string()))?;

    if let Err(err) = start_res {
        let was_cancelled = engine.lock().cancel_requested;
        return Err((was_cancelled, err));
    }

    let boundary = format!("----TulipStudioBoundary{}", Uuid::new_v4().simple());
    let mut body: Vec<u8> = Vec::with_capacity(img_bytes.len() + 2048);

    let push_field = |buf: &mut Vec<u8>, name: &str, val: &str| {
        buf.extend_from_slice(
            format!(
                "--{}\r\nContent-Disposition: form-data; name=\"{}\"\r\n\r\n{}\r\n",
                boundary, name, val
            )
            .as_bytes(),
        );
    };

    push_field(&mut body, "prompt", prompt);
    push_field(&mut body, "size", &format!("{}x{}", target_w, target_h));
    push_field(&mut body, "n", "1");
    push_field(&mut body, "response_format", "b64_json");
    push_field(&mut body, "output_format", "png");

    let (ext, mime) = if is_png {
        ("png", "image/png")
    } else {
        ("jpg", "image/jpeg")
    };
    body.extend_from_slice(
        format!(
            "--{}\r\nContent-Disposition: form-data; name=\"image\"; filename=\"input.{}\"\r\nContent-Type: {}\r\n\r\n",
            boundary, ext, mime
        )
        .as_bytes(),
    );
    body.extend_from_slice(img_bytes);
    body.extend_from_slice(format!("\r\n--{}--\r\n", boundary).as_bytes());

    let req_head = format!(
        "POST /v1/images/edits HTTP/1.1\r\nHost: 127.0.0.1:{}\r\nContent-Type: multipart/form-data; boundary={}\r\nContent-Length: {}\r\nConnection: close\r\n\r\n",
        SD_SERVER_PORT,
        boundary,
        body.len()
    );

    let t0 = Instant::now();
    let io_res = tokio::time::timeout(Duration::from_secs(240), async {
        let mut stream = TokioTcpStream::connect(format!("127.0.0.1:{}", SD_SERVER_PORT))
            .await
            .map_err(|e| e.to_string())?;
        stream
            .write_all(req_head.as_bytes())
            .await
            .map_err(|e| e.to_string())?;
        stream.write_all(&body).await.map_err(|e| e.to_string())?;
        stream.flush().await.map_err(|e| e.to_string())?;

        let mut resp_bytes = Vec::new();
        let mut buf = [0u8; 8192];
        let mut header_end: Option<usize> = None;
        let mut content_length: Option<usize> = None;
        let mut is_chunked = false;

        loop {
            let n = stream.read(&mut buf).await.map_err(|e| e.to_string())?;
            if n == 0 {
                break;
            }
            resp_bytes.extend_from_slice(&buf[..n]);

            if header_end.is_none() {
                if let Some(pos) = resp_bytes.windows(4).position(|w| w == b"\r\n\r\n") {
                    header_end = Some(pos + 4);
                    let head_lower = String::from_utf8_lossy(&resp_bytes[..pos]).to_lowercase();
                    for line in head_lower.lines() {
                        if let Some(val) = line.strip_prefix("content-length:") {
                            if let Ok(len) = val.trim().parse::<usize>() {
                                content_length = Some(len);
                            }
                        } else if line.contains("transfer-encoding:") && line.contains("chunked") {
                            is_chunked = true;
                        }
                    }
                }
            }

            if let Some(h_end) = header_end {
                if let Some(cl) = content_length {
                    if resp_bytes.len() >= h_end + cl {
                        resp_bytes.truncate(h_end + cl);
                        break;
                    }
                } else if is_chunked && resp_bytes[h_end..].windows(5).any(|w| w == b"0\r\n\r\n") {
                    break;
                }
            }
        }
        Ok::<Vec<u8>, String>(resp_bytes)
    })
    .await;

    let elapsed = t0.elapsed().as_secs_f32();
    let was_cancelled = engine.lock().cancel_requested;
    if was_cancelled {
        return Err((true, "cancelled".to_string()));
    }

    let raw_resp = match io_res {
        Ok(Ok(bytes)) => bytes,
        Ok(Err(e)) => return Err((false, e)),
        Err(_) => return Err((false, "sd-server request timed out".to_string())),
    };

    // Split HTTP headers & body
    let Some(split_pos) = raw_resp.windows(4).position(|w| w == b"\r\n\r\n") else {
        return Err((false, "Invalid HTTP response from sd-server".to_string()));
    };
    let head_str = String::from_utf8_lossy(&raw_resp[..split_pos]);
    let status_line = head_str.lines().next().unwrap_or("");
    let body_slice = &raw_resp[split_pos + 4..];

    let json_bytes = if head_str.to_lowercase().contains("transfer-encoding: chunked") {
        decode_chunked(body_slice)
    } else {
        body_slice.to_vec()
    };

    if !status_line.contains(" 200 ") {
        let err_txt = String::from_utf8_lossy(&json_bytes);
        return Err((false, format!("{}: {}", status_line, err_txt)));
    }

    let parsed: serde_json::Value = serde_json::from_slice(&json_bytes)
        .map_err(|e| (false, format!("JSON parse error: {}", e)))?;
    let b64 = parsed["data"][0]["b64_json"]
        .as_str()
        .ok_or_else(|| (false, "Missing data[0].b64_json in sd-server response".to_string()))?;
    let png_bytes = B64
        .decode(b64)
        .map_err(|e| (false, format!("Base64 decode error: {}", e)))?;

    if png_bytes.is_empty() {
        return Err((false, "sd-server returned empty PNG".to_string()));
    }

    Ok((png_bytes, elapsed))
}

fn decode_chunked(mut data: &[u8]) -> Vec<u8> {
    let mut out = Vec::new();
    while let Some(pos) = data.windows(2).position(|w| w == b"\r\n") {
        let size_str = String::from_utf8_lossy(&data[..pos]);
        let size_hex = size_str.split(';').next().unwrap_or("").trim();
        let Ok(chunk_len) = usize::from_str_radix(size_hex, 16) else {
            break;
        };
        if chunk_len == 0 {
            break;
        }
        let start = pos + 2;
        if start + chunk_len > data.len() {
            out.extend_from_slice(&data[start..]);
            break;
        }
        out.extend_from_slice(&data[start..start + chunk_len]);
        let next = start + chunk_len + 2;
        if next >= data.len() {
            break;
        }
        data = &data[next..];
    }
    out
}

fn run_sd_cli_sync(
    engine: &SharedEngine,
    paths: &StudioPaths,
    exe_path: &Path,
    use_disk_backend: bool,
    force_low_vram: bool,
    target_w: u32,
    target_h: u32,
    steps: u32,
    cfg_scale: f32,
    tmp_in: &Path,
    tmp_out: &Path,
    prompt: &str,
) -> (i32, String, f32, bool) {
    let mut args = vec![
        "--diffusion-model".to_string(),
        paths.diffusion_model.to_string_lossy().to_string(),
        "--llm".to_string(),
        paths.llm_model.to_string_lossy().to_string(),
        "--vae".to_string(),
        paths.vae_model.to_string_lossy().to_string(),
        "--steps".to_string(),
        steps.to_string(),
        "--cfg-scale".to_string(),
        format!("{}", cfg_scale),
        "--auto-fit".to_string(),
        if use_disk_backend { "on" } else { "off" }.to_string(),
    ];

    if use_disk_backend {
        args.extend([
            "--clip-on-cpu".to_string(),
            "--params-backend".to_string(),
            "disk".to_string(),
            "--mmap".to_string(),
            "--disable-prefetch".to_string(),
        ]);
        if force_low_vram {
            args.push("--offload-to-cpu".to_string());
        }
    } else {
        args.extend(["--offload-to-cpu".to_string(), "--mmap".to_string()]);
    }

    args.extend([
        "--diffusion-fa".to_string(),
        "--vae-tiling".to_string(),
        "--vae-conv-direct".to_string(),
        "-W".to_string(),
        target_w.to_string(),
        "-H".to_string(),
        target_h.to_string(),
        "-r".to_string(),
        tmp_in.to_string_lossy().to_string(),
        "-o".to_string(),
        tmp_out.to_string_lossy().to_string(),
        "-p".to_string(),
        prompt.to_string(),
    ]);

    let t0 = Instant::now();
    let child_res = Command::new(exe_path)
        .args(&args)
        .stdout(Stdio::piped())
        .stderr(Stdio::piped())
        .creation_flags(CREATE_NO_WINDOW)
        .spawn();

    let child = match child_res {
        Ok(c) => c,
        Err(e) => {
            return (
                -1,
                format!("Failed to spawn {}: {}", exe_path.display(), e),
                0.0,
                false,
            )
        }
    };

    {
        let mut st = engine.lock();
        st.active_cli_pid = Some(child.id());
    }

    let output = child.wait_with_output();
    let elapsed = t0.elapsed().as_secs_f32();

    let was_cancelled = {
        let mut st = engine.lock();
        st.active_cli_pid = None;
        st.cancel_requested
    };

    match output {
        Ok(out) => {
            let mut combined = String::from_utf8_lossy(&out.stdout).to_string();
            combined.push_str(&String::from_utf8_lossy(&out.stderr));
            (out.status.code().unwrap_or(-1), combined, elapsed, was_cancelled)
        }
        Err(e) => (-1, e.to_string(), elapsed, was_cancelled),
    }
}

fn is_oom_output(rc: i32, out_path: &Path, text: &str) -> bool {
    let missing = !out_path.exists()
        || fs::metadata(out_path).map(|m| m.len() == 0).unwrap_or(true);
    (rc != 0 || missing)
        && !matches!(classify_render_failure(text), RenderFailureKind::Fatal(_))
}

#[derive(Debug, Clone, PartialEq)]
pub enum RenderFailureKind {
    VramExhausted {
        needed_mb: Option<f32>,
        avail_mb: Option<f32>,
    },
    RamExhausted,
    Fatal(String),
}

pub const RESOLUTION_LADDER: &[u32] = &[1536, 1024, 768, 640, 512, 384];

pub fn next_resolution_tier(current_res: u32) -> Option<u32> {
    RESOLUTION_LADDER
        .iter()
        .copied()
        .find(|&tier| tier < current_res)
}

fn extract_mb_after(lower: &str, keys: &[&str]) -> Option<f32> {
    for key in keys {
        let mut offset = 0;
        while let Some(pos) = lower[offset..].find(key) {
            let after_idx = offset + pos + key.len();
            let rest = lower[after_idx..].trim_start();
            let num_str: String = rest
                .chars()
                .take_while(|c| c.is_ascii_digit() || *c == '.')
                .collect();
            if let Ok(val) = num_str.parse::<f32>() {
                return Some(val);
            }
            offset = after_idx;
        }
    }
    None
}

pub fn classify_render_failure(stderr: &str) -> RenderFailureKind {
    let lower = stderr.to_ascii_lowercase();
    let is_vram = lower.contains("cannot make enough memory available")
        || lower.contains("failed during weight preparation")
        || lower.contains("failed during workspace capacity check")
        || lower.contains("out of memory")
        || lower.contains("cuda_error_out_of_memory");

    if is_vram {
        let needed_mb = extract_mb_after(&lower, &["need ", "needed ", "required "]);
        let avail_mb = extract_mb_after(&lower, &["available ", "avail "]);
        return RenderFailureKind::VramExhausted {
            needed_mb,
            avail_mb,
        };
    }

    if lower.contains("ram weight capacity exceeded")
        || lower.contains("ram graph capacity exceeded")
        || lower.contains("prompt encoding failed")
    {
        return RenderFailureKind::RamExhausted;
    }

    RenderFailureKind::Fatal(stderr.to_string())
}

#[inline]
fn lanczos3_weight(x: f32) -> f32 {
    let ax = x.abs();
    if ax < 1e-6 {
        return 1.0;
    }
    if ax >= 3.0 {
        return 0.0;
    }
    let pi_x = std::f32::consts::PI * ax;
    let pi_x_3 = pi_x / 3.0;
    (pi_x.sin() / pi_x) * (pi_x_3.sin() / pi_x_3)
}

pub fn upscale_png_2x_lanczos3(png_bytes: &[u8]) -> Result<(Vec<u8>, u32, u32), String> {
    let mut decoder = png::Decoder::new(std::io::Cursor::new(png_bytes));
    decoder.set_transformations(png::Transformations::EXPAND | png::Transformations::STRIP_16);
    let mut reader = decoder.read_info().map_err(|e| format!("PNG decode info: {}", e))?;
    let buf_size = reader
        .output_buffer_size()
        .ok_or_else(|| "PNG output buffer size overflow".to_string())?;
    let mut raw = vec![0u8; buf_size];
    let info = reader
        .next_frame(&mut raw)
        .map_err(|e| format!("PNG decode frame: {}", e))?;
    let src_w = info.width as usize;
    let src_h = info.height as usize;
    if src_w == 0 || src_h == 0 {
        return Err("Empty PNG dimensions".to_string());
    }
    let src_slice = &raw[..info.buffer_size()];
    let mut rgba = vec![0u8; src_w * src_h * 4];
    match info.color_type {
        png::ColorType::Rgba => rgba.copy_from_slice(src_slice),
        png::ColorType::Rgb => {
            for (i, px) in src_slice.chunks_exact(3).enumerate() {
                let d = i * 4;
                rgba[d] = px[0];
                rgba[d + 1] = px[1];
                rgba[d + 2] = px[2];
                rgba[d + 3] = 255;
            }
        }
        png::ColorType::Grayscale => {
            for (i, &g) in src_slice.iter().enumerate() {
                let d = i * 4;
                rgba[d] = g;
                rgba[d + 1] = g;
                rgba[d + 2] = g;
                rgba[d + 3] = 255;
            }
        }
        png::ColorType::GrayscaleAlpha => {
            for (i, px) in src_slice.chunks_exact(2).enumerate() {
                let d = i * 4;
                rgba[d] = px[0];
                rgba[d + 1] = px[0];
                rgba[d + 2] = px[0];
                rgba[d + 3] = px[1];
            }
        }
        other => return Err(format!("Unsupported PNG color type: {:?}", other)),
    }

    let dst_w = src_w * 2;
    let dst_h = src_h * 2;
    let mut horiz = vec![0.0f32; dst_w * src_h * 4];

    // Pass 1: Horizontal Lanczos3
    for dx in 0..dst_w {
        let center = (dx as f32 + 0.5) * 0.5 - 0.5;
        let x0 = (center.floor() as isize - 2).max(0) as usize;
        let x1 = (center.ceil() as isize + 2).min(src_w as isize - 1) as usize;
        let mut weights = [0.0f32; 8];
        let mut wsum = 0.0f32;
        for (k, sx) in (x0..=x1).enumerate() {
            let w = lanczos3_weight(center - sx as f32);
            weights[k] = w;
            wsum += w;
        }
        let inv = if wsum.abs() > 1e-6 { 1.0 / wsum } else { 1.0 };

        for y in 0..src_h {
            let mut acc = [0.0f32; 4];
            for (k, sx) in (x0..=x1).enumerate() {
                let si = (y * src_w + sx) * 4;
                let w = weights[k] * inv;
                acc[0] += rgba[si] as f32 * w;
                acc[1] += rgba[si + 1] as f32 * w;
                acc[2] += rgba[si + 2] as f32 * w;
                acc[3] += rgba[si + 3] as f32 * w;
            }
            let di = (y * dst_w + dx) * 4;
            horiz[di..di + 4].copy_from_slice(&acc);
        }
    }

    // Pass 2: Vertical Lanczos3
    let mut dst_rgba = vec![0u8; dst_w * dst_h * 4];
    for dy in 0..dst_h {
        let center = (dy as f32 + 0.5) * 0.5 - 0.5;
        let y0 = (center.floor() as isize - 2).max(0) as usize;
        let y1 = (center.ceil() as isize + 2).min(src_h as isize - 1) as usize;
        let mut weights = [0.0f32; 8];
        let mut wsum = 0.0f32;
        for (k, sy) in (y0..=y1).enumerate() {
            let w = lanczos3_weight(center - sy as f32);
            weights[k] = w;
            wsum += w;
        }
        let inv = if wsum.abs() > 1e-6 { 1.0 / wsum } else { 1.0 };

        for dx in 0..dst_w {
            let mut acc = [0.0f32; 4];
            for (k, sy) in (y0..=y1).enumerate() {
                let si = (sy * dst_w + dx) * 4;
                let w = weights[k] * inv;
                acc[0] += horiz[si] * w;
                acc[1] += horiz[si + 1] * w;
                acc[2] += horiz[si + 2] * w;
                acc[3] += horiz[si + 3] * w;
            }
            let di = (dy * dst_w + dx) * 4;
            dst_rgba[di] = acc[0].round().clamp(0.0, 255.0) as u8;
            dst_rgba[di + 1] = acc[1].round().clamp(0.0, 255.0) as u8;
            dst_rgba[di + 2] = acc[2].round().clamp(0.0, 255.0) as u8;
            dst_rgba[di + 3] = acc[3].round().clamp(0.0, 255.0) as u8;
        }
    }

    let mut out_bytes = Vec::new();
    {
        let mut encoder = png::Encoder::new(&mut out_bytes, dst_w as u32, dst_h as u32);
        encoder.set_color(png::ColorType::Rgba);
        encoder.set_depth(png::BitDepth::Eight);
        let mut writer = encoder
            .write_header()
            .map_err(|e| format!("PNG encode header: {}", e))?;
        writer
            .write_image_data(&dst_rgba)
            .map_err(|e| format!("PNG encode data: {}", e))?;
    }
    Ok((out_bytes, dst_w as u32, dst_h as u32))
}

pub async fn execute_render<F>(
    engine: &SharedEngine,
    paths: &StudioPaths,
    config: &StudioConfig,
    img_bytes: &[u8],
    prompt: &str,
    req_w: Option<u32>,
    req_h: Option<u32>,
    req_res: Option<u32>,
    mut log_fn: F,
) -> Result<RenderOutput, RenderError>
where
    F: FnMut(&str) + Send,
{
    let requested_res = req_res.unwrap_or(config.resolution).clamp(256, 1536);
    let (src_w, src_h) = parse_image_dimensions(img_bytes)
        .unwrap_or_else(|| (req_w.unwrap_or(requested_res), req_h.unwrap_or(requested_res)));

    let mut current_res = requested_res;
    let mut force_low_vram = false;

    // Pre-flight VRAM check before Attempt 1
    if let Ok(Some(free_mb)) =
        tokio::task::spawn_blocking(crate::telemetry::poll_free_vram_mb).await
    {
        if current_res >= 1024 && free_mb < 1800 {
            if let Some(lower) = next_resolution_tier(current_res) {
                log_fn(&format!(
                    "[STUDIO] [ADAPTIVE] Free VRAM {} MB < 1800 MB for {}px — starting at {}px",
                    free_mb, current_res, lower
                ));
                current_res = lower;
                force_low_vram = true;
            }
        } else if current_res >= 768 && free_mb < 1300 {
            if let Some(lower) = next_resolution_tier(current_res) {
                log_fn(&format!(
                    "[STUDIO] [ADAPTIVE] Free VRAM {} MB < 1300 MB for {}px — starting at {}px",
                    free_mb, current_res, lower
                ));
                current_res = lower;
                force_low_vram = true;
            }
        }
    }

    const MAX_ATTEMPTS: u32 = 3;
    let mut out_opt: Option<RenderOutput> = None;

    for attempt in 1..=MAX_ATTEMPTS {
        match execute_render_inner(
            engine,
            paths,
            config,
            img_bytes,
            prompt,
            req_w,
            req_h,
            Some(current_res),
            force_low_vram,
            &mut log_fn,
        )
        .await
        {
            Ok(out) => {
                out_opt = Some(out);
                break;
            }
            Err(RenderError::Cancelled) => return Err(RenderError::Cancelled),
            Err(RenderError::Failed(err_msg)) => {
                let kind = classify_render_failure(&err_msg);
                let (needed_mb, avail_mb) = match &kind {
                    RenderFailureKind::Fatal(_) => return Err(RenderError::Failed(err_msg)),
                    RenderFailureKind::VramExhausted {
                        needed_mb,
                        avail_mb,
                    } => (*needed_mb, *avail_mb),
                    RenderFailureKind::RamExhausted => (None, None),
                };

                if attempt >= MAX_ATTEMPTS {
                    return Err(RenderError::Failed(err_msg));
                }

                force_clean_children(engine);
                tokio::time::sleep(Duration::from_millis(2000)).await;

                let shortfall_mb = match (needed_mb, avail_mb) {
                    (Some(n), Some(a)) if n > a => Some(n - a),
                    _ => None,
                };

                let next_res = if matches!(kind, RenderFailureKind::VramExhausted { .. })
                    && attempt == 1
                    && shortfall_mb.map(|s| s < 120.0).unwrap_or(false)
                {
                    current_res
                } else {
                    force_low_vram = true;
                    next_resolution_tier(current_res).unwrap_or(384)
                };

                let (next_w, next_h) = compute_studio_dimensions(src_w, src_h, next_res);
                let reason = match shortfall_mb {
                    Some(s) => format!("Vulkan/CUDA VRAM short by {:.0} MB", s),
                    None => "VRAM/RAM capacity exceeded".to_string(),
                };
                log_fn(&format!(
                    "[STUDIO] [RECOVERY] {} — cooling down 2.0s and retrying at {}x{} (attempt {}/{})...",
                    reason,
                    next_w,
                    next_h,
                    attempt + 1,
                    MAX_ATTEMPTS
                ));
                current_res = next_res;
            }
        }
    }

    let mut out = out_opt.ok_or_else(|| RenderError::Failed("Render failed".to_string()))?;

    if config.upscale_2x {
        let src_bytes = out.png_bytes.clone();
        match tokio::task::spawn_blocking(move || upscale_png_2x_lanczos3(&src_bytes)).await {
            Ok(Ok((up_bytes, up_w, up_h))) => {
                log_fn(&format!(
                    "[STUDIO] Upscaled 2x Lanczos3 -> {}x{} ({} bytes)",
                    up_w,
                    up_h,
                    up_bytes.len()
                ));
                out.png_bytes = up_bytes;
                out.width = up_w;
                out.height = up_h;
            }
            Ok(Err(e)) => {
                log_fn(&format!("[STUDIO] 2x upscale skipped ({})", e));
            }
            Err(e) => {
                log_fn(&format!("[STUDIO] 2x upscale join error ({})", e));
            }
        }
    }

    Ok(out)
}

async fn execute_render_inner<F>(
    engine: &SharedEngine,
    paths: &StudioPaths,
    config: &StudioConfig,
    img_bytes: &[u8],
    prompt: &str,
    req_w: Option<u32>,
    req_h: Option<u32>,
    req_res: Option<u32>,
    force_low_vram: bool,
    log_fn: &mut F,
) -> Result<RenderOutput, RenderError>
where
    F: FnMut(&str) + Send,
{
    {
        let mut st = engine.lock();
        st.cancel_requested = false;
    }

    let max_long_edge = req_res.unwrap_or(config.resolution).clamp(256, 1536);
    let (src_w, src_h) = parse_image_dimensions(img_bytes)
        .unwrap_or_else(|| (req_w.unwrap_or(max_long_edge), req_h.unwrap_or(max_long_edge)));
    let (target_w, target_h) = compute_studio_dimensions(src_w, src_h, max_long_edge);
    let is_png = img_bytes.len() >= 8 && &img_bytes[..8] == b"\x89PNG\r\n\x1a\n";

    let backend_pref = config.backend.as_str();
    let allow_server = backend_pref == "auto" || backend_pref == "cuda_server";
    let allow_cuda_cli = backend_pref == "auto" || backend_pref == "cuda_cli";
    let allow_vulkan = backend_pref == "auto" || backend_pref == "vulkan";

    let (mut srv_disabled, mut cuda_disabled) = {
        let st = engine.lock();
        (st.sd_server_disabled, st.cuda_disabled)
    };

    if backend_pref == "auto" && (srv_disabled || cuda_disabled) {
        if let Ok(tel) = tokio::task::spawn_blocking(crate::telemetry::poll_telemetry).await {
            let free_vram_mb = tel.vram_total_mb.saturating_sub(tel.vram_used_mb);
            let free_commit_mb = tel.commit_total_mb.saturating_sub(tel.commit_used_mb);
            if free_vram_mb > 2200 && free_commit_mb > 4096 {
                let mut st = engine.lock();
                st.sd_server_disabled = false;
                st.cuda_disabled = false;
                srv_disabled = false;
                cuda_disabled = false;
                log_fn(&format!(
                    "[STUDIO] Auto-healed CUDA circuit-breaker (free VRAM={} MB, free commit={} MB)",
                    free_vram_mb, free_commit_mb
                ));
            }
        }
    }

    if backend_pref == "cuda_server" && !paths.cuda_sd_server.exists() {
        return Err(RenderError::Failed("bin_cuda/sd-server.exe not found".to_string()));
    }
    if backend_pref == "cuda_cli" && !paths.cuda_sd_cli.exists() {
        return Err(RenderError::Failed("bin_cuda/sd-cli.exe not found".to_string()));
    }
    if backend_pref == "vulkan" && !paths.vulkan_sd_cli.exists() {
        return Err(RenderError::Failed("bin/sd-cli.exe not found".to_string()));
    }

    // Tier 1: Persistent CUDA 12 sd-server.exe (with 1-time fresh-server retry on 500/error)
    let should_try_server = backend_pref == "cuda_server"
        || (allow_server && !srv_disabled && !cuda_disabled);
    if should_try_server && paths.cuda_sd_server.exists() {
        log_fn(&format!(
            "[STUDIO] Rendering {}x{} -> {}x{} (CUDA12 sd-server)...",
            src_w, src_h, target_w, target_h
        ));
        let mut attempt_res = run_sd_server_edit(
            engine,
            paths,
            img_bytes,
            is_png,
            prompt,
            target_w,
            target_h,
            config.steps,
            config.cfg_scale,
        )
        .await;

        if let Err((false, ref first_err)) = attempt_res {
            let tail = read_sd_server_log_tail(engine, 15);
            if !tail.is_empty() {
                log_fn(&format!("[STUDIO] sd-server stderr/stdout:\n{}", tail));
            }
            log_fn(&format!(
                "[STUDIO] sd-server error ({}); respawning fresh sd-server and retrying once...",
                first_err
            ));
            stop_sd_server(engine, false);
            tokio::time::sleep(Duration::from_millis(800)).await;
            attempt_res = run_sd_server_edit(
                engine,
                paths,
                img_bytes,
                is_png,
                prompt,
                target_w,
                target_h,
                config.steps,
                config.cfg_scale,
            )
            .await;
        }

        match attempt_res {
            Ok((png_bytes, elapsed)) => {
                log_fn(&format!(
                    "[STUDIO] Done in {:.1}s ({} bytes)",
                    elapsed,
                    png_bytes.len()
                ));
                return Ok(RenderOutput {
                    png_bytes,
                    width: target_w,
                    height: target_h,
                    elapsed_secs: elapsed,
                    backend_used: "CUDA 12 sd-server".to_string(),
                });
            }
            Err((true, _)) => return Err(RenderError::Cancelled),
            Err((false, err_msg)) => {
                let tail = read_sd_server_log_tail(engine, 15);
                if !tail.is_empty() {
                    log_fn(&format!("[STUDIO] sd-server stderr/stdout:\n{}", tail));
                }
                log_fn(&format!(
                    "[STUDIO] sd-server fallback triggered ({}); stopping sd-server...",
                    err_msg
                ));
                stop_sd_server(engine, false);
                tokio::time::sleep(Duration::from_millis(800)).await;
                if backend_pref == "auto" {
                    let mut st = engine.lock();
                    if err_msg.contains("capacity exceeded")
                        || err_msg.contains("commit")
                        || err_msg.contains("compute failed")
                        || err_msg.contains("prompt encoding failed")
                    {
                        st.cuda_disabled = true;
                    } else {
                        st.sd_server_disabled = true;
                    }
                } else {
                    return Err(RenderError::Failed(err_msg));
                }
            }
        }
    }

    // Prepare temp files for sd-cli fallback
    let tmp_dir = std::env::temp_dir();
    let uid = Uuid::new_v4().simple().to_string();
    let tmp_in = tmp_dir.join(format!(
        "tulip_in_{}.{}",
        uid,
        if is_png { "png" } else { "jpg" }
    ));
    let tmp_out = tmp_dir.join(format!("tulip_out_{}.png", uid));

    if let Err(e) = fs::write(&tmp_in, img_bytes) {
        return Err(RenderError::Failed(format!("Temp write error: {}", e)));
    }

    let cleanup = || {
        let _ = fs::remove_file(&tmp_in);
        let _ = fs::remove_file(&tmp_out);
    };

    let cuda_now_disabled = engine.lock().cuda_disabled;
    let mut last_rc = -1;
    let mut last_out = String::new();
    let mut last_elapsed = 0.0f32;
    let mut backend_used = String::new();

    // Tier 2: CUDA 12 sd-cli.exe
    let should_try_cuda_cli = backend_pref == "cuda_cli"
        || (allow_cuda_cli && !cuda_now_disabled);
    if should_try_cuda_cli && paths.cuda_sd_cli.exists() {
        log_fn(&format!(
            "[STUDIO] Rendering {}x{} -> {}x{} (CUDA12 sd-cli)...",
            src_w, src_h, target_w, target_h
        ));
        let eng = engine.clone();
        let p = paths.clone();
        let cli = paths.cuda_sd_cli.clone();
        let tin = tmp_in.clone();
        let tout = tmp_out.clone();
        let pr = prompt.to_string();
        let steps = config.steps;
        let cfg = config.cfg_scale;
        let (rc, txt, el, canc) = tokio::task::spawn_blocking(move || {
            run_sd_cli_sync(&eng, &p, &cli, false, force_low_vram, target_w, target_h, steps, cfg, &tin, &tout, &pr)
        })
        .await
        .map_err(|e| RenderError::Failed(e.to_string()))?;

        if canc {
            cleanup();
            return Err(RenderError::Cancelled);
        }
        last_rc = rc;
        last_out = txt;
        last_elapsed = el;
        backend_used = "CUDA 12 sd-cli".to_string();

        if is_oom_output(last_rc, &tmp_out, &last_out) {
            if backend_pref == "auto" {
                engine.lock().cuda_disabled = true;
                log_fn("[STUDIO] CUDA12 commit/RAM limit hit; switching to Vulkan disk backend...");
            }
        }
    }

    // Tier 3: Vulkan sd-cli.exe (--params-backend disk)
    let output_ready = tmp_out.exists()
        && fs::metadata(&tmp_out).map(|m| m.len() > 0).unwrap_or(false);
    if !output_ready && allow_vulkan && paths.vulkan_sd_cli.exists() {
        log_fn(&format!(
            "[STUDIO] Rendering {}x{} -> {}x{} (Vulkan disk)...",
            src_w, src_h, target_w, target_h
        ));
        let eng = engine.clone();
        let p = paths.clone();
        let cli = paths.vulkan_sd_cli.clone();
        let tin = tmp_in.clone();
        let tout = tmp_out.clone();
        let pr = prompt.to_string();
        let steps = config.steps;
        let cfg = config.cfg_scale;
        let (rc, txt, el, canc) = tokio::task::spawn_blocking(move || {
            run_sd_cli_sync(&eng, &p, &cli, true, force_low_vram, target_w, target_h, steps, cfg, &tin, &tout, &pr)
        })
        .await
        .map_err(|e| RenderError::Failed(e.to_string()))?;

        if canc {
            cleanup();
            return Err(RenderError::Cancelled);
        }
        last_rc = rc;
        last_out = txt;
        last_elapsed = el;
        backend_used = "Vulkan sd-cli".to_string();
    }

    let result = if last_rc == 0
        && tmp_out.exists()
        && fs::metadata(&tmp_out).map(|m| m.len() > 0).unwrap_or(false)
    {
        match fs::read(&tmp_out) {
            Ok(bytes) => {
                let (out_w, out_h) = parse_image_dimensions(&bytes).unwrap_or((target_w, target_h));
                log_fn(&format!(
                    "[STUDIO] Done in {:.1}s ({} bytes)",
                    last_elapsed,
                    bytes.len()
                ));
                Ok(RenderOutput {
                    png_bytes: bytes,
                    width: out_w,
                    height: out_h,
                    elapsed_secs: last_elapsed,
                    backend_used,
                })
            }
            Err(e) => Err(RenderError::Failed(e.to_string())),
        }
    } else {
        let tail: String = last_out.chars().rev().take(800).collect::<String>().chars().rev().collect();
        Err(RenderError::Failed(format!("sd-cli failed rc={}: {}", last_rc, tail)))
    };

    cleanup();
    result
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn test_upscale_png_2x_lanczos3_doubles_dimensions() {
        let w = 64u32;
        let h = 48u32;
        let rgba = vec![128u8; (w * h * 4) as usize];
        let mut in_png = Vec::new();
        {
            let mut enc = png::Encoder::new(&mut in_png, w, h);
            enc.set_color(png::ColorType::Rgba);
            enc.set_depth(png::BitDepth::Eight);
            let mut writer = enc.write_header().unwrap();
            writer.write_image_data(&rgba).unwrap();
        }
        let (out_png, out_w, out_h) = upscale_png_2x_lanczos3(&in_png).unwrap();
        assert_eq!(out_w, 128);
        assert_eq!(out_h, 96);
        let parsed = parse_image_dimensions(&out_png).unwrap();
        assert_eq!(parsed, (128, 96));
    }

    #[test]
    fn test_classify_render_failure_vulkan_vram_shortfall() {
        let stderr = "ggml_vulkan: cannot make enough memory available on Vulkan0: need 1145.58 MB, available 1106.66 MB\nfailed during weight preparation";
        let kind = classify_render_failure(stderr);
        assert_eq!(
            kind,
            RenderFailureKind::VramExhausted {
                needed_mb: Some(1145.58),
                avail_mb: Some(1106.66),
            }
        );
    }

    #[test]
    fn test_classify_render_failure_cuda_ram_and_fatal() {
        assert_eq!(
            classify_render_failure("CUDA_ERROR_OUT_OF_MEMORY during allocation"),
            RenderFailureKind::VramExhausted {
                needed_mb: None,
                avail_mb: None,
            }
        );
        assert_eq!(
            classify_render_failure("ggml: failed during workspace capacity check"),
            RenderFailureKind::VramExhausted {
                needed_mb: None,
                avail_mb: None,
            }
        );
        assert_eq!(
            classify_render_failure("RAM weight capacity exceeded"),
            RenderFailureKind::RamExhausted
        );
        assert_eq!(
            classify_render_failure("prompt encoding failed"),
            RenderFailureKind::RamExhausted
        );
        assert!(matches!(
            classify_render_failure("missing model file"),
            RenderFailureKind::Fatal(_)
        ));
    }

    #[test]
    fn test_next_resolution_tier_ladder() {
        assert_eq!(next_resolution_tier(1536), Some(1024));
        assert_eq!(next_resolution_tier(1024), Some(768));
        assert_eq!(next_resolution_tier(768), Some(640));
        assert_eq!(next_resolution_tier(640), Some(512));
        assert_eq!(next_resolution_tier(512), Some(384));
        assert_eq!(next_resolution_tier(384), None);
        assert_eq!(next_resolution_tier(256), None);
    }
}
