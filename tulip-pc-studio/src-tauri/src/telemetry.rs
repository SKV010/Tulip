use serde::{Deserialize, Serialize};
use std::os::windows::process::CommandExt;
use std::process::Command;

const CREATE_NO_WINDOW: u32 = 0x08000000;

#[derive(Debug, Clone, Serialize, Deserialize, Default)]
pub struct TelemetrySnapshot {
    pub gpu_name: String,
    pub vram_used_mb: u64,
    pub vram_total_mb: u64,
    pub gpu_util_pct: u32,
    pub gpu_temp_c: u32,
    pub ram_used_mb: u64,
    pub ram_total_mb: u64,
    pub commit_used_mb: u64,
    pub commit_total_mb: u64,
}

#[repr(C)]
struct MemoryStatusEx {
    dw_length: u32,
    dw_memory_load: u32,
    ull_total_phys: u64,
    ull_avail_phys: u64,
    ull_total_page_file: u64,
    ull_avail_page_file: u64,
    ull_total_virtual: u64,
    ull_avail_virtual: u64,
    ull_avail_extended_virtual: u64,
}

extern "system" {
    fn GlobalMemoryStatusEx(lp_buffer: *mut MemoryStatusEx) -> i32;
}

pub fn poll_telemetry() -> TelemetrySnapshot {
    let mut snap = TelemetrySnapshot::default();

    // Windows RAM & Commit via GlobalMemoryStatusEx
    unsafe {
        let mut mem = MemoryStatusEx {
            dw_length: std::mem::size_of::<MemoryStatusEx>() as u32,
            dw_memory_load: 0,
            ull_total_phys: 0,
            ull_avail_phys: 0,
            ull_total_page_file: 0,
            ull_avail_page_file: 0,
            ull_total_virtual: 0,
            ull_avail_virtual: 0,
            ull_avail_extended_virtual: 0,
        };
        if GlobalMemoryStatusEx(&mut mem) != 0 {
            let mb = 1024 * 1024;
            snap.ram_total_mb = mem.ull_total_phys / mb;
            snap.ram_used_mb = (mem.ull_total_phys.saturating_sub(mem.ull_avail_phys)) / mb;
            snap.commit_total_mb = mem.ull_total_page_file / mb;
            snap.commit_used_mb =
                (mem.ull_total_page_file.saturating_sub(mem.ull_avail_page_file)) / mb;
        }
    }

    // NVIDIA GPU via nvidia-smi
    if let Ok(output) = Command::new("nvidia-smi")
        .args([
            "--query-gpu=name,memory.used,memory.total,utilization.gpu,temperature.gpu",
            "--format=csv,noheader,nounits",
        ])
        .creation_flags(CREATE_NO_WINDOW)
        .output()
    {
        if output.status.success() {
            let text = String::from_utf8_lossy(&output.stdout);
            if let Some(line) = text.lines().next() {
                let parts: Vec<&str> = line.split(',').map(|s| s.trim()).collect();
                if parts.len() >= 5 {
                    snap.gpu_name = parts[0].to_string();
                    snap.vram_used_mb = parts[1].parse::<f64>().unwrap_or(0.0).round() as u64;
                    snap.vram_total_mb = parts[2].parse::<f64>().unwrap_or(0.0).round() as u64;
                    snap.gpu_util_pct = parts[3].parse::<f32>().unwrap_or(0.0).round() as u32;
                    snap.gpu_temp_c = parts[4].parse::<f32>().unwrap_or(0.0).round() as u32;
                }
            }
        }
    }

    if snap.gpu_name.is_empty() {
        snap.gpu_name = "GPU unavailable".to_string();
    }

    snap
}

pub fn poll_free_vram_mb() -> Option<u64> {
    let output = Command::new("nvidia-smi")
        .args([
            "--query-gpu=memory.free",
            "--format=csv,noheader,nounits",
        ])
        .creation_flags(CREATE_NO_WINDOW)
        .output()
        .ok()?;
    if !output.status.success() {
        return None;
    }
    let text = String::from_utf8_lossy(&output.stdout);
    let line = text.lines().next()?.trim();
    let mb = line.parse::<f64>().ok()?;
    Some(mb.max(0.0).round() as u64)
}
