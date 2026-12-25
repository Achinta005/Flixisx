//! Only the desktop sees the short-lived Drive credential. mpv gets a private
//! loopback URL and can seek or reconnect without restarting a long film.
use crate::{
    api::FlixisxApi,
    models::{StreamSession, Track},
    youtube::{ResolvedStream, YouTubeMusicAdapter},
};
use anyhow::{bail, Context, Result};
use axum::{
    body::Body,
    extract::State,
    http::{header, HeaderMap, Method, StatusCode},
    response::Response,
    routing::get,
    Router,
};
use reqwest::{Client, Url};
use std::{
    sync::Arc,
    time::{Duration, SystemTime},
};
use tokio::{
    io::AsyncWriteExt,
    net::TcpListener,
    sync::{oneshot, Mutex},
};
use tokio_util::io::ReaderStream;

/// YouTube's googlevideo.com rejects open-ended or oversized Range requests with 403.
/// Android (Media3) streams in bounded chunks; 512 KiB is fast and comfortably below the cap.
const YT_CHUNK_BYTES: u64 = 512 * 1024;

pub fn valid_drive_session(session: &StreamSession) -> bool {
    let Ok(url) = Url::parse(&session.url) else {
        return false;
    };
    url.scheme() == "https"
        && url.port_or_known_default() == Some(443)
        && url.username().is_empty()
        && url.password().is_none()
        && matches!(
            url.host_str(),
            Some(
                "www.googleapis.com"
                    | "content.googleapis.com"
                    | "drive.googleapis.com"
                    | "drive.google.com"
                    | "drive.usercontent.google.com"
            )
        )
        && session
            .access_token
            .as_deref()
            .is_some_and(|s| !s.trim().is_empty())
}

pub struct Relay {
    pub url: String,
    pub direct: bool,
    pub youtube: bool,
    // Dropping the track closes the listener, including stale in-flight selections.
    _stop: oneshot::Sender<()>,
}

enum SourceKind {
    Library {
        api: FlixisxApi,
        track: Arc<Track>,
        session: Mutex<Arc<StreamSession>>,
    },
    YouTube {
        adapter: YouTubeMusicAdapter,
        video_id: String,
        stream: Mutex<ResolvedStream>,
    },
}

struct Source {
    client: Client,
    kind: SourceKind,
}

impl Relay {
    pub fn local(path: &std::path::Path) -> Self {
        let (stop, _) = oneshot::channel();
        Self {
            url: path.to_string_lossy().into_owned(),
            direct: false,
            youtube: false,
            _stop: stop,
        }
    }

    async fn spawn(source: Arc<Source>, direct: bool, youtube: bool) -> Result<Self> {
        let listener = TcpListener::bind(("127.0.0.1", 0))
            .await
            .context("Could not start the local media connection.")?;
        let mut secret = [0u8; 16];
        getrandom::fill(&mut secret)
            .map_err(|_| anyhow::anyhow!("Local playback setup failed."))?;
        let path = format!("/media/{:032x}", u128::from_ne_bytes(secret));
        let url = format!("http://{}{path}", listener.local_addr()?);
        let router = Router::new().route(&path, get(serve)).with_state(source);
        let (stop, stopped) = oneshot::channel();
        tokio::spawn(async move {
            let _ = axum::serve(listener, router)
                .with_graceful_shutdown(async {
                    let _ = stopped.await;
                })
                .await;
        });
        Ok(Self {
            url,
            direct,
            youtube,
            _stop: stop,
        })
    }

    pub async fn start(api: FlixisxApi, track: Arc<Track>, allow_proxy: bool) -> Result<Self> {
        let session = api.resolve_stream(&track, allow_proxy).await?;
        let direct = session.mode == "direct-drive";
        let source = Arc::new(Source {
            client: Client::builder()
                .connect_timeout(Duration::from_secs(12))
                .read_timeout(Duration::from_secs(45))
                .build()?,
            kind: SourceKind::Library {
                api,
                track,
                session: Mutex::new(Arc::new(session)),
            },
        });
        Self::spawn(source, direct, false).await
    }

