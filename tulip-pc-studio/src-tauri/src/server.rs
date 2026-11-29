use crate::config::{self, StudioConfig};
use crate::engine::{self, RenderError, SharedEngine};
use crate::queue::RenderQueue;
use crate::styles;
use axum::{
    body::Bytes,
    extract::{ConnectInfo, DefaultBodyLimit, Query, State},
    http::{header, StatusCode},
    response::{IntoResponse, Response},
    routing::{get, post},
    Json, Router,
};
use chrono::Local;
use parking_lot::Mutex;
use serde::Deserialize;
use serde_json::json;
use std::net::SocketAddr;
use std::sync::Arc;
use tokio::sync::watch;

pub const HTTP_PORT: u16 = 8765;

#[derive(Clone)]
pub struct HttpSharedState {
    pub queue: Arc<RenderQueue>,
    pub engine: SharedEngine,
    pub config: Arc<Mutex<StudioConfig>>,
    pub config_path: std::path::PathBuf,
    pub phone_tracker: Arc<Mutex<PhoneTracker>>,
    pub log_fn: Arc<dyn Fn(&str) + Send + Sync>,
    pub emit_queue: Arc<dyn Fn() + Send + Sync>,
    pub emit_theme: Arc<dyn Fn(&str) + Send + Sync>,
}

#[derive(Debug, Clone, Default)]
pub struct PhoneTracker {
    pub last_ip: Option<String>,
    pub last_seen: Option<String>,
}

#[derive(Debug, Deserialize)]
pub struct RenderQuery {
    pub w: Option<u32>,
    pub h: Option<u32>,
    pub style: Option<String>,
    pub res: Option<u32>,
}

async fn handle_health(
    ConnectInfo(addr): ConnectInfo<SocketAddr>,
    State(st): State<HttpSharedState>,
) -> impl IntoResponse {
    let ip = addr.ip().to_string();
    if ip != "127.0.0.1" && ip != "::1" {
        let mut pt = st.phone_tracker.lock();
        pt.last_ip = Some(ip);
        pt.last_seen = Some(Local::now().format("%H:%M:%S").to_string());
    }

    let catalog = {
        let cfg = st.config.lock();
        styles::get_active_style_catalog(&cfg)
    };
    let active_ids: Vec<&str> = catalog.iter().map(|s| s.id.as_str()).collect();
    let (active_style, queued_styles) = {
        let q = st.queue.state.lock();
        let active = q.active_view.as_ref().map(|v| v.style_id.clone());
        let queued: Vec<String> = q.pending.iter().map(|j| j.style_id.clone()).collect();
        (active, queued)
    };

    Json(json!({
        "status": "ok",
        "engine": "flux2-klein-4b",
        "busy": st.queue.is_busy(),
        "active_style": active_style,
        "queued_styles": queued_styles,
        "styles": active_ids,
        "style_catalog": catalog,
    }))
}

async fn handle_styles(State(st): State<HttpSharedState>) -> impl IntoResponse {
    let catalog = {
        let cfg = st.config.lock();
        styles::get_active_style_catalog(&cfg)
    };
    Json(catalog)
}

#[derive(Debug, Deserialize)]
pub struct ThemePayload {
    pub theme_id: String,
}

async fn handle_theme(
    State(st): State<HttpSharedState>,
    Json(payload): Json<ThemePayload>,
) -> Response {
    let theme_id = payload.theme_id.trim().to_string();
    if !config::is_valid_theme_id(&theme_id) {
        return (
            StatusCode::BAD_REQUEST,
            Json(json!({ "error": format!("Unknown theme_id: {}", theme_id) })),
        )
            .into_response();
    }

    {
        let mut cfg = st.config.lock();
        cfg.theme_id = theme_id.clone();
        if let Err(e) = cfg.save(&st.config_path) {
            (st.log_fn)(&format!("[ERROR] Failed to save theme '{}': {}", theme_id, e));
        }
    }

    (st.log_fn)(&format!("[STUDIO] Theme synced from Tulip: {}", theme_id));
    (st.emit_theme)(&theme_id);

    Json(json!({
        "status": "ok",
        "theme_id": theme_id,
    }))
    .into_response()
}

async fn handle_cancel(
    ConnectInfo(addr): ConnectInfo<SocketAddr>,
    State(st): State<HttpSharedState>,
) -> impl IntoResponse {
    let was_running = engine::cancel_active_process(&st.engine);
    (st.log_fn)(&format!(
        "[HTTP] POST /cancel from {} (was_running={})",
        addr.ip(),
        was_running
    ));
    Json(json!({
        "status": "cancelled",
        "was_running": was_running,
    }))
}

