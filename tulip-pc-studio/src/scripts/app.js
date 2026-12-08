const { invoke } = window.__TAURI__.core;
const { listen } = window.__TAURI__.event;

let currentConfig = null;
let serverRunning = false;
let queuePaused = false;
let allStyles = [];
let allLogs = [];
let historyCache = [];
let editingStyleId = null;
let activeJobId = null;
let activeJobStartedMs = null;
let elapsedTimerId = null;
let lastCompletedCount = null;

// --- Tab Navigation ---
function switchTab(tab) {
  document.querySelectorAll('.nav-btn').forEach(b => b.classList.toggle('active', b.dataset.tab === tab));
  document.querySelectorAll('.tab-panel').forEach(p => p.classList.toggle('active', p.id === `tab-${tab}`));
  if (tab === 'history') loadHistory();
  if (tab === 'styles') loadStyles();
  if (tab === 'queue') loadQueue();
}

document.querySelectorAll('.nav-btn').forEach(btn => {
  btn.addEventListener('click', () => switchTab(btn.dataset.tab));
});

const KNOWN_THEMES = ['tulip_dark', 'obsidian_mono', 'graphite', 'midnight', 'paper_light'];

function applyTheme(themeId) {
  const valid = KNOWN_THEMES.includes(themeId) ? themeId : 'tulip_dark';
  document.documentElement.dataset.theme = valid;
}

// --- Initialization ---
async function init() {
  try {
    const initialTheme = await invoke('get_theme');
    applyTheme(initialTheme);
  } catch (_) {
    applyTheme('tulip_dark');
  }

  await refreshStatus();
  await loadStyles();
  await loadQueue();
  await loadLogs();

  await listen('theme-changed', e => {
    applyTheme(e.payload);
  });

  await listen('studio-log', e => {
    allLogs.push(e.payload);
    if (allLogs.length > 500) allLogs.shift();
    appendLogLine(e.payload);
  });

  await listen('queue-updated', e => {
    renderQueue(e.payload);
  });

  await listen('server-status', e => {
    updateServerUI(e.payload);
  });

  await listen('telemetry-tick', e => {
    renderTelemetry(e.payload);
  });

  await initNativeFileDrop();

  // Periodic light refresh for phone IP / sd-server alive status
  setInterval(refreshStatus, 5000);
}

async function refreshStatus() {
  try {
    const st = await invoke('get_status');
    currentConfig = st.config;
    updateServerUI(st.server_running);
    renderConfig(st.config);
    renderTelemetry(st.telemetry);

    // Engine status in sidebar pill
    const sdDot = document.getElementById('sd-server-dot');
    const sdLabel = document.getElementById('sd-server-label');
    if (st.sd_server_alive) {
      sdDot.className = 'dot on';
      sdLabel.textContent = 'CUDA Warm';
    } else {
      sdDot.className = 'dot off';
      sdLabel.textContent = st.sd_server_disabled ? 'CUDA CLI' : 'Idle';
    }

    // Missing files warning
    const banner = document.getElementById('missing-banner');
    if (st.missing_paths && st.missing_paths.length > 0) {
      banner.hidden = false;
      banner.textContent = 'Missing required files: ' + st.missing_paths.join(' | ');
    } else {
      banner.hidden = true;
    }

    // Phone & Firewall
    document.getElementById('phone-ip').textContent = st.phone_ip || 'Waiting for Tulip app…';
    document.getElementById('phone-seen').textContent = st.phone_last_seen || '—';

    const fwChip = document.getElementById('fw-chip');
    const fwBtn = document.getElementById('btn-firewall');
    const advFwBtn = document.getElementById('btn-adv-firewall');
    fwChip.hidden = !st.firewall_ok;
    fwBtn.hidden = st.firewall_ok;
    if (advFwBtn) advFwBtn.hidden = st.firewall_ok;

    // Network interfaces as compact pills
    const netDiv = document.getElementById('net-interfaces');
    netDiv.innerHTML = '';
    if (st.network && st.network.interfaces) {
      st.network.interfaces.forEach(iface => {
        const el = document.createElement('span');
        el.className = 'net-pill';
        el.innerHTML = `<span>${escapeHtml(iface.kind)}</span><strong>${escapeHtml(iface.ip)}</strong>`;
        el.title = `${iface.name} (${iface.kind})`;
        netDiv.appendChild(el);
      });
    }
  } catch (err) {
    console.error('refreshStatus error', err);
  }
}

