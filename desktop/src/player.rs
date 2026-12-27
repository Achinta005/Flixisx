use crate::models::{MediaTrackOption, Track};
use crate::relay::Relay;
use anyhow::{anyhow, Result};
use serde_json::{json, Value};
use std::io::{BufRead, BufReader, Write};
use std::process::{Child, Command, Stdio};
use std::sync::{Arc, Mutex};
use std::time::{Duration, Instant};

#[cfg(unix)]
use std::os::unix::net::UnixStream;

#[derive(Debug, Clone, Default)]
pub struct PlayerSnapshot {
    pub active: bool,
    pub paused: bool,
    pub position: f64,
    pub seek_sequence: u64,
    pub duration: f64,
    pub volume: f32,
    pub engine_mode: String,
    pub status_message: Option<String>,
    pub audio_tracks: Vec<MediaTrackOption>,
    pub sub_tracks: Vec<MediaTrackOption>,
}

/// Native mpv-backed media engine supporting raw MKV, HEVC/AV1, AC3/DTS 5.1,
/// multi-audio switching, embedded/external subtitles, and direct Google Drive Range streaming.
pub struct MpvPlayer {
    child: Option<Child>,
    inhibit: Option<Child>,
    movie: Option<crate::embedded::Movie>,
    relay: Option<Relay>,
    ipc_path: String,
    snapshot: Arc<Mutex<PlayerSnapshot>>,
    last_poll: Instant,
}

fn track_name(id: i64, lang: Option<&str>, title: &str) -> String {
    let language = match lang.unwrap_or_default() {
        "en" | "eng" => "English",
        "hi" | "hin" => "Hindi",
        "bn" | "ben" => "Bengali",
        "ta" | "tam" => "Tamil",
        "te" | "tel" => "Telugu",
        "ml" | "mal" => "Malayalam",
        "kn" | "kan" => "Kannada",
        "mr" | "mar" => "Marathi",
        "ja" | "jpn" => "Japanese",
        "ko" | "kor" => "Korean",
        "es" | "spa" => "Spanish",
        "" | "und" => "",
        other => other,
    };
    let title = title.trim();
    match (language, title) {
        ("", "") => format!("Track {id}"),
        ("", _) => title.to_owned(),
        (_, "") => language.to_owned(),
        _ if title.to_lowercase().contains(&language.to_lowercase()) => title.to_owned(),
        _ => format!("{language}  ·  {title}"),
    }
}