struct RenderDropGuard {
    job_id: String,
    queue: Arc<RenderQueue>,
    engine: SharedEngine,
    log_fn: Arc<dyn Fn(&str) + Send + Sync>,
    emit_queue: Arc<dyn Fn() + Send + Sync>,
    completed: bool,
}

impl Drop for RenderDropGuard {
    fn drop(&mut self) {
        if !self.completed {
            let cancelled = self.queue.cancel_job(&self.job_id, &self.engine);
            if cancelled {
                (self.log_fn)(&format!(
                    "[HTTP] Client disconnected; auto-cancelled job {}",
                    &self.job_id[..self.job_id.len().min(8)]
                ));
                (self.emit_queue)();
            }
        }
    }
}

async fn handle_render(
    ConnectInfo(addr): ConnectInfo<SocketAddr>,
    State(st): State<HttpSharedState>,
    Query(q): Query<RenderQuery>,
    body: Bytes,
) -> Response {
    let remote_ip = addr.ip().to_string();
    {
        let mut pt = st.phone_tracker.lock();
        pt.last_ip = Some(remote_ip.clone());
        pt.last_seen = Some(Local::now().format("%H:%M:%S").to_string());
    }

    if body.is_empty() || body.len() > 64 * 1024 * 1024 {
        return (
            StatusCode::BAD_REQUEST,
            Json(json!({ "error": "invalid_content_length" })),
        )
            .into_response();
    }

    let style_id = q
        .style
        .unwrap_or_else(|| styles::DEFAULT_STYLE_ID.to_string());

    (st.log_fn)(&format!(
        "[HTTP] POST /render from {} (style={}, {} bytes)",
        remote_ip,
        style_id,
        body.len()
    ));

    let (job_id, rx) = st.queue.enqueue_sync(
        style_id,
        remote_ip,
        body.to_vec(),
        q.w,
        q.h,
        q.res,
    );
    (st.emit_queue)();

    let mut drop_guard = RenderDropGuard {
        job_id,
        queue: st.queue.clone(),
        engine: st.engine.clone(),
        log_fn: st.log_fn.clone(),
        emit_queue: st.emit_queue.clone(),
        completed: false,
    };

    let res = rx.await;
    drop_guard.completed = true;

    match res {
        Ok(Ok(png_bytes)) => (
            StatusCode::OK,
            [(header::CONTENT_TYPE, "image/png")],
            png_bytes,
        )
            .into_response(),
        Ok(Err(RenderError::Cancelled)) => (
            StatusCode::from_u16(499).unwrap_or(StatusCode::BAD_REQUEST),
            Json(json!({ "error": "cancelled" })),
        )
            .into_response(),
        Ok(Err(RenderError::Failed(msg))) => (
            StatusCode::INTERNAL_SERVER_ERROR,
            Json(json!({ "error": msg })),
        )
            .into_response(),
        Err(_) => (
            StatusCode::INTERNAL_SERVER_ERROR,
            Json(json!({ "error": "queue_dropped" })),
        )
            .into_response(),
    }
}

async fn handle_not_found() -> impl IntoResponse {
    (StatusCode::NOT_FOUND, Json(json!({ "error": "not_found" })))
}