const PLAY_SVG = '<svg class="btn-ico" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.75" stroke-linecap="round" stroke-linejoin="round"><polygon points="6 4 20 12 6 20 6 4"/></svg>';
const PAUSE_SVG = '<svg class="btn-ico" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.75" stroke-linecap="round" stroke-linejoin="round"><rect x="6" y="4" width="4" height="16"/><rect x="14" y="4" width="4" height="16"/></svg>';
const STOP_SVG = '<svg class="btn-ico" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.75" stroke-linecap="round" stroke-linejoin="round"><rect x="6" y="6" width="12" height="12" rx="1.5"/></svg>';
const UP_SVG = '<svg class="btn-ico" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.75" stroke-linecap="round" stroke-linejoin="round"><polyline points="18 15 12 9 6 15"/></svg>';
const DOWN_SVG = '<svg class="btn-ico" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.75" stroke-linecap="round" stroke-linejoin="round"><polyline points="6 9 12 15 18 9"/></svg>';
const CLOSE_SVG = '<svg class="btn-ico" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.75" stroke-linecap="round" stroke-linejoin="round"><line x1="18" y1="6" x2="6" y2="18"/><line x1="6" y1="6" x2="18" y2="18"/></svg>';
const RETRY_SVG = '<svg class="btn-ico" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.75" stroke-linecap="round" stroke-linejoin="round"><polyline points="23 4 23 10 17 10"/><path d="M20.49 15a9 9 0 1 1-2.12-9.36L23 10"/></svg>';
const CHECK_SVG = '<svg class="btn-ico" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.75" stroke-linecap="round" stroke-linejoin="round"><polyline points="20 6 9 17 4 12"/></svg>';
const ROTATE_CCW_SVG = '<svg class="btn-ico" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.75" stroke-linecap="round" stroke-linejoin="round"><polyline points="1 4 1 10 7 10"/><path d="M3.51 15a9 9 0 1 0 2.13-9.36L1 10"/></svg>';

function updateServerUI(running) {
  serverRunning = running;
  const btn = document.getElementById('btn-toggle-server');
  const sDot = document.getElementById('server-status-dot');
  const sLabel = document.getElementById('server-status-label');
  const portChip = document.getElementById('live-port-chip');
  const httpDot = document.getElementById('sb-http-dot');
  const udpDot = document.getElementById('sb-udp-dot');

  if (running) {
    btn.innerHTML = `${STOP_SVG}<span>Stop</span>`;
    btn.className = 'btn btn-xs btn-danger-outline sgp-toggle-btn';
    sDot.className = 'dot on';
    sLabel.textContent = 'Running';
    if (portChip) {
      portChip.textContent = 'TCP 8765';
      portChip.className = 'status-chip ok';
    }
    httpDot.className = 'dot on';
    udpDot.className = 'dot on';
  } else {
    btn.innerHTML = `${PLAY_SVG}<span>Start Server</span>`;
    btn.className = 'btn btn-xs btn-primary sgp-toggle-btn';
    sDot.className = 'dot off';
    sLabel.textContent = 'Stopped';
    if (portChip) {
      portChip.textContent = 'Offline';
      portChip.className = 'status-chip off';
    }
    httpDot.className = 'dot off';
    udpDot.className = 'dot off';
  }
}

function renderConfig(cfg) {
  if (!cfg) return;
  document.getElementById('cfg-backend').value = cfg.backend;
  document.getElementById('cfg-resolution').value = String(cfg.resolution);
  document.getElementById('cfg-steps').value = String(cfg.steps);
  document.getElementById('cfg-steps-val').textContent = String(cfg.steps);
  document.getElementById('cfg-scale').value = String(cfg.cfg_scale);
  document.getElementById('cfg-upscale-2x').checked = !!cfg.upscale_2x;
  document.getElementById('cfg-auto-start').checked = !!cfg.auto_start_server;
  document.getElementById('cfg-tray').checked = !!cfg.minimize_to_tray;

  // Sync preset pills highlight
  document.querySelectorAll('.preset-pill').forEach(pill => {
    const res = parseInt(pill.dataset.res, 10);
    const steps = parseInt(pill.dataset.steps, 10);
    pill.classList.toggle('active', cfg.resolution === res && cfg.steps === steps);
  });

  const backendLabels = {
    auto: 'Auto (Recommended)',
    cuda_server: 'Fast (Keep Loaded)',
    cuda_cli: 'Low VRAM (Save Memory)',

  };
  document.getElementById('sb-backend').textContent = 'Mode: ' + (backendLabels[cfg.backend] || cfg.backend);
}

async function saveConfigFromUI() {
  if (!currentConfig) return;
  const updated = {
    ...currentConfig,
    backend: document.getElementById('cfg-backend').value,
    resolution: parseInt(document.getElementById('cfg-resolution').value, 10) || 768,
    steps: parseInt(document.getElementById('cfg-steps').value, 10) || 4,
    cfg_scale: parseFloat(document.getElementById('cfg-scale').value) || 1.0,
    upscale_2x: document.getElementById('cfg-upscale-2x').checked,
    auto_start_server: document.getElementById('cfg-auto-start').checked,
    minimize_to_tray: document.getElementById('cfg-tray').checked,
  };
  currentConfig = updated;
  renderConfig(updated);
  await invoke('update_config', { config: updated });
}

function applyBarColor(el, pct) {
  el.style.width = `${pct.toFixed(1)}%`;
  el.classList.remove('warn', 'crit');
  if (pct > 90) {
    el.classList.add('crit');
  } else if (pct > 75) {
    el.classList.add('warn');
  }
}

