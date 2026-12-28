mod auth;
mod chrome;
mod collection;
mod controls;
mod copies;
mod discover;
mod forms;
mod listening;
mod manage;
mod movie;
mod music;
mod offline;
mod playback;
mod queue;
mod settings;
mod sharing;
mod startup;
mod tabs;
mod taste;
mod uploads;
mod window;

use crate::api::{FlixisxApi, Session};
use crate::assets::{
    brand, cover_tint, draw_cover_image, paint_equalizer, Art, BundledAssets, CoverCache, Icon,
};
use crate::catalog::{Kind, Lookup, Page};
use crate::config::AppConfig;
use crate::models::{FavouritesData, Folder, Playlist, Track, UnifiedTaste};
use crate::player::MpvPlayer;
use crate::relay::Relay;
use crate::theme::*;
use controls::*;
use discover::Discovery;
use egui::{
    pos2, vec2, Align, Align2, Button, CentralPanel, Color32, FontId, Frame, Layout, Margin,
    Painter, Pos2, Rect, Response, RichText, ScrollArea, Sense, SidePanel, Stroke, StrokeKind,
    TextEdit, TopBottomPanel, Ui, UiBuilder, Vec2,
};
use manage::{Change, EditResult, Editor};
use music::LibraryView;
use std::path::PathBuf;
use std::sync::{
    mpsc::{self, Receiver, Sender},
    Arc,
};
use std::time::{Duration, Instant, SystemTime};
use tokio::runtime::Handle;

// The library, filtered results, and playback queue share the same metadata.
type Item = Arc<Track>;

#[derive(Clone, Copy, PartialEq, Eq)]
enum Drawer {
    Queue,
    Tracks,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash)]
enum AppMode {
    Music,
    Movies,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash)]
enum NavTab {
    Home,
    Library,
    Playlists,
    Manage,
    Shared,
    Favourites,
    Settings,
}

enum AppEvent {
    AuthOk {
        session: Session,
        email: String,
    },
    AuthErr(String),
    SettingsSaved(Result<String, String>),
    LibraryLoaded {
        tracks: Vec<Track>,
        folders: Option<Vec<Folder>>,
        playlists: Option<Vec<Playlist>>,
        favourites: Option<FavouritesData>,
        taste: Option<Box<UnifiedTaste>>,
    },
    LibraryErr(String),
    Stream {
        request: u64,
        session_epoch: u64,
        occurrence_id: Option<u64>,
        display: Item,
        media: Item,
        result: Result<Relay, String>,
    },
    Favourite(Item, Result<bool, String>),
    Catalog(u64, Result<Page, String>),
    SmartQueue {
        epoch: u64,
        candidates: Vec<Item>,
    },
    Files(AppMode, Vec<PathBuf>),
    Subtitle(u64, Option<PathBuf>),
    Written(Result<EditResult, String>),
    Upload(uploads::UploadEvent),
    Playlist(String, Result<Vec<Track>, String>),
}

pub struct FlixisxApp {
    rt: Handle,
    tx: Sender<AppEvent>,
    rx: Receiver<AppEvent>,
    assets: BundledAssets,
    corners: Option<window::CornerMask>,
    covers: CoverCache,
    started_at: Instant,
    slide: usize,
    playlist: Option<Playlist>,
    playlist_items: Option<Vec<Item>>,
    pending_favourites: std::collections::HashSet<String>,
    stream_request: u64,
    session_epoch: u64,
    listening: Option<listening::Listening>,
    last_report: Option<tokio::task::JoinHandle<()>>,
    deferred_listens: std::collections::VecDeque<(Item, crate::models::Listen)>,
    resolving: bool,
    resolving_target: Option<(Item, Item, Option<u64>)>, // (display, media, occurrence_id)
    unmute_volume: f32,
    mpv_available: bool,
    server_input: String,
    config: AppConfig,
    api: FlixisxApi,
    youtube: crate::youtube::YouTubeMusicAdapter,
    player: MpvPlayer,
    movie: movie::Screen,
    video_history: movie::VideoHistory,

    // Auth form
    email_input: String,
    password_input: String,
    name_input: String,
    auth_elapsed: f32,
    auth_signup: bool,
    auth_show_pass: bool,
    auth_keep_signed_in: bool,
    auth_busy: bool,
    auth_error: Option<String>,

    // App state
    mode: AppMode,
    tab: NavTab,
    transition: chrome::PageTransition,
    startup: Option<startup::Startup>,
    settings: settings::Settings,
    offline: offline::Offline,
    library_offline: bool,
    cached_library: bool,
    silent_sync: bool,
    next_sync: Option<Instant>,
    discovery: Discovery,
    copies: copies::LibraryCopies,
    library_view: LibraryView,
    group: Option<String>,
    sharing: sharing::Sharing,
    editor: Option<Editor>,
    write_job: Option<tokio::task::JoinHandle<()>>,
    upload: Option<uploads::Upload>,
    notice: Option<(String, Instant)>,
    refresh_queued: bool,
    search: String,
    selected_folder: Option<String>,
    loading: bool,
    status_toast: Option<String>,

