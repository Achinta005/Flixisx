mod library;
mod sharing;
pub use library::{Drive, DriveFolder, AUDIO_EXTENSIONS, VIDEO_EXTENSIONS};

use crate::models::{
    AuthResponse, FavouritesData, Folder, Playlist, StreamSession, Track, UnifiedTaste,
};
use anyhow::{anyhow, bail, Context, Result};
use reqwest::{Client, Method, RequestBuilder, Response, StatusCode};
use serde::de::DeserializeOwned;
use serde_json::{json, Value};
use std::sync::{Arc, RwLock};
use std::time::Duration;
use tokio::sync::Mutex;

#[derive(Clone, PartialEq)]
pub struct Session {
    pub access: String,
    pub refresh: Option<String>,
}

impl Session {
    fn parse(raw: &Value) -> Result<Self> {
        let session = raw
            .pointer("/data/session")
            .or_else(|| raw.get("session"))
            .unwrap_or(raw);
        let access = session
            .get("access_token")
            .or_else(|| raw.get("token"))
            .or_else(|| raw.pointer("/data/token"))
            .and_then(Value::as_str)
            .filter(|v| !v.is_empty())
            .context("The server did not return a valid session.")?
            .to_owned();
        let refresh = session
            .get("refresh_token")
            .and_then(Value::as_str)
            .filter(|v| !v.is_empty())
            .map(str::to_owned);
        Ok(Self { access, refresh })
    }
}

#[derive(Clone)]
pub struct FlixisxApi {
    client: Client,
    base_url: String,
    session: Arc<RwLock<Option<Arc<Session>>>>,
    renewal: Arc<Mutex<()>>,
}

impl FlixisxApi {
    pub fn new(server_url: &str, session: Option<Session>) -> Self {
        let client = Client::builder()
            .user_agent("FlixisxDesktop/3.0.0")
            .timeout(Duration::from_secs(30))
            .build()
            .unwrap_or_default();
        Self {
            client,
            base_url: server_url.trim_end_matches('/').to_string(),
            session: Arc::new(RwLock::new(session.map(Arc::new))),
            renewal: Arc::new(Mutex::new(())),
        }
    }

    pub fn session(&self) -> Option<Arc<Session>> {
        self.session.read().unwrap().clone()
    }

    fn current(&self) -> Result<Arc<Session>> {
        self.session().context("Please sign in again.")
    }

    fn expire(&self, rejected: &Arc<Session>) -> anyhow::Error {
        let mut guard = self.session.write().unwrap();
        if guard.as_ref().is_some_and(|v| Arc::ptr_eq(v, rejected)) {
            *guard = None;
        }
        anyhow!("Your session has expired. Please sign in again.")
    }

    pub(crate) fn endpoint(&self, path: &str) -> String {
        format!(
            "{}/api/flixisx/{}",
            self.base_url,
            path.trim_start_matches('/')
        )
    }

    // Covers, streams and library requests may all see a 401 at the same time.
    // Only the first caller should exchange the old refresh token.
    async fn renew(&self, rejected: &Arc<Session>) -> Result<Arc<Session>> {
        let _lock = self.renewal.lock().await;
        let latest = self.current()?;
        if !Arc::ptr_eq(rejected, &latest) {
            return Ok(latest);
        }
        let Some(refresh) = &latest.refresh else {
            return Err(self.expire(rejected));
        };
        let response = self
            .client
            .post(self.endpoint("auth/refresh"))
            .json(&json!({"refresh_token":refresh}))
            .send()
            .await
            .context("Cannot reach the sign-in server.")?;
        if matches!(
            response.status(),
            StatusCode::UNAUTHORIZED | StatusCode::FORBIDDEN
        ) {
            return Err(self.expire(rejected));
        }
        let raw = Self::decode(response).await?;
        let mut session = Session::parse(&raw)?;
        if session.refresh.is_none() {
            session.refresh = latest.refresh.clone();
        }
        let session = Arc::new(session);
        *self.session.write().unwrap() = Some(session.clone());
        Ok(session)
    }