function renderTelemetry(t) {
  if (!t) return;
  document.getElementById('tel-gpu-name').textContent = t.gpu_name || 'GPU unavailable';
  document.getElementById('tel-gpu-temp').textContent = t.gpu_temp_c
    ? `${t.gpu_temp_c} °C · ${t.gpu_util_pct}%`
    : '-- °C · --%';

  const vramPct = t.vram_total_mb ? Math.min(100, (t.vram_used_mb / t.vram_total_mb) * 100) : 0;
  document.getElementById('tel-vram-text').textContent = `${t.vram_used_mb} / ${t.vram_total_mb} MB`;
  applyBarColor(document.getElementById('tel-vram-bar'), vramPct);

  const ramPct = t.ram_total_mb ? Math.min(100, (t.ram_used_mb / t.ram_total_mb) * 100) : 0;
  document.getElementById('tel-ram-text').textContent = `${t.ram_used_mb} / ${t.ram_total_mb} MB`;
  applyBarColor(document.getElementById('tel-ram-bar'), ramPct);

  const comPct = t.commit_total_mb ? Math.min(100, (t.commit_used_mb / t.commit_total_mb) * 100) : 0;
  document.getElementById('tel-commit-text').textContent = `${t.commit_used_mb} / ${t.commit_total_mb} MB`;
  applyBarColor(document.getElementById('tel-commit-bar'), comPct);

  const commitFreeMb = Math.max(0, (t.commit_total_mb || 0) - (t.commit_used_mb || 0));
  const warnChip = document.getElementById('commit-warn-chip');
  if (warnChip) {
    warnChip.hidden = !(t.commit_total_mb > 0 && commitFreeMb < 4096);
  }
}

// --- Dashboard Listeners ---
document.getElementById('btn-toggle-server').addEventListener('click', async () => {
  if (serverRunning) {
    await invoke('stop_server');
  } else {
    try {
      await invoke('start_server');
    } catch (err) {
      alert('Failed to start server: ' + err);
    }
  }
  await refreshStatus();
});

document.getElementById('btn-unload-gpu').addEventListener('click', async () => {
  await invoke('unload_gpu');
  await refreshStatus();
});

// 1-Click Quality Presets
document.querySelectorAll('.preset-pill').forEach(pill => {
  pill.addEventListener('click', async () => {
    const res = pill.dataset.res;
    const steps = pill.dataset.steps;
    document.getElementById('cfg-resolution').value = res;
    document.getElementById('cfg-steps').value = steps;
    document.getElementById('cfg-steps-val').textContent = steps;
    await saveConfigFromUI();
  });
});

document.getElementById('cfg-steps').addEventListener('input', e => {
  document.getElementById('cfg-steps-val').textContent = e.target.value;
});

['cfg-backend', 'cfg-resolution', 'cfg-steps', 'cfg-scale', 'cfg-upscale-2x', 'cfg-auto-start', 'cfg-tray'].forEach(id => {
  document.getElementById(id).addEventListener('change', saveConfigFromUI);
});

async function handleAddFirewall() {
  try {
    await invoke('add_firewall_rules');
    await refreshStatus();
  } catch (err) {
    alert(err);
  }
}
document.getElementById('btn-firewall').addEventListener('click', handleAddFirewall);
document.getElementById('btn-adv-firewall').addEventListener('click', handleAddFirewall);

document.getElementById('btn-live-cancel').addEventListener('click', () => {
  if (activeJobId) invoke('cancel_job', { jobId: activeJobId });
});

// --- Queue & Live Status ---
async function loadQueue() {
  const snap = await invoke('get_queue');
  renderQueue(snap);
}

function updateElapsedDisplays() {
  if (activeJobStartedMs == null) return;
  const txt = ((Date.now() - activeJobStartedMs) / 1000).toFixed(1) + 's';
  const qEl = document.getElementById('active-elapsed');
  const lEl = document.getElementById('live-elapsed');
  if (qEl) qEl.textContent = txt;
  if (lEl) lEl.textContent = txt;
}

function formatBackendBadge(backendUsed, cfgBackend) {
  const b = (backendUsed || cfgBackend || 'auto').toLowerCase();
  if (b.includes('server')) return 'Fast (Keep Loaded)';
  if (b.includes('cli')) return 'Low VRAM (Save Memory)';
  if (b.includes('cuda')) return 'CUDA 12';

  return 'Auto (Recommended)';
}

