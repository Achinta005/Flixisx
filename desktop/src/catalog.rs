use crate::models::{Track, UnifiedTaste};
use anyhow::{Context, Result};
use reqwest::Client;
use serde::Deserialize;
use serde_json::{json, Value};
use std::{sync::Arc, time::Duration};

const INNERTUBE_CLIENT_VERSION: &str = "1.20250101.01.00";
const INNERTUBE_SEARCH_URL: &str = "https://music.youtube.com/youtubei/v1/search?prettyPrint=false";
const INNERTUBE_BROWSE_URL: &str = "https://music.youtube.com/youtubei/v1/browse?prettyPrint=false";

#[derive(Clone, Copy, Default, Debug, Deserialize, PartialEq, Eq, Hash)]
#[serde(rename_all = "lowercase")]
pub enum Kind {
    #[default]
    Song,
    Album,
    Artist,
    Playlist,
    Channel,
}

impl Kind {
    pub const TYPES: [Self; 4] = [Self::Song, Self::Album, Self::Artist, Self::Playlist];
    pub fn label(self) -> &'static str {
        match self {
            Self::Song => "Songs",
            Self::Album => "Albums",
            Self::Artist => "Artists",
            Self::Playlist => "Playlists",
            Self::Channel => "Channels",
        }
    }
    #[cfg(test)]
    fn key(self) -> &'static str {
        match self {
            Self::Song => "song",
            Self::Album => "album",
            Self::Artist => "artist",
            Self::Playlist => "playlist",
            Self::Channel => "channel",
        }
    }

    fn search_params(self) -> &'static str {
        match self {
            Self::Song => "EgWKAQIIAWoKEAkQBRAKEAMQBA%3D%3D",
            Self::Album => "EgWKAQIYAWoKEAkQBRAKEAMQBA%3D%3D",
            Self::Artist => "EgWKAQIgAWoKEAkQBRAKEAMQBA%3D%3D",
            Self::Playlist => "EgWKAQIoAWoKEAkQBRAKEAMQBA%3D%3D",
            Self::Channel => "EgWKAQIgAWoKEAkQBRAKEAMQBA%3D%3D",
        }
    }
}

#[derive(Clone, Debug, Deserialize)]
pub struct Collection {
    pub id: String,
    pub title: String,
    pub kind: Kind,
    pub subtitle: Option<String>,
    pub art: Option<String>,
}

#[derive(Default, Debug, Deserialize)]
pub struct Page {
    #[serde(default)]
    pub title: String,
    #[serde(deserialize_with = "items")]
    pub tracks: Vec<Arc<Track>>,
    pub collections: Vec<Collection>,
}

fn items<'de, D: serde::Deserializer<'de>>(d: D) -> Result<Vec<Arc<Track>>, D::Error> {
    Ok(Vec::<Track>::deserialize(d)?
        .into_iter()
        .map(Arc::new)
        .collect())
}

impl Page {
    pub fn linked(taste: &UnifiedTaste, kind: Kind) -> Self {
        let mut page = Self::default();
        if kind == Kind::Song {
            page.title = "Liked on YouTube".into();
            page.tracks = taste
                .youtube_liked
                .iter()
                .map(|s| {
                    Arc::new(Track {
                        id: format!("youtube:{}", s.id),
                        youtube_video_id: Some(s.id.clone()),
                        title: s.title.clone(),
                        artist: s.artist.clone().unwrap_or_default(),
                        album: "YouTube Music".into(),
                        duration: s.duration.unwrap_or_default(),
                        external_artwork_url: s.thumbnail.clone(),
                        ..Default::default()
                    })
                })
                .collect();
        } else if kind == Kind::Channel {
            page.title = "Subscriptions".into();
            page.collections = taste
                .youtube_channels
                .iter()
                .map(|s| Collection {
                    id: s.id.clone(),
                    title: s.title.clone(),
                    kind: Kind::Channel,
                    subtitle: Some("Subscribed".into()),
                    art: s.thumbnail.clone(),
                })
                .collect();
        }
        page
    }
}

#[derive(Clone, Debug, PartialEq, Eq, Hash)]
pub enum Lookup {
    Search(Kind, String),
    Browse(Kind, String),
}

fn valid_youtube_id(id: &str) -> bool {
    id.len() == 11
        && id
            .bytes()
            .all(|b| b.is_ascii_alphanumeric() || b"_-".contains(&b))
}

fn innertube_context() -> Value {
    json!({
        "client": {
            "clientName": "WEB_REMIX",
            "clientVersion": INNERTUBE_CLIENT_VERSION,
            "hl": "en",
            "gl": "US"
        }
    })
}