    pub(crate) async fn authenticated(&self, request: RequestBuilder) -> Result<Response> {
        let session = self.current()?;
        let first = request
            .try_clone()
            .context("Invalid server URL.")?
            .bearer_auth(&session.access)
            .send()
            .await
            .context("Cannot reach the server.")?;
        if first.status() != StatusCode::UNAUTHORIZED {
            return Ok(first);
        }
        let next = self.renew(&session).await?;
        let retry = request
            .bearer_auth(&next.access)
            .send()
            .await
            .context("Cannot reach the server.")?;
        if retry.status() == StatusCode::UNAUTHORIZED {
            return Err(self.expire(&next));
        }
        Ok(retry)
    }

    async fn decode<T: DeserializeOwned>(resp: Response) -> Result<T> {
        let status = resp.status();
        if !status.is_success() {
            let body = resp.json::<Value>().await.unwrap_or_default();
            if let Some(msg) = body.get("message").and_then(Value::as_str) {
                bail!("{msg}");
            }
            if status == StatusCode::UNAUTHORIZED {
                bail!("Check your email and password.");
            }
            bail!("Server returned {status}.");
        }
        resp.json()
            .await
            .context("Failed to parse server response.")
    }

    async fn request_json<T: DeserializeOwned>(
        &self,
        method: Method,
        path: &str,
        body: Option<Value>,
    ) -> Result<T> {
        let mut req = self.client.request(method, self.endpoint(path));
        if let Some(b) = body {
            req = req.json(&b);
        }
        let resp = if path.starts_with("auth/") {
            req.send()
                .await
                .context("Cannot reach the sign-in server.")?
        } else {
            self.authenticated(req).await?
        };
        Self::decode(resp).await
    }

    pub async fn login(&self, email: &str, password: &str) -> Result<AuthResponse> {
        let raw: Value = self
            .request_json(
                Method::POST,
                "auth/login",
                Some(json!({ "email": email, "password": password })),
            )
            .await?;
        let session = Session::parse(&raw)?;
        let user = raw
            .pointer("/data/user")
            .or_else(|| raw.get("user"))
            .and_then(|u| serde_json::from_value(u.clone()).ok());
        Ok(AuthResponse {
            token: session.access,
            refresh_token: session.refresh,
            user,
        })
    }

    pub async fn register(&self, name: &str, email: &str, password: &str) -> Result<AuthResponse> {
        let _raw: serde_json::Value = self
            .request_json(
                Method::POST,
                "auth/register",
                Some(json!({ "fullName": name, "email": email, "password": password })),
            )
            .await?;
        // Match web behavior: sign in immediately after successful registration
        self.login(email, password).await
    }

    pub async fn tracks(&self) -> Result<Vec<Track>> {
        let mut tracks: Vec<Track> = self.request_json(Method::GET, "tracks", None).await?;
        tracks.retain(Track::is_visible_in_library);
        Ok(tracks)
    }

    pub async fn folders(&self) -> Result<Vec<Folder>> {
        self.request_json(Method::GET, "folders", None).await
    }

    pub async fn playlists(&self) -> Result<Vec<Playlist>> {
        self.request_json(Method::GET, "playlists", None).await
    }

    pub async fn favourites(&self) -> Result<FavouritesData> {
        let mut favourites: FavouritesData =
            self.request_json(Method::GET, "favourites", None).await?;
        favourites.songs.retain(Track::is_visible_in_library);
        Ok(favourites)
    }

    pub async fn unified_taste(&self, refresh: bool) -> Result<UnifiedTaste> {
        let path = if refresh { "taste?refresh=1" } else { "taste" };
        let mut taste: UnifiedTaste = self.request_json(Method::GET, path, None).await?;
        taste
            .library_highlights
            .retain(Track::is_visible_in_library);
        if taste.youtube_connected
            && (taste.youtube_liked.is_empty() || taste.youtube_channels.is_empty())
        {
            #[derive(serde::Deserialize)]
            struct Linked {
                #[serde(default)]
                liked: Vec<crate::models::YoutubeLike>,
                #[serde(default)]
                channels: Vec<crate::models::YoutubeLike>,
            }
            if let Ok(linked) = self
                .request_json::<Linked>(Method::GET, "youtube/taste", None)
                .await
            {
                if taste.youtube_liked.is_empty() {
                    taste.youtube_liked = linked.liked;
                }
                if taste.youtube_channels.is_empty() {
                    taste.youtube_channels = linked.channels;
                }
            }
        }
        Ok(taste)
    }

