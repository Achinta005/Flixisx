//! Desktop YouTube Music playback adapter, mirroring Android's `YouTubeMusicAdapter.kt`.
//!
//! Resolves direct progressive `googlevideo.com` audio stream URLs via `yt-dlp` with an
//! in-memory cache and expiry tracking. Never sends Flixisx credentials to YouTube.
use anyhow::{anyhow, bail, Context, Result};
use reqwest::Url;
use serde_json::Value;
use std::{
    collections::HashMap,
    sync::{Arc, Mutex},
    time::{Duration, Instant, SystemTime, UNIX_EPOCH},
};
use tokio::process::Command;

const MAX_CACHED_STREAMS: usize = 32;
const CACHE_TTL: Duration = Duration::from_secs(15 * 60);
const RESOLVE_TIMEOUT: Duration = Duration::from_secs(20);

#[derive(Clone, Debug)]
pub struct ResolvedStream {
    pub url: String,
    pub headers: Vec<(String, String)>,
}

#[derive(Clone)]
struct ResolvedAudio {
    stream: ResolvedStream,
    refresh_after: Instant,
    #[cfg(test)]
    expires_at_secs: Option<u64>,
}

/// Owns YouTube audio stream resolution and caching.
#[derive(Clone, Default)]
pub struct YouTubeMusicAdapter {
    streams: Arc<Mutex<HashMap<String, ResolvedAudio>>>,
}

impl YouTubeMusicAdapter {
    pub fn new() -> Self {
        Self::default()
    }

    pub fn is_valid_video_id(video_id: &str) -> bool {
        video_id.len() == 11
            && video_id
                .bytes()
                .all(|b| b.is_ascii_alphanumeric() || b == b'_' || b == b'-')
    }

    pub fn is_youtube_media_url(raw: &str) -> bool {
        let Ok(url) = Url::parse(raw) else {
            return false;
        };
        url.scheme() == "https"
            && url.username().is_empty()
            && url.password().is_none()
            && url
                .host_str()
                .is_some_and(|h| h == "googlevideo.com" || h.ends_with(".googlevideo.com"))
    }

    fn parse_expire_secs(url: &str) -> Option<u64> {
        Url::parse(url)
            .ok()?
            .query_pairs()
            .find_map(|(k, v)| (k == "expire").then(|| v.parse::<u64>().ok()).flatten())
    }

    fn compute_refresh_after(expires_at_secs: Option<u64>) -> Instant {
        let now = Instant::now();
        let Some(expire) = expires_at_secs else {
            return now + CACHE_TTL;
        };
        let unix_now = SystemTime::now()
            .duration_since(UNIX_EPOCH)
            .unwrap_or_default()
            .as_secs();
        let remaining = expire.saturating_sub(unix_now + 60);
        now + Duration::from_secs(remaining).min(CACHE_TTL)
    }

    fn parse_stream_json(raw: &[u8]) -> Result<ResolvedStream> {
        let info: Value =
            serde_json::from_slice(raw).context("Invalid yt-dlp stream metadata.")?;
        let protocol = info.get("protocol").and_then(Value::as_str).unwrap_or("https");
        if protocol != "https" {
            eprintln!("YouTube adapter warning: resolved non-progressive protocol '{protocol}'");
        }
        let url = info
            .get("url")
            .and_then(Value::as_str)
            .map(str::trim)
            .filter(|line| Self::is_youtube_media_url(line))
            .ok_or_else(|| anyhow!("No playable audio stream found for this track."))?
            .to_owned();
        let headers = info
            .get("http_headers")
            .and_then(Value::as_object)
            .map(|map| {
                map.iter()
                    .filter_map(|(k, v)| {
                        let lower = k.to_ascii_lowercase();
                        if matches!(
                            lower.as_str(),
                            "host" | "connection" | "content-length" | "range"
                        ) {
                            return None;
                        }
                        v.as_str().map(|s| (k.clone(), s.to_owned()))
                    })
                    .collect()
            })
            .unwrap_or_default();
        Ok(ResolvedStream { url, headers })
    }