fn join_runs(value: Option<&Value>) -> String {
    value
        .and_then(|v| v.get("runs"))
        .and_then(Value::as_array)
        .map(|runs| {
            runs.iter()
                .filter_map(|r| r.get("text").and_then(Value::as_str))
                .collect::<String>()
        })
        .unwrap_or_default()
        .trim()
        .to_owned()
}

fn sharper_art(url: &str) -> String {
    if url.contains("googleusercontent.com") || url.contains("ggpht.com") {
        if let Some(pos) = url.rfind('=') {
            let suffix = &url[pos + 1..];
            if suffix.starts_with('w') || suffix.starts_with('s') || suffix.starts_with('h') {
                return format!("{}=w544-h544-l90-rj", &url[..pos]);
            }
        }
    }
    url.to_owned()
}

fn best_thumbnail(value: &Value) -> Option<String> {
    let thumbs = value
        .pointer("/thumbnail/musicThumbnailRenderer/thumbnail/thumbnails")
        .or_else(|| value.pointer("/thumbnail/thumbnails"))
        .and_then(Value::as_array)?;
    thumbs
        .iter()
        .rev()
        .filter_map(|t| t.get("url").and_then(Value::as_str))
        .find(|u| u.starts_with("https://"))
        .map(sharper_art)
}

fn parse_duration(text: &str) -> f64 {
    let mut total = 0.0;
    for part in text.trim().split(':') {
        let Ok(n) = part.trim().parse::<f64>() else {
            return 0.0;
        };
        total = total * 60.0 + n;
    }
    total
}

fn parse_flex_text(renderer: &Value, index: usize) -> String {
    renderer
        .get("flexColumns")
        .and_then(Value::as_array)
        .and_then(|cols| cols.get(index))
        .and_then(|col| col.pointer("/musicResponsiveListItemFlexColumnRenderer/text"))
        .map(|t| join_runs(Some(t)))
        .unwrap_or_default()
}

fn page_type(endpoint: &Value) -> Option<&str> {
    endpoint
        .pointer("/browseEndpointContextSupportedConfigs/browseEndpointContextMusicConfig/pageType")
        .and_then(Value::as_str)
}

fn parse_artist_duration(renderer: &Value, subtitle: &str) -> (String, f64) {
    // A music subtitle can also contain a release title, year and play count.
    // Use linked credits where available, then the first plain-text credit.
    let runs = renderer
        .pointer("/flexColumns/1/musicResponsiveListItemFlexColumnRenderer/text/runs")
        .or_else(|| renderer.pointer("/subtitle/runs"))
        .and_then(Value::as_array);
    let mut credits = Vec::new();
    for run in runs.into_iter().flatten() {
        let Some(endpoint) = run.pointer("/navigationEndpoint/browseEndpoint") else {
            continue;
        };
        if page_type(endpoint) == Some("MUSIC_PAGE_TYPE_ARTIST") {
            if let Some(name) = run.get("text").and_then(Value::as_str) {
                credits.push(name.trim());
            }
        }
    }
    let mut duration = 0.;
    for part in subtitle.split('•').map(str::trim) {
        if part.contains(':') && part.bytes().all(|b| b.is_ascii_digit() || b == b':') {
            duration = parse_duration(part);
        } else if credits.is_empty()
            && !matches!(
                part,
                "" | "Song" | "Video" | "Single" | "EP" | "Album" | "Playlist" | "Artist"
            )
            && !part.ends_with(" plays")
            && !part.ends_with(" views")
        {
            credits.push(part);
        }
    }
    (credits.join(", "), duration)
}

fn extract_video_id(renderer: &Value) -> Option<String> {
    renderer
        .pointer("/playlistItemData/videoId")
        .or_else(|| renderer.pointer("/navigationEndpoint/watchEndpoint/videoId"))
        .or_else(|| {
            renderer.pointer("/overlay/musicItemThumbnailOverlayRenderer/content/musicPlayButtonRenderer/playNavigationEndpoint/watchEndpoint/videoId")
        })
        .or_else(|| {
            renderer
                .get("flexColumns")
                .and_then(Value::as_array)
                .and_then(|cols| cols.first())
                .and_then(|c| {
                    c.pointer("/musicResponsiveListItemFlexColumnRenderer/text/runs/0/navigationEndpoint/watchEndpoint/videoId")
                })
        })
        .and_then(Value::as_str)
        .filter(|id| valid_youtube_id(id))
        .map(str::to_owned)
}

