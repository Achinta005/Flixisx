use super::*;
use reqwest::{
    multipart::{Form, Part},
    Body, Url,
};
use std::path::Path;
use tokio::{
    fs::File,
    io::{AsyncReadExt, AsyncSeekExt},
};
use tokio_util::io::ReaderStream;

pub const AUDIO_EXTENSIONS: &[&str] = &[
    "mp3", "flac", "m4a", "aac", "wav", "ogg", "opus", "aif", "aiff", "alac", "wma", "webm",
];

pub const VIDEO_EXTENSIONS: &[&str] = &[
    "mp4", "m4v", "mkv", "webm", "mov", "avi", "wmv", "mpeg", "mpg", "ts", "m2ts", "flv", "3gp",
];

fn video_type(path: &Path) -> Result<&'static str> {
    let extension = path
        .extension()
        .and_then(|x| x.to_str())
        .unwrap_or("")
        .to_ascii_lowercase();
    Ok(match extension.as_str() {
        "mp4" | "m4v" => "video/mp4",
        "mkv" => "video/x-matroska",
        "webm" => "video/webm",
        "mov" => "video/quicktime",
        "avi" => "video/x-msvideo",
        "wmv" => "video/x-ms-wmv",
        "mpeg" | "mpg" => "video/mpeg",
        "ts" | "m2ts" => "video/mp2t",
        "flv" => "video/x-flv",
        "3gp" => "video/3gpp",
        _ => bail!("Choose a supported video file."),
    })
}

#[derive(Clone, Debug)]
pub struct VideoRoot {
    pub connection_id: String,
    pub id: String,
    pub account: String,
    pub name: String,
}

#[derive(Clone, Debug, serde::Serialize, serde::Deserialize)]
pub struct DriveFolder {
    pub id: String,
    #[serde(default)]
    pub name: String,
}

#[derive(Clone, serde::Deserialize)]
pub struct Quota {
    #[serde(default, deserialize_with = "crate::models::optional_u64")]
    pub usage: Option<u64>,
    #[serde(default, deserialize_with = "crate::models::optional_u64")]
    pub limit: Option<u64>,
}

#[derive(Clone, serde::Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct Drive {
    pub id: String,
    pub email: Option<String>,
    pub name: Option<String>,
    pub roots: Option<Vec<DriveFolder>>,
    pub quota: Option<Quota>,
    pub last_sync: Option<Value>,
    #[serde(default)]
    pub videos: u64,
    #[serde(default)]
    pub syncing: bool,
    #[serde(default)]
    pub can_upload: bool,
    #[serde(default)]
    pub needs_reconnect: bool,
}

impl Drive {
    pub fn label(&self) -> &str {
        self.email
            .as_deref()
            .filter(|s| !s.is_empty())
            .or(self.name.as_deref())
            .unwrap_or("Google Drive")
    }
}

#[derive(Clone, Copy)]
enum UploadTarget<'a> {
    Audio(&'a str),
    Video(&'a VideoRoot, &'a str),
}

fn audio_type(path: &Path) -> Result<&'static str> {
    Ok(
        match path
            .extension()
            .and_then(|x| x.to_str())
            .unwrap_or("")
            .to_ascii_lowercase()
            .as_str()
        {
            "mp3" => "audio/mpeg",
            "flac" => "audio/flac",
            "m4a" | "alac" => "audio/mp4",
            "wav" => "audio/wav",
            "aac" => "audio/aac",
            "ogg" | "opus" => "audio/ogg",
            "aif" | "aiff" => "audio/aiff",
            "wma" => "audio/x-ms-wma",
            "webm" => "audio/webm",
            _ => bail!("Choose a supported audio file."),
        },
    )
}

fn resource_id(id: &str) -> Result<&str> {
    if id.is_empty()
        || !id
            .bytes()
            .all(|b| b.is_ascii_alphanumeric() || b"_-".contains(&b))
    {
        bail!("Invalid library item identifier.");
    }
    Ok(id)
}