    // Data
    tracks: Vec<Item>,
    folders: Vec<Folder>,
    playlists: Vec<Playlist>,
    favourites: Vec<Item>,
    taste: Option<UnifiedTaste>,

    // Playback
    queue: queue::MusicQueue,
    current_track: Option<Item>,
    drawer: Option<Drawer>,
    now_playing: bool,
}

impl FlixisxApp {
    pub fn new(cc: &eframe::CreationContext<'_>, rt: Handle) -> Self {
        let mut app = Self::with_config(&cc.egui_ctx, rt, AppConfig::load());
        app.startup = Some(Default::default());
        if let Some(gl) = &cc.gl {
            match window::CornerMask::new(gl) {
                Ok(mask) => app.corners = Some(mask),
                Err(err) => eprintln!("Using square window corners: {err}"),
            }
        }
        if let Some(path) = AppConfig::path() {
            app.video_history =
                movie::VideoHistory::load(path.with_file_name("video-progress.json"));
        }
        app
    }

    fn with_config(ctx: &egui::Context, rt: Handle, config: AppConfig) -> Self {
        let assets = BundledAssets::load(ctx);
        let covers = CoverCache::new();

        let session = config.token.clone().map(|access| Session {
            access,
            refresh: config.refresh_token.clone(),
        });
        let api = FlixisxApi::new(&config.server_url, session);
        let player = MpvPlayer::new(config.volume);
        let (tx, rx) = mpsc::channel();
        let mode = if config.last_mode == "movies" {
            AppMode::Movies
        } else {
            AppMode::Music
        };

        let mut app = Self {
            rt,
            tx,
            rx,
            assets,
            corners: None,
            covers,
            started_at: Instant::now(),
            slide: 0,
            playlist: None,
            playlist_items: None,
            pending_favourites: Default::default(),
            stream_request: 0,
            session_epoch: 0,
            listening: None,
            last_report: None,
            deferred_listens: Default::default(),
            resolving: false,
            resolving_target: None,
            unmute_volume: 0.75,
            mpv_available: MpvPlayer::is_mpv_available(),
            email_input: config.email.clone().unwrap_or_default(),
            password_input: String::new(),
            name_input: String::new(),
            auth_elapsed: 0.,
            auth_signup: false,
            auth_show_pass: false,
            auth_keep_signed_in: true,
            auth_busy: false,
            auth_error: None,
            mode,
            tab: NavTab::Home,
            transition: Default::default(),
            startup: None,
            settings: Default::default(),
            offline: Default::default(),
            library_offline: false,
            cached_library: false,
            silent_sync: false,
            next_sync: None,
            discovery: Default::default(),
            copies: Default::default(),
            library_view: Default::default(),
            group: None,
            sharing: Default::default(),
            editor: None,
            write_job: None,
            upload: None,
            notice: None,
            refresh_queued: false,
            search: String::new(),
            selected_folder: None,
            loading: false,
            status_toast: None,
            tracks: Vec::new(),
            folders: Vec::new(),
            playlists: Vec::new(),
            favourites: Vec::new(),
            taste: None,
            queue: Default::default(),
            current_track: None,
            drawer: None,
            now_playing: false,
            server_input: config.server_url.clone(),
            config,
            api,
            youtube: crate::youtube::YouTubeMusicAdapter::new(),
            player,
            movie: Default::default(),
            video_history: Default::default(),
        };

        if app.config.token.is_some() {
            app.offline = offline::Offline::load(&app.config);
            app.restore_session();
            app.refresh_library();
        }
        app
    }

    fn restore_session(&mut self) {
        let Some(saved) = self.config.last_session.clone() else {
            return;
        };
        if saved.queue.is_empty() {
            return;
        }
        let items: Vec<Item> = saved.queue.into_iter().map(Arc::new).collect();
        self.queue.replace(items);
        if let (Some(label), Some(seed)) = (saved.context_label, saved.context_seed) {
            self.queue.set_context(queue::QueueContext {
                label,
                seed_query: seed,
                source_label: saved.context_source.unwrap_or_default(),
            });
        }
        let idx = saved
            .active_index
            .filter(|&i| i < self.queue.entries().len())
            .unwrap_or(0);
        if let Some(entry) = self.queue.set_active(idx) {
            self.current_track = Some(entry.item);
        }
    }

