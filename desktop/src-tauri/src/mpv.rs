use anyhow::{anyhow, Result};
use serde::{Deserialize, Serialize};
use serde_json::{json, Value};
use std::io::{BufRead, BufReader, Write};
use std::process::{Child, Command, Stdio};
use std::time::{Duration, Instant};

#[cfg(unix)]
use std::os::unix::net::UnixStream;

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct MediaTrackOption {
    pub id: i64,
    pub label: String,
    pub lang: Option<String>,
    pub selected: bool,
}

#[derive(Debug, Clone, Serialize, Deserialize, Default)]
pub struct PlayerSnapshot {
    pub active: bool,
    pub paused: bool,
    pub position: f64,
    pub duration: f64,
    pub volume: f32,
    pub status_message: Option<String>,
    pub audio_tracks: Vec<MediaTrackOption>,
    pub sub_tracks: Vec<MediaTrackOption>,
}

/// Native mpv-backed media engine for Tauri.
/// Streams Google Drive media directly (0 Render bandwidth) with full MKV,
/// HEVC/AV1, AC3/DTS 5.1, multi-audio switching, and embedded/external subtitles.
pub struct MpvPlayer {
    child: Option<Child>,
    ipc_path: String,
    state: PlayerSnapshot,
    last_poll: Instant,
}

impl MpvPlayer {
    pub fn new() -> Self {
        let pid = std::process::id();
        #[cfg(unix)]
        let ipc_path = format!("/tmp/flixisx-tauri-mpv-{pid}.sock");
        #[cfg(windows)]
        let ipc_path = format!(r"\\.\pipe\flixisx-tauri-mpv-{pid}");

        Self {
            child: None,
            ipc_path,
            state: PlayerSnapshot {
                volume: 0.9,
                ..Default::default()
            },
            last_poll: Instant::now() - Duration::from_secs(10),
        }
    }

    pub fn is_mpv_available() -> bool {
        Command::new("mpv")
            .arg("--version")
            .stdout(Stdio::null())
            .stderr(Stdio::null())
            .status()
            .map(|s| s.success())
            .unwrap_or(false)
    }

    pub fn snapshot(&self) -> PlayerSnapshot {
        self.state.clone()
    }

    pub fn stop(&mut self) {
        if let Some(mut child) = self.child.take() {
            let _ = self.send_ipc_reply(json!({ "command": ["quit"] }));
            let _ = child.kill();
            let _ = child.wait();
        }
        #[cfg(unix)]
        let _ = std::fs::remove_file(&self.ipc_path);
        self.state.active = false;
        self.state.paused = false;
        self.state.position = 0.0;
        self.state.duration = 0.0;
        self.state.audio_tracks.clear();
        self.state.sub_tracks.clear();
    }

    pub fn play(
        &mut self,
        title: &str,
        url: &str,
        access_token: Option<&str>,
        is_video: bool,
        volume: f32,
        youtube_video_id: Option<&str>,
    ) -> Result<()> {
        self.stop();
        if !Self::is_mpv_available() {
            let msg = "mpv is not installed. Run: sudo apt install mpv";
            self.state.status_message = Some(msg.to_string());
            return Err(anyhow!(msg));
        }

        let mut cmd = Command::new("mpv");
        cmd.arg("--no-terminal")
            .arg("--force-window=yes")
            .arg("--hwdec=auto-safe")
            .arg("--osc=yes")
            .arg("--cache=yes")
            .arg("--demuxer-max-bytes=150MiB")
            .arg(format!("--volume={}", (volume.clamp(0.0, 1.0) * 100.0).round() as i32))
            .arg(format!("--title=Flixisx — {title}"))
            .arg(format!("--input-ipc-server={}", self.ipc_path));

        if !is_video {
            cmd.arg("--no-video").arg("--force-window=no");
        }
        if let Some(token) = access_token {
            if !token.is_empty() {
                cmd.arg(format!("--http-header-fields=Authorization: Bearer {token}"));
            }
        }

        let target = if let Some(yt_id) = youtube_video_id {
            format!("https://www.youtube.com/watch?v={yt_id}")
        } else {
            url.to_string()
        };

        cmd.arg(target)
            .stdin(Stdio::null())
            .stdout(Stdio::null())
            .stderr(Stdio::null());

        self.child = Some(cmd.spawn()?);
        self.state.active = true;
        self.state.paused = false;
        self.state.position = 0.0;
        self.state.volume = volume.clamp(0.0, 1.0);
        self.state.status_message = None;
        self.state.audio_tracks.clear();
        self.state.sub_tracks.clear();
        Ok(())
    }

    pub fn toggle_pause(&mut self) {
        let _ = self.send_ipc_reply(json!({ "command": ["cycle", "pause"] }));
        self.state.paused = !self.state.paused;
    }