pub async fn run_http_server(
    state: HttpSharedState,
    mut shutdown_rx: watch::Receiver<bool>,
) -> Result<(), String> {
    let app = Router::new()
        .route("/health", get(handle_health))
        .route("/styles", get(handle_styles))
        .route("/render", post(handle_render))
        .route("/cancel", post(handle_cancel))
        .route("/theme", post(handle_theme))
        .fallback(handle_not_found)
        .layer(DefaultBodyLimit::max(64 * 1024 * 1024))
        .with_state(state.clone());

    let addr: SocketAddr = format!("0.0.0.0:{}", HTTP_PORT).parse().unwrap();
    let listener = tokio::net::TcpListener::bind(addr)
        .await
        .map_err(|e| format!("Failed to bind HTTP 0.0.0.0:{}: {}", HTTP_PORT, e))?;

    (state.log_fn)(&format!("[HTTP] Listening on http://0.0.0.0:{}", HTTP_PORT));

    axum::serve(
        listener,
        app.into_make_service_with_connect_info::<SocketAddr>(),
    )
    .with_graceful_shutdown(async move {
        while !*shutdown_rx.borrow() {
            if shutdown_rx.changed().await.is_err() {
                break;
            }
        }
    })
    .await
    .map_err(|e| format!("HTTP server error: {}", e))
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::config::StudioPaths;
    use crate::engine::EngineState;
    use tokio::io::{AsyncReadExt, AsyncWriteExt};

    fn test_http_state() -> HttpSharedState {
        let paths = StudioPaths::resolve();
        let tmp_cfg = std::env::temp_dir().join(format!("tulip_test_cfg_{}.json", uuid::Uuid::new_v4()));
        HttpSharedState {
            queue: Arc::new(RenderQueue::new()),
            engine: Arc::new(Mutex::new(EngineState::new(&paths))),
            config: Arc::new(Mutex::new(StudioConfig::default())),
            config_path: tmp_cfg,
            phone_tracker: Arc::new(Mutex::new(PhoneTracker::default())),
            log_fn: Arc::new(|_| {}),
            emit_queue: Arc::new(|| {}),
            emit_theme: Arc::new(|_| {}),
        }
    }

    async fn send_http(addr: SocketAddr, req: &str) -> (u16, String) {
        let mut stream = tokio::net::TcpStream::connect(addr).await.unwrap();
        stream.write_all(req.as_bytes()).await.unwrap();
        let mut buf = Vec::new();
        stream.read_to_end(&mut buf).await.unwrap();
        let text = String::from_utf8_lossy(&buf).to_string();
        let status = text
            .lines()
            .next()
            .and_then(|l| l.split_whitespace().nth(1))
            .and_then(|s| s.parse::<u16>().ok())
            .unwrap_or(0);
        let body = text.split("\r\n\r\n").nth(1).unwrap_or("").to_string();
        (status, body)
    }

    #[tokio::test]
    async fn test_http_endpoints_health_styles_theme_cancel() {
        let st = test_http_state();
        let cfg_path = st.config_path.clone();
        let app = Router::new()
            .route("/health", get(handle_health))
            .route("/styles", get(handle_styles))
            .route("/render", post(handle_render))
            .route("/cancel", post(handle_cancel))
            .route("/theme", post(handle_theme))
            .fallback(handle_not_found)
            .with_state(st.clone());

        let listener = tokio::net::TcpListener::bind("127.0.0.1:0").await.unwrap();
        let addr = listener.local_addr().unwrap();
        let srv = tokio::spawn(async move {
            let _ = axum::serve(
                listener,
                app.into_make_service_with_connect_info::<SocketAddr>(),
            )
            .await;
        });

        let (s1, b1) = send_http(addr, "GET /health HTTP/1.1\r\nHost: localhost\r\nConnection: close\r\n\r\n").await;
        assert_eq!(s1, 200);
        assert!(b1.contains("\"status\":\"ok\""));

        let (s2, b2) = send_http(addr, "GET /styles HTTP/1.1\r\nHost: localhost\r\nConnection: close\r\n\r\n").await;
        assert_eq!(s2, 200);
        assert!(b2.starts_with('['));

        let valid_body = "{\"theme_id\":\"paper_light\"}";
        let (s3, b3) = send_http(
            addr,
            &format!(
                "POST /theme HTTP/1.1\r\nHost: localhost\r\nContent-Type: application/json\r\nContent-Length: {}\r\nConnection: close\r\n\r\n{}",
                valid_body.len(),
                valid_body
            ),
        )
        .await;
        assert_eq!(s3, 200);
        assert!(b3.contains("paper_light"));

        let bad_body = "{\"theme_id\":\"unknown_theme\"}";
        let (s4, _) = send_http(
            addr,
            &format!(
                "POST /theme HTTP/1.1\r\nHost: localhost\r\nContent-Type: application/json\r\nContent-Length: {}\r\nConnection: close\r\n\r\n{}",
                bad_body.len(),
                bad_body
            ),
        )
        .await;
        assert_eq!(s4, 400);

        let (s5, b5) = send_http(
            addr,
            "POST /cancel HTTP/1.1\r\nHost: localhost\r\nContent-Length: 0\r\nConnection: close\r\n\r\n",
        )
        .await;
        assert_eq!(s5, 200);
        assert!(b5.contains("\"was_running\":false"));
        assert!(!st.engine.lock().cancel_requested);

        srv.abort();
        let _ = std::fs::remove_file(cfg_path);
    }
}