function renderQueue(q) {
  if (!q) return;
  queuePaused = q.paused;
  const pauseBtn = document.getElementById('btn-pause-queue');
  pauseBtn.innerHTML = q.paused
    ? `${PLAY_SVG}<span>Resume Queue</span>`
    : `${PAUSE_SVG}<span>Pause Queue</span>`;

  document.getElementById('sb-renders').textContent = `${q.completed_today} renders`;
  document.getElementById('sb-errors').textContent = `${q.errors_today} errors`;
  lastCompletedCount = q.completed_today;

  const totalPending = (q.active ? 1 : 0) + q.queued.length;
  const badge = document.getElementById('nav-queue-badge');
  badge.hidden = totalPending === 0;
  badge.textContent = String(totalPending);

  // Live Status Card + Active Queue
  const liveIdle = document.getElementById('live-idle-view');
  const liveActive = document.getElementById('live-active-view');
  const activeDiv = document.getElementById('queue-active');

  if (q.active) {
    activeJobId = q.active.id;
    activeJobStartedMs = q.active.started_at_ms || (Date.now() - Math.round((q.active.elapsed_secs || 0) * 1000));
    if (!elapsedTimerId) {
      elapsedTimerId = setInterval(updateElapsedDisplays, 100);
    }
    const initElapsed = ((Date.now() - activeJobStartedMs) / 1000).toFixed(1) + 's';

    // Update Dashboard Live Hero Card
    liveIdle.hidden = true;
    liveActive.hidden = false;
    document.getElementById('live-elapsed').textContent = initElapsed;
    document.getElementById('live-job-style').textContent = q.active.style_id;
    document.getElementById('live-job-res').textContent = `${q.active.resolution} px`;
    document.getElementById('live-job-backend').textContent = formatBackendBadge(
      q.active.backend_used,
      currentConfig ? currentConfig.backend : 'auto'
    );
    document.getElementById('live-job-source').textContent = q.active.source;

    // Update Queue Tab Active Card
    activeDiv.innerHTML = `
      <div class="job-card active-job">
        <div class="job-meta">
          <strong>${escapeHtml(q.active.style_id)} · ${q.active.resolution}px</strong>
          <span class="muted">Source: ${escapeHtml(q.active.source)} · Elapsed: <strong class="tabular" id="active-elapsed">${initElapsed}</strong></span>
        </div>
        <div class="job-actions">
          <span class="status-chip ok">Rendering…</span>
          <button class="btn btn-xs btn-danger-outline" onclick="cancelJob('${q.active.id}')">${CLOSE_SVG}<span>Cancel</span></button>
        </div>
      </div>
    `;
  } else {
    activeJobId = null;
    activeJobStartedMs = null;
    if (elapsedTimerId) {
      clearInterval(elapsedTimerId);
      elapsedTimerId = null;
    }
    liveIdle.hidden = false;
    liveActive.hidden = true;
    activeDiv.innerHTML = '<div class="empty-state">Idle — no active render</div>';
  }

  // Pending
  document.getElementById('queue-pending-count').textContent = String(q.queued.length);
  const pendingDiv = document.getElementById('queue-pending');
  if (q.queued.length === 0) {
    pendingDiv.innerHTML = '<div class="empty-state">Queue is empty</div>';
  } else {
    pendingDiv.innerHTML = q.queued.map((j, idx) => `
      <div class="job-card">
        <div class="job-meta">
          <strong>#${idx + 1} ${escapeHtml(j.style_id)} · ${j.resolution}px</strong>
          <span class="muted tabular">Source: ${escapeHtml(j.source)} · Queued at ${j.created_at}</span>
        </div>
        <div class="job-actions">
          <button class="btn btn-xs btn-secondary" onclick="moveJob('${j.id}', -1)" title="Move Up" aria-label="Move Up" ${idx === 0 ? 'disabled' : ''}>${UP_SVG}</button>
          <button class="btn btn-xs btn-secondary" onclick="moveJob('${j.id}', 1)" title="Move Down" aria-label="Move Down" ${idx === q.queued.length - 1 ? 'disabled' : ''}>${DOWN_SVG}</button>
          <button class="btn btn-xs btn-danger-outline" onclick="cancelJob('${j.id}')" title="Cancel" aria-label="Cancel">${CLOSE_SVG}</button>
        </div>
      </div>
    `).join('');
  }

  // Recent
  const recentDiv = document.getElementById('queue-recent');
  if (q.recent.length === 0) {
    recentDiv.innerHTML = '<div class="empty-state">No completed or failed jobs yet</div>';
  } else {
    recentDiv.innerHTML = q.recent.map(j => {
      const chipCls = j.status === 'completed' ? 'ok' : (j.status === 'failed' ? 'err' : 'off');
      const retryBtn = j.status === 'failed'
        ? `<button class="btn btn-xs btn-accent-outline" onclick="retryJob('${j.id}')">${RETRY_SVG}<span>Retry</span></button>`
        : '';
      const errSummary = j.error ? summarizeError(j.error) : '';
      const errDetails = j.error && j.status === 'failed'
        ? `<details class="err-details"><summary>Show details</summary><pre>${escapeHtml(j.error)}</pre></details>`
        : '';
      return `
        <div class="job-card">
          <div class="job-meta" style="min-width:0;flex:1">
            <strong>${escapeHtml(j.style_id)} · ${j.resolution}px</strong>
            <span class="muted tabular">${escapeHtml(j.source)} · ${j.elapsed_secs.toFixed(1)}s ${j.backend_used ? '· ' + escapeHtml(formatBackendBadge(j.backend_used)) : ''} ${errSummary ? '· ' + escapeHtml(errSummary) : ''}</span>
            ${errDetails}
          </div>
          <div class="job-actions">
            <span class="status-chip ${chipCls}">${j.status}</span>
            ${retryBtn}
          </div>
        </div>
      `;
    }).join('');
  }
}