    fn persist_session(&mut self) {
        if self.config.token.is_none()
            || self.queue.is_empty()
            || self.queue.entries().iter().any(|e| e.item.shared())
            || self.current_track.as_ref().is_some_and(|t| t.is_video())
        {
            return;
        }
        const MAX_SAVED: usize = 50;
        let entries = self.queue.entries();
        let active = self.queue.active_index();
        let start = active
            .map(|i| i.saturating_sub(15))
            .unwrap_or(0)
            .min(entries.len().saturating_sub(MAX_SAVED));
        let end = (start + MAX_SAVED).min(entries.len());
        let queue_tracks: Vec<Track> = entries[start..end]
            .iter()
            .map(|e| (*e.item).clone())
            .collect();
        let active_index = active.map(|i| i.saturating_sub(start));
        let ctx = self.queue.context();
        let position = self.player.snapshot().position;
        self.config.last_session = Some(crate::config::LastSession {
            queue: queue_tracks,
            active_index,
            position,
            context_label: ctx.map(|c| c.label.clone()),
            context_seed: ctx.map(|c| c.seed_query.clone()),
            context_source: ctx.map(|c| c.source_label.clone()),
        });
        self.save_config();
    }

    fn save_config(&self) {
        let mut config = self.config.clone();
        if !self.auth_keep_signed_in {
            config.token = None;
            config.refresh_token = None;
            config.library_links.clear();
            config.listens.clear();
        }
        if let Err(e) = config.save() {
            eprintln!("Could not save desktop settings: {e}");
        }
    }

    fn poll_library(&mut self, now: Instant) {
        if self.config.token.is_none() || self.loading || !self.pending_favourites.is_empty() {
            return;
        }
        if self.refresh_queued {
            self.refresh_library();
        } else if self.next_sync.is_some_and(|at| now >= at)
            && self.write_job.is_none()
            && !self.settings.busy
        {
            self.refresh_library();
            self.silent_sync = true;
        }
    }

    fn refresh_library(&mut self) {
        if self.loading || !self.pending_favourites.is_empty() {
            self.refresh_queued = true;
            return;
        }
        self.refresh_queued = false;
        self.refresh_shares();
        self.loading = true;
        self.silent_sync = false;
        let api = self.api.clone();
        let tx = self.tx.clone();
        self.rt.spawn(async move {
            // Start independent requests together. A failed tracks request immediately
            // releases the startup screen, even if optional services are slow.
            let result = tokio::try_join!(api.tracks(), async {
                Ok(tokio::join!(
                    api.folders(),
                    api.playlists(),
                    api.favourites(),
                    tokio::time::timeout(Duration::from_secs(10), api.unified_taste(false))
                ))
            });
            let (tracks, (folders, playlists, favourites, taste)) = match result {
                Ok(library) => library,
                Err(e) => {
                    let _ = tx.send(AppEvent::LibraryErr(e.to_string()));
                    return;
                }
            };
            let _ = tx.send(AppEvent::LibraryLoaded {
                tracks,
                folders: folders.ok(),
                playlists: playlists.ok(),
                favourites: favourites.ok(),
                taste: taste.ok().and_then(Result::ok).map(Box::new),
            });
        });
    }

    // A session can be renewed or invalidated by any of the API workers.
    fn sync_session(&mut self) {
        if self.config.token.is_none() {
            return;
        }
        let Some(session) = self.api.session() else {
            self.sign_out();
            self.auth_error =
                Some("Your session expired. Sign in again to open your library.".into());
            return;
        };
        if self.config.token.as_deref() != Some(&session.access)
            || self.config.refresh_token != session.refresh
        {
            self.config.token = Some(session.access.clone());
            self.config.refresh_token = session.refresh.clone();
            self.save_config();
        }
    }

    fn submit_auth(&mut self) {
        let email = self.email_input.trim().to_string();
        let password = self.password_input.clone();
        let name = self.name_input.trim().to_string();
        if email.is_empty() || password.is_empty() {
            self.auth_error = Some("Enter both email and password.".to_string());
            return;
        }
        self.auth_busy = true;
        self.auth_error = None;
        let api = self.api.clone();
        let tx = self.tx.clone();
        let is_signup = self.auth_signup;
        self.rt.spawn(async move {
            let res = if is_signup {
                api.register(&name, &email, &password).await
            } else {
                api.login(&email, &password).await
            };
            match res {
                Ok(auth) => {
                    let out_email = auth
                        .user
                        .map(|u| u.email)
                        .filter(|e| !e.is_empty())
                        .unwrap_or(email);
                    let _ = tx.send(AppEvent::AuthOk {
                        session: Session {
                            access: auth.token,
                            refresh: auth.refresh_token,
                        },
                        email: out_email,
                    });
                }
                Err(e) => {
                    let _ = tx.send(AppEvent::AuthErr(e.to_string()));
                }
            }
        });
    }