async fn success(response: Response) -> Result<()> {
    if !response.status().is_success() {
        FlixisxApi::decode::<Value>(response).await?;
    }
    Ok(())
}

#[derive(serde::Deserialize)]
#[serde(rename_all = "camelCase")]
struct UploadGrant {
    url: Url,
    file_id: String,
    track_id: String,
    connection_id: Option<String>,
}

impl UploadGrant {
    fn valid(&self) -> bool {
        self.url.scheme() == "https"
            && matches!(
                self.url.host_str(),
                Some("www.googleapis.com" | "content.googleapis.com")
            )
            && self.url.port_or_known_default() == Some(443)
            && self.url.username().is_empty()
            && self.url.password().is_none()
            && self.url.path() == "/upload/drive/v3/files"
            && self
                .url
                .query_pairs()
                .any(|(k, v)| k == "upload_id" && !v.is_empty())
    }
}

impl FlixisxApi {
    pub async fn create_folder(&self, name: &str, parent: Option<&str>) -> Result<Folder> {
        let mut body = json!({"name": name.trim()});
        if let Some(id) = parent {
            body["parentId"] = json!(id);
        }
        self.request_json(Method::POST, "folders", Some(body)).await
    }

    pub async fn delete_folder(&self, id: &str) -> Result<()> {
        let path = format!("folders/{}", resource_id(id)?);
        success(
            self.authenticated(self.client.delete(self.endpoint(&path)))
                .await?,
        )
        .await
    }

    pub async fn create_playlist(&self, name: &str) -> Result<Playlist> {
        self.request_json(
            Method::POST,
            "playlists",
            Some(json!({"name":name.trim(),"description":""})),
        )
        .await
    }

    pub async fn add_to_playlist(&self, id: &str, items: &[Arc<Track>]) -> Result<()> {
        let path = format!("playlists/{}", resource_id(id)?);
        let mut ids = Vec::new();
        let mut catalog = Vec::new();
        for item in items {
            if let Some(video) = item.youtube_id() {
                catalog.push(json!({"videoId":video,"title":item.title,"artist":item.artist,
                    "thumbnail":item.external_artwork_url.as_deref().unwrap_or_default(),"duration":item.duration}));
            } else {
                ids.push(&item.id);
            }
        }
        if !ids.is_empty() {
            let request = self
                .client
                .post(self.endpoint(&format!("{path}/tracks")))
                .json(&json!({"trackIds":ids}));
            success(self.authenticated(request).await?).await?;
        }
        if !catalog.is_empty() {
            let request = self
                .client
                .post(self.endpoint(&format!("{path}/youtube")))
                .json(&json!({"items":catalog}));
            success(self.authenticated(request).await?).await?;
        }
        Ok(())
    }

    pub async fn remove_from_playlist(&self, playlist: &str, track: &Track) -> Result<()> {
        let (kind, id) = match track.youtube_id() {
            Some(id) => ("youtube", id),
            None => ("tracks", track.id.as_str()),
        };
        let path = format!(
            "playlists/{}/{kind}/{}",
            resource_id(playlist)?,
            resource_id(id)?
        );
        success(
            self.authenticated(self.client.delete(self.endpoint(&path)))
                .await?,
        )
        .await
    }

    pub async fn video_roots(&self) -> Result<Vec<VideoRoot>> {
        let drives = self.drives().await?;
        let mut roots = Vec::new();
        for drive in drives
            .into_iter()
            .filter(|d| d.can_upload && !d.needs_reconnect)
        {
            let account = drive.label().to_owned();
            for root in drive.roots.unwrap_or_default() {
                roots.push(VideoRoot {
                    connection_id: drive.id.clone(),
                    id: root.id,
                    account: account.clone(),
                    name: root.name,
                });
            }
        }
        if roots.is_empty() {
            bail!("Connect Google Drive, allow uploads and select a video destination in your Flixisx Drive settings.");
        }
        Ok(roots)
    }

    pub async fn drives(&self) -> Result<Vec<Drive>> {
        self.request_json(Method::GET, "drive/connections", None)
            .await
    }

