use super::taste::{muted, song_key, usable_artist, Profile};
use super::*;
use crate::catalog::Collection;
use std::collections::{HashMap, HashSet, VecDeque};

#[derive(Default)]
struct Request {
    id: u64,
    lookup: Option<Lookup>,
    task: Option<tokio::task::JoinHandle<()>>,
    page: Option<Arc<Page>>,
    error: Option<String>,
}

impl Drop for Request {
    fn drop(&mut self) {
        if let Some(task) = self.task.take() {
            task.abort();
        }
    }
}

#[derive(Default)]
struct Feed {
    seeds: Vec<String>,
    pending: VecDeque<String>,
    queried: HashSet<String>,
    tracks: Vec<Item>,
    combined: Vec<Item>,
    collections: Vec<Collection>,
    seen: HashSet<String>,
    request: Request,
}

impl Feed {
    fn new(seeds: Vec<String>) -> Self {
        Self {
            pending: seeds.clone().into(),
            queried: seeds.iter().map(|s| s.to_lowercase()).collect(),
            seeds,
            ..Default::default()
        }
    }

    fn combine(&mut self, profile: &Profile) {
        self.combined = taste::unique_songs(profile.liked.iter().chain(&self.tracks).cloned());
    }

    fn append(&mut self, kind: Kind, page: Page, profile: &Profile) {
        if kind == Kind::Song {
            let mut more = Vec::new();
            for song in page.tracks {
                if !muted(&profile.muted, &song.artist)
                    && self.seen.insert(song_key(&song).to_owned())
                {
                    // Continue from related artists after the ranked seeds run out.
                    if more.len() < 3 && self.pending.len() < 40 {
                        let artist = song
                            .artist
                            .split([',', ';'])
                            .next()
                            .unwrap_or_default()
                            .trim();
                        let query = format!("{artist} songs");
                        if usable_artist(artist) && self.queried.insert(query.to_lowercase()) {
                            more.push(query);
                        }
                    }
                    self.tracks.push(song);
                }
            }
            self.pending.extend(more);
            self.combine(profile);
        } else {
            for c in page.collections {
                if c.kind == kind
                    && !muted(&profile.muted, &c.title)
                    && !muted(
                        &profile.muted,
                        c.subtitle
                            .as_deref()
                            .unwrap_or_default()
                            .split('•')
                            .next()
                            .unwrap_or_default(),
                    )
                    && self.seen.insert(c.id.clone())
                {
                    self.collections.push(c);
                }
            }
        }
    }
}

#[derive(Default)]
pub(super) struct Discovery {
    pub profile: Profile,
    pub local: Vec<Item>,
    pub recent_offset: usize,
    pub mix_offset: usize,
    pub mix: Vec<Item>,
    daily: Option<(u64, Vec<Item>)>,
    pub group_offset: usize,
    pub show_playlists: bool,
    pub artist_sample: Option<Vec<(String, Item)>>,
    request: u64,
    feeds: HashMap<Kind, Feed>,
    search: Request,
    picker: Request,
    details: Vec<Request>,
}

#[derive(Clone, Copy)]
enum Target {
    Feed(Kind),
    Search,
    Picker,
    Details,
}

#[derive(Default)]
pub(super) struct Results {
    pub songs: Vec<Item>,
    pub collections: Vec<Collection>,
    pub busy: bool,
    pub error: Option<String>,
    pub more: bool,
}

// Shuffle the sources separately so even a short sidebar can include both.
fn sample_artists<'a>(
    tracks: impl Iterator<Item = &'a Item>,
    blocked: &HashSet<String>,
) -> Vec<(String, Item)> {
    let mut sources = [Vec::new(), Vec::new()];
    let mut seen = HashSet::new();
    for track in tracks.filter(|t| !t.is_video()) {
        let source = usize::from(track.youtube_id().is_some());
        for name in track.artist.split([',', ';']).map(str::trim) {
            if usable_artist(name) && !muted(blocked, name) && seen.insert(name.to_lowercase()) {
                sources[source].push((name.to_owned(), track.clone()));
            }
        }
    }
    for artists in &mut sources {
        fastrand::shuffle(artists);
    }
    let first = usize::from(fastrand::bool());
    (0..6)
        .map_while(|i| {
            let source = (first + i) % 2;
            sources[source].pop().or_else(|| sources[1 - source].pop())
        })
        .collect()
}