    /// Resolve a playable progressive HTTPS `googlevideo.com` audio stream and its headers.
    pub async fn audio_stream(&self, video_id: &str) -> Result<ResolvedStream> {
        if !Self::is_valid_video_id(video_id) {
            bail!("Invalid YouTube track ID");
        }
        let now = Instant::now();
        if let Some(cached) = self.streams.lock().unwrap().get(video_id).cloned() {
            if cached.refresh_after > now {
                return Ok(cached.stream);
            }
        }
        let watch_url = format!("https://www.youtube.com/watch?v={video_id}");
        let yt_dlp_bin = std::env::var_os("HOME")
            .map(|h| std::path::PathBuf::from(h).join(".local/bin/yt-dlp"))
            .filter(|p| p.is_file())
            .unwrap_or_else(|| std::path::PathBuf::from("yt-dlp"));
        let mut cmd = Command::new(yt_dlp_bin);
        cmd.args([
            "--no-playlist",
            "--no-warnings",
            "--no-progress",
            "--skip-download",
            "--format",
            "bestaudio[protocol=https][ext=m4a]/bestaudio[protocol=https]",
            "--dump-single-json",
            "--",
            &watch_url,
        ])
        .kill_on_drop(true);
        let output = tokio::time::timeout(RESOLVE_TIMEOUT, cmd.output())
            .await
            .context("YouTube audio lookup timed out.")?
            .context("Install yt-dlp to play YouTube Music tracks directly on desktop.")?;
        if !output.status.success() {
            let stderr = String::from_utf8_lossy(&output.stderr);
            let reason = stderr.lines().last().unwrap_or("YouTube audio is unavailable");
            return Err(anyhow!("YouTube audio is unavailable: {reason}"));
        }
        let stream = Self::parse_stream_json(&output.stdout)?;

        let expires_at_secs = Self::parse_expire_secs(&stream.url);
        let entry = ResolvedAudio {
            stream: stream.clone(),
            refresh_after: Self::compute_refresh_after(expires_at_secs),
            #[cfg(test)]
            expires_at_secs,
        };
        let mut cache = self.streams.lock().unwrap();
        if cache.len() >= MAX_CACHED_STREAMS && !cache.contains_key(video_id) {
            if let Some(oldest_key) = cache
                .iter()
                .min_by_key(|(_, v)| v.refresh_after)
                .map(|(k, _)| k.clone())
            {
                cache.remove(&oldest_key);
            }
        }
        cache.insert(video_id.to_owned(), entry);
        Ok(stream)
    }

    #[cfg(test)]
    pub fn cached_expiry_secs(&self, video_id: &str) -> Option<u64> {
        self.streams
            .lock()
            .unwrap()
            .get(video_id)
            .and_then(|v| v.expires_at_secs)
    }

    /// Check if `video_id` already has a fresh cached stream URL.
    pub fn is_cached(&self, video_id: &str) -> bool {
        let now = Instant::now();
        self.streams
            .lock()
            .unwrap()
            .get(video_id)
            .is_some_and(|c| c.refresh_after > now)
    }

    pub fn discard_audio_url(&self, video_id: &str) {
        self.streams.lock().unwrap().remove(video_id);
    }

    pub fn clear(&self) {
        self.streams.lock().unwrap().clear();
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn validates_video_ids_and_media_urls() {
        assert!(YouTubeMusicAdapter::is_valid_video_id("dQw4w9WgXcQ"));
        assert!(YouTubeMusicAdapter::is_valid_video_id("abc_def-123"));
        assert!(!YouTubeMusicAdapter::is_valid_video_id("short"));
        assert!(!YouTubeMusicAdapter::is_valid_video_id("bad!id12345"));

        assert!(YouTubeMusicAdapter::is_youtube_media_url(
            "https://rr1---sn-test.googlevideo.com/videoplayback?expire=1900000000"
        ));
        assert!(YouTubeMusicAdapter::is_youtube_media_url(
            "https://googlevideo.com/videoplayback"
        ));
        assert!(!YouTubeMusicAdapter::is_youtube_media_url(
            "http://rr1.googlevideo.com/videoplayback"
        ));
        assert!(!YouTubeMusicAdapter::is_youtube_media_url(
            "https://googlevideo.com.evil.example/videoplayback"
        ));
    }

    #[test]
    fn parses_expire_param_and_discards_cache() {
        let adapter = YouTubeMusicAdapter::new();
        let url = "https://rr1.googlevideo.com/videoplayback?expire=1900000000&itag=140";
        assert_eq!(
            YouTubeMusicAdapter::parse_expire_secs(url),
            Some(1_900_000_000)
        );
        adapter.streams.lock().unwrap().insert(
            "dQw4w9WgXcQ".into(),
            ResolvedAudio {
                stream: ResolvedStream {
                    url: url.into(),
                    headers: vec![],
                },
                refresh_after: Instant::now() + Duration::from_secs(60),
                expires_at_secs: Some(1_900_000_000),
            },
        );
        assert_eq!(
            adapter.cached_expiry_secs("dQw4w9WgXcQ"),
            Some(1_900_000_000)
        );
        adapter.discard_audio_url("dQw4w9WgXcQ");
        assert_eq!(adapter.cached_expiry_secs("dQw4w9WgXcQ"), None);
    }

    #[test]
    fn parses_stream_json_and_filters_hop_headers() {
        let json = br#"{
            "url": "https://rr1---sn-test.googlevideo.com/videoplayback?expire=1900000000",
            "http_headers": {
                "User-Agent": "TestAgent/1.0",
                "Accept-Language": "en-US,en;q=0.5",
                "Host": "should-be-stripped",
                "Range": "bytes=0-1",
                "Content-Length": "123",
                "Connection": "keep-alive"
            }
        }"#;
        let stream = YouTubeMusicAdapter::parse_stream_json(json).unwrap();
        assert!(stream.url.contains("googlevideo.com"));
        assert_eq!(stream.headers.len(), 2);
        assert!(stream
            .headers
            .iter()
            .any(|(k, v)| k == "User-Agent" && v == "TestAgent/1.0"));
    }
}