function summarizeError(raw) {
  const lower = raw.toLowerCase();
  if (lower.includes('ram graph capacity exceeded') || lower.includes('ram weight capacity exceeded') || lower.includes('commit')) {
    return 'Out of Windows commit memory';
  }
  if (lower.includes('prompt encoding failed')) {
    return 'Prompt encoding failed';
  }
  if (lower.includes('diffusion compute failed')) {
    return 'Diffusion compute failed';
  }
  if (lower.includes('vulkan') && (lower.includes('device') || lower.includes('memory'))) {
    return 'Vulkan VRAM exhausted';
  }
  if (lower.includes('cancelled')) {
    return 'Cancelled';
  }
  return raw.length > 72 ? raw.slice(0, 72) + '…' : raw;
}

window.cancelJob = id => invoke('cancel_job', { jobId: id });
window.moveJob = (id, dir) => invoke('move_queue_job', { jobId: id, direction: dir });
window.retryJob = id => invoke('retry_job', { jobId: id });

document.getElementById('btn-pause-queue').addEventListener('click', () => {
  invoke('pause_queue', { paused: !queuePaused });
});
document.getElementById('btn-clear-queue').addEventListener('click', () => {
  invoke('clear_queue');
});
document.getElementById('btn-clear-recent').addEventListener('click', () => {
  invoke('clear_recent_jobs');
});

// --- Toast Notification ---
let toastTimerId = null;
function showToast(message, actionTab) {
  const toast = document.getElementById('toast');
  const msgEl = document.getElementById('toast-msg');
  const actBtn = document.getElementById('toast-action');
  if (!toast || !msgEl) return;
  msgEl.textContent = message;
  if (actionTab && actBtn) {
    actBtn.hidden = false;
    actBtn.onclick = () => {
      toast.hidden = true;
      switchTab(actionTab);
    };
  } else if (actBtn) {
    actBtn.hidden = true;
  }
  toast.hidden = false;
  if (toastTimerId) clearTimeout(toastTimerId);
  toastTimerId = setTimeout(() => {
    toast.hidden = true;
  }, 4000);
}

// --- Local Render: Drag & Drop + Browse ---
const dropZone = document.getElementById('drop-zone');
const fileInput = document.getElementById('file-input');
const browseBtn = document.getElementById('btn-browse-files');

if (browseBtn && fileInput) {
  browseBtn.addEventListener('click', () => fileInput.click());
  fileInput.addEventListener('change', e => handleLocalFiles(e.target.files));
}

// Prevent WebView2 from ever navigating to a dropped file
window.addEventListener('dragover', e => e.preventDefault());
window.addEventListener('drop', e => e.preventDefault());

function isLocalRenderActive() {
  const panel = document.getElementById('tab-local-render');
  return !!(panel && panel.classList.contains('active'));
}

async function initNativeFileDrop() {
  const setHover = active => {
    if (!dropZone) return;
    dropZone.classList.toggle('drag-over', active && isLocalRenderActive());
  };

  await listen('tauri://drag-enter', () => setHover(true));
  await listen('tauri://drag-over', () => setHover(true));
  await listen('tauri://drag-leave', () => setHover(false));
  await listen('tauri://drag-drop', async e => {
    setHover(false);
    if (!isLocalRenderActive()) return;
    const paths = e.payload && Array.isArray(e.payload.paths) ? e.payload.paths : [];
    if (paths.length === 0) return;
    await handleLocalPaths(paths);
  });
}

async function handleLocalPaths(paths) {
  const styleId = document.getElementById('drop-style').value || 'clean_line_art';
  const resolution = parseInt(document.getElementById('drop-res').value, 10) || 768;
  try {
    const added = await invoke('enqueue_local_paths', { paths, styleId, resolution });
    if (added > 0) {
      showToast(`Queued ${added} image${added === 1 ? '' : 's'} —`, 'queue');
    }
  } catch (err) {
    showToast(`Failed to queue images: ${err}`);
  }
}

async function handleLocalFiles(fileList) {
  if (!fileList || fileList.length === 0) return;
  const payload = [];
  for (const f of fileList) {
    const lowerName = (f.name || '').toLowerCase();
    const isImg =
      (f.type && f.type.startsWith('image/')) ||
      lowerName.endsWith('.png') ||
      lowerName.endsWith('.jpg') ||
      lowerName.endsWith('.jpeg') ||
      lowerName.endsWith('.webp');
    if (!isImg) continue;
    const buf = await f.arrayBuffer();
    const b64 = arrayBufferToBase64(buf);
    payload.push({ name: f.name, data_b64: b64 });
  }
  if (payload.length === 0) {
    fileInput.value = '';
    return;
  }
  const styleId = document.getElementById('drop-style').value || 'clean_line_art';
  const resolution = parseInt(document.getElementById('drop-res').value, 10) || 768;
  try {
    const added = await invoke('enqueue_local_files', { files: payload, styleId, resolution });
    if (added > 0) {
      showToast(`Queued ${added} image${added === 1 ? '' : 's'} —`, 'queue');
    }
  } catch (err) {
    showToast(`Failed to queue images: ${err}`);
  }
  fileInput.value = '';
}