impl Discovery {
    pub(super) fn sidebar_artists(
        &mut self,
        library: &[Item],
        favourites: &[Item],
    ) -> &[(String, Item)] {
        self.artist_sample.get_or_insert_with(|| {
            let songs = self
                .feeds
                .get(&Kind::Song)
                .into_iter()
                .flat_map(|f| &f.combined);
            sample_artists(
                library
                    .iter()
                    .chain(songs)
                    .chain(&self.profile.recent)
                    .chain(favourites),
                &self.profile.muted,
            )
        })
    }

    pub(super) fn configure(&mut self, profile: Profile) {
        for kind in Kind::TYPES {
            let mut seeds = profile.queries(kind);
            if kind != Kind::Song {
                seeds.truncate(3);
            }
            if self.profile.muted != profile.muted
                || self.feeds.get(&kind).is_none_or(|f| f.seeds != seeds)
            {
                self.feeds.insert(kind, Feed::new(seeds));
            }
        }
        self.feeds.get_mut(&Kind::Song).unwrap().combine(&profile);
        self.mix = profile.mixed(&self.feeds[&Kind::Song].tracks);
        self.daily = None;
        self.profile = profile;
    }

    pub(super) fn clear(&mut self) {
        self.search = Request::default();
        self.details.clear();
        self.group_offset = 0;
    }

    pub(super) fn close_picker(&mut self) {
        self.picker = Request::default();
    }

    pub(super) fn receive(&mut self, id: u64, result: Result<Page, String>) {
        for (&kind, feed) in &mut self.feeds {
            if feed.request.id == id {
                feed.request.task = None;
                match result {
                    Ok(page) => {
                        let first_songs = kind == Kind::Song && feed.tracks.is_empty();
                        feed.append(kind, page, &self.profile);
                        if kind == Kind::Song {
                            self.mix = self.profile.mixed(&feed.tracks);
                            self.daily = None;
                        }
                        if first_songs && !feed.tracks.is_empty() {
                            self.artist_sample = None;
                        }
                    }
                    Err(e) => feed.request.error = Some(e),
                }
                return;
            }
        }
        for request in [&mut self.search, &mut self.picker]
            .into_iter()
            .chain(self.details.iter_mut())
        {
            if request.id == id {
                request.task = None;
                match result {
                    Ok(page) => request.page = Some(Arc::new(page)),
                    Err(e) => request.error = Some(e),
                }
                return;
            }
        }
    }

    pub(super) fn daily_mix(&mut self, day: u64) -> Vec<Item> {
        if let Some((stamp, list)) = &self.daily {
            if *stamp == day {
                return list.clone();
            }
        }
        let online = self
            .feeds
            .get(&Kind::Song)
            .into_iter()
            .flat_map(|feed| &feed.combined);
        let candidates = self.profile.suggested.iter().chain(online).cloned();
        let list = self.profile.rank(candidates, &[], None, Some(day), 25);
        self.daily = Some((day, list.clone()));
        list
    }

    pub(super) fn browsing(&self) -> bool {
        !self.details.is_empty()
    }
}

impl FlixisxApp {
    fn lookup(&mut self, target: Target, query: Lookup, typed: bool) {
        self.discovery.request += 1;
        let id = self.discovery.request;
        let tx = self.tx.clone();
        let api = self.api.clone();
        let work = query.clone();
        let task = self.rt.spawn(async move {
            if typed {
                tokio::time::sleep(Duration::from_millis(320)).await;
                if let Lookup::Search(_, q) = &work {
                    let text = q.clone();
                    tokio::spawn(async move {
                        let _ = api.record_search(&text).await;
                    });
                }
            }
            let result = work.fetch().await.map_err(|e| e.to_string());
            let _ = tx.send(AppEvent::Catalog(id, result));
        });
        let state = Request {
            id,
            lookup: Some(query),
            task: Some(task),
            page: None,
            error: None,
        };
        match target {
            Target::Feed(kind) => self.discovery.feeds.get_mut(&kind).unwrap().request = state,
            Target::Search => self.discovery.search = state,
            Target::Picker => self.discovery.picker = state,
            Target::Details => self.discovery.details.push(state),
        }
    }

    pub(super) fn load_page(&mut self, kind: Kind) {
        let Some(feed) = self.discovery.feeds.get_mut(&kind) else {
            return;
        };
        if feed.request.task.is_some() || feed.request.error.is_some() {
            return;
        }
        if let Some(query) = feed.pending.pop_front() {
            self.lookup(Target::Feed(kind), Lookup::Search(kind, query), false);
        }
    }