    pub async fn start_youtube(adapter: YouTubeMusicAdapter, video_id: String) -> Result<Self> {
        let initial = adapter.audio_stream(&video_id).await?;
        let source = Arc::new(Source {
            client: Client::builder()
                .connect_timeout(Duration::from_secs(12))
                .read_timeout(Duration::from_secs(45))
                .build()?,
            kind: SourceKind::YouTube {
                adapter,
                video_id,
                stream: Mutex::new(initial),
            },
        });
        Self::spawn(source, false, true).await
    }
}

impl Source {
    async fn exchange(
        api: &FlixisxApi,
        track: &Arc<Track>,
        session_lock: &Mutex<Arc<StreamSession>>,
        old: &Arc<StreamSession>,
    ) -> Result<Arc<StreamSession>> {
        let mut current = session_lock.lock().await;
        if Arc::ptr_eq(&current, old) {
            let next = api.resolve_stream(track, false).await?;
            if next.mode != "direct-drive" {
                bail!("Drive session unavailable");
            }
            *current = Arc::new(next);
        }
        Ok(current.clone())
    }

    async fn request(&self, method: Method, headers: HeaderMap) -> Result<reqwest::Response> {
        match &self.kind {
            SourceKind::Library {
                api,
                track,
                session: session_lock,
            } => {
                let mut session = session_lock.lock().await.clone();
                let request = |s: &StreamSession| {
                    let mut req = self.client.request(method.clone(), &s.url);
                    if let Some(range) = headers.get(header::RANGE) {
                        req = req.header(header::RANGE, range);
                    }
                    req
                };
                if session.mode == "proxy" {
                    return api.authenticated(request(&session)).await;
                }
                let now = SystemTime::now()
                    .duration_since(SystemTime::UNIX_EPOCH)
                    .unwrap_or_default()
                    .as_secs();
                if session.expires_at.is_some_and(|t| {
                    let seconds = if t > 10_000_000_000 { t / 1000 } else { t };
                    seconds > 0 && seconds <= now + 30
                }) {
                    session = Self::exchange(api, track, session_lock, &session).await?;
                }
                for attempt in 0..2 {
                    let token = session
                        .access_token
                        .as_ref()
                        .context("Missing Drive credentials")?;
                    let response = request(&session).bearer_auth(token).send().await?;
                    if response.status() != StatusCode::UNAUTHORIZED || attempt == 1 {
                        return Ok(response);
                    }
                    session = Self::exchange(api, track, session_lock, &session).await?;
                }
                bail!("Drive access expired")
            }
            SourceKind::YouTube { .. } => bail!("YouTube requests use chunked relay"),
        }
    }
}

fn parse_range_header(raw: Option<&str>) -> (u64, Option<u64>) {
    let Some(s) = raw.and_then(|v| v.trim().strip_prefix("bytes=")) else {
        return (0, None);
    };
    let mut parts = s.splitn(2, '-');
    let start = parts
        .next()
        .and_then(|p| p.trim().parse::<u64>().ok())
        .unwrap_or(0);
    let end = parts.next().and_then(|p| p.trim().parse::<u64>().ok());
    (start, end)
}

fn parse_content_range_total(value: Option<&axum::http::HeaderValue>) -> Option<u64> {
    value?.to_str().ok()?.split('/').nth(1)?.parse::<u64>().ok()
}

async fn fetch_yt_chunk(
    client: &Client,
    adapter: &YouTubeMusicAdapter,
    video_id: &str,
    stream_lock: &Mutex<ResolvedStream>,
    start: u64,
    end: u64,
) -> Result<reqwest::Response> {
    for attempt in 0..2 {
        let current = stream_lock.lock().await.clone();
        let mut req = client
            .get(&current.url)
            .header(header::RANGE, format!("bytes={start}-{end}"));
        for (name, value) in &current.headers {
            req = req.header(name.as_str(), value.as_str());
        }
        let response = req.send().await?;
        let status = response.status();
        let expired = matches!(status, StatusCode::UNAUTHORIZED | StatusCode::FORBIDDEN);
        if !expired || attempt == 1 {
            if !status.is_success() && status != StatusCode::PARTIAL_CONTENT {
                eprintln!(
                    "YouTube relay upstream returned {status} for {video_id} (bytes={start}-{end})"
                );
                bail!("YouTube returned {status}");
            }
            return Ok(response);
        }
        adapter.discard_audio_url(video_id);
        let fresh = adapter.audio_stream(video_id).await?;
        *stream_lock.lock().await = fresh;
    }
    bail!("YouTube stream expired")
}