    fn play_list(&mut self, list: Vec<Item>, index: usize) {
        if list.is_empty() {
            return;
        }
        let idx = index.min(list.len() - 1);
        let selected = list[idx].clone();
        if selected.is_video() {
            self.movie.set_playlist(list, idx);
            self.start_video(selected);
            return;
        }
        // Keep the full displayed list (including repeated and unavailable rows).
        let ctx = self.smart_context_for(&list, idx);
        self.queue.replace(list);
        self.queue.set_context(ctx);
        self.play_queue_index(idx);
    }

    fn smart_context_for(&self, list: &[Item], idx: usize) -> queue::QueueContext {
        let track = &list[idx];
        let primary_artist = track
            .artist
            .split([',', ';', '&'])
            .next()
            .unwrap_or_default()
            .trim();
        let track_title = title(track).trim();
        let album_name = track.album.trim();

        if let Some(pl) = &self.playlist {
            let seed = if !primary_artist.is_empty() && taste::usable_artist(primary_artist) {
                format!("{} {} songs", primary_artist, pl.name)
            } else {
                format!("{} songs", pl.name)
            };
            return queue::QueueContext {
                label: format!("More from {}", pl.name),
                seed_query: seed,
                source_label: pl.name.clone(),
            };
        }
        if let Some(group) = &self.group {
            return queue::QueueContext {
                label: format!("More like {group}"),
                seed_query: format!("{group} songs"),
                source_label: group.clone(),
            };
        }
        if !album_name.is_empty()
            && !album_name.eq_ignore_ascii_case("YouTube Music")
            && !album_name.eq_ignore_ascii_case("Unknown album")
            && list.len() > 1
        {
            let seed = if !primary_artist.is_empty() && taste::usable_artist(primary_artist) {
                format!("{primary_artist} {album_name} similar songs")
            } else {
                format!("{album_name} similar songs")
            };
            return queue::QueueContext {
                label: format!("Similar to {album_name}"),
                seed_query: seed,
                source_label: album_name.to_owned(),
            };
        }
        let seed = if !primary_artist.is_empty() && taste::usable_artist(primary_artist) {
            format!("{primary_artist} songs")
        } else {
            track_title.to_owned()
        };
        let source_label = match self.tab {
            NavTab::Home => "Home".into(),
            NavTab::Library => "Library".into(),
            NavTab::Favourites => "Favourites".into(),
            NavTab::Shared => "Shared with me".into(),
            _ => "Smart Radio".into(),
        };
        queue::QueueContext {
            label: if !primary_artist.is_empty() && taste::usable_artist(primary_artist) {
                format!("Radio · {primary_artist}")
            } else {
                format!("Similar to {track_title}")
            },
            seed_query: seed,
            source_label,
        }
    }

    /// Prefetch the next 2 upcoming YouTube tracks so Next / auto-advance starts instantaneously.
    fn prefetch_upcoming(&self) {
        let Some(from) = self.queue.active_index() else {
            return;
        };
        let upcoming: Vec<String> = self
            .queue
            .entries()
            .iter()
            .skip(from + 1)
            .filter_map(|e| e.item.youtube_id().map(str::to_owned))
            .filter(|id| {
                crate::youtube::YouTubeMusicAdapter::is_valid_video_id(id)
                    && !self.youtube.is_cached(id)
            })
            .take(2)
            .collect();
        for video_id in upcoming {
            let adapter = self.youtube.clone();
            self.rt.spawn(async move {
                let _ = adapter.audio_stream(&video_id).await;
            });
        }
    }

    fn maybe_refill_queue(&mut self) {
        if self
            .current_track
            .as_ref()
            .is_some_and(|track| track.shared())
        {
            return;
        }
        if !self.queue.needs_refill() {
            return;
        }
        if self.current_track.as_ref().is_some_and(|t| t.is_video()) {
            return;
        }
        let Some(cur) = &self.current_track else {
            return;
        };
        let artist = cur
            .artist
            .split([',', ';', '&'])
            .next()
            .unwrap_or("")
            .trim();
        let context = if taste::usable_artist(artist) {
            format!("{artist} songs")
        } else {
            self.queue
                .context()
                .map(|c| c.seed_query.clone())
                .unwrap_or_else(|| title(cur).to_string())
        };
        let round = self.queue.entries().len() / queue::SMART_REFILL_BATCH;
        let personal = self.discovery.profile.radio_seed(&context, round);
        let offline = self.library_offline;
        let epoch = self.queue.current_epoch();
        self.queue.mark_refilling();
        let tx = self.tx.clone();
        self.rt.spawn(async move {
            async fn suggestions(query: Option<String>) -> Vec<Item> {
                let Some(q) = query else { return Vec::new() };
                let lookup = Lookup::Search(Kind::Song, q).fetch();
                match tokio::time::timeout(Duration::from_secs(6), lookup).await {
                    Ok(Ok(page)) => page.tracks,
                    _ => Vec::new(),
                }
            }
            let mut candidates = Vec::new();
            if !offline {
                let (nearby, personal) =
                    tokio::join!(suggestions(Some(context)), suggestions(personal));
                candidates.extend(nearby);
                candidates.extend(personal);
            }
            let _ = tx.send(AppEvent::SmartQueue { epoch, candidates });
        });
    }