    pub(super) fn results(&mut self, kind: Kind, query: &str, picker: bool) -> Results {
        let query = query.trim();
        if !query.is_empty() {
            let target = if picker {
                Target::Picker
            } else {
                Target::Search
            };
            let lookup = Lookup::Search(kind, query.to_owned());
            let prev = if picker {
                &self.discovery.picker
            } else {
                &self.discovery.search
            };
            if prev.lookup.as_ref() != Some(&lookup) {
                self.lookup(target, lookup, true);
            }
            let state = if picker {
                &self.discovery.picker
            } else {
                &self.discovery.search
            };
            let mut results = Results {
                busy: state.task.is_some(),
                error: state.error.clone(),
                ..Default::default()
            };
            if let Some(page) = &state.page {
                results.songs = page.tracks.clone();
                results.collections = page
                    .collections
                    .iter()
                    .filter(|c| c.kind == kind)
                    .cloned()
                    .collect();
            }
            return results;
        }
        if picker {
            self.discovery.close_picker();
        } else {
            self.discovery.search = Request::default();
        }
        let Some(feed) = self.discovery.feeds.get(&kind) else {
            return Results::default();
        };
        if feed.request.lookup.is_none() {
            self.load_page(kind);
        }
        let feed = &self.discovery.feeds[&kind];
        let mut results = Results {
            busy: feed.request.task.is_some(),
            error: feed.request.error.clone(),
            more: !feed.pending.is_empty(),
            ..Default::default()
        };
        if kind == Kind::Song {
            results.songs = feed.combined.clone();
        } else {
            results.collections = feed.collections.clone();
        }
        results
    }

    pub(super) fn retry(&mut self, kind: Kind, picker: bool) {
        let target = if picker && self.discovery.picker.lookup.is_some() {
            Target::Picker
        } else if picker || self.search.trim().is_empty() {
            Target::Feed(kind)
        } else {
            Target::Search
        };
        let query = match target {
            Target::Feed(k) => self
                .discovery
                .feeds
                .get(&k)
                .and_then(|f| f.request.lookup.clone()),
            Target::Search => self.discovery.search.lookup.clone(),
            Target::Picker => self.discovery.picker.lookup.clone(),
            Target::Details => None,
        };
        if let Some(q) = query {
            self.lookup(target, q, false);
        }
    }

    pub(super) fn open_collection(&mut self, c: &Collection) {
        self.lookup(Target::Details, Lookup::Browse(c.kind, c.id.clone()), false);
    }