    pub async fn drive_folders(&self, connection: &str, parent: &str) -> Result<Vec<DriveFolder>> {
        let path = format!("drive/connections/{}/folders", resource_id(connection)?);
        let req = self
            .client
            .get(self.endpoint(&path))
            .query(&[("parent", parent)]);
        Self::decode(self.authenticated(req).await?).await
    }

    pub async fn set_drive_roots(&self, connection: &str, roots: &[DriveFolder]) -> Result<()> {
        let path = format!("drive/connections/{}/roots", resource_id(connection)?);
        let req = self
            .client
            .put(self.endpoint(&path))
            .json(&json!({"roots":roots}));
        success(self.authenticated(req).await?).await
    }

    pub async fn sync_drive(&self, connection: &str) -> Result<()> {
        let path = format!("drive/connections/{}/sync", resource_id(connection)?);
        let req = self
            .client
            .post(self.endpoint(&path))
            .timeout(Duration::from_secs(180));
        success(self.authenticated(req).await?).await
    }

    pub async fn disconnect_drive(&self, connection: &str) -> Result<()> {
        let path = format!("drive/connections/{}", resource_id(connection)?);
        let req = self.client.delete(self.endpoint(&path));
        success(self.authenticated(req).await?).await
    }

    pub async fn youtube_account(&self) -> Result<Option<String>> {
        let data: Value = self
            .request_json(Method::GET, "youtube/status", None)
            .await?;
        Ok((data["connected"] == true).then(|| {
            data["email"]
                .as_str()
                .filter(|v| !v.is_empty())
                .or_else(|| data["name"].as_str())
                .unwrap_or("YouTube")
                .to_string()
        }))
    }

    pub async fn disconnect_youtube(&self) -> Result<()> {
        let req = self.client.delete(self.endpoint("youtube/link"));
        success(self.authenticated(req).await?).await
    }

    pub async fn video_categories(&self, root: &VideoRoot) -> Result<Vec<String>> {
        let folders = self.drive_folders(&root.connection_id, &root.id).await?;
        let mut names: Vec<_> = folders.into_iter().map(|f| f.name).collect();
        names.sort_by_key(|s| s.to_lowercase());
        names.dedup();
        Ok(names)
    }

    pub async fn create_video_category(&self, root: &VideoRoot, name: &str) -> Result<()> {
        let path = format!(
            "drive/connections/{}/categories",
            resource_id(&root.connection_id)?
        );
        let req = self
            .client
            .post(self.endpoint(&path))
            .json(&json!({"rootId":root.id,"name":name.trim()}));
        success(self.authenticated(req).await?).await
    }

    pub async fn rename_track(&self, track: &Track, title: &str) -> Result<()> {
        let path = format!("tracks/{}", resource_id(&track.id)?);
        let req = self.client.patch(self.endpoint(&path)).json(&json!({
            "title":title.trim(), "artist":track.artist, "album":track.album
        }));
        success(self.authenticated(req).await?).await
    }

    pub async fn move_track(&self, id: &str, folder: &str) -> Result<()> {
        let path = format!("tracks/{}/move", resource_id(id)?);
        let req = self
            .client
            .patch(self.endpoint(&path))
            .json(&json!({"targetFolderId":resource_id(folder)?}));
        success(self.authenticated(req).await?).await
    }

    pub async fn delete_track(&self, id: &str) -> Result<()> {
        let path = format!("tracks/{}", resource_id(id)?);
        success(
            self.authenticated(self.client.delete(self.endpoint(&path)))
                .await?,
        )
        .await
    }

    pub async fn upload_song(
        &self,
        folder: &str,
        path: &Path,
        progress: impl Fn(u64, u64),
    ) -> Result<()> {
        self.upload_file(UploadTarget::Audio(folder), path, progress)
            .await
    }

    pub async fn upload_video(
        &self,
        root: &VideoRoot,
        category: &str,
        path: &Path,
        progress: impl Fn(u64, u64),
    ) -> Result<()> {
        self.upload_file(UploadTarget::Video(root, category), path, progress)
            .await
    }

