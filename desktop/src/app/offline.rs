use super::*;
use anyhow::{ensure, Context, Result};
use serde::{Deserialize, Serialize};
use std::collections::{HashMap, HashSet};
use std::fs;
use std::path::Path;
use tokio::io::AsyncWriteExt;

#[derive(Default, Copy, Clone, Debug, PartialEq, Eq, Serialize, Deserialize)]
pub(super) enum Mode {
    #[default]
    Off,
    Selective,
    Full,
}

#[derive(Default, Clone, Serialize, Deserialize)]
#[serde(default)]
pub(super) struct Preferences {
    pub mode: Mode,
    pub wifi_only: bool,
    pub folders: HashSet<String>,
    pub playlists: HashSet<String>,
}

enum Update {
    Progress(String),
    Saved(Item, PartialFile),
    Done(usize),
}

#[derive(Default)]
pub(super) struct Offline {
    pub prefs: Preferences,
    pub status: String,
    pub failed: usize,
    pub saved: HashMap<String, Item>,
    dir: Option<PathBuf>,
    task: Option<tokio::task::JoinHandle<()>>,
    updates: Option<Receiver<Update>>,
}

impl Drop for Offline {
    fn drop(&mut self) {
        self.stop();
    }
}

fn upload(t: &Track) -> bool {
    !t.is_video()
        && t.youtube_id().is_none()
        && !t.id.is_empty()
        && t.id
            .bytes()
            .all(|b| b.is_ascii_alphanumeric() || b"_-".contains(&b))
}

fn audio_path(dir: &Path, id: &str) -> PathBuf {
    dir.join(format!("{id}.audio"))
}

impl Offline {
    pub fn load(config: &AppConfig) -> Self {
        let Some(email) = config.email.as_deref().filter(|s| !s.is_empty()) else {
            return Self::default();
        };
        let Some(dirs) = directories::ProjectDirs::from("me", "achinta", crate::APP_ID) else {
            return Self::default();
        };
        let profile = egui::Id::new((
            config.server_url.trim_end_matches('/'),
            email.trim().to_lowercase(),
        ));
        let dir = dirs
            .data_local_dir()
            .join("offline")
            .join(format!("{:016x}", profile.value()));
        Self::from_dir(dir)
    }

    fn from_dir(dir: PathBuf) -> Self {
        let mut state = Self::default();
        state.prefs = fs::read(dir.join("preferences.json"))
            .ok()
            .and_then(|data| serde_json::from_slice(&data).ok())
            .unwrap_or_default();
        if let Ok(files) = fs::read_dir(&dir) {
            for file in files.flatten() {
                let path = file.path();
                if !path.extension().is_some_and(|ext| ext == "track") {
                    continue;
                }
                let Some(track) = fs::read(&path)
                    .ok()
                    .and_then(|data| serde_json::from_slice::<Track>(&data).ok())
                else {
                    continue;
                };
                if upload(&track)
                    && path == dir.join(format!("{}.track", track.id))
                    && audio_path(&dir, &track.id)
                        .metadata()
                        .is_ok_and(|m| m.is_file() && m.len() == track.size && m.len() > 0)
                {
                    state.saved.insert(track.id.clone(), Arc::new(track));
                }
            }
        }
        state.dir = Some(dir);
        state
    }

    pub fn local(&self, t: &Track) -> Option<PathBuf> {
        if self.prefs.mode == Mode::Off || !upload(t) {
            return None;
        }
        let saved = self.saved.get(&t.id)?;
        if t.size != 0 && saved.size != t.size {
            return None;
        }
        let path = audio_path(self.dir.as_ref()?, &t.id);
        path.metadata()
            .is_ok_and(|m| m.is_file() && m.len() == saved.size)
            .then_some(path)
    }

    pub fn bytes(&self) -> u64 {
        self.saved.values().map(|s| s.size).sum()
    }

