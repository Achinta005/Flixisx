use serde::{Deserialize, Serialize};

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq, Default)]
#[serde(rename_all = "lowercase")]
pub enum MediaKind {
    #[default]
    Audio,
    Video,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct UserAccount {
    #[serde(default)]
    pub id: String,
    #[serde(default)]
    pub email: String,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct AuthResponse {
    pub token: String,
    #[serde(default)]
    pub refresh_token: Option<String>,
    #[serde(default)]
    pub user: Option<UserAccount>,
}

#[derive(Debug, Clone, Serialize, Deserialize, Default)]
pub struct Track {
    #[serde(rename = "_id")]
    pub id: String,
    #[serde(default)]
    pub title: String,
    #[serde(default)]
    pub artist: String,
    #[serde(default)]
    pub album: String,
    #[serde(default)]
    pub duration: f64,
    #[serde(rename = "folderId", default)]
    pub folder_id: String,
    #[serde(rename = "mimeType", default)]
    pub mime_type: String,
    #[serde(default)]
    pub size: u64,
    #[serde(default)]
    pub kind: MediaKind,
    #[serde(default)]
    pub source: Option<String>,
    #[serde(rename = "driveOwnedByMe", default)]
    pub drive_owned_by_me: bool,
    #[serde(rename = "youtubeVideoId", default)]
    pub youtube_video_id: Option<String>,
    #[serde(rename = "externalArtworkUrl", default)]
    pub external_artwork_url: Option<String>,
}

impl Track {
    pub fn shared(&self) -> bool {
        self.source.as_deref() == Some("shared")
    }

    pub fn is_video(&self) -> bool {
        self.kind == MediaKind::Video || self.mime_type.starts_with("video/")
    }

    pub fn is_visible_in_library(&self) -> bool {
        !self.is_video() || self.drive_owned_by_me
    }

    pub fn youtube_id(&self) -> Option<&str> {
        self.youtube_video_id
            .as_deref()
            .filter(|s| !s.is_empty())
            .or_else(|| self.id.strip_prefix("youtube:"))
    }
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct Folder {
    #[serde(rename = "_id")]
    pub id: String,
    #[serde(default)]
    pub name: String,
    #[serde(rename = "parentId", default)]
    pub parent_id: Option<String>,
    #[serde(default)]
    pub kind: Option<String>,
    #[serde(rename = "trackCount", default)]
    pub track_count: Option<u64>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct Playlist {
    #[serde(rename = "_id")]
    pub id: String,
    #[serde(default)]
    pub name: String,
    #[serde(default)]
    pub description: String,
    #[serde(rename = "trackCount", default)]
    pub track_count: u64,
    #[serde(rename = "totalDuration", default)]
    pub total_duration: f64,
}

#[derive(Debug, Clone, Serialize, Deserialize, Default)]
pub struct FavouritesData {
    #[serde(default)]
    pub songs: Vec<Track>,
    #[serde(rename = "playlistIds", default)]
    pub playlist_ids: Vec<String>,
}

#[derive(Debug, Clone, Serialize, Deserialize, Default)]
pub struct StreamSession {
    #[serde(default)]
    pub mode: String,
    #[serde(default)]
    pub url: String,
    #[serde(rename = "accessToken", default)]
    pub access_token: Option<String>,
    #[serde(rename = "expiresAt", default, deserialize_with = "optional_u64")]
    pub expires_at: Option<u64>,
}

// Drive can encode timestamps and byte counts as strings or JSON numbers.
pub(crate) fn optional_u64<'de, D: serde::Deserializer<'de>>(
    d: D,
) -> Result<Option<u64>, D::Error> {
    let value = serde_json::Value::deserialize(d)?;
    Ok(value.as_u64().or_else(|| value.as_str()?.parse().ok()))
}

#[derive(Debug, Clone, Serialize, Deserialize, Default)]
pub struct TasteArtist {
    #[serde(default)]
    pub name: String,
    #[serde(default)]
    pub score: f64,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct Listen {
    pub key: String,
    pub artist: String,
    pub seconds: f64,
    pub ratio: f64,
    pub skipped: bool,
}

#[derive(Debug, Clone, Serialize, Deserialize, Default)]
#[serde(default, rename_all = "camelCase")]
pub struct TasteControls {
    pub pinned_artists: Vec<String>,
    pub muted_artists: Vec<String>,
}

#[derive(Debug, Clone, Serialize, Deserialize, Default)]
#[serde(default, rename_all = "camelCase")]
pub struct RecentPlay {
    pub id: String,
    pub title: String,
    pub artist: String,
    pub album: Option<String>,
    pub duration: Option<f64>,
    pub source: String,
    pub youtube_video_id: Option<String>,
    pub artwork: Option<String>,
}

#[derive(Debug, Clone, Serialize, Deserialize, Default)]
#[serde(default, rename_all = "camelCase")]
pub struct UnifiedTaste {
    pub time_bucket: Option<String>,
    pub recent_plays: Vec<RecentPlay>,
    pub top_albums: Vec<TasteArtist>,
    pub top_keywords: Vec<TasteKeyword>,
    pub search_queries: Vec<String>,
    pub library_highlights: Vec<Track>,
    pub controls: TasteControls,
    pub youtube_connected: bool,
    pub total_plays: u64,
    pub top_artists: Vec<TasteArtist>,
    pub seed_queries: Vec<String>,
    pub youtube_liked: Vec<YoutubeLike>,
    pub youtube_channels: Vec<YoutubeLike>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct MediaTrackOption {
    pub id: i64,
    pub label: String,
    pub lang: Option<String>,
    pub selected: bool,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct YoutubeLike {
    pub id: String,
    pub title: String,
    #[serde(default)]
    pub artist: Option<String>,
    #[serde(default)]
    pub thumbnail: Option<String>,
    #[serde(default)]
    pub duration: Option<f64>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct TasteKeyword {
    pub keyword: String,
}

#[derive(Clone, Debug, Deserialize)]
pub struct ShareUser {
    pub id: String,
    pub name: String,
    pub handle: String,
}

#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct Directory {
    pub users: Vec<ShareUser>,
    pub next_cursor: Option<String>,
}

#[derive(Clone)]
pub struct ShareTarget {
    pub kind: &'static str,
    pub id: String,
    pub name: String,
}

impl ShareTarget {
    pub fn path(&self) -> String {
        format!("shares/{}/{}", self.kind, self.id)
    }
}

#[derive(Clone, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct Grant {
    pub user: ShareUser,
    pub role: String,
    pub source_id: String,
    pub source_name: String,
}

#[derive(Deserialize)]
pub struct AccessList {
    pub grants: Vec<Grant>,
}

#[derive(Clone, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct SharedFolder {
    #[serde(rename = "_id")]
    pub id: String,
    pub parent_id: Option<String>,
    pub name: String,
    pub owner: ShareUser,
    pub role: String,
    pub edit_roots: Vec<String>,
}

impl SharedFolder {
    pub fn can_move_to(&self, other: &Self) -> bool {
        self.id != other.id
            && self.owner.id == other.owner.id
            && self.edit_roots.iter().any(|r| other.edit_roots.contains(r))
    }
}

#[derive(Clone, Deserialize)]
pub struct SharedTrack {
    #[serde(flatten)]
    pub track: Track,
    pub role: String,
    pub owner: ShareUser,
}

#[derive(Default, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct SharedLibrary {
    pub folders: Vec<SharedFolder>,
    pub tracks: Vec<SharedTrack>,
    pub next_cursor: Option<String>,
}