impl MpvPlayer {
    pub fn new(initial_volume: f32) -> Self {
        let pid = format!("{}-{:016x}", std::process::id(), fastrand::u64(..));
        #[cfg(unix)]
        let ipc_path = format!("/tmp/flixisx-mpv-{pid}.sock");
        #[cfg(windows)]
        let ipc_path = format!(r"\\.\pipe\flixisx-mpv-{pid}");

        Self {
            child: None,
            inhibit: None,
            movie: None,
            relay: None,
            ipc_path,
            snapshot: Arc::new(Mutex::new(PlayerSnapshot {
                volume: initial_volume.clamp(0.0, 1.0),
                ..Default::default()
            })),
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
        self.snapshot.lock().map(|g| g.clone()).unwrap_or_default()
    }

    #[cfg(target_os = "linux")]
    fn sync_inhibit(&mut self, keep_awake: bool) {
        if keep_awake {
            if self.inhibit.is_none() {
                // `gnome-session-inhibit` talks to GNOME SessionManager (prevents screen dimming,
                // blanking, and locking on Ubuntu/GNOME). Fall back to `systemd-inhibit` elsewhere.
                let gnome = Command::new("gnome-session-inhibit")
                    .args([
                        "--inhibit",
                        "idle:suspend",
                        "--app-id",
                        "flixisx",
                        "--reason",
                        "Playing media",
                        "sleep",
                        "infinity",
                    ])
                    .stdin(Stdio::null())
                    .stdout(Stdio::null())
                    .stderr(Stdio::null())
                    .spawn();
                self.inhibit = gnome.ok().or_else(|| {
                    Command::new("systemd-inhibit")
                        .args([
                            "--what=idle:sleep",
                            "--who=Flixisx",
                            "--why=Playing media",
                            "sleep",
                            "infinity",
                        ])
                        .stdin(Stdio::null())
                        .stdout(Stdio::null())
                        .stderr(Stdio::null())
                        .spawn()
                        .ok()
                });
            }
        } else if let Some(mut proc) = self.inhibit.take() {
            let _ = proc.kill();
            let _ = proc.wait();
        }
    }

    #[cfg(not(target_os = "linux"))]
    fn sync_inhibit(&mut self, _keep_awake: bool) {}

    pub fn stop(&mut self) {
        self.sync_inhibit(false);
        self.movie = None;
        self.relay = None;
        if let Some(mut child) = self.child.take() {
            let _ = self.send_ipc(json!({ "command": ["quit"] }));
            let _ = child.kill();
            let _ = child.wait();
        }
        #[cfg(unix)]
        let _ = std::fs::remove_file(&self.ipc_path);
        if let Ok(mut s) = self.snapshot.lock() {
            s.active = false;
            s.paused = false;
            s.position = 0.0;
            s.duration = 0.0;
            s.audio_tracks.clear();
            s.sub_tracks.clear();
        }
    }

    pub fn play(
        &mut self,
        track: &Track,
        relay: Relay,
        volume: f32,
        resume: Option<f64>,
    ) -> Result<()> {
        self.stop();

        if track.is_video() {
            self.movie = Some(crate::embedded::Movie::play(
                &relay.url,
                &self.ipc_path,
                volume,
                resume,
            )?);
        } else {
            let mut cmd = Command::new("mpv");
            if track.shared() {
                cmd.arg("--cache-on-disk=no");
            }
            cmd.arg("--no-terminal")
                .arg("--no-ytdl")
                .arg("--no-video")
                .arg("--force-window=no")
                .arg("--keep-open=no")
                .arg(format!(
                    "--volume={}",
                    (volume.clamp(0., 1.) * 100.).round() as i32
                ))
                .arg(format!("--input-ipc-server={}", self.ipc_path))
                .arg("--cache=yes")
                .arg("--msg-level=all=error")
                .arg("--")
                .arg(&relay.url)
                .stdin(Stdio::null())
                .stdout(Stdio::null())
                .stderr(Stdio::inherit());
            self.child = Some(
                cmd.spawn()
                    .map_err(|e| anyhow!("Could not start mpv audio. {e}"))?,
            );
        }
        self.last_poll = Instant::now() - Duration::from_secs(1);

        if let Ok(mut s) = self.snapshot.lock() {
            s.active = true;
            s.paused = resume.is_some();
            s.position = resume.unwrap_or_default();
            s.seek_sequence = 0;
            s.duration = track.duration;
            s.volume = volume.clamp(0.0, 1.0);
            s.engine_mode = if relay.youtube {
                "YouTube Music"
            } else if std::path::Path::new(&relay.url).is_absolute() {
                "Offline"
            } else if relay.direct {
                "Google Drive · Direct"
            } else {
                "Flixisx server"
            }
            .into();
            s.status_message = None;
            s.audio_tracks.clear();
            s.sub_tracks.clear();
        }
        self.relay = Some(relay);
        self.sync_inhibit(true);
        Ok(())
    }

    pub fn frame(&self, size: [usize; 2]) -> Option<egui::ColorImage> {
        self.movie.as_ref()?.frame(size)
    }

    pub fn add_subtitle(&self, path: &std::path::Path) -> Result<()> {
        let path = path.canonicalize()?;
        self.send_ipc(json!({"command":["sub-add",path,"select"]}))
    }

    pub fn take_error(&self) -> Option<String> {
        self.snapshot.lock().ok()?.status_message.take()
    }

    pub fn toggle_pause(&mut self) {
        let _ = self.send_ipc(json!({ "command": ["cycle", "pause"] }));
        let paused = if let Ok(mut s) = self.snapshot.lock() {
            s.paused = !s.paused;
            s.paused
        } else {
            return;
        };
        self.sync_inhibit(!paused);
    }

    pub fn continue_video(&mut self, restart: bool) -> Result<()> {
        if restart {
            self.send_ipc(json!({"command":["seek",0,"absolute+exact"]}))?;
        }
        self.send_ipc(json!({"command":["set_property","pause",false]}))?;
        if let Ok(mut s) = self.snapshot.lock() {
            if restart {
                s.position = 0.;
            }
            s.paused = false;
        }
        Ok(())
    }

    pub fn seek_absolute(&mut self, seconds: f64) {
        let target = seconds.max(0.0);
        let _ = self.send_ipc(json!({ "command": ["seek", target, "absolute"] }));
        if let Ok(mut s) = self.snapshot.lock() {
            s.seek_sequence = s.seek_sequence.wrapping_add(1);
            s.position = target;
        }
    }

    pub fn seek_relative(&mut self, delta: f64) {
        let _ = self.send_ipc(json!({ "command": ["seek", delta, "relative"] }));
        if let Ok(mut s) = self.snapshot.lock() {
            let max = if s.duration > 0.0 {
                s.duration
            } else {
                f64::MAX
            };
            s.seek_sequence = s.seek_sequence.wrapping_add(1);
            s.position = (s.position + delta).clamp(0.0, max);
        }
    }

    pub fn set_volume(&mut self, volume: f32) {
        let clamped = volume.clamp(0.0, 1.0);
        let pct = (clamped * 100.0).round();
        let _ = self.send_ipc(json!({ "command": ["set_property", "volume", pct] }));
        if let Ok(mut s) = self.snapshot.lock() {
            s.volume = clamped;
        }
    }

    pub fn set_speed(&self, speed: f32) -> Result<()> {
        self.send_ipc(json!({"command":["set_property","speed",speed]}))
    }

    pub fn set_caption_position(&self, percent: u8) -> Result<()> {
        self.send_ipc(json!({"command":["set_property","sub-pos",percent]}))
    }

    pub fn set_audio_track(&mut self, track_id: i64) -> bool {
        self.select_track(true, Some(track_id))
    }

    pub fn set_sub_track(&mut self, track_id: Option<i64>) -> bool {
        self.select_track(false, track_id)
    }

    fn select_track(&mut self, audio: bool, id: Option<i64>) -> bool {
        let key = if audio { "aid" } else { "sid" };
        let value = id.map(Value::from).unwrap_or_else(|| json!("no"));
        if let Err(err) = self.send_ipc(json!({"command":["set_property",key,value]})) {
            if let Ok(mut s) = self.snapshot.lock() {
                s.status_message = Some(err.to_string());
            }
            return false;
        }
        // Repeated track shortcuts can arrive between two engine polls.
        if let Ok(mut s) = self.snapshot.lock() {
            let options = if audio {
                &mut s.audio_tracks
            } else {
                &mut s.sub_tracks
            };
            for option in options {
                option.selected = Some(option.id) == id;
            }
        }
        true
    }

    /// Returns true once when mpv reaches the end of the current file.
    pub fn poll(&mut self) -> bool {
        if let Some(movie) = &self.movie {
            use crate::embedded::MovieStatus;
            let result = movie.status();
            if !matches!(result, Ok(MovieStatus::Playing)) {
                let completed = matches!(result, Ok(MovieStatus::Ended));
                self.stop();
                if let Ok(mut s) = self.snapshot.lock() {
                    s.status_message = result.err().map(|e| e.to_string());
                }
                return completed;
            }
        } else if let Some(child) = self.child.as_mut() {
            if let Ok(Some(status)) = child.try_wait() {
                self.sync_inhibit(false);
                self.child = None;
                self.relay = None;
                if let Ok(mut s) = self.snapshot.lock() {
                    // Only advance after a successful exit near EOF. A closed video
                    // window or a failed stream should leave the queue where it is.
                    let ended = status.success()
                        && !s.paused
                        && s.position > 0.0
                        && s.duration > 0.0
                        && s.position + 1.0 >= s.duration;
                    s.active = false;
                    s.paused = false;
                    if !status.success() {
                        s.status_message = Some(format!(
                            "Could not play audio via {}. Check the connection and try again.",
                            s.engine_mode
                        ));
                    }
                    return ended;
                }
                return false;
            }
        } else {
            return false;
        }

        if self.last_poll.elapsed() < Duration::from_millis(350) {
            return false;
        }
        self.last_poll = Instant::now();

        let pos = self.get_property_f64("time-pos");
        let dur = self.get_property_f64("duration");
        let paused = self
            .send_ipc_reply(json!({ "command": ["get_property", "pause"] }))
            .and_then(|v| v.get("data").and_then(|d| d.as_bool()));
        let tracks = self
            .send_ipc_reply(json!({ "command": ["get_property", "track-list"] }))
            .and_then(|v| v.get("data").cloned());

        if let Ok(mut s) = self.snapshot.lock() {
            if let Some(p) = pos {
                s.position = p;
            }
            if let Some(d) = dur {
                s.duration = d;
            }
            if let Some(pa) = paused {
                s.paused = pa;
            }
            if let Some(Value::Array(list)) = tracks {
                let mut audio = Vec::new();
                let mut subs = Vec::new();
                for item in list {
                    let kind = item.get("type").and_then(|x| x.as_str()).unwrap_or("");
                    let id = item.get("id").and_then(|x| x.as_i64()).unwrap_or(0);
                    let lang = item
                        .get("lang")
                        .and_then(|x| x.as_str())
                        .map(|x| x.to_string());
                    let title = item.get("title").and_then(|x| x.as_str()).unwrap_or("");
                    let codec = item.get("codec").and_then(|x| x.as_str()).unwrap_or("");
                    let selected = item
                        .get("selected")
                        .and_then(|x| x.as_bool())
                        .unwrap_or(false);
                    let name = track_name(id, lang.as_deref(), title);
                    let format = match codec {
                        "subrip" => "SRT".into(),
                        "hdmv_pgs_subtitle" => "PGS".into(),
                        "pcm_s16le" => "PCM".into(),
                        _ => codec.to_uppercase(),
                    };
                    let label = if format.is_empty() {
                        name
                    } else {
                        format!("{name}  ·  {format}")
                    };
                    let opt = MediaTrackOption {
                        id,
                        label,
                        lang,
                        selected,
                    };
                    match kind {
                        "audio" => audio.push(opt),
                        "sub" => subs.push(opt),
                        _ => {}
                    }
                }
                s.audio_tracks = audio;
                s.sub_tracks = subs;
            }
        }
        false
    }

    fn get_property_f64(&self, prop: &str) -> Option<f64> {
        self.send_ipc_reply(json!({ "command": ["get_property", prop] }))
            .and_then(|v| v.get("data").and_then(|d| d.as_f64()))
    }

    fn send_ipc(&self, payload: Value) -> Result<()> {
        let result = self
            .send_ipc_reply(payload)
            .ok_or_else(|| anyhow!("The player is not ready."))?;
        match result.get("error").and_then(Value::as_str) {
            Some("success") => Ok(()),
            _ => Err(anyhow!("mpv could not apply that change.")),
        }
    }

    #[cfg(unix)]
    fn send_ipc_reply(&self, payload: Value) -> Option<Value> {
        let stream = UnixStream::connect(&self.ipc_path).ok()?;
        let _ = stream.set_read_timeout(Some(Duration::from_millis(80)));
        let _ = stream.set_write_timeout(Some(Duration::from_millis(80)));
        request(stream, payload)
    }

    #[cfg(windows)]
    fn send_ipc_reply(&self, payload: Value) -> Option<Value> {
        let pipe = std::fs::OpenOptions::new()
            .read(true)
            .write(true)
            .open(&self.ipc_path)
            .ok()?;
        request(pipe, payload)
    }
}

fn request(mut stream: impl std::io::Read + Write, mut payload: Value) -> Option<Value> {
    // Each connection carries one command. mpv can also send events (e.g. a
    // playback restart after a seek) before it replies to that command.
    payload["request_id"] = json!(1);
    writeln!(stream, "{payload}").ok()?;
    read_reply(BufReader::new(stream))
}

fn read_reply(reader: impl BufRead) -> Option<Value> {
    for line in reader.lines().take(32) {
        let message: Value = serde_json::from_str(&line.ok()?).ok()?;
        if message.get("request_id").and_then(Value::as_i64) == Some(1) {
            return Some(message);
        }
    }
    None
}

impl Drop for MpvPlayer {
    fn drop(&mut self) {
        self.stop();
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn language_is_visible_even_when_the_track_title_only_lists_the_format() {
        assert_eq!(track_name(1, Some("hin"), "5.1"), "Hindi  ·  5.1");
        assert_eq!(track_name(2, Some("jpn"), "Japanese 5.1"), "Japanese 5.1");
        assert_eq!(track_name(3, Some("und"), ""), "Track 3");
    }

    #[test]
    fn playback_events_do_not_mask_command_replies() {
        let input = br#"{"event":"seek"}
{"event":"playback-restart"}
{"request_id":1,"error":"success","data":1.25}
"#;
        let reply = read_reply(&input[..]).unwrap();
        assert_eq!(reply["data"], 1.25);
        assert!(read_reply(&b"{\"event\":\"seek\"}\n"[..]).is_none());
    }
}