function arrayBufferToBase64(buffer) {
  let binary = '';
  const bytes = new Uint8Array(buffer);
  const chunk = 0x8000;
  for (let i = 0; i < bytes.length; i += chunk) {
    binary += String.fromCharCode.apply(null, bytes.subarray(i, i + chunk));
  }
  return btoa(binary);
}

// --- Styles Manager ---
let modalCustomStyleId = null;

function syncStylesUI() {
  const dropStyle = document.getElementById('drop-style');
  const prev = dropStyle.value;
  dropStyle.innerHTML = allStyles
    .map(s => `<option value="${s.id}">${escapeHtml(s.name)}${s.enabled ? '' : ' (Hidden)'}</option>`)
    .join('');
  if (prev && allStyles.some(s => s.id === prev)) dropStyle.value = prev;

  const navLbl = document.getElementById('nav-styles-label');
  if (navLbl) navLbl.textContent = `Styles (${allStyles.length})`;
  const restoreBtn = document.getElementById('btn-restore-deleted-styles');
  if (restoreBtn) {
    const builtinCount = allStyles.filter(s => s.is_builtin).length;
    restoreBtn.hidden = builtinCount >= 27;
  }
  renderStyles();
}

async function loadStyles() {
  allStyles = await invoke('get_styles');
  syncStylesUI();
}

const EYE_ON_SVG = '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.75" stroke-linecap="round" stroke-linejoin="round"><path d="M1 12s4-8 11-8 11 8 11 8-4 8-11 8-11-8-11-8z"/><circle cx="12" cy="12" r="3"/></svg>';
const EYE_OFF_SVG = '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.75" stroke-linecap="round" stroke-linejoin="round"><path d="M17.94 17.94A10.07 10.07 0 0 1 12 20c-7 0-11-8-11-8a18.45 18.45 0 0 1 5.06-5.94M9.9 4.24A9.12 9.12 0 0 1 12 4c7 0 11 8 11 8a18.5 18.5 0 0 1-2.16 3.19m-6.72-1.07a3 3 0 1 1-4.24-4.24"/><line x1="1" y1="1" x2="23" y2="23"/></svg>';
const EDIT_SVG = '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.75" stroke-linecap="round" stroke-linejoin="round"><path d="M11 4H4a2 2 0 0 0-2 2v14a2 2 0 0 0 2 2h14a2 2 0 0 0 2-2v-7"/><path d="M18.5 2.5a2.121 2.121 0 0 1 3 3L12 15l-4 1 1-4 9.5-9.5z"/></svg>';
const TRASH_SVG = '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.75" stroke-linecap="round" stroke-linejoin="round"><polyline points="3 6 5 6 21 6"/><path d="M19 6v14a2 2 0 0 1-2 2H7a2 2 0 0 1-2-2V6m3 0V4a2 2 0 0 1 2-2h4a2 2 0 0 1 2 2v2"/></svg>';

function renderStyles() {
  const q = (document.getElementById('style-search').value || '').toLowerCase();
  const list = allStyles.filter(
    s =>
      s.name.toLowerCase().includes(q) ||
      s.id.toLowerCase().includes(q) ||
      (s.short_code || '').toLowerCase().includes(q)
  );
  const container = document.getElementById('styles-list');

  container.innerHTML = list.map(s => {
    const isEditing = editingStyleId === s.id;
    const cls = [
      'style-card',
      s.is_custom ? 'custom' : '',
      s.enabled ? '' : 'hidden-in-tulip',
    ].filter(Boolean).join(' ');

    const badge = !s.is_builtin
      ? '<span class="status-chip ok">Custom</span>'
      : (s.is_custom ? '<span class="status-chip ok">Edited</span>' : '');

    const editAction = !s.is_builtin
      ? `openStyleModal('${s.id}')`
      : `toggleEditStyle('${s.id}')`;

    return `
      <div class="${cls}">
        <div class="style-card-head">
          <div class="style-title-wrap" title="${escapeHtml(s.name)} (${escapeHtml(s.id)})">
            <span class="style-code-badge">${escapeHtml(s.short_code || 'ST')}</span>
            <strong>${escapeHtml(s.name)}</strong>
            ${badge}
          </div>
          <div class="style-actions-row">
            <button class="icon-btn ${s.enabled ? 'active' : ''}" onclick="toggleStyleEnabled('${s.id}', ${!s.enabled})" title="${s.enabled ? 'Visible in Tulip (click to hide)' : 'Hidden in Tulip (click to show)'}" aria-label="Toggle visibility">
              ${s.enabled ? EYE_ON_SVG : EYE_OFF_SVG}
            </button>
            <button class="icon-btn ${isEditing ? 'active' : ''}" onclick="${editAction}" title="Edit style" aria-label="Edit style">
              ${EDIT_SVG}
            </button>
            <button class="icon-btn danger" onclick="deleteStyle('${s.id}')" title="Delete style" aria-label="Delete style">
              ${TRASH_SVG}
            </button>
          </div>
        </div>
        ${isEditing ? `
          <div class="style-editor">
            <textarea id="edit-txt-${s.id}">${escapeHtml(s.prompt)}</textarea>
            <div class="style-editor-btns">
              <button class="btn btn-xs btn-primary" onclick="saveStyle('${s.id}')">${CHECK_SVG}<span>Save</span></button>
              <button class="btn btn-xs btn-ghost" onclick="resetStyle('${s.id}')">${ROTATE_CCW_SVG}<span>Reset Default</span></button>
              <button class="btn btn-xs btn-ghost" onclick="toggleEditStyle('${s.id}')">${CLOSE_SVG}<span>Cancel</span></button>
            </div>
          </div>
        ` : `<div class="style-prompt-preview">${escapeHtml(s.prompt)}</div>`}
      </div>
    `;
  }).join('');
}