    fn rank_queue(&self, candidates: Vec<Item>) -> Vec<Item> {
        let excluded: Vec<Item> = self
            .queue
            .entries()
            .iter()
            .map(|e| e.item.clone())
            .collect();
        let pool = candidates
            .into_iter()
            .chain(self.discovery.mix.iter().cloned())
            .chain(self.discovery.profile.suggested.iter().cloned())
            .filter(|t| {
                self.can_play(t) && (!self.library_offline || self.offline.local(t).is_some())
            });
        self.discovery.profile.rank(
            pool,
            &excluded,
            self.current_track.as_deref(),
            None,
            queue::SMART_REFILL_BATCH,
        )
    }

    fn play_queue_index(&mut self, index: usize) {
        let Some(entry) = self.queue.entries().get(index).cloned() else {
            return;
        };
        match self.copy_status(&entry.item) {
            copies::CopyStatus::Ready(media) => {
                self.queue.clear_pending();
                self.start_stream(entry.item, media, Some(entry.occurrence_id));
            }
            copies::CopyStatus::Ambiguous(_) | copies::CopyStatus::Missing => {
                if let Some(video_id) = entry
                    .item
                    .youtube_id()
                    .filter(|id| crate::youtube::YouTubeMusicAdapter::is_valid_video_id(id))
                    .map(str::to_owned)
                {
                    self.queue.clear_pending();
                    self.start_youtube_stream(entry.item, video_id, Some(entry.occurrence_id));
                } else {
                    // Keep current playback untouched while asking for a recording.
                    self.queue.set_pending(index);
                    self.editor = Some(Editor::new(Change::Link(entry.item)));
                }
            }
        }
    }

    fn start_video(&mut self, track: Item) {
        self.save_video_progress();
        self.stream_request += 1;
        let request = self.stream_request;
        let session_epoch = self.session_epoch;
        self.resolving = true;
        self.resolving_target = Some((track.clone(), track.clone(), None));
        self.status_toast = None;
        self.finish_listen(false);
        self.player.stop();
        self.movie.reset();
        self.movie.resume = self.video_history.get(&self.config, &track);
        self.now_playing = false;
        self.drawer = None;
        self.current_track = Some(track.clone());
        let allow_proxy = self.config.allow_video_proxy;
        let api = self.api.clone();
        let tx = self.tx.clone();
        self.rt.spawn(async move {
            let result = Relay::start(api, track.clone(), allow_proxy)
                .await
                .map_err(|e| e.to_string());
            let _ = tx.send(AppEvent::Stream {
                request,
                session_epoch,
                occurrence_id: None,
                display: track.clone(),
                media: track,
                result,
            });
        });
    }

    /// Resolve a library audio recording while keeping the old song playing until ready.
    fn start_stream(&mut self, display: Item, media: Item, occurrence_id: Option<u64>) {
        self.stream_request += 1;
        let request = self.stream_request;
        let session_epoch = self.session_epoch;
        self.resolving = true;
        self.resolving_target = Some((display.clone(), media.clone(), occurrence_id));
        self.status_toast = None;
        let allow_proxy = self.config.allow_video_proxy;
        let api = self.api.clone();
        let tx = self.tx.clone();
        let saved = if media.shared() {
            None
        } else {
            self.offline.local(&media)
        };
        self.rt.spawn(async move {
            let result = if let Some(path) = saved {
                Ok(Relay::local(&path))
            } else {
                Relay::start(api, media.clone(), allow_proxy)
                    .await
                    .map_err(|e| e.to_string())
            };
            let _ = tx.send(AppEvent::Stream {
                request,
                session_epoch,
                occurrence_id,
                display,
                media,
                result,
            });
        });
    }

    /// Resolve a YouTube Music audio stream via the desktop adapter while keeping the old song playing.
    fn start_youtube_stream(
        &mut self,
        display: Item,
        video_id: String,
        occurrence_id: Option<u64>,
    ) {
        self.stream_request += 1;
        let request = self.stream_request;
        let session_epoch = self.session_epoch;
        self.resolving = true;
        self.resolving_target = Some((display.clone(), display.clone(), occurrence_id));
        self.status_toast = None;
        let adapter = self.youtube.clone();
        let tx = self.tx.clone();
        self.rt.spawn(async move {
            let result = Relay::start_youtube(adapter, video_id)
                .await
                .map_err(|e| e.to_string());
            let _ = tx.send(AppEvent::Stream {
                request,
                session_epoch,
                occurrence_id,
                display: display.clone(),
                media: display,
                result,
            });
        });
    }