fn collection_target(renderer: &Value, fallback: Kind) -> Option<(String, Kind)> {
    let endpoint = renderer
        .pointer("/navigationEndpoint/browseEndpoint")
        .or_else(|| renderer.pointer("/title/runs/0/navigationEndpoint/browseEndpoint"))
        .or_else(|| renderer.pointer("/flexColumns/0/musicResponsiveListItemFlexColumnRenderer/text/runs/0/navigationEndpoint/browseEndpoint"))
        .or_else(|| renderer.pointer("/overlay/musicItemThumbnailOverlayRenderer/content/musicPlayButtonRenderer/playNavigationEndpoint/browseEndpoint"))?;
    let id = endpoint
        .get("browseId")?
        .as_str()
        .filter(|id| !id.is_empty())?;
    // Ordinary user channels share the UC prefix with artist pages. Prefer
    // the music page type and only fall back to the artist-filtered search.
    let kind = match page_type(endpoint) {
        Some("MUSIC_PAGE_TYPE_ARTIST") => Kind::Artist,
        Some("MUSIC_PAGE_TYPE_USER_CHANNEL" | "MUSIC_PAGE_TYPE_CHANNEL") => Kind::Channel,
        Some("MUSIC_PAGE_TYPE_ALBUM") => Kind::Album,
        Some("MUSIC_PAGE_TYPE_PLAYLIST") => Kind::Playlist,
        _ if id.starts_with("MPRE") => Kind::Album,
        _ if id.starts_with("VL") || id.starts_with("PL") => Kind::Playlist,
        None if id.starts_with("UC") && fallback == Kind::Artist => Kind::Artist,
        _ if id.starts_with("UC") => Kind::Channel,
        _ if fallback == Kind::Artist => return None,
        _ => fallback,
    };
    Some((id.to_owned(), kind))
}

fn push_list_item(
    renderer: &Value,
    fallback_kind: Kind,
    page: &mut Page,
    seen: &mut std::collections::HashSet<String>,
) {
    let title = parse_flex_text(renderer, 0);
    if title.is_empty() {
        return;
    }
    let subtitle = parse_flex_text(renderer, 1);
    let art = best_thumbnail(renderer);

    if let Some(video_id) = extract_video_id(renderer) {
        if matches!(fallback_kind, Kind::Song) && seen.insert(format!("yt:{video_id}")) {
            let (artist, duration) = parse_artist_duration(renderer, &subtitle);
            page.tracks.push(Arc::new(Track {
                id: format!("youtube:{video_id}"),
                youtube_video_id: Some(video_id),
                title,
                artist,
                album: if page.title.is_empty() {
                    "YouTube Music".into()
                } else {
                    page.title.clone()
                },
                duration,
                external_artwork_url: art,
                ..Default::default()
            }));
        }
        return;
    }

    if let Some((browse_id, kind)) = collection_target(renderer, fallback_kind) {
        if seen.insert(format!("col:{browse_id}")) {
            page.collections.push(Collection {
                id: browse_id,
                title,
                kind,
                subtitle: (!subtitle.is_empty()).then_some(subtitle),
                art,
            });
        }
    }
}

fn push_two_row_item(
    renderer: &Value,
    fallback_kind: Kind,
    page: &mut Page,
    seen: &mut std::collections::HashSet<String>,
) {
    let title = join_runs(renderer.get("title"));
    if title.is_empty() {
        return;
    }
    let subtitle = join_runs(renderer.get("subtitle"));
    let art = best_thumbnail(renderer);

    if let Some((browse_id, kind)) = collection_target(renderer, fallback_kind) {
        if seen.insert(format!("col:{browse_id}")) {
            page.collections.push(Collection {
                id: browse_id,
                title,
                kind,
                subtitle: (!subtitle.is_empty()).then_some(subtitle),
                art,
            });
        }
    } else if let Some(video_id) = renderer
        .pointer("/navigationEndpoint/watchEndpoint/videoId")
        .and_then(Value::as_str)
        .filter(|id| valid_youtube_id(id))
    {
        if seen.insert(format!("yt:{video_id}")) {
            let (artist, duration) = parse_artist_duration(renderer, &subtitle);
            page.tracks.push(Arc::new(Track {
                id: format!("youtube:{video_id}"),
                youtube_video_id: Some(video_id.to_owned()),
                title,
                artist,
                album: "YouTube Music".into(),
                duration,
                external_artwork_url: art,
                ..Default::default()
            }));
        }
    }
}