async fn serve_youtube(
    source: Arc<Source>,
    method: Method,
    headers: HeaderMap,
) -> Result<Response, StatusCode> {
    let SourceKind::YouTube {
        adapter,
        video_id,
        stream: stream_lock,
    } = &source.kind
    else {
        return Err(StatusCode::INTERNAL_SERVER_ERROR);
    };

    let range_hdr = headers.get(header::RANGE).and_then(|v| v.to_str().ok());
    let has_range = range_hdr.is_some();
    let (start, req_end) = parse_range_header(range_hdr);
    let first_end = req_end
        .map(|e| e.min(start + YT_CHUNK_BYTES - 1))
        .unwrap_or(start + YT_CHUNK_BYTES - 1);

    let first = fetch_yt_chunk(
        &source.client,
        adapter,
        video_id,
        stream_lock,
        start,
        first_end,
    )
    .await
    .map_err(|e| {
        eprintln!("YouTube relay error for {video_id}: {e}");
        StatusCode::BAD_GATEWAY
    })?;

    let content_type = first.headers().get(header::CONTENT_TYPE).cloned();
    let total = parse_content_range_total(first.headers().get(header::CONTENT_RANGE));
    let final_end = match (req_end, total) {
        (Some(e), Some(t)) => Some(e.min(t.saturating_sub(1))),
        (Some(e), None) => Some(e),
        (None, Some(t)) => Some(t.saturating_sub(1)),
        (None, None) => None,
    };
    let total_len = final_end.map(|e| e.saturating_sub(start) + 1);

    let status = if has_range {
        StatusCode::PARTIAL_CONTENT
    } else {
        StatusCode::OK
    };
    let mut out = Response::builder()
        .status(status)
        .header(header::CACHE_CONTROL, "private, no-store")
        .header(header::ACCEPT_RANGES, "bytes");
    if let Some(ct) = content_type {
        out = out.header(header::CONTENT_TYPE, ct);
    }
    if let Some(len) = total_len {
        out = out.header(header::CONTENT_LENGTH, len.to_string());
    }
    if has_range {
        if let (Some(e), Some(t)) = (final_end, total) {
            out = out.header(header::CONTENT_RANGE, format!("bytes {start}-{e}/{t}"));
        }
    }

    if method == Method::HEAD {
        return out.body(Body::empty()).map_err(|_| StatusCode::BAD_GATEWAY);
    }

    let (mut writer, reader) = tokio::io::duplex(256 * 1024);
    let source_bg = source.clone();
    tokio::spawn(async move {
        let SourceKind::YouTube {
            adapter,
            video_id,
            stream: stream_lock,
        } = &source_bg.kind
        else {
            return;
        };
        let mut resp = first;
        let mut next_start = start;
        loop {
            let mut got = 0u64;
            while let Ok(Some(chunk)) = resp.chunk().await {
                got += chunk.len() as u64;
                if writer.write_all(&chunk).await.is_err() {
                    return;
                }
            }
            if got == 0 {
                break;
            }
            next_start += got;
            if let Some(e) = final_end {
                if next_start > e {
                    break;
                }
            } else {
                break;
            }
            let chunk_end = final_end
                .map(|e| e.min(next_start + YT_CHUNK_BYTES - 1))
                .unwrap_or(next_start + YT_CHUNK_BYTES - 1);
            resp = match fetch_yt_chunk(
                &source_bg.client,
                adapter,
                video_id,
                stream_lock,
                next_start,
                chunk_end,
            )
            .await
            {
                Ok(r) => r,
                Err(e) => {
                    eprintln!("YouTube relay chunk error for {video_id} at {next_start}: {e}");
                    break;
                }
            };
        }
    });

    out.body(Body::from_stream(ReaderStream::new(reader)))
        .map_err(|_| StatusCode::BAD_GATEWAY)
}