    fn next_track(&mut self) {
        let Some(from) = self.queue.active_index() else {
            return;
        };
        let next = self.queue.next_playable(from, |it| self.can_play(it));
        if let Some(idx) = next {
            self.play_queue_index(idx);
        }
    }

    fn prev_track(&mut self) {
        let Some(from) = self.queue.active_index() else {
            return;
        };
        let prev = self.queue.prev_playable(from, |it| self.can_play(it));
        if let Some(idx) = prev {
            self.play_queue_index(idx);
        }
    }

    fn process_events(&mut self) {
        while let Ok(ev) = self.rx.try_recv() {
            match ev {
                AppEvent::AuthOk { session, email } => {
                    self.auth_busy = false;
                    self.auth_error = None;
                    self.startup = Some(Default::default());
                    self.password_input.clear();
                    self.config.token = Some(session.access.clone());
                    self.config.refresh_token = session.refresh.clone();
                    self.config.email = Some(email);
                    self.offline = offline::Offline::load(&self.config);
                    self.api = FlixisxApi::new(&self.config.server_url, Some(session));
                    self.save_config();
                    self.refresh_library();
                }
                AppEvent::SettingsSaved(result) => {
                    self.settings.busy = false;
                    match result {
                        Ok(message) => {
                            self.settings.refresh();
                            self.notice = Some((message, Instant::now()));
                            self.refresh_library();
                        }
                        Err(msg) => self.status_toast = Some(msg),
                    }
                }
                AppEvent::AuthErr(msg) => {
                    self.auth_busy = false;
                    self.auth_error = Some(msg);
                }
                AppEvent::LibraryLoaded {
                    tracks,
                    folders,
                    playlists,
                    favourites,
                    taste,
                } => {
                    self.loading = false;
                    self.library_offline = false;
                    self.report_listens();
                    self.cached_library = false;
                    self.tracks = tracks.into_iter().map(Arc::new).collect();
                    self.copies = copies::LibraryCopies::index(&self.tracks);
                    let mut missing = Vec::new();
                    if let Some(folders) = folders {
                        self.folders = folders;
                    } else {
                        missing.push(if self.mode == AppMode::Movies {
                            "categories"
                        } else {
                            "folders"
                        });
                    }
                    if let Some(playlists) = playlists {
                        self.playlists = playlists;
                    } else {
                        missing.push("playlists");
                    }
                    if let Some(favourites) = favourites {
                        if !self.refresh_queued {
                            self.favourites = favourites.songs.into_iter().map(Arc::new).collect();
                        }
                    } else {
                        missing.push("favourites");
                    }
                    let taste_ready = taste.is_some();
                    if let Some(taste) = taste {
                        self.accept_taste(*taste);
                    }
                    self.discovery.artist_sample = None;
                    let interval = if missing.is_empty() && taste_ready {
                        300
                    } else {
                        60
                    };
                    self.next_sync = Some(Instant::now() + Duration::from_secs(interval));
                    self.update_profile();
                    if !self.refresh_queued {
                        self.offline.reconcile(&self.tracks);
                        self.sync_downloads(false);
                    }
                    if !self.silent_sync && !missing.is_empty() {
                        self.notice = Some((
                            format!(
                                "Couldn’t refresh {}. Retrying automatically.",
                                missing.join(", ")
                            ),
                            Instant::now(),
                        ));
                    }
                }
                AppEvent::LibraryErr(msg) => {
                    self.loading = false;
                    self.library_offline = true;
                    self.next_sync = Some(Instant::now() + Duration::from_secs(60));
                    if self.tracks.is_empty() && self.offline.prefs.mode != offline::Mode::Off {
                        self.cached_library = true;
                        self.tracks = self.offline.saved.values().cloned().collect();
                        self.tracks.sort_by_key(|t| t.title.to_lowercase());
                        self.copies = copies::LibraryCopies::index(&self.tracks);
                        self.update_profile();
                    }
                    if !self.silent_sync && !self.cached_library {
                        self.notice = Some((
                            format!("Sync failed. Retrying automatically. {msg}"),
                            Instant::now(),
                        ));
                    }
                }
                AppEvent::Stream {
                    request,
                    session_epoch,
                    occurrence_id,
                    display,
                    media,
                    result,
                } => {
                    // Drop obsolete requests or responses from a prior account/server.
                    if request != self.stream_request || session_epoch != self.session_epoch {
                        continue;
                    }
                    self.resolving = false;
                    self.resolving_target = None;
                    let resume = self
                        .movie
                        .resume
                        .filter(|_| media.is_video())
                        .map(|p| p.position);
                    match result.and_then(|session| {
                        // A failed resolution leaves the previous song playing.
                        let switched = self
                            .current_track
                            .as_ref()
                            .is_some_and(|old| taste::song_key(old) != taste::song_key(&display));
                        self.finish_listen(switched);
                        self.player
                            .play(&media, session, self.config.volume, resume)
                            .map_err(|e| e.to_string())
                    }) {
                        Ok(()) => {
                            if let Some(occ) = occurrence_id {
                                if let Some(idx) = self
                                    .queue
                                    .entries()
                                    .iter()
                                    .position(|e| e.occurrence_id == occ)
                                {
                                    self.queue.set_active(idx);
                                }
                            }
                            let video = media.is_video();
                            self.listening =
                                (!video).then(|| listening::Listening::new(display.clone()));
                            self.current_track = Some(display);
                            if !video {
                                self.maybe_refill_queue();
                                self.prefetch_upcoming();
                                self.persist_session();
                            }
                        }
                        Err(e) => self.status_toast = Some(e),
                    }
                }
                AppEvent::Catalog(id, result) => self.discovery.receive(id, result),
                AppEvent::SmartQueue { epoch, candidates } => {
                    if self.queue.current_epoch() == epoch {
                        let ranked = self.rank_queue(candidates);
                        if self
                            .queue
                            .append_smart(epoch, ranked, queue::SMART_REFILL_BATCH)
                            > 0
                        {
                            self.prefetch_upcoming();
                            self.persist_session();
                        }
                    }
                }
                AppEvent::Files(mode, paths) if self.mode == mode && self.editor.is_none() => {
                    self.files_selected(paths)
                }
                AppEvent::Files(..) => {}
                AppEvent::Subtitle(id, path) => {
                    if id == self.stream_request {
                        if let Some(path) = path {
                            if let Err(err) = self.player.add_subtitle(&path) {
                                self.status_toast = Some(err.to_string());
                            }
                        }
                    }
                }
                AppEvent::Written(result) => self.finish_write(result),
                AppEvent::Upload(update) => self.upload_event(update),
                AppEvent::Favourite(track, result) => {
                    self.pending_favourites.remove(&track.id);
                    match result {
                        Ok(liked) => {
                            self.favourites.retain(|t| t.id != track.id);
                            if liked {
                                self.favourites.insert(0, track);
                            }
                            self.update_profile();
                        }
                        Err(e) => {
                            self.status_toast = Some(format!("Couldn't update favourites. {e}"))
                        }
                    }
                }
                AppEvent::Playlist(id, result) => {
                    if self.playlist.as_ref().is_some_and(|p| p.id == id) {
                        match result {
                            Ok(tracks) => {
                                self.playlist_items =
                                    Some(tracks.into_iter().map(Arc::new).collect())
                            }
                            Err(e) => {
                                self.playlist = None;
                                self.status_toast = Some(format!("Couldn't open playlist. {e}"));
                            }
                        }
                    }
                }
            }
        }
    }

