use crate::config::{StudioConfig, StudioPaths};
use crate::engine::{self, RenderError, SharedEngine};
use crate::history;
use crate::styles;
use chrono::Local;
use parking_lot::Mutex;
use serde::{Deserialize, Serialize};
use std::collections::VecDeque;
use std::sync::Arc;
use std::time::{Instant, SystemTime, UNIX_EPOCH};
use tokio::sync::{oneshot, Notify};
use uuid::Uuid;

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq)]
#[serde(rename_all = "lowercase")]
pub enum JobStatus {
    Queued,
    Rendering,
    Completed,
    Failed,
    Cancelled,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct QueueJobView {
    pub id: String,
    pub style_id: String,
    pub source: String,
    pub resolution: u32,
    pub status: JobStatus,
    pub created_at: String,
    pub started_at_ms: Option<u64>,
    pub elapsed_secs: f32,
    pub error: Option<String>,
    pub backend_used: Option<String>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct QueueSnapshot {
    pub paused: bool,
    pub active: Option<QueueJobView>,
    pub queued: Vec<QueueJobView>,
    pub recent: Vec<QueueJobView>,
    pub completed_today: u32,
    pub errors_today: u32,
}

pub struct InternalJob {
    pub id: String,
    pub style_id: String,
    pub source: String,
    pub img_bytes: Vec<u8>,
    pub req_w: Option<u32>,
    pub req_h: Option<u32>,
    pub req_res: Option<u32>,
    pub created_at: String,
    pub responder: Option<oneshot::Sender<Result<Vec<u8>, RenderError>>>,
}

pub struct StoredJobRecord {
    pub view: QueueJobView,
    pub img_bytes: Vec<u8>,
    pub req_w: Option<u32>,
    pub req_h: Option<u32>,
    pub req_res: Option<u32>,
}

pub struct QueueState {
    pub paused: bool,
    pub pending: VecDeque<InternalJob>,
    pub active_view: Option<QueueJobView>,
    pub active_started: Option<Instant>,
    pub recent: VecDeque<StoredJobRecord>,
    pub completed_today: u32,
    pub errors_today: u32,
}

impl QueueState {
    pub fn new() -> Self {
        Self {
            paused: false,
            pending: VecDeque::new(),
            active_view: None,
            active_started: None,
            recent: VecDeque::new(),
            completed_today: 0,
            errors_today: 0,
        }
    }

    pub fn snapshot(&self) -> QueueSnapshot {
        let active = self.active_view.as_ref().map(|v| {
            let mut copy = v.clone();
            if let Some(started) = self.active_started {
                copy.elapsed_secs = started.elapsed().as_secs_f32();
            }
            copy
        });
        let queued = self
            .pending
            .iter()
            .map(|j| QueueJobView {
                id: j.id.clone(),
                style_id: j.style_id.clone(),
                source: j.source.clone(),
                resolution: j.req_res.unwrap_or(768),
                status: JobStatus::Queued,
                created_at: j.created_at.clone(),
                started_at_ms: None,
                elapsed_secs: 0.0,
                error: None,
                backend_used: None,
            })
            .collect();
        let recent = self.recent.iter().map(|r| r.view.clone()).collect();
        QueueSnapshot {
            paused: self.paused,
            active,
            queued,
            recent,
            completed_today: self.completed_today,
            errors_today: self.errors_today,
        }
    }
}

pub struct RenderQueue {
    pub state: Arc<Mutex<QueueState>>,
    pub notify: Arc<Notify>,
}

impl RenderQueue {
    pub fn new() -> Self {
        Self {
            state: Arc::new(Mutex::new(QueueState::new())),
            notify: Arc::new(Notify::new()),
        }
    }

    pub fn is_busy(&self) -> bool {
        let st = self.state.lock();
        st.active_view.is_some() || !st.pending.is_empty()
    }

    pub fn enqueue_sync(
        &self,
        style_id: String,
        source: String,
        img_bytes: Vec<u8>,
        req_w: Option<u32>,
        req_h: Option<u32>,
        req_res: Option<u32>,
    ) -> (String, oneshot::Receiver<Result<Vec<u8>, RenderError>>) {
        let (tx, rx) = oneshot::channel();
        let id = Uuid::new_v4().to_string();
        let job = InternalJob {
            id: id.clone(),
            style_id,
            source,
            img_bytes,
            req_w,
            req_h,
            req_res,
            created_at: Local::now().format("%H:%M:%S").to_string(),
            responder: Some(tx),
        };
        self.state.lock().pending.push_back(job);
        self.notify.notify_one();
        (id, rx)
    }

    pub fn enqueue_local(
        &self,
        style_id: String,
        source: String,
        img_bytes: Vec<u8>,
        resolution: u32,
    ) -> String {
        let id = Uuid::new_v4().to_string();
        let job = InternalJob {
            id: id.clone(),
            style_id,
            source,
            img_bytes,
            req_w: None,
            req_h: None,
            req_res: Some(resolution),
            created_at: Local::now().format("%H:%M:%S").to_string(),
            responder: None,
        };
        self.state.lock().pending.push_back(job);
        self.notify.notify_one();
        id
    }

    pub fn set_paused(&self, paused: bool) {
        self.state.lock().paused = paused;
        if !paused {
            self.notify.notify_one();
        }
    }

    pub fn cancel_job(&self, job_id: &str, engine: &SharedEngine) -> bool {
        let mut st = self.state.lock();
        if let Some(ref active) = st.active_view {
            if active.id == job_id {
                drop(st);
                return engine::cancel_active_process(engine);
            }
        }
        if let Some(pos) = st.pending.iter().position(|j| j.id == job_id) {
            if let Some(mut job) = st.pending.remove(pos) {
                if let Some(tx) = job.responder.take() {
                    let _ = tx.send(Err(RenderError::Cancelled));
                }
                let view = QueueJobView {
                    id: job.id.clone(),
                    style_id: job.style_id.clone(),
                    source: job.source.clone(),
                    resolution: job.req_res.unwrap_or(768),
                    status: JobStatus::Cancelled,
                    created_at: job.created_at,
                    started_at_ms: None,
                    elapsed_secs: 0.0,
                    error: Some("Cancelled in queue".to_string()),
                    backend_used: None,
                };
                push_recent(&mut st.recent, StoredJobRecord {
                    view,
                    img_bytes: job.img_bytes,
                    req_w: job.req_w,
                    req_h: job.req_h,
                    req_res: job.req_res,
                });
                return true;
            }
        }
        false
    }

    pub fn clear_pending(&self) -> usize {
        let mut st = self.state.lock();
        let count = st.pending.len();
        while let Some(mut job) = st.pending.pop_front() {
            if let Some(tx) = job.responder.take() {
                let _ = tx.send(Err(RenderError::Cancelled));
            }
        }
        count
    }

    pub fn clear_recent(&self) -> usize {
        let mut st = self.state.lock();
        let count = st.recent.len();
        st.recent.clear();
        count
    }

    pub fn move_job(&self, job_id: &str, direction: i32) -> bool {
        let mut st = self.state.lock();
        let Some(idx) = st.pending.iter().position(|j| j.id == job_id) else {
            return false;
        };
        let target = if direction < 0 {
            if idx == 0 { return false; }
            idx - 1
        } else {
            if idx + 1 >= st.pending.len() { return false; }
            idx + 1
        };
        st.pending.swap(idx, target);
        true
    }

    pub fn retry_job(&self, job_id: &str) -> bool {
        let mut st = self.state.lock();
        let Some(rec) = st.recent.iter().find(|r| r.view.id == job_id) else {
            return false;
        };
        let new_id = Uuid::new_v4().to_string();
        let job = InternalJob {
            id: new_id,
            style_id: rec.view.style_id.clone(),
            source: rec.view.source.clone(),
            img_bytes: rec.img_bytes.clone(),
            req_w: rec.req_w,
            req_h: rec.req_h,
            req_res: rec.req_res,
            created_at: Local::now().format("%H:%M:%S").to_string(),
            responder: None,
        };
        st.pending.push_back(job);
        self.notify.notify_one();
        true
    }
}

fn push_recent(recent: &mut VecDeque<StoredJobRecord>, rec: StoredJobRecord) {
    recent.push_front(rec);
    while recent.len() > 25 {
        recent.pop_back();
    }
}

pub async fn run_queue_worker<FLog, FEmit>(
    queue: Arc<RenderQueue>,
    engine: SharedEngine,
    paths: StudioPaths,
    config: Arc<Mutex<StudioConfig>>,
    log_fn: FLog,
    emit_queue: FEmit,
) where
    FLog: Fn(&str) + Send + Sync + Clone + 'static,
    FEmit: Fn() + Send + Sync + Clone + 'static,
{
    let mut has_completed_any_job = false;
    loop {
        let next_job = {
            let mut st = queue.state.lock();
            if st.paused {
                None
            } else {
                st.pending.pop_front()
            }
        };

        let Some(mut job) = next_job else {
            queue.notify.notified().await;
            continue;
        };

        if has_completed_any_job {
            let mut log_gate = |msg: &str| log_fn(msg);
            engine::wait_for_vram_reclamation(&mut log_gate).await;
        }

        let cfg_snap = config.lock().clone();
        let (style_id, prompt) = styles::resolve_style_prompt(&job.style_id, &cfg_snap);
        let res = job.req_res.unwrap_or(cfg_snap.resolution);

        let now_ms = SystemTime::now()
            .duration_since(UNIX_EPOCH)
            .map(|d| d.as_millis() as u64)
            .unwrap_or(0);
        {
            let mut st = queue.state.lock();
            st.active_view = Some(QueueJobView {
                id: job.id.clone(),
                style_id: style_id.clone(),
                source: job.source.clone(),
                resolution: res,
                status: JobStatus::Rendering,
                created_at: job.created_at.clone(),
                started_at_ms: Some(now_ms),
                elapsed_secs: 0.0,
                error: None,
                backend_used: None,
            });
            st.active_started = Some(Instant::now());
        }
        emit_queue();

        let log_clone = log_fn.clone();
        let render_res = engine::execute_render(
            &engine,
            &paths,
            &cfg_snap,
            &job.img_bytes,
            &prompt,
            job.req_w,
            job.req_h,
            Some(res),
            move |msg| log_clone(msg),
        )
        .await;

        let responder = job.responder.take();
        match render_res {
            Ok(out) => {
                let total_elapsed = queue
                    .state
                    .lock()
                    .active_started
                    .map(|s| s.elapsed().as_secs_f32())
                    .unwrap_or(out.elapsed_secs);
                let _ = history::save_history_item(
                    &paths.history_dir,
                    &job.id,
                    &style_id,
                    out.width,
                    out.height,
                    total_elapsed,
                    &out.backend_used,
                    &job.source,
                    &out.png_bytes,
                );
                {
                    let mut st = queue.state.lock();
                    st.active_view = None;
                    st.active_started = None;
                    st.completed_today += 1;
                    push_recent(
                        &mut st.recent,
                        StoredJobRecord {
                            view: QueueJobView {
                                id: job.id.clone(),
                                style_id: style_id.clone(),
                                source: job.source.clone(),
                                resolution: res,
                                status: JobStatus::Completed,
                                created_at: job.created_at.clone(),
                                started_at_ms: None,
                                elapsed_secs: total_elapsed,
                                error: None,
                                backend_used: Some(out.backend_used),
                            },
                            img_bytes: job.img_bytes,
                            req_w: job.req_w,
                            req_h: job.req_h,
                            req_res: job.req_res,
                        },
                    );
                }
                if let Some(tx) = responder {
                    let _ = tx.send(Ok(out.png_bytes));
                }
            }
            Err(RenderError::Cancelled) => {
                log_fn(&format!("[QUEUE] Job {} cancelled", &job.id[..8]));
                engine::stop_sd_server(&engine, false);
                tokio::time::sleep(std::time::Duration::from_millis(500)).await;
                {
                    let mut st = queue.state.lock();
                    let elapsed = st
                        .active_started
                        .map(|s| s.elapsed().as_secs_f32())
                        .unwrap_or(0.0);
                    st.active_view = None;
                    st.active_started = None;
                    push_recent(
                        &mut st.recent,
                        StoredJobRecord {
                            view: QueueJobView {
                                id: job.id.clone(),
                                style_id,
                                source: job.source,
                                resolution: res,
                                status: JobStatus::Cancelled,
                                created_at: job.created_at,
                                started_at_ms: None,
                                elapsed_secs: elapsed,
                                error: Some("Cancelled".to_string()),
                                backend_used: None,
                            },
                            img_bytes: job.img_bytes,
                            req_w: job.req_w,
                            req_h: job.req_h,
                            req_res: job.req_res,
                        },
                    );
                }
                if let Some(tx) = responder {
                    let _ = tx.send(Err(RenderError::Cancelled));
                }
            }
            Err(RenderError::Failed(err_msg)) => {
                log_fn(&format!("[ERROR] Job {} failed: {}", &job.id[..8], err_msg));
                {
                    let mut st = queue.state.lock();
                    let elapsed = st
                        .active_started
                        .map(|s| s.elapsed().as_secs_f32())
                        .unwrap_or(0.0);
                    st.active_view = None;
                    st.active_started = None;
                    st.errors_today += 1;
                    push_recent(
                        &mut st.recent,
                        StoredJobRecord {
                            view: QueueJobView {
                                id: job.id.clone(),
                                style_id,
                                source: job.source,
                                resolution: res,
                                status: JobStatus::Failed,
                                created_at: job.created_at,
                                started_at_ms: None,
                                elapsed_secs: elapsed,
                                error: Some(err_msg.clone()),
                                backend_used: None,
                            },
                            img_bytes: job.img_bytes,
                            req_w: job.req_w,
                            req_h: job.req_h,
                            req_res: job.req_res,
                        },
                    );
                }
                if let Some(tx) = responder {
                    let _ = tx.send(Err(RenderError::Failed(err_msg)));
                }
            }
        }
        has_completed_any_job = true;
        emit_queue();
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::config::StudioPaths;
    use crate::engine::EngineState;

    fn test_engine() -> SharedEngine {
        Arc::new(Mutex::new(EngineState::new(&StudioPaths::resolve())))
    }

    #[test]
    fn test_queue_batch_pause_move_cancel_and_clear() {
        let q = RenderQueue::new();
        let eng = test_engine();

        q.set_paused(true);
        assert!(q.state.lock().paused);

        let id1 = q.enqueue_local("pen_sketch".into(), "a.png".into(), vec![1, 2], 768);
        let id2 = q.enqueue_local("pencil_sketch".into(), "b.png".into(), vec![3, 4], 1024);
        let id3 = q.enqueue_local("ink_wash".into(), "c.png".into(), vec![5, 6], 768);
        assert!(q.is_busy());
        assert_eq!(q.state.lock().pending.len(), 3);

        // Move id3 up -> [id1, id3, id2]
        assert!(q.move_job(&id3, -1));
        assert!(!q.move_job(&id1, -1)); // already first
        {
            let st = q.state.lock();
            let ids: Vec<&str> = st.pending.iter().map(|j| j.id.as_str()).collect();
            assert_eq!(ids, vec![id1.as_str(), id3.as_str(), id2.as_str()]);
        }

        // Cancel id3 in queue -> moves to recent as Cancelled
        assert!(q.cancel_job(&id3, &eng));
        assert_eq!(q.state.lock().pending.len(), 2);
        assert_eq!(q.state.lock().recent.len(), 1);
        assert_eq!(q.state.lock().recent[0].view.status, JobStatus::Cancelled);

        // Clear pending -> empties pending
        assert_eq!(q.clear_pending(), 2);
        assert!(!q.is_busy());

        // Clear recent -> empties recent
        assert_eq!(q.clear_recent(), 1);
        assert!(q.state.lock().recent.is_empty());

        q.set_paused(false);
        assert!(!q.state.lock().paused);
    }
}
