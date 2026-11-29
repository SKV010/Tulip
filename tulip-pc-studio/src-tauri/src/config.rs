use serde::{Deserialize, Serialize};
use std::collections::HashMap;
use std::fs;
use std::path::{Path, PathBuf};

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct CustomStyle {
    pub id: String,
    pub name: String,
    pub short_code: String,
    pub prompt: String,
    #[serde(default = "default_true")]
    pub enabled: bool,
}

fn default_true() -> bool {
    true
}

fn default_theme_id() -> String {
    "tulip_dark".to_string()
}

pub const KNOWN_THEMES: [&str; 5] = [
    "tulip_dark",
    "obsidian_mono",
    "graphite",
    "midnight",
    "paper_light",
];

pub fn is_valid_theme_id(id: &str) -> bool {
    KNOWN_THEMES.contains(&id)
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(default)]
pub struct StudioConfig {
    #[serde(default = "default_theme_id")]
    pub theme_id: String,
    pub backend: String, // "auto", "cuda_server", "cuda_cli", "vulkan"
    pub resolution: u32, // 512, 768, 1024, 1280, 1536
    pub steps: u32,      // 2..=8
    pub cfg_scale: f32,  // 1.0
    pub upscale_2x: bool,
    pub minimize_to_tray: bool,
    pub auto_start_server: bool,
    pub custom_prompts: HashMap<String, String>,
    pub disabled_styles: Vec<String>,
    pub deleted_styles: Vec<String>,
    pub custom_styles: Vec<CustomStyle>,
    pub last_phone_ip: Option<String>,
}

impl Default for StudioConfig {
    fn default() -> Self {
        Self {
            theme_id: default_theme_id(),
            backend: "auto".to_string(),
            resolution: 768,
            steps: 4,
            cfg_scale: 1.0,
            upscale_2x: false,
            minimize_to_tray: true,
            auto_start_server: true,
            custom_prompts: HashMap::new(),
            disabled_styles: Vec::new(),
            deleted_styles: Vec::new(),
            custom_styles: Vec::new(),
            last_phone_ip: None,
        }
    }
}

impl StudioConfig {
    pub fn load(path: &Path) -> Self {
        if let Ok(content) = fs::read_to_string(path) {
            if let Ok(cfg) = serde_json::from_str::<StudioConfig>(&content) {
                return cfg;
            }
        }
        let def = Self::default();
        let _ = def.save(path);
        def
    }

    pub fn save(&self, path: &Path) -> Result<(), String> {
        let json = serde_json::to_string_pretty(self).map_err(|e| e.to_string())?;
        fs::write(path, json).map_err(|e| e.to_string())
    }
}

#[allow(dead_code)]
#[derive(Debug, Clone)]
pub struct StudioPaths {
    pub base_dir: PathBuf,
    pub bin_dir: PathBuf,
    pub models_dir: PathBuf,
    pub data_dir: PathBuf,
    pub outputs_dir: PathBuf,
    pub logs_dir: PathBuf,
    pub config_path: PathBuf,
    pub history_dir: PathBuf,
    pub cuda_sd_server: PathBuf,
    pub cuda_sd_cli: PathBuf,
    pub vulkan_sd_cli: PathBuf,
    pub diffusion_model: PathBuf,
    pub llm_model: PathBuf,
    pub vae_model: PathBuf,
    pub is_portable: bool,
}

impl StudioPaths {
    pub fn resolve() -> Self {
        let exe_dir = std::env::current_exe()
            .ok()
            .and_then(|p| p.parent().map(|d| d.to_path_buf()))
            .unwrap_or_else(|| PathBuf::from("."));
        Self::resolve_from(&exe_dir)
    }