    fn open_playlist(&mut self, playlist: Playlist) {
        self.navigate(NavTab::Playlists);
        let id = playlist.id.clone();
        self.playlist = Some(playlist);
        let tx = self.tx.clone();
        let api = self.api.clone();
        self.rt.spawn(async move {
            let result = api.playlist_tracks(&id).await.map_err(|e| e.to_string());
            let _ = tx.send(AppEvent::Playlist(id, result));
        });
    }

    fn navigate(&mut self, tab: NavTab) {
        if tab == NavTab::Shared {
            self.sharing.folder = None;
            self.refresh_shares();
        }
        if tab == NavTab::Settings && self.tab != tab {
            self.settings.refresh();
        }
        self.tab = tab;
        self.discovery.clear();
        self.library_view = LibraryView::Songs;
        self.group = None;
        self.selected_folder = None;
        self.slide = 0;
        self.playlist = None;
        self.playlist_items = None;
        self.search.clear();
    }

    fn filtered_tracks(&self) -> Vec<Item> {
        let q = self.search.trim().to_lowercase();
        let category = self.selected_folder.as_ref().map(|id| {
            let mut folders = std::collections::HashSet::from([id.as_str()]);
            if self.mode == AppMode::Movies && !id.is_empty() {
                loop {
                    let previous = folders.len();
                    for folder in &self.folders {
                        if folder.kind.as_deref() == Some("video")
                            && folder
                                .parent_id
                                .as_deref()
                                .is_some_and(|parent| folders.contains(parent))
                        {
                            folders.insert(folder.id.as_str());
                        }
                    }
                    if folders.len() == previous {
                        break;
                    }
                }
            }
            folders
        });
        let source = match self.tab {
            NavTab::Favourites => &self.favourites,
            NavTab::Playlists if self.playlist.is_some() => match &self.playlist_items {
                Some(items) => items,
                None => return Vec::new(),
            },
            _ => &self.tracks,
        };
        source
            .iter()
            .filter(|t| {
                !matches!(self.tab, NavTab::Home | NavTab::Manage) || t.youtube_id().is_none()
            })
            .filter(|t| t.is_video() == (self.mode == AppMode::Movies))
            .filter(|t| {
                self.group
                    .as_ref()
                    .is_none_or(|g| self.library_view.matches(t, g))
            })
            .filter(|t| {
                category
                    .as_ref()
                    .is_none_or(|folders| folders.contains(t.folder_id.as_str()))
            })
            .filter(|t| {
                q.is_empty()
                    || t.title.to_lowercase().contains(&q)
                    || t.artist.to_lowercase().contains(&q)
                    || t.album.to_lowercase().contains(&q)
            })
            .cloned()
            .collect()
    }