fn collect_renderers(
    node: &Value,
    fallback_kind: Kind,
    page: &mut Page,
    seen: &mut std::collections::HashSet<String>,
) {
    match node {
        Value::Object(map) => {
            if let Some(item) = map.get("musicResponsiveListItemRenderer") {
                push_list_item(item, fallback_kind, page, seen);
                return;
            }
            if let Some(item) = map.get("musicTwoRowItemRenderer") {
                push_two_row_item(item, fallback_kind, page, seen);
                return;
            }
            for v in map.values() {
                collect_renderers(v, fallback_kind, page, seen);
            }
        }
        Value::Array(arr) => {
            for v in arr {
                collect_renderers(v, fallback_kind, page, seen);
            }
        }
        _ => {}
    }
}

fn extract_header_title(root: &Value) -> String {
    for path in [
        "/header/musicDetailHeaderRenderer/title",
        "/header/musicImmersiveHeaderRenderer/title",
        "/header/musicResponsiveHeaderRenderer/title",
        "/contents/twoColumnBrowseResultsRenderer/tabs/0/tabRenderer/content/sectionListRenderer/contents/0/musicResponsiveHeaderRenderer/title",
    ] {
        let title = join_runs(root.pointer(path));
        if !title.is_empty() {
            return title;
        }
    }
    String::new()
}

fn parse_innertube_page(root: &Value, fallback_kind: Kind) -> Page {
    let mut page = Page {
        title: extract_header_title(root),
        ..Default::default()
    };
    let mut seen = std::collections::HashSet::new();
    collect_renderers(root, fallback_kind, &mut page, &mut seen);
    page
}

impl Lookup {
    #[cfg(test)]
    fn url(&self, endpoint: &str) -> Result<reqwest::Url> {
        let (kind, param, value) = match self {
            Self::Search(kind, q) => (kind, "q", q),
            Self::Browse(kind, id) => (kind, "id", id),
        };
        let mut url = reqwest::Url::parse(endpoint)?;
        url.query_pairs_mut()
            .append_pair("kind", kind.key())
            .append_pair(param, value.trim());
        Ok(url)
    }