    pub fn resolve_from(exe_dir: &Path) -> Self {
        let is_portable = exe_dir.join("bin").exists() || exe_dir.join("models").exists();

        if is_portable {
            let base_dir = exe_dir.to_path_buf();
            let bin_dir = base_dir.join("bin");
            let models_dir = base_dir.join("models");
            let data_dir = base_dir.join("data");
            let outputs_dir = data_dir.join("outputs");
            let logs_dir = data_dir.join("logs");

            let _ = fs::create_dir_all(&data_dir);
            let _ = fs::create_dir_all(&outputs_dir);
            let _ = fs::create_dir_all(&logs_dir);

            let bin_cuda = base_dir.join("bin_cuda");
            let cuda_sd_server = if bin_cuda.join("sd-server.exe").exists() {
                bin_cuda.join("sd-server.exe")
            } else {
                bin_dir.join("sd-server.exe")
            };
            let cuda_sd_cli = if bin_cuda.join("sd-cli.exe").exists() {
                bin_cuda.join("sd-cli.exe")
            } else {
                bin_dir.join("sd-cli.exe")
            };
            let vulkan_sd_cli = bin_dir.join("sd-cli.exe");

            Self {
                config_path: data_dir.join("config.json"),
                history_dir: outputs_dir.clone(),
                cuda_sd_server,
                cuda_sd_cli,
                vulkan_sd_cli,
                diffusion_model: models_dir.join("flux-2-klein-4b-Q3_K_M.gguf"),
                llm_model: models_dir.join("Qwen3-4B-Q4_K_M.gguf"),
                vae_model: models_dir.join("flux2-vae.safetensors"),
                base_dir,
                bin_dir,
                models_dir,
                data_dir,
                outputs_dir,
                logs_dir,
                is_portable: true,
            }
        } else {
            let base_dir = std::env::var("TULIP_STUDIO_HOME")
                .map(PathBuf::from)
                .ok()
                .filter(|p| p.exists())
                .unwrap_or_else(|| exe_dir.to_path_buf());
            let bin_dir = base_dir.join("bin");
            let models_dir = base_dir.join("models");
            let data_dir = base_dir.clone();
            let history_dir = base_dir.join("studio_history");
            let outputs_dir = history_dir.clone();
            let logs_dir = base_dir.join("logs");
            let _ = fs::create_dir_all(&history_dir);

            Self {
                config_path: base_dir.join("studio_config.json"),
                history_dir,
                cuda_sd_server: base_dir.join("bin_cuda").join("sd-server.exe"),
                cuda_sd_cli: base_dir.join("bin_cuda").join("sd-cli.exe"),
                vulkan_sd_cli: bin_dir.join("sd-cli.exe"),
                diffusion_model: models_dir.join("flux-2-klein-4b-Q3_K_M.gguf"),
                llm_model: models_dir.join("Qwen3-4B-Q4_K_M.gguf"),
                vae_model: models_dir.join("flux2-vae.safetensors"),
                base_dir,
                bin_dir,
                models_dir,
                data_dir,
                outputs_dir,
                logs_dir,
                is_portable: false,
            }
        }
    }

    pub fn validate(&self) -> Vec<String> {
        let mut missing = Vec::new();
        for (label, p) in [
            ("diffusion_model", &self.diffusion_model),
            ("llm_model", &self.llm_model),
            ("vae_model", &self.vae_model),
        ] {
            if !p.exists() {
                missing.push(format!("{}: {}", label, p.display()));
            }
        }
        if !self.cuda_sd_cli.exists() && !self.vulkan_sd_cli.exists() {
            missing.push("No sd-cli.exe found in bin/ or bin_cuda/".to_string());
        }
        missing
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn test_portable_paths_resolution_in_temp_dir() {
        let tmp = std::env::temp_dir().join(format!("tulip_portable_test_{}", std::process::id()));
        let _ = fs::remove_dir_all(&tmp);
        fs::create_dir_all(tmp.join("bin")).unwrap();
        fs::create_dir_all(tmp.join("models")).unwrap();

        let paths = StudioPaths::resolve_from(&tmp);

        assert!(paths.is_portable);
        assert_eq!(paths.base_dir, tmp);
        assert_eq!(paths.bin_dir, tmp.join("bin"));
        assert_eq!(paths.models_dir, tmp.join("models"));
        assert_eq!(paths.data_dir, tmp.join("data"));
        assert_eq!(paths.outputs_dir, tmp.join("data").join("outputs"));
        assert_eq!(paths.logs_dir, tmp.join("data").join("logs"));
        assert_eq!(paths.config_path, tmp.join("data").join("config.json"));
        assert_eq!(paths.history_dir, tmp.join("data").join("outputs"));
        assert_eq!(paths.cuda_sd_cli, tmp.join("bin").join("sd-cli.exe"));
        assert_eq!(paths.cuda_sd_server, tmp.join("bin").join("sd-server.exe"));
        assert!(paths.data_dir.is_dir());
        assert!(paths.outputs_dir.is_dir());
        assert!(paths.logs_dir.is_dir());

        let _ = fs::remove_dir_all(&tmp);
    }
}
