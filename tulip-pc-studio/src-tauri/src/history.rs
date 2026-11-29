use base64::{engine::general_purpose::STANDARD as B64, Engine};
use chrono::Local;
use serde::{Deserialize, Serialize};
use std::fs;
use std::path::Path;

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct HistoryEntry {
    pub id: String,
    pub style_id: String,
    pub width: u32,
    pub height: u32,
    pub elapsed_secs: f32,
    pub backend: String,
    pub source: String,
    pub timestamp: String,
    pub file_path: String,
    pub size_bytes: usize,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct HistoryEntryWithData {
    #[serde(flatten)]
    pub entry: HistoryEntry,
    pub data_url: String,
}

pub fn save_history_item(
    history_dir: &Path,
    id: &str,
    style_id: &str,
    width: u32,
    height: u32,
    elapsed_secs: f32,
    backend: &str,
    source: &str,
    png_bytes: &[u8],
) -> Result<HistoryEntry, String> {
    let _ = fs::create_dir_all(history_dir);
    let ts = Local::now().format("%Y-%m-%d %H:%M:%S").to_string();
    let stamp = Local::now().format("%Y%m%d_%H%M%S").to_string();
    let short_id = &id[..id.len().min(8)];
    let png_name = format!("{}_{}_{}.png", stamp, style_id, short_id);
    let png_path = history_dir.join(&png_name);
    let json_path = history_dir.join(format!("{}_{}_{}.json", stamp, style_id, short_id));

    fs::write(&png_path, png_bytes).map_err(|e| e.to_string())?;

    let entry = HistoryEntry {
        id: id.to_string(),
        style_id: style_id.to_string(),
        width,
        height,
        elapsed_secs,
        backend: backend.to_string(),
        source: source.to_string(),
        timestamp: ts,
        file_path: png_path.to_string_lossy().to_string(),
        size_bytes: png_bytes.len(),
    };

    let json = serde_json::to_string_pretty(&entry).map_err(|e| e.to_string())?;
    fs::write(&json_path, json).map_err(|e| e.to_string())?;

    Ok(entry)
}

pub fn list_history(history_dir: &Path, limit: usize) -> Vec<HistoryEntryWithData> {
    let Ok(rd) = fs::read_dir(history_dir) else {
        return Vec::new();
    };

    let mut entries: Vec<HistoryEntry> = rd
        .filter_map(|e| e.ok())
        .map(|e| e.path())
        .filter(|p| p.extension().and_then(|s| s.to_str()) == Some("json"))
        .filter_map(|p| fs::read_to_string(p).ok())
        .filter_map(|txt| serde_json::from_str::<HistoryEntry>(&txt).ok())
        .filter(|entry| Path::new(&entry.file_path).exists())
        .collect();

    entries.sort_by(|a, b| b.timestamp.cmp(&a.timestamp));
    entries.truncate(limit);

    entries
        .into_iter()
        .filter_map(|entry| {
            let bytes = fs::read(&entry.file_path).ok()?;
            let data_url = format!("data:image/png;base64,{}", B64.encode(bytes));
            Some(HistoryEntryWithData { entry, data_url })
        })
        .collect()
}

pub fn delete_history_item(history_dir: &Path, id: &str) -> Result<(), String> {
    let Ok(rd) = fs::read_dir(history_dir) else {
        return Ok(());
    };
    for entry in rd.flatten() {
        let p = entry.path();
        if p.extension().and_then(|s| s.to_str()) == Some("json") {
            if let Ok(txt) = fs::read_to_string(&p) {
                if let Ok(meta) = serde_json::from_str::<HistoryEntry>(&txt) {
                    if meta.id == id {
                        let _ = fs::remove_file(&meta.file_path);
                        let _ = fs::remove_file(&p);
                        return Ok(());
                    }
                }
            }
        }
    }
    Ok(())
}