    pub async fn fetch(self) -> Result<Page> {
        // Optional external catalog override if the user explicitly sets FLIXISX_CATALOG_URL.
        if let Ok(endpoint) = std::env::var("FLIXISX_CATALOG_URL") {
            let (kind, param, value) = match &self {
                Self::Search(kind, q) => (kind, "q", q),
                Self::Browse(kind, id) => (kind, "id", id),
            };
            let mut url = reqwest::Url::parse(&endpoint)?;
            url.query_pairs_mut()
                .append_pair(
                    "kind",
                    match kind {
                        Kind::Song => "song",
                        Kind::Album => "album",
                        Kind::Artist => "artist",
                        Kind::Playlist => "playlist",
                        Kind::Channel => "channel",
                    },
                )
                .append_pair(param, value.trim());
            let mut page: Page = Client::new()
                .get(url)
                .timeout(Duration::from_secs(20))
                .send()
                .await
                .context("Configured FLIXISX_CATALOG_URL is unreachable.")?
                .error_for_status()
                .context("YouTube Music lookup failed.")?
                .json()
                .await
                .context("Invalid catalog response.")?;
            page.tracks
                .retain(|t| t.youtube_id().is_some_and(valid_youtube_id));
            return Ok(page);
        }

        // Default: query YouTube Music's public InnerTube endpoint directly (no web/ server needed).
        let client = Client::builder()
            .user_agent("Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36")
            .timeout(Duration::from_secs(20))
            .build()?;

        let (url, body, fallback_kind) = match &self {
            Self::Search(kind, query) => (
                INNERTUBE_SEARCH_URL,
                json!({
                    "context": innertube_context(),
                    "query": query.trim(),
                    "params": kind.search_params(),
                }),
                *kind,
            ),
            Self::Browse(kind, id) => {
                let browse_id = if *kind == Kind::Playlist && !id.starts_with("VL") {
                    format!("VL{id}")
                } else {
                    id.clone()
                };
                (
                    INNERTUBE_BROWSE_URL,
                    json!({
                        "context": innertube_context(),
                        "browseId": browse_id,
                    }),
                    Kind::Song,
                )
            }
        };

        let root: Value = client
            .post(url)
            .header("Origin", "https://music.youtube.com")
            .header("Referer", "https://music.youtube.com/")
            .json(&body)
            .send()
            .await
            .context("Could not reach YouTube Music catalog.")?
            .error_for_status()
            .context("YouTube Music catalog request failed.")?
            .json()
            .await
            .context("Invalid YouTube Music catalog response.")?;

        Ok(parse_innertube_page(&root, fallback_kind))
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn parameters_preserve_query_and_collection_identity() {
        let base = "http://localhost:3000/api/youtube";
        for kind in Kind::TYPES {
            let url = Lookup::Search(kind, "A & B + hits".into())
                .url(base)
                .unwrap();
            let args = url.query_pairs().collect::<Vec<_>>();
            assert_eq!(args.len(), 2);
            assert_eq!(args[0].1, kind.key());
            assert_eq!(args[1].1, "A & B + hits");
        }
        let url = Lookup::Browse(Kind::Album, "MPREb_example".into())
            .url(base)
            .unwrap();
        assert_eq!(url.query(), Some("kind=album&id=MPREb_example"));
    }

    #[test]
    fn linked_likes_and_subscriptions_are_browsable() {
        let taste: UnifiedTaste = serde_json::from_value(serde_json::json!({
            "youtubeLiked":[{"id":"abcdefghijk","title":"Example"}],
            "youtubeChannels":[{"id":"example-channel","title":"Studio"}]
        }))
        .unwrap();
        assert_eq!(
            Page::linked(&taste, Kind::Song).tracks[0].youtube_id(),
            Some("abcdefghijk")
        );
        assert!(Page::linked(&taste, Kind::Artist).collections.is_empty());
        assert_eq!(
            Page::linked(&taste, Kind::Channel).collections[0].kind,
            Kind::Channel
        );
    }

    #[test]
    fn channel_ids_alone_do_not_override_the_music_page_type() {
        for (page_type, expected) in [
            ("MUSIC_PAGE_TYPE_USER_CHANNEL", Kind::Channel),
            ("MUSIC_PAGE_TYPE_ARTIST", Kind::Artist),
        ] {
            let renderer = json!({
                "navigationEndpoint": {"browseEndpoint": {
                    "browseId": "UCexample",
                    "browseEndpointContextSupportedConfigs": {
                        "browseEndpointContextMusicConfig": { "pageType":page_type }
                    }
                }}
            });
            assert_eq!(
                collection_target(&renderer, Kind::Artist).unwrap().1,
                expected
            );
        }
    }

    #[test]
    fn artist_credits_exclude_the_album_and_play_count() {
        let credit = |name: &str| {
            json!({
                "text":name,
                "navigationEndpoint":{"browseEndpoint":{"browseEndpointContextSupportedConfigs":{
                    "browseEndpointContextMusicConfig":{"pageType":"MUSIC_PAGE_TYPE_ARTIST"}
                }}}
            })
        };
        let item = json!({"subtitle":{"runs":[credit("Lee"),credit("Mae"),{"text":"Album"}]}});
        let subtitle = "Song • Lee & Mae • Album Name • 12M plays • 3:17";
        assert_eq!(
            parse_artist_duration(&item, subtitle),
            ("Lee, Mae".into(), 197.)
        );
        assert_eq!(
            parse_artist_duration(&Value::Null, subtitle),
            ("Lee & Mae".into(), 197.)
        );
    }

    #[test]
    fn parses_innertube_album_and_song_items() {
        let sample = json!({
            "contents": {
                "items": [
                    {
                        "musicResponsiveListItemRenderer": {
                            "navigationEndpoint": {
                                "browseEndpoint": { "browseId": "MPREb_test123" }
                            },
                            "flexColumns": [
                                { "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": [{ "text": "Test Album" }] } } },
                                { "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": [{ "text": "Album • Singer • 2024" }] } } }
                            ],
                            "thumbnail": { "musicThumbnailRenderer": { "thumbnail": { "thumbnails": [
                                { "url": "https://lh3.googleusercontent.com/abc=w120-h120-l90-rj" }
                            ] } } }
                        }
                    },
                    {
                        "musicResponsiveListItemRenderer": {
                            "playlistItemData": { "videoId": "fYKipzYTnZ0" },
                            "flexColumns": [
                                { "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": [{ "text": "Song One" }] } } },
                                { "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": [{ "text": "Singer • 3:17" }] } } }
                            ]
                        }
                    }
                ]
            }
        });
        let album_page = parse_innertube_page(&sample, Kind::Album);
        assert_eq!(album_page.collections.len(), 1);
        assert_eq!(album_page.collections[0].id, "MPREb_test123");
        assert_eq!(album_page.collections[0].kind, Kind::Album);
        assert_eq!(
            album_page.collections[0].art.as_deref(),
            Some("https://lh3.googleusercontent.com/abc=w544-h544-l90-rj")
        );
        let song_page = parse_innertube_page(&sample, Kind::Song);
        assert_eq!(song_page.tracks.len(), 1);
        assert_eq!(song_page.tracks[0].youtube_id(), Some("fYKipzYTnZ0"));
        assert_eq!(song_page.tracks[0].duration, 197.0);
    }
}
