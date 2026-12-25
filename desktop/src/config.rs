use anyhow::Result;
use directories::ProjectDirs;
use serde::{Deserialize, Serialize};
use std::fs;
use std::path::PathBuf;

pub const DEFAULT_SERVER_URL: &str = "https://server.achinta.me";

#[derive(Debug, Clone, Default, Serialize, Deserialize)]
pub struct LastSession {
    #[serde(default)]
    pub queue: Vec<crate::models::Track>,
    #[serde(default)]
    pub active_index: Option<usize>,
    #[serde(default)]
    pub position: f64,
    #[serde(default)]
    pub context_label: Option<String>,
    #[serde(default)]
    pub context_seed: Option<String>,
    #[serde(default)]
    pub context_source: Option<String>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct AppConfig {
    pub server_url: String,
    pub token: Option<String>,
    #[serde(default)]
    pub refresh_token: Option<String>,
    pub email: Option<String>,
    pub skip_seconds: u32,
    pub volume: f32,
    pub last_mode: String,
    #[serde(default)]
    pub allow_video_proxy: bool,
    #[serde(default)]
    pub library_links: std::collections::HashMap<String, String>,
    #[serde(default)]
    pub last_session: Option<LastSession>,
    #[serde(default)]
    pub listens: Vec<crate::models::Listen>,
}

impl Default for AppConfig {
    fn default() -> Self {
        Self {
            server_url: DEFAULT_SERVER_URL.to_string(),
            token: None,
            refresh_token: None,
            email: None,
            skip_seconds: 10,
            volume: 0.9,
            last_mode: "music".to_string(),
            allow_video_proxy: false,
            library_links: Default::default(),
            last_session: None,
            listens: Vec::new(),
        }
    }
}

impl AppConfig {
    pub(crate) fn path() -> Option<PathBuf> {
        let dirs = ProjectDirs::from("me", "achinta", crate::APP_ID)?;
        Some(dirs.config_dir().join("config.json"))
    }

    pub fn load() -> Self {
        let Some(path) = Self::path() else {
            return Self::default();
        };
        let Ok(raw) = fs::read_to_string(&path) else {
            return Self::default();
        };
        let mut cfg: Self = serde_json::from_str(&raw).unwrap_or_default();
        if !matches!(cfg.skip_seconds, 5 | 10 | 15) {
            cfg.skip_seconds = 10;
        }
        cfg.volume = cfg.volume.clamp(0.0, 1.0);
        cfg
    }

    pub fn save(&self) -> Result<()> {
        let Some(path) = Self::path() else {
            return Ok(());
        };
        if let Some(parent) = path.parent() {
            fs::create_dir_all(parent)?;
        }
        let body = serde_json::to_string_pretty(self)?;
        use std::io::Write;
        let mut options = fs::OpenOptions::new();
        options.write(true).create(true).truncate(true);
        #[cfg(unix)]
        {
            use std::os::unix::fs::OpenOptionsExt;
            options.mode(0o600);
        }
        let mut file = options.open(path)?;
        #[cfg(unix)]
        {
            use std::os::unix::fs::PermissionsExt;
            file.set_permissions(fs::Permissions::from_mode(0o600))?;
        }
        file.write_all(body.as_bytes())?;
        Ok(())
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn previous_desktop_config_still_loads() {
        let saved = r#"{"server_url":"http://localhost:3001","token":"legacy","email":null,"skip_seconds":15,"volume":0.6,"last_mode":"movies"}"#;
        let config: AppConfig = serde_json::from_str(saved).unwrap();
        assert_eq!(config.token.as_deref(), Some("legacy"));
        assert_eq!(config.last_mode, "movies");
        assert!(config.refresh_token.is_none());
    }
}