    fn stop(&mut self) {
        if let Some(task) = self.task.take() {
            task.abort();
        }
        self.updates = None;
        self.failed = 0;
        self.status.clear();
    }

    fn save_preferences(&self) -> Result<()> {
        let dir = self
            .dir
            .as_ref()
            .context("Offline storage unavailable for this account.")?;
        fs::create_dir_all(dir)?;
        fs::write(
            dir.join("preferences.json"),
            serde_json::to_vec(&self.prefs)?,
        )?;
        Ok(())
    }

    pub fn clear(&mut self) -> Result<()> {
        self.stop();
        self.prefs.mode = Mode::Off;
        self.save_preferences()?;
        let dir = self.dir.as_ref().unwrap();
        // Only remove files written by the offline library for this account.
        for file in fs::read_dir(dir)? {
            let path = file?.path();
            if matches!(
                path.extension().and_then(|e| e.to_str()),
                Some("audio" | "track" | "part")
            ) {
                fs::remove_file(path)?;
            }
        }
        self.saved.clear();
        Ok(())
    }

    // Only a successful, complete server list can retire stale local copies.
    pub fn reconcile(&mut self, library: &[Item]) {
        let Some(dir) = &self.dir else { return };
        if self.saved.is_empty() {
            return;
        }
        let tracks: HashMap<_, _> = library
            .iter()
            .filter(|t| upload(t))
            .map(|t| (t.id.as_str(), t))
            .collect();
        self.saved.retain(|id, saved| {
            let metadata = dir.join(format!("{id}.track"));
            let Some(song) = tracks
                .get(id.as_str())
                .filter(|s| s.size == 0 || s.size == saved.size)
            else {
                let _ = fs::remove_file(metadata);
                let _ = fs::remove_file(audio_path(dir, id));
                return false;
            };
            if saved.title != song.title
                || saved.folder_id != song.folder_id
                || saved.artist != song.artist
                || saved.album != song.album
            {
                let mut changed = (**song).clone();
                Arc::make_mut(&mut changed).size = saved.size;
                if let Ok(bytes) = serde_json::to_vec(&*changed) {
                    let _ = fs::write(metadata, bytes);
                }
                *saved = changed;
            }
            true
        });
    }

    pub fn poll(&mut self) {
        let Some(rx) = &self.updates else { return };
        while let Ok(event) = rx.try_recv() {
            match event {
                Update::Progress(status) => self.status = status,
                Update::Saved(track, file) => {
                    // Only the current job can publish a completed download.
                    let dir = self.dir.as_ref().unwrap();
                    if file.commit(dir, &track).is_ok() {
                        self.saved.insert(track.id.clone(), track);
                    } else {
                        self.failed += 1;
                    }
                }
                Update::Done(failed) => {
                    let failed = self.failed + failed;
                    self.failed = failed;
                    self.status = if failed == 0 {
                        format!(
                            "{} available offline",
                            count(self.saved.len() as u64, "song")
                        )
                    } else {
                        format!("{failed} downloads failed")
                    };
                    self.task = None;
                    self.updates = None;
                    break;
                }
            }
        }
    }
}