    pub fn seek_absolute(&mut self, seconds: f64) {
        let target = seconds.max(0.0);
        let _ = self.send_ipc_reply(json!({ "command": ["seek", target, "absolute"] }));
        self.state.position = target;
    }

    pub fn seek_relative(&mut self, delta: f64) {
        let _ = self.send_ipc_reply(json!({ "command": ["seek", delta, "relative"] }));
        let max = if self.state.duration > 0.0 {
            self.state.duration
        } else {
            f64::MAX
        };
        self.state.position = (self.state.position + delta).clamp(0.0, max);
    }

    pub fn set_volume(&mut self, volume: f32) {
        let clamped = volume.clamp(0.0, 1.0);
        let pct = (clamped * 100.0).round();
        let _ = self.send_ipc_reply(json!({ "command": ["set_property", "volume", pct] }));
        self.state.volume = clamped;
    }

    pub fn set_audio_track(&self, track_id: i64) {
        let _ = self.send_ipc_reply(json!({ "command": ["set_property", "aid", track_id] }));
    }

    pub fn set_sub_track(&self, track_id: Option<i64>) {
        match track_id {
            Some(id) => {
                let _ = self.send_ipc_reply(json!({ "command": ["set_property", "sid", id] }));
            }
            None => {
                let _ = self.send_ipc_reply(json!({ "command": ["set_property", "sid", "no"] }));
            }
        }
    }

    pub fn poll(&mut self) {
        if let Some(child) = self.child.as_mut() {
            if let Ok(Some(_)) = child.try_wait() {
                self.child = None;
                self.state.active = false;
                self.state.paused = false;
                return;
            }
        } else {
            return;
        }
        if self.last_poll.elapsed() < Duration::from_millis(350) {
            return;
        }
        self.last_poll = Instant::now();

        if let Some(p) = self.get_property_f64("time-pos") {
            self.state.position = p;
        }
        if let Some(d) = self.get_property_f64("duration") {
            self.state.duration = d;
        }
        if let Some(pa) = self
            .send_ipc_reply(json!({ "command": ["get_property", "pause"] }))
            .and_then(|v| v.get("data").and_then(|d| d.as_bool()))
        {
            self.state.paused = pa;
        }
        if let Some(Value::Array(list)) = self
            .send_ipc_reply(json!({ "command": ["get_property", "track-list"] }))
            .and_then(|v| v.get("data").cloned())
        {
            let mut audio = Vec::new();
            let mut subs = Vec::new();
            for item in list {
                let kind = item.get("type").and_then(|x| x.as_str()).unwrap_or("");
                let id = item.get("id").and_then(|x| x.as_i64()).unwrap_or(0);
                let lang = item.get("lang").and_then(|x| x.as_str()).map(|x| x.to_string());
                let title = item.get("title").and_then(|x| x.as_str()).unwrap_or("");
                let codec = item.get("codec").and_then(|x| x.as_str()).unwrap_or("");
                let selected = item.get("selected").and_then(|x| x.as_bool()).unwrap_or(false);
                let label = if !title.is_empty() {
                    format!("{title} ({codec})")
                } else if let Some(l) = &lang {
                    format!("Track {id} · {l} ({codec})")
                } else {
                    format!("Track {id} ({codec})")
                };
                let opt = MediaTrackOption { id, label, lang, selected };
                match kind {
                    "audio" => audio.push(opt),
                    "sub" => subs.push(opt),
                    _ => {}
                }
            }
            self.state.audio_tracks = audio;
            self.state.sub_tracks = subs;
        }
    }

    fn get_property_f64(&self, prop: &str) -> Option<f64> {
        self.send_ipc_reply(json!({ "command": ["get_property", prop] }))
            .and_then(|v| v.get("data").and_then(|d| d.as_f64()))
    }

    #[cfg(unix)]
    fn send_ipc_reply(&self, payload: Value) -> Option<Value> {
        let mut stream = UnixStream::connect(&self.ipc_path).ok()?;
        let _ = stream.set_read_timeout(Some(Duration::from_millis(80)));
        let _ = stream.set_write_timeout(Some(Duration::from_millis(80)));
        stream.write_all(format!("{payload}\n").as_bytes()).ok()?;
        let mut reader = BufReader::new(stream);
        let mut buf = String::new();
        reader.read_line(&mut buf).ok()?;
        serde_json::from_str(&buf).ok()
    }

    #[cfg(windows)]
    fn send_ipc_reply(&self, _payload: Value) -> Option<Value> {
        None
    }
}

impl Drop for MpvPlayer {
    fn drop(&mut self) {
        self.stop();
    }
}