    pub async fn record_search(&self, query: &str) -> Result<()> {
        let request = self
            .client
            .post(self.endpoint("taste/search"))
            .json(&json!({"query":query}));
        self.authenticated(request).await?.error_for_status()?;
        Ok(())
    }

    pub async fn record_listen(&self, track: &Track, event: &crate::models::Listen) -> Result<()> {
        let route = if event.skipped {
            "taste/skip"
        } else {
            "taste/play"
        };
        let metadata = json!({
            "id": track.id,
            "source": if track.youtube_id().is_some() { "youtube" } else { "library" },
            "youtubeVideoId": track.youtube_id().unwrap_or_default(),
            "title": track.title,
            "artist": track.artist,
            "album": track.album,
            "artwork": track.external_artwork_url.as_deref().unwrap_or_default(),
            "duration": track.duration.round() as u64,
        });
        let mut extended = metadata.clone();
        extended["listenedSeconds"] = json!(event.seconds);
        extended["completionRatio"] = json!(event.ratio);
        let post = |payload: &Value| self.client.post(self.endpoint(route)).json(payload);
        let response = self.authenticated(post(&extended)).await?;
        // A strict Android-compatible server may reject the new fields. Never
        // retry an ambiguous response, since that could double count the play.
        if matches!(
            response.status(),
            StatusCode::BAD_REQUEST | StatusCode::UNPROCESSABLE_ENTITY
        ) {
            let legacy = if event.skipped {
                json!({"artist":track.artist,"title":track.title})
            } else {
                metadata
            };
            self.authenticated(post(&legacy))
                .await?
                .error_for_status()?;
        } else {
            response.error_for_status()?;
        }
        Ok(())
    }

    pub async fn cover(&self, id: &str) -> Result<Response> {
        let path = match id.strip_prefix("shared:") {
            Some(id) => format!("shared/tracks/{id}/cover"),
            None => format!("tracks/{id}/cover"),
        };
        self.authenticated(
            self.client
                .get(self.endpoint(&path))
                .timeout(Duration::from_secs(12)),
        )
        .await
    }

    pub async fn resolve_stream(
        &self,
        track: &Track,
        allow_video_proxy: bool,
    ) -> Result<StreamSession> {
        if track.youtube_id().is_some() {
            bail!("Open this entry in YouTube Music.");
        }
        if track.shared() {
            return Ok(StreamSession {
                mode: "proxy".into(),
                url: self.endpoint(&format!("shared/stream/{}", track.id)),
                access_token: None,
                expires_at: None,
            });
        }
        let needs_drive = track.is_video() && track.source.as_deref() != Some("cloud");
        let request = self
            .client
            .post(self.endpoint(&format!("stream/{}/session", track.id)));
        let response = self.authenticated(request).await?;
        if response.status().is_success() {
            if let Ok(session) = response.json::<StreamSession>().await {
                if session.mode == "direct-drive" && crate::relay::valid_drive_session(&session) {
                    return Ok(session);
                }
            }
        }
        if needs_drive && !allow_video_proxy {
            bail!("Direct Drive streaming is unavailable. Reconnect Drive or enable video fallback in Settings.");
        }
        Ok(StreamSession {
            mode: "proxy".to_string(),
            url: self.endpoint(&format!("stream/{}", track.id)),
            access_token: None,
            expires_at: None,
        })
    }

    pub async fn playlist_tracks(&self, id: &str) -> Result<Vec<Track>> {
        #[derive(serde::Deserialize)]
        struct Detail {
            tracks: Vec<Track>,
        }
        let mut detail: Detail = self
            .request_json(Method::GET, &format!("playlists/{id}"), None)
            .await?;
        detail.tracks.retain(Track::is_visible_in_library);
        Ok(detail.tracks)
    }