async fn serve(
    State(source): State<Arc<Source>>,
    method: Method,
    headers: HeaderMap,
) -> Result<Response, StatusCode> {
    if matches!(source.kind, SourceKind::YouTube { .. }) {
        return serve_youtube(source, method, headers).await;
    }
    let response = source.request(method, headers).await.map_err(|e| {
        eprintln!("Media relay request failed: {e}");
        StatusCode::BAD_GATEWAY
    })?;
    let mut out = Response::builder()
        .status(response.status())
        .header(header::CACHE_CONTROL, "private, no-store");
    for name in [
        header::CONTENT_TYPE,
        header::CONTENT_LENGTH,
        header::ACCEPT_RANGES,
        header::CONTENT_RANGE,
    ] {
        if let Some(value) = response.headers().get(&name) {
            out = out.header(name, value);
        }
    }
    out.body(Body::from_stream(response.bytes_stream()))
        .map_err(|_| StatusCode::BAD_GATEWAY)
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::api::Session;
    use axum::http::HeaderValue;

    #[test]
    fn drive_sessions_need_a_google_endpoint_and_a_token() {
        let mut s = StreamSession {
            url: "https://www.googleapis.com/drive/v3/files/id?alt=media".into(),
            ..Default::default()
        };
        assert!(!valid_drive_session(&s));
        s.access_token = Some("test".into());
        assert!(valid_drive_session(&s));
        for url in [
            "http://www.googleapis.com/file",
            "https://example.com/video",
            "https://drive.google.com.invalid/file",
        ] {
            s.url = url.to_owned();
            assert!(!valid_drive_session(&s));
        }
    }

    #[tokio::test]
    async fn range_is_forwarded_with_only_the_drive_credential() {
        let server = TcpListener::bind("127.0.0.1:0").await.unwrap();
        let url = format!("http://{}", server.local_addr().unwrap());
        let router = Router::new().route(
            "/file",
            get(|headers: HeaderMap| async move {
                assert_eq!(headers[header::AUTHORIZATION], "Bearer drive");
                assert_eq!(headers[header::RANGE], "bytes=2-4");
                (
                    StatusCode::PARTIAL_CONTENT,
                    [
                        (header::CONTENT_RANGE, "bytes 2-4/10"),
                        (header::ACCEPT_RANGES, "bytes"),
                        (header::SET_COOKIE, "private"),
                    ],
                    "234",
                )
            }),
        );
        let task = tokio::spawn(async move { axum::serve(server, router).await.unwrap() });
        let api = FlixisxApi::new(
            &url,
            Some(Session {
                access: "library".into(),
                refresh: None,
            }),
        );
        // Inject a loopback upstream in place of Google for this transport test.
        let source = Arc::new(Source {
            client: Client::new(),
            kind: SourceKind::Library {
                api,
                track: Arc::new(Track::default()),
                session: Mutex::new(Arc::new(StreamSession {
                    mode: "direct-drive".into(),
                    url: format!("{url}/file"),
                    access_token: Some("drive".into()),
                    expires_at: None,
                })),
            },
        });
        let mut headers = HeaderMap::new();
        headers.insert(header::RANGE, HeaderValue::from_static("bytes=2-4"));
        let out = serve(State(source), Method::GET, headers).await.unwrap();
        assert_eq!(out.status(), StatusCode::PARTIAL_CONTENT);
        assert_eq!(out.headers()[header::CONTENT_RANGE], "bytes 2-4/10");
        assert!(!out.headers().contains_key(header::SET_COOKIE));
        assert_eq!(
            axum::body::to_bytes(out.into_body(), 10).await.unwrap(),
            "234"
        );
        task.abort();
    }
}