window.toggleEditStyle = id => {
  editingStyleId = editingStyleId === id ? null : id;
  renderStyles();
};
window.saveStyle = async id => {
  const txt = document.getElementById(`edit-txt-${id}`).value;
  allStyles = await invoke('save_style_prompt', { styleId: id, prompt: txt });
  editingStyleId = null;
  syncStylesUI();
};
window.resetStyle = async id => {
  allStyles = await invoke('reset_style_prompt', { styleId: id });
  editingStyleId = null;
  syncStylesUI();
};
window.toggleStyleEnabled = async (id, enabled) => {
  allStyles = await invoke('toggle_style_enabled', { styleId: id, enabled });
  syncStylesUI();
};
window.deleteStyle = async id => {
  allStyles = await invoke('delete_style', { styleId: id });
  if (editingStyleId === id) editingStyleId = null;
  syncStylesUI();
};
window.openStyleModal = id => {
  modalCustomStyleId = id || null;
  const errEl = document.getElementById('sm-error');
  errEl.hidden = true;
  if (id) {
    const found = allStyles.find(s => s.id === id);
    document.getElementById('sm-title').textContent = 'Edit Custom Style';
    document.getElementById('sm-name').value = found ? found.name : '';
    document.getElementById('sm-code').value = found ? found.short_code : '';
    document.getElementById('sm-prompt').value = found ? found.prompt : '';
  } else {
    document.getElementById('sm-title').textContent = 'New Custom Style';
    document.getElementById('sm-name').value = '';
    document.getElementById('sm-code').value = '';
    document.getElementById('sm-prompt').value = '';
  }
  document.getElementById('style-modal').hidden = false;
  document.getElementById('sm-name').focus();
};

function closeStyleModal() {
  document.getElementById('style-modal').hidden = true;
  modalCustomStyleId = null;
}

document.getElementById('btn-new-style').addEventListener('click', () => openStyleModal(null));
document.getElementById('sm-close').addEventListener('click', closeStyleModal);
document.getElementById('sm-cancel').addEventListener('click', closeStyleModal);
document.getElementById('style-modal').addEventListener('click', e => {
  if (e.target.id === 'style-modal') closeStyleModal();
});
document.getElementById('sm-save').addEventListener('click', async () => {
  const name = document.getElementById('sm-name').value.trim();
  const shortCode = document.getElementById('sm-code').value.trim();
  const prompt = document.getElementById('sm-prompt').value.trim();
  const errEl = document.getElementById('sm-error');
  try {
    if (modalCustomStyleId) {
      allStyles = await invoke('update_custom_style', {
        styleId: modalCustomStyleId,
        name,
        shortCode,
        prompt,
      });
    } else {
      allStyles = await invoke('create_custom_style', {
        name,
        shortCode,
        prompt,
      });
    }
    closeStyleModal();
    syncStylesUI();
  } catch (err) {
    errEl.textContent = String(err);
    errEl.hidden = false;
  }
});

document.getElementById('style-search').addEventListener('input', renderStyles);
document.getElementById('btn-restore-deleted-styles').addEventListener('click', async () => {
  allStyles = await invoke('restore_deleted_styles');
  editingStyleId = null;
  syncStylesUI();
});
document.getElementById('btn-reset-all-styles').addEventListener('click', async () => {
  allStyles = await invoke('reset_style_prompt', { styleId: null });
  editingStyleId = null;
  syncStylesUI();
});

// --- History & Dashboard Recent Strip ---
const EXPAND_SVG = '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.75" stroke-linecap="round" stroke-linejoin="round"><polyline points="15 3 21 3 21 9"/><polyline points="9 21 3 21 3 15"/><line x1="21" y1="3" x2="14" y2="10"/><line x1="3" y1="21" x2="10" y2="14"/></svg>';

async function loadRecentStrip() {
  try {
    const items = await invoke('get_history');
    historyCache = items;
    const strip = document.getElementById('dashboard-recent-strip');
    if (!strip) return;
    if (items.length === 0) {
      strip.innerHTML = '<div class="empty-state">No renders yet — ready for Tulip</div>';
      return;
    }
    strip.innerHTML = items.slice(0, 5).map((item, idx) => `
      <div class="recent-thumb-card" onclick="openHistoryLightbox(${idx})" title="${escapeHtml(item.style_id)} · ${item.width}×${item.height} · ${item.elapsed_secs.toFixed(1)}s">
        <img src="${item.data_url}" alt="${escapeHtml(item.style_id)}" />
        <div class="recent-thumb-cap">
          <span>${escapeHtml(item.style_id)}</span>
          <span class="tabular">${item.elapsed_secs.toFixed(1)}s</span>
        </div>
      </div>
    `).join('');
  } catch (err) {
    console.error('loadRecentStrip error', err);
  }
}