impl FlixisxApp {
    pub(super) fn sync_downloads(&mut self, changed: bool) {
        let cache = &mut self.offline;
        if !changed && self.silent_sync && cache.task.is_some() {
            return;
        }
        cache.stop();
        if changed {
            if let Err(error) = cache.save_preferences() {
                cache.status = error.to_string();
                return;
            }
        }
        if cache.prefs.mode == Mode::Off {
            return;
        }
        let Some(dir) = cache.dir.clone() else { return };
        let songs: Vec<_> = self.tracks.iter().filter(|t| upload(t)).cloned().collect();
        let prefs = cache.prefs.clone();
        let saved = cache.saved.clone();
        let api = self.api.clone();
        let (tx, rx) = mpsc::channel();
        cache.updates = Some(rx);
        cache.status = "Preparing offline library…".into();
        // Carry forward the currently selected music folders and their descendants.
        let mut folders = prefs.folders.clone();
        for _ in 0..self.folders.len() {
            let before = folders.len();
            for f in &self.folders {
                if f.parent_id.as_ref().is_some_and(|p| folders.contains(p)) {
                    folders.insert(f.id.clone());
                }
            }
            if before == folders.len() {
                break;
            }
        }
        cache.task = Some(self.rt.spawn(async move {
            let mut failed = 0;
            let mut selected = HashSet::new();
            if prefs.mode == Mode::Selective {
                for id in &prefs.playlists {
                    if id.is_empty()
                        || !id
                            .bytes()
                            .all(|v| v.is_ascii_alphanumeric() || b"_-".contains(&v))
                    {
                        continue;
                    }
                    match api.playlist_tracks(id).await {
                        Ok(items) => {
                            selected.extend(items.into_iter().filter(upload).map(|t| t.id))
                        }
                        Err(_) => failed += 1,
                    }
                }
            }
            let wanted: Vec<_> = songs
                .into_iter()
                .filter(|t| {
                    prefs.mode == Mode::Full
                        || folders.contains(&t.folder_id)
                        || selected.contains(&t.id)
                })
                .collect();
            for (i, song) in wanted.iter().enumerate() {
                if saved.get(&song.id).is_some_and(|old| {
                    (song.size == 0 || song.size == old.size)
                        && audio_path(&dir, &song.id)
                            .metadata()
                            .is_ok_and(|m| m.len() == old.size)
                }) {
                    continue;
                }
                loop {
                    while prefs.wifi_only && !on_wifi() {
                        let _ = tx.send(Update::Progress("Waiting for Wi-Fi…".into()));
                        tokio::time::sleep(Duration::from_secs(5)).await;
                    }
                    let _ = tx.send(Update::Progress(format!(
                        "Downloading {} of {} · {}",
                        i + 1,
                        wanted.len(),
                        song.title
                    )));
                    match save_song(&dir, &api, song, prefs.wifi_only).await {
                        Ok((track, file)) => {
                            let _ = tx.send(Update::Saved(track, file));
                        }
                        Err(_) if prefs.wifi_only && !on_wifi() => continue,
                        Err(_) => failed += 1,
                    }
                    break;
                }
            }
            let _ = tx.send(Update::Done(failed));
        }));
    }
}

// Check the default route, not just whether a wireless adapter exists.
fn on_wifi() -> bool {
    let Ok(routes) = fs::read_to_string("/proc/net/route") else {
        return false;
    };
    routes
        .lines()
        .filter_map(|line| {
            let parts: Vec<_> = line.split_whitespace().collect();
            if parts.get(1) != Some(&"00000000") {
                return None;
            }
            Some((parts.get(6)?.parse::<u32>().ok()?, parts[0]))
        })
        .min_by_key(|(metric, _)| *metric)
        .is_some_and(|(_, interface)| {
            Path::new("/sys/class/net")
                .join(interface)
                .join("wireless")
                .is_dir()
        })
}

struct PartialFile(PathBuf);

impl Drop for PartialFile {
    fn drop(&mut self) {
        let _ = fs::remove_file(&self.0);
    }
}

impl PartialFile {
    fn commit(&self, dir: &Path, item: &Track) -> Result<()> {
        let audio = audio_path(dir, &item.id);
        fs::rename(&self.0, &audio)?;
        if let Err(e) = fs::write(
            dir.join(format!("{}.track", item.id)),
            serde_json::to_vec(item)?,
        ) {
            let _ = fs::remove_file(audio);
            return Err(e.into());
        }
        Ok(())
    }
}