    pub(super) fn collection_detail(&mut self, ui: &mut Ui) {
        let state = self.discovery.details.last().unwrap();
        let head = row(ui, 48.);
        let back = self.icon_button(
            ui,
            head.left_center() + vec2(16., 0.),
            Icon::Back,
            "Back",
            INK_SOFT,
        );
        let page = state.page.clone();
        let id = state.id;
        let error = state.error.clone();
        let query = state.lookup.clone();
        let name = page
            .as_ref()
            .map_or("Opening collection…", |p| p.title.as_str());
        let has_tracks = page.as_ref().is_some_and(|p| !p.tracks.is_empty());
        if back.clicked() {
            self.discovery.details.pop();
            return;
        }
        clipped(
            ui.painter(),
            head.left_center() + vec2(40., 0.),
            head.width() - if has_tracks { 218. } else { 50. },
            if error.is_some() {
                "Collection unavailable"
            } else {
                name
            },
            display_font(20.),
            INK_PRIMARY,
        );
        if let Some(err) = error {
            ui.label(RichText::new(err).color(DANGER));
            if ui.button("Try again").clicked() {
                self.discovery.details.pop();
                if let Some(query) = query {
                    self.lookup(Target::Details, query, false);
                }
            }
            return;
        }
        let Some(page) = page else {
            ui.spinner();
            return;
        };
        if has_tracks
            && self.action(
                ui,
                Rect::from_center_size(head.right_center() - vec2(79., 0.), vec2(158., 32.)),
                Icon::Add,
                "Save to playlist",
                true,
            )
        {
            self.editor = Some(Editor::add(page.tracks.clone()));
        }
        vertical_scroll().id_salt(("detail", id)).show(ui, |ui| {
            if !has_tracks && page.collections.is_empty() {
                self.empty(ui, Icon::Disc, "No songs in this collection.");
            }
            self.play_copies(ui, &page.tracks);
            for (i, t) in page.tracks.iter().enumerate() {
                let r = row(ui, 60.);
                if ui.is_rect_visible(r)
                    && ui
                        .push_id((&t.id, i), |ui| self.track_row(ui, r, t, i))
                        .inner
                {
                    self.play_list(page.tracks.clone(), i);
                }
            }
            self.collection_grid(ui, &page.collections);
        });
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    fn page(id: &str, artist: &str) -> Page {
        serde_json::from_value(serde_json::json!({
            "tracks":[{"_id":format!("youtube:{id}"),"youtubeVideoId":id,"artist":artist}],
            "collections":[]
        }))
        .unwrap()
    }

    #[test]
    fn sidebar_mixes_sources_once_per_refresh_and_filters_unusable_names() {
        let mut discovery = Discovery::default();
        let mut profile = Profile::default();
        profile.liked = page("like", "Mira, Mae").tracks;
        profile.muted.insert("blocked".into());
        discovery.configure(profile);
        let local = vec![
            Arc::new(Track {
                artist: "Lee; LEE; Unknown Artist; Blocked".into(),
                ..Default::default()
            }),
            Arc::new(Track {
                artist: "Video".into(),
                kind: crate::models::MediaKind::Video,
                ..Default::default()
            }),
        ];
        let first = discovery.sidebar_artists(&local, &[]).to_vec();
        assert_eq!(first.len(), 3);
        assert_ne!(
            first[0].1.youtube_id().is_some(),
            first[1].1.youtube_id().is_some()
        );
        let names = |artists: &[(String, Item)]| {
            artists
                .iter()
                .map(|(name, _)| name.clone())
                .collect::<Vec<_>>()
        };
        let mut sorted = names(&first);
        sorted.sort();
        assert_eq!(sorted, ["Lee", "Mae", "Mira"]);
        assert_eq!(names(&first), names(discovery.sidebar_artists(&local, &[])));
    }

    #[test]
    fn sidebar_includes_the_first_music_results_without_reshuffling_on_scroll() {
        let mut discovery = Discovery::default();
        discovery.configure(Profile::default());
        let local = [Arc::new(Track {
            artist: "Local".into(),
            ..Default::default()
        })];
        assert_eq!(discovery.sidebar_artists(&local, &[]).len(), 1);
        discovery.feeds.get_mut(&Kind::Song).unwrap().request.id = 1;
        discovery.receive(1, Ok(page("one", "Singer")));
        let sample = discovery.sidebar_artists(&local, &[]);
        assert_eq!(sample.len(), 2);
        assert!(sample.iter().any(|(name, _)| name == "Singer"));
        discovery.receive(1, Ok(page("two", "Another")));
        assert_eq!(discovery.sidebar_artists(&local, &[]).len(), 2);
    }

    #[test]
    fn artist_feed_excludes_user_channels_and_duplicate_artists() {
        let mut feed = Feed::default();
        let result = serde_json::from_value(serde_json::json!({
            "tracks": [],
            "collections": [
                {"id":"UCuser","kind":"channel","title":"Travel"},
                {"id":"UCsinger","kind":"artist","title":"Singer"},
                {"id":"UCsinger","kind":"artist","title":"Singer"}
            ]
        }))
        .unwrap();
        feed.append(Kind::Artist, result, &Profile::default());
        assert_eq!(feed.collections.len(), 1);
        assert_eq!(feed.collections[0].id, "UCsinger");
    }

    #[test]
    fn scrolling_merges_likes_once_and_continues_from_related_artists() {
        let mut profile = Profile::default();
        profile.muted.insert("hidden".into());
        profile.liked = page("one", "Example").tracks;
        let mut feed = Feed::new(vec!["Starter".into()]);
        assert_eq!(feed.pending.pop_front().unwrap(), "Starter");
        for (id, artist) in [
            ("one", "Example"),
            ("two", "Related"),
            ("three", "Hidden"),
            ("one", "Example"),
        ] {
            feed.append(Kind::Song, page(id, artist), &profile);
        }
        assert_eq!(
            feed.combined
                .iter()
                .map(|t| song_key(t))
                .collect::<Vec<_>>(),
            ["one", "two"]
        );
        assert_eq!(feed.pending, ["Example songs", "Related songs"]);
    }

    #[test]
    fn late_search_responses_never_replace_the_new_query_or_the_picker() {
        let mut d = Discovery::default();
        d.search.id = 8;
        d.picker.id = 9;
        d.receive(7, Ok(page("late", "Old")));
        assert!(d.search.page.is_none());
        d.receive(8, Ok(page("current", "Now")));
        assert_eq!(d.search.page.as_ref().unwrap().tracks[0].artist, "Now");
        assert!(d.picker.page.is_none());
        d.clear();
        d.receive(9, Ok(page("pick", "Selected")));
        assert_eq!(d.picker.page.as_ref().unwrap().tracks[0].artist, "Selected");
        assert!(d.search.page.is_none());
    }
}