    fn window_edges(&self, ctx: &egui::Context) {
        if window::is_windowed(ctx) {
            if let Some(corners) = &self.corners {
                corners.paint(ctx);
            }
            window::resize_edges(ctx);
        }
    }

    fn render(&mut self, ctx: &egui::Context) {
        self.sync_session();
        self.process_events();
        self.offline.poll();
        self.poll_library(Instant::now());
        self.poll_sharing(ctx);
        self.covers.poll(ctx);
        let ended = self.player.poll();
        self.sync_music();
        if self.listening.is_some() && !self.player.snapshot().active {
            self.finish_listen(false);
        }
        if ended && !self.resolving {
            if self.current_track.as_ref().is_some_and(|t| t.is_video()) {
                self.clear_video_progress();
                self.close_movie(ctx);
            } else if self.current_track.is_some() {
                self.next_track();
            }
        }
        if let Some(msg) = self.player.take_error() {
            self.status_toast = Some(msg);
        }
        let watching = self.current_track.as_ref().is_some_and(|t| t.is_video())
            && (self.player.snapshot().active || self.resolving);
        if !watching {
            self.movie.leave(ctx);
        }
        let fullscreen = watching && self.movie.is_fullscreen();
        if let Some(screen) = &mut self.startup {
            if screen.show(ctx, self.loading) {
                self.window_edges(ctx);
                return;
            }
            self.startup = None;
        }
        if !fullscreen && self.config.token.is_some() {
            let library = !watching && !(self.now_playing && self.current_track.is_some());
            self.window_header(ctx, library);
        }
        if self.config.token.is_none() {
            self.render_auth(ctx);
        } else if watching {
            self.render_movie(ctx);
            self.sharing_dialogs(ctx);
        } else if self.now_playing && self.current_track.is_some() {
            self.render_now_playing(ctx);
            self.render_editor(ctx);
        } else {
            if self.current_track.is_some() || self.player.snapshot().active || self.resolving {
                self.render_player_bar(ctx);
            }
            self.render_sidebar(ctx);
            self.render_drawer(ctx);
            self.render_main(ctx);
            self.render_editor(ctx);
            self.sharing_dialogs(ctx);
        }

        if !fullscreen {
            self.window_edges(ctx);
        }
        let snap = self.player.snapshot();
        let playing = snap.active && !snap.paused;
        ctx.request_repaint_after(Duration::from_millis(if watching && playing {
            15
        } else if playing {
            33
        } else {
            160
        }));
    }
}

impl eframe::App for FlixisxApp {
    fn clear_color(&self, _visuals: &egui::Visuals) -> [f32; 4] {
        egui::Rgba::TRANSPARENT.to_array()
    }

    fn raw_input_hook(&mut self, _ctx: &egui::Context, raw_input: &mut egui::RawInput) {
        // Boost mouse-wheel and touchpad scrolling so every list feels snappy.
        for event in &mut raw_input.events {
            if let egui::Event::MouseWheel { unit, delta, .. } = event {
                let factor = match unit {
                    egui::MouseWheelUnit::Line => 3.0,
                    egui::MouseWheelUnit::Point => 2.2,
                    egui::MouseWheelUnit::Page => 1.0,
                };
                *delta *= factor;
            }
        }
    }

    fn update(&mut self, ctx: &egui::Context, _frame: &mut eframe::Frame) {
        self.render(ctx);
    }

    fn on_exit(&mut self, gl: Option<&eframe::glow::Context>) {
        if let (Some(mask), Some(gl)) = (self.corners.take(), gl) {
            mask.destroy(gl);
        }
        self.save_video_progress();
        self.finish_listen(false);
        self.persist_session();
        if let Some(report) = self.last_report.take() {
            let _ = self
                .rt
                .block_on(async { tokio::time::timeout(Duration::from_millis(800), report).await });
        }
    }
}