async fn save_song(
    dir: &Path,
    api: &FlixisxApi,
    song: &Item,
    wifi_only: bool,
) -> Result<(Item, PartialFile)> {
    ensure!(upload(song), "Only uploaded songs can be saved offline.");
    // Reuse the authenticated library stream and its Drive credential checks.
    let relay = Relay::start(api.clone(), song.clone(), false).await?;
    let mut response = reqwest::Client::builder()
        .no_proxy()
        .redirect(reqwest::redirect::Policy::none())
        .build()?
        .get(&relay.url)
        .send()
        .await?;
    ensure!(
        response.status() == reqwest::StatusCode::OK,
        "Incomplete library response."
    );
    let temp = PartialFile(dir.join(format!("{}-{}.part", song.id, fastrand::u64(..))));
    let mut file = tokio::fs::File::create_new(&temp.0).await?;
    let mut size = 0;
    let mut check = Instant::now();
    while let Some(chunk) = response.chunk().await? {
        if wifi_only && check.elapsed() >= Duration::from_secs(1) {
            ensure!(on_wifi(), "Wi-Fi disconnected.");
            check = Instant::now();
        }
        file.write_all(&chunk).await?;
        size += chunk.len() as u64;
    }
    file.flush().await?;
    drop(file);
    ensure!(
        size > 0 && (song.size == 0 || size == song.size),
        "Incomplete song."
    );
    let mut saved = song.clone();
    Arc::make_mut(&mut saved).size = size;
    Ok((saved, temp))
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn only_safe_library_audio_is_eligible() {
        for id in ["", "../escape", "x/y", "youtube:abcdefghijk"] {
            assert!(!upload(&Track {
                id: id.to_string(),
                ..Default::default()
            }));
        }
        assert!(!upload(&Track {
            id: "valid".into(),
            youtube_video_id: Some("abc".into()),
            ..Default::default()
        }));
        assert!(!upload(&Track {
            id: "valid".into(),
            mime_type: "video/mp4".into(),
            ..Default::default()
        }));
        assert!(upload(&Track {
            id: "uploaded_abc-1".into(),
            ..Default::default()
        }));
    }

    #[test]
    fn cache_recovers_only_complete_files_and_reconciles_a_confirmed_library() {
        let root = std::env::temp_dir().join(format!("flixisx-offline-{}", fastrand::u64(..)));
        let profile = root.join("account");
        let mut cache = Offline::from_dir(profile.clone());
        cache.prefs.mode = Mode::Selective;
        cache.prefs.folders.insert("home".into());
        cache.save_preferences().unwrap();
        for id in ["one", "two", "incomplete"] {
            let song = Track {
                id: id.into(),
                size: 4,
                ..Default::default()
            };
            let part = PartialFile(profile.join("staging.part"));
            fs::write(&part.0, [0; 4]).unwrap();
            part.commit(&profile, &song).unwrap();
        }
        fs::write(audio_path(&profile, "incomplete"), [0; 1]).unwrap();
        let mut restored = Offline::from_dir(profile.clone());
        assert_eq!(restored.saved.len(), 2);
        assert_eq!(restored.bytes(), 8);
        assert!(restored.prefs.folders.contains("home"));
        let song = Arc::new(Track {
            id: "one".into(),
            size: 4,
            title: "Renamed".into(),
            ..Default::default()
        });
        assert!(restored.local(&song).is_some());
        assert!(Offline::from_dir(root.join("other-account"))
            .local(&song)
            .is_none());
        restored.reconcile(std::slice::from_ref(&song));
        let mut reload = Offline::from_dir(profile.clone());
        assert_eq!(reload.saved.len(), 1);
        assert_eq!(reload.saved["one"].title, "Renamed");
        reload.clear().unwrap();
        let cleared = Offline::from_dir(profile.clone());
        assert!(cleared.saved.is_empty());
        assert_eq!(cleared.prefs.mode, Mode::Off);
        fs::remove_file(profile.join("preferences.json")).unwrap();
        fs::remove_dir(profile).unwrap();
        fs::remove_dir(root).unwrap();
    }
}