#[cfg(test)]
#[test]
#[ignore = "Needs ffmpeg, libmpv 2 and a local IPC socket. Uses only a generated silent test pattern."]
fn embedded_video_controls() {
    use crate::{models::MediaKind, player::MpvPlayer};
    use std::{fs, process::Command, thread::sleep};
    let dir = std::env::temp_dir().join(format!("flixisx-video-{}", fastrand::u64(..)));
    fs::create_dir(&dir).unwrap();
    let subs = dir.join("captions.srt");
    fs::write(
        &subs,
        "1\n00:00:00,000 --> 00:00:11,000\nExample subtitle\n",
    )
    .unwrap();
    let file = dir.join("test.mkv");
    let status = Command::new("ffmpeg")
        .args([
            "-loglevel",
            "error",
            "-f",
            "lavfi",
            "-i",
            "color=c=red:s=320x180:d=12:r=12",
            "-f",
            "lavfi",
            "-i",
            "anullsrc=r=8000:cl=mono:d=12",
            "-i",
        ])
        .arg(&subs)
        .args([
            "-map",
            "0:v",
            "-map",
            "1:a",
            "-map",
            "1:a",
            "-map",
            "2:s",
            "-metadata:s:a:0",
            "language=eng",
            "-metadata:s:a:1",
            "language=hin",
            "-c:v",
            "mpeg4",
            "-c:a",
            "pcm_s16le",
            "-c:s",
            "srt",
        ])
        .arg(&file)
        .status()
        .unwrap();
    assert!(status.success());
    let (stop, _) = oneshot::channel();
    let relay = Relay {
        url: file.to_string_lossy().into_owned(),
        direct: true,
        youtube: false,
        _stop: stop,
    };
    let mut player = MpvPlayer::new(0.);
    player
        .play(
            &Track {
                kind: MediaKind::Video,
                ..Default::default()
            },
            relay,
            0.,
            None,
        )
        .unwrap();
    let mut painted = false;
    for _ in 0..60 {
        sleep(Duration::from_millis(50));
        player.poll();
        assert!(player.snapshot().active, "{:?}", player.snapshot());
        if let Some(frame) = player.frame([640, 360]) {
            if frame.size == [640, 360] && frame.pixels[100 * 640 + 100].r() > 210 {
                painted = true;
            }
        }
        if painted && player.snapshot().audio_tracks.len() == 2 {
            break;
        }
    }
    assert!(painted, "Expected decoded red pixels inside the app.");
    let s = player.snapshot();
    assert_eq!(s.audio_tracks.len(), 2, "{s:?}");
    assert!(!s.sub_tracks.is_empty());
    player.set_speed(1.25).unwrap();
    player.set_audio_track(s.audio_tracks[1].id);
    player.set_sub_track(Some(s.sub_tracks[0].id));
    player.toggle_pause();
    sleep(Duration::from_millis(460));
    player.poll();
    let s = player.snapshot();
    assert!(
        s.paused && s.audio_tracks[1].selected && s.sub_tracks[0].selected,
        "{s:?}"
    );
    player.set_sub_track(None);
    player.seek_absolute(5.);
    sleep(Duration::from_millis(460));
    player.poll();
    assert!(!player.snapshot().sub_tracks[0].selected);
    assert!(player.snapshot().position > 4.);
    player.add_subtitle(&subs).unwrap();
    player.toggle_pause();
    sleep(Duration::from_millis(460));
    player.poll();
    assert!(player
        .snapshot()
        .sub_tracks
        .iter()
        .any(|t| t.selected && t.label.contains("captions")));
    player.stop();
    // A returning video opens paused at the saved frame before the prompt
    // hands control back to the user.
    let (stop, _) = oneshot::channel();
    let relay = Relay {
        url: file.to_string_lossy().into_owned(),
        direct: true,
        youtube: false,
        _stop: stop,
    };
    player
        .play(
            &Track {
                kind: MediaKind::Video,
                ..Default::default()
            },
            relay,
            0.,
            Some(5.25),
        )
        .unwrap();
    for _ in 0..60 {
        sleep(Duration::from_millis(50));
        player.poll();
        if player.snapshot().duration > 0. {
            break;
        }
    }
    let paused = player.snapshot();
    assert!(paused.paused && paused.duration > 0. && (paused.position - 5.25).abs() < 0.3);
    player.continue_video(false).unwrap();
    sleep(Duration::from_millis(550));
    player.poll();
    assert!(player.snapshot().position > paused.position);
    player.toggle_pause();
    player.continue_video(true).unwrap();
    sleep(Duration::from_millis(550));
    player.poll();
    let restarted = player.snapshot();
    assert!(!restarted.paused && restarted.position < 2.);
    player.stop();
    fs::remove_file(file).unwrap();
    fs::remove_file(subs).unwrap();
    fs::remove_dir(dir).unwrap();
}