    pub async fn toggle_favourite(&self, track: &Track) -> Result<bool> {
        #[derive(serde::Deserialize)]
        struct Toggle {
            favourited: bool,
        }
        let youtube = track.youtube_id();
        let result: Toggle = self
            .request_json(
                Method::POST,
                "favourites/toggle",
                Some(json!({
                    "kind": if youtube.is_some() { "yt_song" } else { "song" },
                    "itemId": youtube.unwrap_or(&track.id),
                    "title": track.title,
                    "subtitle": track.artist,
                    "artwork": track.external_artwork_url.as_deref().unwrap_or_default(),
                    "duration": track.duration,
                })),
            )
            .await?;
        Ok(result.favourited)
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::io::{BufRead, BufReader, Read, Write};
    use std::net::TcpListener;

    // One connection per response. Never contact a configured Flixisx server in tests.
    fn mock(replies: Vec<(u16, &'static str)>) -> (String, std::thread::JoinHandle<Vec<String>>) {
        let listener = TcpListener::bind("127.0.0.1:0").unwrap();
        let url = format!("http://{}", listener.local_addr().unwrap());
        let worker = std::thread::spawn(move || {
            let mut requests = Vec::new();
            for (status, body) in replies {
                let (mut stream, _) = listener.accept().unwrap();
                let mut reader = BufReader::new(&stream);
                let mut headers = String::new();
                while !headers.ends_with("\r\n\r\n") {
                    assert!(reader.read_line(&mut headers).unwrap() > 0);
                }
                let len = headers
                    .lines()
                    .find_map(|l| l.strip_prefix("content-length: "))
                    .unwrap_or("0")
                    .parse()
                    .unwrap();
                let mut bytes = vec![0; len];
                reader.read_exact(&mut bytes).unwrap();
                requests.push(headers + std::str::from_utf8(&bytes).unwrap());
                write!(stream,"HTTP/1.1 {status} Test\r\nContent-Type: application/json\r\nContent-Length: {}\r\nConnection: close\r\n\r\n{body}",body.len()).unwrap();
            }
            requests
        });
        (url, worker)
    }

    fn test_client(base: &str, refresh: Option<&str>) -> FlixisxApi {
        FlixisxApi::new(
            base,
            Some(Session {
                access: "old".into(),
                refresh: refresh.map(str::to_owned),
            }),
        )
    }

    #[tokio::test]
    async fn library_requires_verified_ownership_for_videos() {
        let (url, requests) = mock(vec![(
            200,
            r#"[
                {"_id":"song"},
                {"_id":"owned","kind":"video","driveOwnedByMe":true},
                {"_id":"shared","kind":"video","driveOwnedByMe":false},
                {"_id":"unverified","kind":"video"}
            ]"#,
        )]);
        let tracks = test_client(&url, None).tracks().await.unwrap();
        assert_eq!(
            tracks
                .iter()
                .map(|track| track.id.as_str())
                .collect::<Vec<_>>(),
            ["song", "owned"]
        );
        requests.join().unwrap();
    }

    #[tokio::test]
    async fn creates_a_folder_under_the_selected_drive_parent() {
        let (url, requests) = mock(vec![(201, r#"{"id":"created","name":"Family videos"}"#)]);
        let folder = test_client(&url, None)
            .create_drive_folder("account", "parent", "shared", "Family videos")
            .await
            .unwrap();
        assert_eq!(
            (folder.id.as_str(), folder.name.as_str()),
            ("created", "Family videos")
        );
        let request = requests.join().unwrap().pop().unwrap();
        let (headers, body) = request.split_once("\r\n\r\n").unwrap();
        assert!(headers.starts_with("POST /api/flixisx/drive/connections/account/folders "));
        assert_eq!(
            serde_json::from_str::<Value>(body).unwrap(),
            json!({ "name": "Family videos", "parent": "parent", "location": "shared" })
        );
    }

    #[tokio::test]
    async fn sharing_uses_authenticated_routes_and_never_requests_a_drive_session() {
        use crate::models::ShareTarget;
        let (url, requests) = mock(vec![
            (
                200,
                r#"{"users":[{"id":"a","name":"Alex","handle":"fx-a"}],"nextCursor":"a"}"#,
            ),
            (200, r#"{"grants":[]}"#),
            (200, r#"{"grants":[]}"#),
            (200, r#"{"folders":[],"tracks":[],"nextCursor":"owner"}"#),
            (
                200,
                r#"{"folders":[],"tracks":[{"_id":"clip","title":"Cloud","kind":"video","source":"shared","role":"viewer","owner":{"id":"a","name":"Alex","handle":"fx-a"}}],"nextCursor":null}"#,
            ),
            (200, "{}"),
        ]);
        let api = test_client(&url, None);
        let target = ShareTarget {
            kind: "video",
            id: "clip".into(),
            name: "Cloud".into(),
        };
        let page = api.directory("A & B", "").await.unwrap();
        assert_eq!(page.users[0].handle, "fx-a");
        api.share(
            &target,
            [("a".into(), "editor".into()), ("b".into(), "viewer".into())].into(),
        )
        .await
        .unwrap();
        api.revoke(&target, "b").await.unwrap();
        let library = api.shared_library().await.unwrap().unwrap();
        let session = api
            .resolve_stream(&library.tracks[0].track, false)
            .await
            .unwrap();
        assert_eq!(session.url, format!("{url}/api/flixisx/shared/stream/clip"));
        assert_eq!(session.mode, "proxy");
        assert!(session.access_token.is_none());
        api.cover("shared:clip").await.unwrap();
        let sent = requests.join().unwrap();
        assert!(sent.iter().all(|r| r.contains("authorization: Bearer old")));
        assert!(sent[0].contains("/users?search=A+%26+B&cursor="));
        assert!(sent[1].starts_with("PUT /api/flixisx/shares/video/clip/recipients "));
        assert!(sent[1].contains("editor") && sent[1].contains("viewer"));
        assert!(sent[2].starts_with("DELETE /api/flixisx/shares/video/clip/recipients/b "));
        assert!(sent[4].contains("shared-with-me?cursor=owner"));
        assert!(sent[5].contains("/shared/tracks/clip/cover"));
    }

    #[tokio::test]
    async fn sign_in_and_renew_session() {
        let (url, requests) = mock(vec![
            (
                200,
                r#"{"data":{"session":{"access_token":"old","refresh_token":"one"}}}"#,
            ),
            (401, "{}"),
            (
                200,
                r#"{"data":{"session":{"access_token":"new","refresh_token":"two"}}}"#,
            ),
            (200, "[]"),
        ]);
        let auth = FlixisxApi::new(&url, None)
            .login("demo@example.com", "test")
            .await
            .unwrap();
        let api = FlixisxApi::new(
            &url,
            Some(Session {
                access: auth.token,
                refresh: auth.refresh_token,
            }),
        );
        assert!(api.tracks().await.unwrap().is_empty());
        let session = api.session().unwrap();
        assert_eq!(session.access, "new");
        assert_eq!(session.refresh.as_deref(), Some("two"));
        let sent = requests.join().unwrap();
        assert!(sent[1].contains("Bearer old"));
        assert!(sent[2].starts_with("POST /api/flixisx/auth/refresh "));
        assert!(!sent[2].contains("Bearer"));
        assert!(sent[2].ends_with(r#"{"refresh_token":"one"}"#));
        assert!(sent[3].contains("Bearer new"));
    }

    #[tokio::test]
    async fn stale_sessions_stop_requests() {
        for (refresh, replies) in [
            (None, vec![(401, "{}")]),
            (Some("one"), vec![(401, "{}"), (403, "{}")]),
            (
                Some("one"),
                vec![
                    (401, "{}"),
                    (200, r#"{"data":{"session":{"access_token":"new"}}}"#),
                    (401, "{}"),
                ],
            ),
        ] {
            let (url, worker) = mock(replies);
            let api = test_client(&url, refresh);
            assert!(api.tracks().await.is_err());
            assert!(api.session().is_none());
            assert!(api.folders().await.is_err());
            worker.join().unwrap();
        }
    }

    #[tokio::test]
    async fn temporary_failure_does_not_clear_credentials() {
        let (url, worker) = mock(vec![(401, "{}"), (503, "{}")]);
        let api = test_client(&url, Some("one"));
        assert!(api.tracks().await.is_err());
        assert_eq!(api.session().unwrap().refresh.as_deref(), Some("one"));
        worker.join().unwrap();
    }

    #[tokio::test]
    async fn simultaneous_requests_share_a_renewal() {
        let (url, worker) = mock(vec![(
            200,
            r#"{"data":{"session":{"access_token":"new"}}}"#,
        )]);
        let api = test_client(&url, Some("one"));
        let old = api.session().unwrap();
        let (a, b) = tokio::join!(api.renew(&old), api.renew(&old));
        assert_eq!(a.unwrap().access, "new");
        assert_eq!(b.unwrap().refresh.as_deref(), Some("one"));
        assert_eq!(worker.join().unwrap().len(), 1);
    }

    #[tokio::test]
    async fn playlist_tracks_can_be_favourited() {
        let (url, worker) = mock(vec![
            (200, r#"{"tracks":[{"_id":"abc","title":"Test"}]}"#),
            (200, r#"{"favourited":true}"#),
        ]);
        let api = test_client(&url, None);
        let list = api.playlist_tracks("mix").await.unwrap();
        assert!(api.toggle_favourite(&list[0]).await.unwrap());
        let sent = worker.join().unwrap();
        assert!(sent[0].starts_with("GET /api/flixisx/playlists/mix "));
        assert!(sent[1].starts_with("POST /api/flixisx/favourites/toggle "));
        assert!(sent[1].contains(r#""itemId":"abc""#));
    }

    #[tokio::test]
    async fn folder_and_playlist_edits_use_the_clients_contract() {
        let (url, worker) = mock(vec![
            (200, r#"{"_id":"child","name":"Acoustic"}"#),
            (204, ""),
            (200, r#"{"_id":"mix","name":"New mix"}"#),
            (204, ""),
            (200, "{}"),
            (204, ""),
        ]);
        let api = test_client(&url, None);
        let folder = api
            .create_folder(" Acoustic ", Some("parent"))
            .await
            .unwrap();
        api.delete_folder(&folder.id).await.unwrap();
        let playlist = api.create_playlist("New mix").await.unwrap();
        let song = Arc::new(Track {
            id: "a".into(),
            ..Default::default()
        });
        let catalog = Arc::new(Track {
            id: "youtube:abcdefghijk".into(),
            title: "Demo".into(),
            ..Default::default()
        });
        api.add_to_playlist(&playlist.id, &[song, catalog.clone()])
            .await
            .unwrap();
        api.remove_from_playlist(&playlist.id, &catalog)
            .await
            .unwrap();
        let sent = worker.join().unwrap();
        assert!(sent[0].contains(r#""parentId":"parent""#));
        assert!(sent[1].starts_with("DELETE /api/flixisx/folders/child "));
        assert!(sent[2].contains(r#""name":"New mix""#));
        assert!(sent[3].contains(r#""trackIds":["a"]"#));
        assert!(sent[4].contains(r#""videoId":"abcdefghijk""#));
        assert!(sent[5].starts_with("DELETE /api/flixisx/playlists/mix/youtube/abcdefghijk "));
    }

    #[tokio::test]
    async fn video_categories_and_omissions_use_library_routes() {
        let (url, worker) = mock(vec![
            (
                201,
                r#"{"_id":"nested","name":"Indie","parentId":"cinema","kind":"video"}"#,
            ),
            (200, "{}"),
            (200, "{}"),
            (200, "{}"),
        ]);
        let api = test_client(&url, None);
        let folder = api
            .create_video_category(" Indie ", Some("cinema"))
            .await
            .unwrap();
        assert_eq!(folder.id, "nested");
        api.categorize_video("movie", Some(&folder.id))
            .await
            .unwrap();
        api.categorize_video("movie", None).await.unwrap();
        api.omit_video("movie").await.unwrap();
        let sent = worker.join().unwrap();
        assert!(sent[0].starts_with("POST /api/flixisx/folders "));
        for pair in [
            r#""parentId":"cinema""#,
            r#""kind":"video""#,
            r#""name":"Indie""#,
        ] {
            assert!(sent[0].contains(pair));
        }
        assert!(sent[1].starts_with("PATCH /api/flixisx/videos/movie/category "));
        assert!(sent[1].contains(r#""folderId":"nested""#));
        assert!(sent[2].contains(r#""folderId":null"#));
        assert!(sent[3].starts_with("PUT /api/flixisx/videos/movie/omit "));
    }

    #[tokio::test]
    async fn video_upload_starts_a_drive_session_and_never_falls_back_to_audio() {
        let (url, worker) = mock(vec![(404, r#"{"message":"No video sessions"}"#)]);
        let api = test_client(&url, None);
        let path = std::env::temp_dir().join(format!("upload-test-{}.MKV", fastrand::u64(..)));
        tokio::fs::write(&path, [1, 2, 3]).await.unwrap();
        let result = api
            .upload_video("drive-1", "videos", Some("cinema"), &path, |_, _| {})
            .await;
        tokio::fs::remove_file(path).await.unwrap();
        assert_eq!(result.unwrap_err().to_string(), "No video sessions");
        let sent = worker.join().unwrap();
        assert!(sent[0].starts_with("POST /api/flixisx/drive/upload/session "));
        let body: Value = serde_json::from_str(sent[0].split_once("\r\n\r\n").unwrap().1).unwrap();
        assert_eq!(body["connectionId"], "drive-1");
        assert_eq!(body["driveFolderId"], "videos");
        assert_eq!(body["categoryId"], "cinema");
        assert_eq!(body["mimeType"], "video/x-matroska");
        assert_eq!(body["size"], 3);
        assert!(body.get("folderId").is_none());
    }

    #[tokio::test]
    async fn legacy_upload_reopens_file_after_token_renewal() {
        let (url, worker) = mock(vec![
            (404, "{}"),
            (401, "{}"),
            (200, r#"{"data":{"session":{"access_token":"new"}}}"#),
            (204, ""),
        ]);
        let api = test_client(&url, Some("refresh"));
        let path = std::env::temp_dir().join(format!("upload-test-{}.flac", fastrand::u64(..)));
        std::fs::write(&path, "test-payload").unwrap();
        let result = api.upload_song("my-folder", &path, |_, _| {}).await;
        std::fs::remove_file(&path).unwrap();
        result.unwrap();
        let sent = worker.join().unwrap();
        assert!(sent[0].contains(r#""mimeType":"audio/flac""#));
        assert!(sent[3].contains("Bearer new"));
        assert!(sent[3].contains("name=\"folderId\"\r\n\r\nmy-folder"));
        assert!(sent[3].contains("name=\"file\""));
        assert!(sent[3].contains("test-payload"));
    }

    #[tokio::test]
    async fn drive_video_never_silently_proxies() {
        let (url, worker) = mock(vec![
            (404, "{}"),
            (404, "{}"),
            (
                200,
                r#"{"mode":"direct-drive","url":"https://www.googleapis.com/drive/v3/files/abc?alt=media","accessToken":"drive","expiresAt":"1980000000000"}"#,
            ),
        ]);
        let api = test_client(&url, None);
        let mut track = Track {
            id: "abc".into(),
            source: Some("drive".into()),
            kind: crate::models::MediaKind::Video,
            ..Default::default()
        };
        assert!(api.resolve_stream(&track, false).await.is_err());
        assert_eq!(
            api.resolve_stream(&track, true).await.unwrap().mode,
            "proxy"
        );
        let session = api.resolve_stream(&track, false).await.unwrap();
        assert_eq!(session.mode, "direct-drive");
        assert_eq!(session.expires_at, Some(1980000000000));
        track.youtube_video_id = Some("abcdefghijk".into());
        assert!(api.resolve_stream(&track, true).await.is_err());
        assert_eq!(worker.join().unwrap().len(), 3);
    }

    #[tokio::test]
    async fn taste_sync_uses_web_routes_and_linked_account_fallback() {
        let (url, worker) = mock(vec![
            (
                200,
                r#"{"youtubeConnected":true,"recentPlays":[{"id":"a","title":"Example"}],"seedQueries":["Evening"]}"#,
            ),
            (
                200,
                r#"{"liked":[{"id":"11111111111","title":"Song"}],"channels":[{"id":"channel","title":"Artist"}]}"#,
            ),
            (200, "{}"),
            (200, "{}"),
        ]);
        let api = test_client(&url, None);
        let taste = api.unified_taste(false).await.unwrap();
        assert_eq!(taste.recent_plays[0].id, "a");
        assert_eq!(taste.youtube_liked.len(), 1);
        assert_eq!(taste.youtube_channels[0].title, "Artist");
        api.record_search("Acoustic songs").await.unwrap();
        api.record_listen(
            &Track {
                id: "a".into(),
                title: "Example".into(),
                ..Default::default()
            },
            &crate::models::Listen {
                key: "a".into(),
                artist: String::new(),
                seconds: 45.,
                ratio: 0.5,
                skipped: false,
            },
        )
        .await
        .unwrap();
        let sent = worker.join().unwrap();
        assert!(sent[0].starts_with("GET /api/flixisx/taste "));
        assert!(sent[1].starts_with("GET /api/flixisx/youtube/taste "));
        assert!(sent[2].starts_with("POST /api/flixisx/taste/search "));
        assert!(sent[2].ends_with(r#"{"query":"Acoustic songs"}"#));
        assert!(sent[3].starts_with("POST /api/flixisx/taste/play "));
        assert!(sent[3].contains(r#""source":"library""#));
        assert!(sent.iter().all(|r| r.contains("Bearer old")));
    }

    #[tokio::test]
    async fn youtube_listens_and_skips_keep_track_length_separate_from_time_heard() {
        let (url, worker) = mock(vec![(200, "{}"), (422, "{}"), (200, "{}")]);
        let api = test_client(&url, None);
        let song = Track {
            id: "youtube:123456789ab".into(),
            title: "River".into(),
            artist: "Reed".into(),
            duration: 200.,
            ..Default::default()
        };
        let mut event = crate::models::Listen {
            key: "r".into(),
            artist: song.artist.clone(),
            seconds: 180.5,
            ratio: 0.9025,
            skipped: false,
        };
        api.record_listen(&song, &event).await.unwrap();
        event.skipped = true;
        event.seconds = 6.;
        event.ratio = 0.03;
        api.record_listen(&song, &event).await.unwrap();
        let sent = worker.join().unwrap();
        assert!(sent[0].starts_with("POST /api/flixisx/taste/play "));
        let json = |i: usize| {
            serde_json::from_str::<Value>(sent[i].split_once("\r\n\r\n").unwrap().1).unwrap()
        };
        assert_eq!(json(0)["source"], "youtube");
        assert_eq!(json(0)["youtubeVideoId"], "123456789ab");
        assert_eq!(json(0)["duration"], 200);
        assert_eq!(json(0)["listenedSeconds"], 180.5);
        assert!(sent[1..]
            .iter()
            .all(|r| r.starts_with("POST /api/flixisx/taste/skip ")));
        assert_eq!(json(1)["completionRatio"], 0.03);
        assert_eq!(json(2), json!({"title":"River","artist":"Reed"}));
    }

    #[tokio::test]
    async fn settings_use_the_mobile_account_and_drive_routes() {
        let (url, worker) = mock(vec![
            (200, r#"{"connected":true,"email":"account@example.org"}"#),
            (
                200,
                r#"[{"id":"d","email":"drive@example.org","quota":{"usage":1200,"limit":"10000"},"videos":12}]"#,
            ),
            (
                200,
                r#"[{"id":"root","name":"My Drive"},{"id":"shared","name":"Shared Drive"}]"#,
            ),
            (200, r#"[{"id":"a","name":"Archive"}]"#),
            (204, ""),
            (204, ""),
            (204, ""),
        ]);
        let api = test_client(&url, None);
        assert_eq!(
            api.youtube_account().await.unwrap().unwrap(),
            "account@example.org"
        );
        let drives = api.drives().await.unwrap();
        assert_eq!(drives[0].videos, 12);
        assert_eq!(drives[0].quota.as_ref().unwrap().limit, Some(10000));
        let locations = api.drive_locations("d").await.unwrap();
        assert_eq!(locations[1].id, "shared");
        let folders = api
            .drive_folders("d", "shared", Some("shared"))
            .await
            .unwrap();
        assert_eq!(folders[0].id, "a");
        api.sync_drive("d").await.unwrap();
        api.disconnect_drive("d").await.unwrap();
        api.disconnect_youtube().await.unwrap();
        let sent = worker.join().unwrap();
        for (req, route) in sent.iter().zip([
            "GET /api/flixisx/youtube/status ",
            "GET /api/flixisx/drive/connections ",
            "GET /api/flixisx/drive/connections/d/locations ",
            "GET /api/flixisx/drive/connections/d/folders?parent=shared&location=shared ",
            "POST /api/flixisx/drive/connections/d/sync ",
            "DELETE /api/flixisx/drive/connections/d ",
            "DELETE /api/flixisx/youtube/link ",
        ]) {
            assert!(req.starts_with(route));
        }
    }
}