    async fn upload_file(
        &self,
        target: UploadTarget<'_>,
        path: &Path,
        progress: impl Fn(u64, u64),
    ) -> Result<()> {
        let mime = match target {
            UploadTarget::Audio(_) => audio_type(path)?,
            UploadTarget::Video(..) => video_type(path)?,
        };
        let name = path
            .file_name()
            .and_then(|s| s.to_str())
            .context("Invalid file name")?;
        let mut file = File::open(path)
            .await
            .context("Cannot open the selected file.")?;
        let metadata = file.metadata().await?;
        let size = metadata.len();
        if !metadata.is_file() || size == 0 {
            bail!("Choose a non-empty file.");
        }
        let (prefix, body) = match target {
            UploadTarget::Video(root, category) => (
                "drive/upload",
                json!({
                    "connectionId":root.connection_id,"rootId":root.id,"category":category.trim(),
                    "name":name,"mimeType":mime,"size":size
                }),
            ),
            UploadTarget::Audio(folder) => (
                "upload",
                json!({"folderId":folder,"name":name,"mimeType":mime,"size":size}),
            ),
        };
        let request = self
            .client
            .post(self.endpoint(&format!("{prefix}/session")))
            .json(&body);
        let response = self.authenticated(request).await?;
        // The legacy multipart endpoint only accepts music.
        if let UploadTarget::Audio(folder) = target {
            if matches!(
                response.status(),
                StatusCode::NOT_FOUND | StatusCode::METHOD_NOT_ALLOWED
            ) {
                return self.upload_form(folder, path, name, mime, size).await;
            }
        }
        let grant: UploadGrant = Self::decode(response).await?;
        if !grant.valid() {
            bail!("Invalid Drive upload destination.");
        }
        send_ranges(&mut file, &grant.url, mime, size, progress).await?;
        let mut body = json!({"fileId":grant.file_id,"trackId":grant.track_id});
        if let Some(connection) = grant.connection_id {
            body["connectionId"] = json!(connection);
        }
        success(
            self.authenticated(
                self.client
                    .post(self.endpoint(&format!("{prefix}/complete")))
                    .json(&body),
            )
            .await?,
        )
        .await
    }

    // Streaming bodies cannot be cloned. Reopen only on a confirmed auth rejection.
    async fn upload_form(
        &self,
        folder: &str,
        path: &Path,
        name: &str,
        mime: &str,
        size: u64,
    ) -> Result<()> {
        let mut session = self.current()?;
        for attempt in 0..2 {
            let file = File::open(path).await?;
            let body = Body::wrap_stream(ReaderStream::new(file.take(size)));
            let part = Part::stream_with_length(body, size)
                .file_name(name.to_owned())
                .mime_str(mime)?;
            let form = Form::new()
                .text("folderId", folder.to_owned())
                .part("file", part);
            let response = self
                .client
                .post(self.endpoint("upload"))
                .bearer_auth(&session.access)
                .timeout(Duration::from_secs(1800))
                .multipart(form)
                .send()
                .await
                .context("Audio upload failed.")?;
            if response.status() != StatusCode::UNAUTHORIZED {
                return success(response).await;
            }
            if attempt == 1 {
                return Err(self.expire(&session));
            }
            session = self.renew(&session).await?;
        }
        unreachable!()
    }
}

