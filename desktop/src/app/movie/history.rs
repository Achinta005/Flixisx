use super::*;
use serde::{Deserialize, Serialize};
use std::{collections::BTreeMap, fs, io::Write};

const EDGE_SECONDS: f64 = 2.;

#[derive(Clone, Copy, Debug, Serialize, Deserialize, PartialEq)]
pub(crate) struct Progress {
    pub position: f64,
    pub duration: f64,
    size: u64,
}

impl Progress {
    fn valid(self, video: &Track) -> bool {
        let duration = if self.duration > 0. {
            self.duration
        } else {
            video.duration
        };
        self.position.is_finite()
            && self.position >= EDGE_SECONDS
            && (duration <= 0. || duration - self.position > EDGE_SECONDS)
            && (video.size == 0 || self.size == 0 || video.size == self.size)
    }
    pub(crate) fn fraction(self) -> Option<f32> {
        (self.duration > 0.).then(|| (self.position / self.duration).clamp(0., 1.) as f32)
    }
}

#[derive(Serialize, Deserialize)]
struct Library {
    server: String,
    email: String,
    videos: BTreeMap<String, Progress>,
}

impl Library {
    fn matches(&self, config: &AppConfig) -> bool {
        self.server == config.server_url.trim_end_matches('/')
            && config
                .email
                .as_deref()
                .is_some_and(|email| self.email.eq_ignore_ascii_case(email.trim()))
    }
}

// Independent from the credentials file so a playback checkpoint never
// rewrites a sign-in token or the saved music queue.
#[derive(Default)]
pub(crate) struct VideoHistory {
    path: Option<PathBuf>,
    libraries: Vec<Library>,
    dirty: bool,
}

impl VideoHistory {
    pub(crate) fn load(path: PathBuf) -> Self {
        let libraries = fs::read(&path)
            .ok()
            .and_then(|data| serde_json::from_slice(&data).ok())
            .unwrap_or_default();
        Self {
            path: Some(path),
            libraries,
            dirty: false,
        }
    }

    pub(crate) fn get(&self, config: &AppConfig, video: &Track) -> Option<Progress> {
        if !video.is_video() {
            return None;
        }
        self.libraries
            .iter()
            .find(|l| l.matches(config))?
            .videos
            .get(&video.id)
            .copied()
            .filter(|p| p.valid(video))
    }

    fn update(
        &mut self,
        config: &AppConfig,
        video: &Track,
        progress: Option<Progress>,
    ) -> anyhow::Result<()> {
        let Some(email) = config
            .email
            .as_deref()
            .map(str::trim)
            .filter(|e| !e.is_empty())
        else {
            return Ok(());
        };
        if !video.is_video() || video.id.is_empty() {
            return Ok(());
        }
        let progress = progress.filter(|p| p.valid(video));
        let library = match self.libraries.iter().position(|l| l.matches(config)) {
            Some(i) => &mut self.libraries[i],
            None if progress.is_some() => {
                self.libraries.push(Library {
                    server: config.server_url.trim_end_matches('/').to_owned(),
                    email: email.to_owned(),
                    videos: Default::default(),
                });
                self.libraries.last_mut().unwrap()
            }
            None => return Ok(()),
        };
        if library.videos.get(&video.id).copied() != progress {
            match progress {
                Some(value) => {
                    library.videos.insert(video.id.clone(), value);
                }
                None => {
                    library.videos.remove(&video.id);
                }
            }
            self.dirty = true;
        }
        if self.dirty {
            if let Some(path) = &self.path {
                if let Some(parent) = path.parent() {
                    fs::create_dir_all(parent)?;
                }
                let temp = path.with_extension(format!("{}.tmp", fastrand::u64(..)));
                let mut options = fs::OpenOptions::new();
                options.write(true).create_new(true);
                #[cfg(unix)]
                {
                    use std::os::unix::fs::OpenOptionsExt;
                    options.mode(0o600);
                }
                let mut file = options.open(&temp)?;
                // Replace the history only once the complete document is on disk.
                let result = file.write_all(&serde_json::to_vec(&self.libraries)?);
                drop(file);
                if let Err(error) = result.and_then(|()| fs::rename(&temp, path)) {
                    let _ = fs::remove_file(temp);
                    return Err(error.into());
                }
            }
            self.dirty = false;
        }
        Ok(())
    }
}

impl FlixisxApp {
    pub(crate) fn save_video_progress(&mut self) {
        if self.movie.resume.is_some() || self.resolving {
            return;
        }
        let Some(video) = self.current_track.as_ref().filter(|t| t.is_video()) else {
            return;
        };
        let snap = self.player.snapshot();
        if !snap.active {
            return;
        }
        let mark = Progress {
            position: snap.position,
            duration: snap.duration,
            size: video.size,
        };
        if let Err(e) = self.video_history.update(&self.config, video, Some(mark)) {
            eprintln!("Could not save video progress: {e}");
        }
        self.movie.checkpoint = Some(Instant::now());
    }

    pub(crate) fn clear_video_progress(&mut self) {
        if let Some(track) = &self.current_track {
            if let Err(e) = self.video_history.update(&self.config, track, None) {
                eprintln!("Could not clear video progress: {e}");
            }
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn resume_survives_restart_and_stays_with_the_account_server_and_video() {
        let dir = std::env::temp_dir().join(format!("flixisx-history-{}", fastrand::u64(..)));
        let file = dir.join("progress.json");
        let config = AppConfig {
            email: Some("Viewer@example.com".into()),
            ..Default::default()
        };
        let track = Track {
            id: "a".into(),
            size: 1024,
            mime_type: "video/mp4".into(),
            ..Default::default()
        };
        let mark = Progress {
            position: 75.25,
            duration: 150.5,
            size: 1024,
        };
        let mut history = VideoHistory::load(file.clone());
        history.update(&config, &track, Some(mark)).unwrap();
        let mut history = VideoHistory::load(file.clone());
        assert_eq!(history.get(&config, &track), Some(mark));
        assert_eq!(mark.fraction(), Some(0.5));
        let other = AppConfig {
            email: Some("other@example.com".into()),
            ..config.clone()
        };
        assert!(history.get(&other, &track).is_none());
        let server = AppConfig {
            server_url: "https://other.example".into(),
            ..config.clone()
        };
        assert!(history.get(&server, &track).is_none());
        assert!(history
            .get(
                &config,
                &Track {
                    id: "b".into(),
                    ..track.clone()
                }
            )
            .is_none());
        assert!(history
            .get(
                &config,
                &Track {
                    size: 2048,
                    ..track.clone()
                }
            )
            .is_none());
        history.update(&config, &track, None).unwrap();
        assert!(VideoHistory::load(file.clone())
            .get(&config, &track)
            .is_none());
        fs::remove_file(file).unwrap();
        fs::remove_dir(dir).unwrap();
    }

    #[test]
    fn skips_the_first_and_last_two_seconds() {
        let track = Track::default();
        let valid = |position| {
            Progress {
                position,
                duration: 300.,
                size: 0,
            }
            .valid(&track)
        };
        assert!(!valid(1.9));
        assert!(valid(2.));
        assert!(valid(297.));
        assert!(!valid(298.));
        assert!(!valid(f64::NAN));
    }
}