async function loadHistory() {
  const items = await invoke('get_history');
  historyCache = items;
  const grid = document.getElementById('history-grid');
  if (items.length === 0) {
    grid.innerHTML = '<div class="empty-state">No renders in history yet.</div>';
    return;
  }
  grid.innerHTML = items.map((item, idx) => `
    <div class="history-card" onclick="openHistoryLightbox(${idx})">
      <img class="history-thumb" src="${item.data_url}" alt="${escapeHtml(item.style_id)}" />
      <div class="history-overlay">
        <div class="history-overlay-top">
          <button class="icon-btn" onclick="event.stopPropagation(); openHistoryLightbox(${idx})" title="Preview">${EXPAND_SVG}</button>
          <button class="icon-btn danger" onclick="event.stopPropagation(); deleteHistory('${item.id}')" title="Delete">${TRASH_SVG}</button>
        </div>
        <div class="history-overlay-bot">
          <strong>${escapeHtml(item.style_id)}</strong>
          <span class="tabular">${item.width}×${item.height} · ${item.elapsed_secs.toFixed(1)}s</span>
        </div>
      </div>
    </div>
  `).join('');
}

window.openHistoryLightbox = idx => {
  const item = historyCache[idx];
  if (!item) return;
  openLightbox(
    item.style_id,
    `${item.width}×${item.height} · ${item.elapsed_secs.toFixed(1)}s · ${item.timestamp}`,
    item.data_url
  );
};

window.deleteHistory = async id => {
  await invoke('delete_history_item', { id });
  await loadHistory();
  await loadRecentStrip();
};

window.openLightbox = (title, meta, src) => {
  document.getElementById('lb-title').textContent = title;
  document.getElementById('lb-meta').textContent = meta;
  document.getElementById('lb-img').src = src;
  document.getElementById('lightbox').hidden = false;
};
document.getElementById('lb-close').addEventListener('click', () => {
  document.getElementById('lightbox').hidden = true;
});
document.getElementById('lightbox').addEventListener('click', e => {
  if (e.target.id === 'lightbox') document.getElementById('lightbox').hidden = true;
});
document.getElementById('btn-refresh-history').addEventListener('click', loadHistory);
document.getElementById('btn-history-folder').addEventListener('click', () => invoke('open_folder', { which: 'history' }));

// --- Logs ---
async function loadLogs() {
  allLogs = await invoke('get_logs');
  renderLogs();
}

function formatLogTextHtml(rawText) {
  let escaped = escapeHtml(rawText);
  escaped = escaped
    .replace(/\[STUDIO\]/g, '<span class="log-tag tag-studio">[STUDIO]</span>')
    .replace(/\[HTTP\]/g, '<span class="log-tag tag-http">[HTTP]</span>')
    .replace(/\[UDP\]/g, '<span class="log-tag tag-udp">[UDP]</span>')
    .replace(/\[QUEUE\]/g, '<span class="log-tag tag-queue">[QUEUE]</span>')
    .replace(/\[ERROR\]/g, '<span class="log-tag tag-error">[ERROR]</span>');
  return escaped;
}

function renderLogs() {
  const filter = document.getElementById('log-filter').value;
  const consoleEl = document.getElementById('log-console');
  consoleEl.innerHTML = '';
  allLogs
    .filter(l => filter === 'all' || l.level === filter)
    .forEach(l => appendLogLine(l, true));
  if (document.getElementById('log-autoscroll').checked) {
    consoleEl.scrollTop = consoleEl.scrollHeight;
  }
}

function appendLogLine(l, skipFilter) {
  const filter = document.getElementById('log-filter').value;
  if (!skipFilter && filter !== 'all' && l.level !== filter) return;
  const consoleEl = document.getElementById('log-console');
  const div = document.createElement('div');
  div.className = `log-line ${l.level}`;
  div.innerHTML = `<span class="ts">[${escapeHtml(l.ts)}]</span>${formatLogTextHtml(l.text)}`;
  consoleEl.appendChild(div);
  if (consoleEl.children.length > 500) consoleEl.removeChild(consoleEl.firstChild);
  if (document.getElementById('log-autoscroll').checked) {
    consoleEl.scrollTop = consoleEl.scrollHeight;
  }
}

document.getElementById('log-filter').addEventListener('change', renderLogs);
document.getElementById('btn-clear-logs').addEventListener('click', async () => {
  await invoke('clear_logs');
  allLogs = [];
  renderLogs();
});
document.getElementById('btn-copy-logs').addEventListener('click', () => {
  const text = allLogs.map(l => `[${l.ts}] ${l.text}`).join('\n');
  navigator.clipboard.writeText(text);
});

function escapeHtml(str) {
  return String(str)
    .replace(/&/g, '&amp;')
    .replace(/</g, '&lt;')
    .replace(/>/g, '&gt;')
    .replace(/"/g, '&quot;')
    .replace(/'/g, '&#39;');
}

window.addEventListener('DOMContentLoaded', init);