async fn send_ranges(
    file: &mut File,
    url: &Url,
    mime: &str,
    size: u64,
    progress: impl Fn(u64, u64),
) -> Result<()> {
    let client = Client::builder()
        .redirect(reqwest::redirect::Policy::none())
        .timeout(Duration::from_secs(180))
        .build()?;
    let mut offset = 0;
    while offset < size {
        let end = size.min(offset + 4 * 1024 * 1024);
        let mut bytes = vec![0; (end - offset) as usize];
        file.seek(std::io::SeekFrom::Start(offset)).await?;
        file.read_exact(&mut bytes)
            .await
            .context("The selected file changed during upload.")?;
        let reply = client
            .put(url.clone())
            .header("Content-Type", mime)
            .header(
                "Content-Range",
                format!("bytes {offset}-{}/{size}", end - 1),
            )
            .body(bytes)
            .send()
            .await
            .context("Could not send file to Drive.")?;
        match reply.status().as_u16() {
            200 | 201 if end == size => offset = size,
            308 => {
                offset = reply
                    .headers()
                    .get("Range")
                    .and_then(|v| v.to_str().ok())
                    .and_then(|s| s.strip_prefix("bytes=0-"))
                    .and_then(|s| s.parse::<u64>().ok())
                    .filter(|&n| n >= offset && n < end && n < size - 1)
                    .context("Drive did not confirm the upload range.")?
                    + 1;
            }
            status => bail!("Drive rejected the upload (HTTP {status})."),
        }
        progress(offset, size);
    }
    Ok(())
}

#[cfg(test)]
mod tests {
    use super::*;
    use axum::{
        body::Bytes,
        extract::DefaultBodyLimit,
        http::{header, HeaderMap},
        routing::put,
        Router,
    };

    #[test]
    fn upload_grants_must_point_to_a_drive_upload_session() {
        let mut grant: UploadGrant = serde_json::from_value(json!({
            "url":"https://www.googleapis.com/upload/drive/v3/files?upload_id=test",
            "fileId":"file","trackId":"track"
        }))
        .unwrap();
        assert!(grant.valid());
        for invalid in [
            "https://example.com/upload/drive/v3/files?upload_id=test",
            "https://www.googleapis.com/upload/drive/v3/files",
            "http://www.googleapis.com/upload/drive/v3/files?upload_id=test",
        ] {
            grant.url = Url::parse(invalid).unwrap();
            assert!(!grant.valid());
        }
    }

    #[tokio::test]
    async fn direct_upload_resumes_from_acknowledged_byte_without_library_token() {
        let listener = tokio::net::TcpListener::bind("127.0.0.1:0").await.unwrap();
        let url = Url::parse(&format!("http://{}/upload", listener.local_addr().unwrap())).unwrap();
        let router = Router::new()
            .route(
                "/upload",
                put(|headers: HeaderMap, bytes: Bytes| async move {
                    assert!(!headers.contains_key(header::AUTHORIZATION));
                    assert_eq!(headers[header::CONTENT_TYPE], "audio/flac");
                    match headers[header::CONTENT_RANGE].to_str().unwrap() {
                        "bytes 0-4194303/4194305" => {
                            assert_eq!(bytes.len(), 4194304);
                            (
                                StatusCode::PERMANENT_REDIRECT,
                                [(header::RANGE, "bytes=0-3932159")],
                            )
                        }
                        "bytes 3932160-4194304/4194305" => {
                            assert_eq!(bytes.len(), 262145);
                            assert_eq!(bytes.last(), Some(&42));
                            (StatusCode::OK, [(header::RANGE, "bytes=0-4194304")])
                        }
                        range => panic!("Unexpected range {range}"),
                    }
                }),
            )
            .layer(DefaultBodyLimit::max(4194304));
        let worker = tokio::spawn(async move { axum::serve(listener, router).await.unwrap() });
        let path = std::env::temp_dir().join(format!("flixisx-upload-{}", fastrand::u64(..)));
        let mut data = vec![0; 4194305];
        data[4194304] = 42;
        tokio::fs::write(&path, &data).await.unwrap();
        let mut file = File::open(&path).await.unwrap();
        let sent = std::cell::RefCell::new(Vec::new());
        let result = send_ranges(&mut file, &url, "audio/flac", data.len() as u64, |n, _| {
            sent.borrow_mut().push(n)
        })
        .await;
        drop(file);
        tokio::fs::remove_file(path).await.unwrap();
        worker.abort();
        result.unwrap();
        assert_eq!(sent.into_inner(), [3932160, 4194305]);
    }
}
