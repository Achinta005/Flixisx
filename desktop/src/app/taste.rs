// Combine server preferences with playback feedback recorded on this device.
use super::*;
use std::collections::{HashMap, HashSet};

#[derive(Default)]
pub(super) struct Profile {
    pub recent: Vec<Item>,
    pub liked: Vec<Item>,
    pub suggested: Vec<Item>,
    pub muted: HashSet<String>,
    artists: Vec<String>,
    seeds: Vec<String>,
    albums: Vec<String>,
    moods: Vec<String>,
    highlights: HashSet<String>,
    saved: HashSet<String>,
    recent_keys: HashSet<String>,
    skipped: HashSet<String>,
    affinity: HashMap<String, i32>,
}

fn primary_artist(artist: &str) -> String {
    let name = artist.split([',', ';', '&']).next().unwrap_or("").trim();
    if usable_artist(name) {
        name.to_lowercase()
    } else {
        String::new()
    }
}

// Match an upload to the same recording from a linked music catalog.
pub(super) fn recording_key(song: &Track) -> String {
    let artist = primary_artist(&song.artist);
    if artist.is_empty() || song.title.trim().is_empty() {
        return format!("id:{}", song_key(song));
    }
    format!("{artist}/{}", title(song).to_lowercase())
}

pub(super) fn song_key(song: &Track) -> &str {
    song.youtube_id().unwrap_or(&song.id)
}

pub(super) fn unique_songs(items: impl IntoIterator<Item = Item>) -> Vec<Item> {
    let mut seen = HashSet::new();
    items
        .into_iter()
        .filter(|t| !t.is_video() && seen.insert(song_key(t).to_owned()))
        .collect()
}

fn distinct(values: impl IntoIterator<Item = String>) -> Vec<String> {
    let mut seen = HashSet::new();
    values
        .into_iter()
        .map(|s| s.trim().to_owned())
        .filter(|s| !s.is_empty() && seen.insert(s.to_lowercase()))
        .collect()
}

pub(super) fn usable_artist(name: &str) -> bool {
    !matches!(
        name.trim().to_lowercase().as_str(),
        "" | "unknown" | "unknown artist" | "various artists" | "youtube music" | "n/a"
    )
}

pub(super) fn muted(artists: &HashSet<String>, name: &str) -> bool {
    !artists.is_empty()
        && (artists.contains(&name.trim().to_lowercase())
            || name
                .split([',', ';', '&'])
                .any(|a| artists.contains(&a.trim().to_lowercase())))
}

impl Profile {
    pub fn new(
        taste: &UnifiedTaste,
        library: &[Item],
        favourites: &[Item],
        local: &[Item],
        history: &[crate::models::Listen],
    ) -> Self {
        let uploads: HashMap<_, _> = library.iter().map(|s| (s.id.as_str(), s)).collect();
        let server = taste.recent_plays.iter().filter_map(|r| {
            let video = r
                .youtube_video_id
                .as_deref()
                .filter(|v| !v.is_empty())
                .or_else(|| r.id.strip_prefix("youtube:"))
                .or_else(|| (r.source == "youtube").then_some(r.id.as_str()));
            if video.is_none() {
                // A library entry may have been deleted or moved since the play.
                return uploads.get(r.id.as_str()).map(|t| (*t).clone());
            }
            let video = video?.trim();
            if video.is_empty() {
                return None;
            }
            Some(Arc::new(Track {
                id: format!("youtube:{video}"),
                youtube_video_id: Some(video.to_owned()),
                title: r.title.clone(),
                artist: r.artist.clone(),
                album: r.album.clone().unwrap_or_default(),
                external_artwork_url: r.artwork.clone(),
                duration: r.duration.unwrap_or_default(),
                ..Default::default()
            }))
        });
        let recent = unique_songs(
            local
                .iter()
                .filter(|t| t.youtube_id().is_some() || uploads.contains_key(t.id.as_str()))
                .cloned()
                .chain(server),
        )
        .into_iter()
        .take(20)
        .collect::<Vec<_>>();
        let blocked: HashSet<_> = taste
            .controls
            .muted_artists
            .iter()
            .map(|a| a.trim().to_lowercase())
            .collect();
        let allowed = |name: &str| !muted(&blocked, name);
        let liked = unique_songs(
            Page::linked(taste, Kind::Song)
                .tracks
                .into_iter()
                .filter(|t| allowed(&t.artist)),
        );
        let mut skipped = HashSet::new();
        let mut seen = HashSet::new();
        let mut affinity = HashMap::new();
        for (i, event) in history.iter().take(100).enumerate() {
            // A later intentional listen clears an earlier skip of the same song.
            if i < 25 && seen.insert(&event.key) && event.skipped {
                skipped.insert(event.key.clone());
            }
            let artist = primary_artist(&event.artist);
            if artist.is_empty() {
                continue;
            }
            let weight = if event.skipped {
                -6
            } else if event.ratio >= 0.8 {
                6
            } else if event.seconds >= 60. || event.ratio >= 0.5 {
                4
            } else if event.seconds >= 30. {
                2
            } else {
                0
            };
            *affinity.entry(artist).or_default() += if i < 25 { weight } else { weight / 2 };
        }
        let mut scores: HashMap<String, (usize, usize)> = HashMap::new();
        for (tracks, limit, weight) in [
            (recent.as_slice(), 15, 4),
            (favourites, usize::MAX, 3),
            (liked.as_slice(), 20, 2),
            (library, 30, 1),
        ] {
            for t in tracks.iter().filter(|t| !t.is_video()).take(limit) {
                let artist = t.artist.trim();
                if !usable_artist(artist) || !allowed(artist) || skipped.contains(&recording_key(t))
                {
                    continue;
                }
                let index = scores.len();
                scores.entry(artist.to_owned()).or_insert((0, index)).0 += weight;
            }
        }
        let mut scores: Vec<_> = scores.into_iter().collect();
        scores.sort_by_key(|(_, (score, index))| (std::cmp::Reverse(*score), *index));
        let mut artists = distinct(
            taste
                .controls
                .pinned_artists
                .iter()
                .cloned()
                .chain(taste.top_artists.iter().map(|a| a.name.clone()))
                .filter(|a| usable_artist(a) && allowed(a)),
        );
        if artists.is_empty() {
            artists = scores.into_iter().take(8).map(|(a, _)| a).collect();
        }
        // Carry strongly preferred artists into discovery while the server catches up.
        let learned = history
            .iter()
            .filter(|event| {
                !event.skipped
                    && allowed(&event.artist)
                    && affinity
                        .get(&primary_artist(&event.artist))
                        .is_some_and(|v| *v >= 4)
            })
            .map(|event| {
                event
                    .artist
                    .split([',', ';', '&'])
                    .next()
                    .unwrap_or("")
                    .trim()
                    .to_owned()
            });
        artists = distinct(
            taste
                .controls
                .pinned_artists
                .iter()
                .filter(|n| allowed(n))
                .cloned()
                .chain(learned.take(3))
                .chain(artists),
        );
        let albums = distinct(taste.top_albums.iter().take(4).map(|a| a.name.clone()));
        let mut moods = distinct(taste.top_keywords.iter().take(6).map(|a| a.keyword.clone()));
        if let Some(bucket) = &taste.time_bucket {
            moods.push(format!("{bucket} mix"));
        }
        let seeds = distinct(
            taste
                .seed_queries
                .iter()
                .cloned()
                .chain(artists.iter().take(3).map(|a| format!("{a} songs")))
                .chain(albums.iter().map(|a| format!("{a} songs")))
                .chain(moods.iter().map(|m| format!("{m} music")))
                .chain(taste.search_queries.iter().take(3).cloned())
                .chain(
                    [
                        "trending songs",
                        "new music hits",
                        "late night chill songs",
                        "acoustic indie music",
                    ]
                    .map(String::from),
                )
                .filter(|s| s.trim().chars().count() >= 2),
        );
        let highlights = taste
            .library_highlights
            .iter()
            .map(|t| t.id.clone())
            .collect();
        let saved = favourites
            .iter()
            .chain(&liked)
            .map(|t| recording_key(t))
            .collect();
        let recent_keys = recent.iter().map(|t| recording_key(t)).collect();
        let suggested = library
            .iter()
            .filter(|t| !t.is_video() && t.youtube_id().is_none() && allowed(&t.artist))
            .cloned()
            .collect();
        Self {
            recent,
            liked,
            suggested,
            muted: blocked,
            artists,
            seeds,
            albums,
            moods,
            highlights,
            saved,
            recent_keys,
            skipped,
            affinity,
        }
    }

    pub fn queries(&self, kind: Kind) -> Vec<String> {
        let artists = self.artists.iter().take(3).cloned();
        match kind {
            Kind::Song => self.seeds.clone(),
            Kind::Album => distinct(
                self.albums
                    .iter()
                    .take(1)
                    .cloned()
                    .chain(artists)
                    .chain(self.seeds.iter().cloned()),
            ),
            Kind::Artist | Kind::Channel => distinct(artists.chain(self.seeds.iter().cloned())),
            Kind::Playlist => distinct(
                self.moods
                    .iter()
                    .take(1)
                    .cloned()
                    .chain(self.seeds.iter().take(1).cloned())
                    .chain(self.artists.iter().map(|a| format!("{a} mix")))
                    .chain(self.seeds.iter().cloned()),
            ),
        }
    }

    pub fn radio_seed(&self, current: &str, round: usize) -> Option<String> {
        let choices = distinct(
            self.artists
                .iter()
                .filter(|name| {
                    self.affinity
                        .get(&primary_artist(name))
                        .is_none_or(|v| *v >= 0)
                })
                .take(3)
                .map(|name| format!("{name} songs"))
                .chain(self.seeds.iter().cloned()),
        );
        let choices: Vec<_> = choices
            .into_iter()
            .filter(|s| !s.eq_ignore_ascii_case(current))
            .filter(|s| {
                !self
                    .muted
                    .iter()
                    .any(|artist| !artist.is_empty() && s.to_lowercase().contains(artist))
            })
            .take(6)
            .collect();
        if choices.is_empty() {
            return None;
        }
        let idx = round % choices.len();
        Some(choices[idx].clone())
    }

    fn score(&self, t: &Track, key: &str) -> i32 {
        let artist = primary_artist(&t.artist);
        let rank = self.artists.iter().take(12).position(|a| {
            t.artist.eq_ignore_ascii_case(a)
                || t.artist
                    .split([',', ';', '&'])
                    .any(|n| n.trim().eq_ignore_ascii_case(a))
        });
        let affinity = self
            .affinity
            .get(&artist)
            .copied()
            .unwrap_or_default()
            .clamp(-15, 15);
        rank.map_or(0, |n| 12 - n as i32)
            + affinity
            + i32::from(self.highlights.contains(&t.id)) * 20
            + i32::from(self.saved.contains(key)) * 5
            + i32::from(self.albums.iter().any(|a| t.album.eq_ignore_ascii_case(a))) * 6
            - i32::from(self.recent_keys.contains(key)) * 24
    }

    // Rank only generated recommendations. Explicit queues and playlists keep their order.
    pub fn rank(
        &self,
        candidates: impl IntoIterator<Item = Item>,
        excluded: &[Item],
        current: Option<&Track>,
        day: Option<u64>,
        limit: usize,
    ) -> Vec<Item> {
        let mut seen = excluded
            .iter()
            .map(|s| recording_key(s))
            .collect::<HashSet<_>>();
        let mut ids = excluded
            .iter()
            .map(|s| song_key(s).to_owned())
            .collect::<HashSet<_>>();
        let current_artist = current
            .map(|c| primary_artist(&c.artist))
            .unwrap_or_default();
        let mut pool = Vec::new();
        let mut rng = day.map(fastrand::Rng::with_seed);
        for song in candidates {
            if song.is_video()
                || muted(&self.muted, &song.artist)
                || !ids.insert(song_key(&song).to_owned())
            {
                continue;
            }
            let key = recording_key(&song);
            if self.skipped.contains(&key) || !seen.insert(key.clone()) {
                continue;
            }
            let artist = primary_artist(&song.artist);
            let mut score = self.score(&song, &key);
            if !artist.is_empty() && current_artist == artist {
                score += 8;
            }
            if let Some(rng) = &mut rng {
                score += rng.i32(0..12);
            }
            pool.push((score, artist, song));
        }
        pool.sort_by_key(|entry| std::cmp::Reverse(entry.0));
        // Prefer variety without throwing away good recordings in a small library.
        let mut result = Vec::new();
        let mut artists = HashMap::<String, i32>::new();
        while !pool.is_empty() && result.len() < limit {
            let mut best = 0;
            let mut best_score = i32::MIN;
            for (index, (score, artist, _)) in pool.iter().enumerate() {
                if *score <= best_score {
                    break;
                }
                let adjusted = score - 12 * artists.get(artist).copied().unwrap_or(0);
                if adjusted > best_score {
                    best = index;
                    best_score = adjusted;
                }
            }
            let (_, artist, track) = pool.remove(best);
            if !artist.is_empty() {
                *artists.entry(artist).or_default() += 1;
            }
            result.push(track);
        }
        result
    }

    pub fn mixed(&self, remote: &[Item]) -> Vec<Item> {
        let local = self.rank(self.suggested.iter().cloned(), &[], None, None, 12);
        let yt = self.rank(
            remote.iter().chain(self.liked.iter()).cloned(),
            &local,
            None,
            None,
            12,
        );
        let mut local = local.into_iter();
        let mut yt = yt.into_iter();
        (0..12)
            .map_while(|i| {
                if i % 2 == 0 {
                    local.next().or_else(|| yt.next())
                } else {
                    yt.next().or_else(|| local.next())
                }
            })
            .collect()
    }
}

impl FlixisxApp {
    pub(super) fn accept_taste(&mut self, data: UnifiedTaste) {
        if self.discovery.local.first().is_some_and(|latest| {
            data.recent_plays.iter().any(|r| {
                r.id == latest.id
                    || (latest.youtube_id().is_some()
                        && latest.youtube_id() == r.youtube_video_id.as_deref())
            })
        }) {
            self.discovery.local.clear();
        }
        self.taste = Some(data);
    }

    pub(super) fn update_profile(&mut self) {
        let fallback = UnifiedTaste::default();
        let data = self.taste.as_ref().unwrap_or(&fallback);
        let profile = Profile::new(
            data,
            &self.tracks,
            &self.favourites,
            &self.discovery.local,
            &self.config.listens,
        );
        self.discovery.configure(profile);
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use serde_json::json;
    fn upload(id: &str, artist: &str) -> Item {
        Arc::new(Track {
            id: id.into(),
            artist: artist.into(),
            ..Default::default()
        })
    }

    #[test]
    fn server_signals_drive_all_four_kinds_and_respect_mutes() {
        let data: UnifiedTaste=serde_json::from_value(json!({
            "recentPlays":[{"id":"a","source":"library"},{"id":"b","source":"youtube","youtubeVideoId":"abcdef12345","title":"Example"},{"id":"a"}],
            "topArtists":[{"name":"Example artist","score":6},{"name":"Muted"}],
            "topAlbums":[{"name":"Silver"}],"topKeywords":[{"keyword":"Chill"}],
            "timeBucket":"evening","seedQueries":["Rain","rain"],
            "controls":{"pinnedArtists":["Pinned"],"mutedArtists":["muted"]},
            "libraryHighlights":[{"_id":"d"}],
            "youtubeLiked":[{"id":"12345abcdef","title":"Quiet","artist":"New"},{"id":"11111111111","title":"Loud","artist":"Muted"}]
        })).unwrap();
        let library = [
            upload("a", "Sample"),
            upload("c", "Pinned"),
            upload("d", "Other"),
            upload("e", "Muted"),
        ];
        let p = Profile::new(&data, &library, &[], &[], &[]);
        assert_eq!(
            p.queries(Kind::Song)[..3],
            ["Rain", "Pinned songs", "Example artist songs"]
        );
        assert_eq!(p.queries(Kind::Album)[0], "Silver");
        assert_eq!(p.queries(Kind::Artist)[0], "Pinned");
        assert_eq!(p.queries(Kind::Playlist)[0], "Chill");
        assert_eq!(p.recent.len(), 2);
        assert!(Arc::ptr_eq(&p.recent[0], &library[0]));
        assert_eq!(p.recent[1].youtube_id(), Some("abcdef12345"));
        assert_eq!(p.liked.len(), 1);
        let mix = p.mixed(&[]);
        assert_eq!(mix[0].id, "d");
        assert_eq!(mix[1].youtube_id(), Some("12345abcdef"));
        assert!(mix.iter().all(|t| t.artist != "Muted"));
    }

    #[test]
    fn fallback_artists_weight_plays_and_likes_and_ignore_movies() {
        let mut movie = Track {
            artist: "Film".into(),
            ..Default::default()
        };
        movie.kind = crate::models::MediaKind::Video;
        let library = [
            upload("1", "Demo"),
            upload("2", "Recent"),
            upload("3", "Favourite"),
            Arc::new(movie),
        ];
        let p = Profile::new(
            &UnifiedTaste::default(),
            &library,
            &library[2..3],
            &library[1..2],
            &[],
        );
        assert_eq!(p.artists, ["Recent", "Favourite", "Demo"]);
        assert_eq!(p.recent[0].id, "2");
    }

    #[test]
    fn preferences_shape_daily_mix_and_radio_across_sources() {
        let make = |id: &str, title: &str, artist: &str| {
            Arc::new(Track {
                id: id.into(),
                title: title.into(),
                artist: artist.into(),
                ..Default::default()
            })
        };
        let library = vec![
            make("a", "Evening", "Sky"),
            make("b", "Night", "Echo"),
            make("c", "Morning", "Sky"),
            make("d", "Day", "Quiet"),
            make("e", "Sunset", "Mist"),
        ];
        let youtube = make("youtube:123456789ab", "River", "Reed");
        let skipped = make("youtube:123456789ac", "Night", "Echo");
        let history = [
            crate::models::Listen {
                key: recording_key(&skipped),
                artist: "Echo".into(),
                seconds: 4.,
                ratio: 0.02,
                skipped: true,
            },
            crate::models::Listen {
                key: "past".into(),
                artist: "Sky".into(),
                seconds: 180.,
                ratio: 0.96,
                skipped: false,
            },
        ];
        let data: UnifiedTaste = serde_json::from_value(json!({
            "controls":{"mutedArtists":["Quiet"]},
            "youtubeLiked":[{"id":"123456789ab","title":"River","artist":"Reed"}]
        }))
        .unwrap();
        let profile = Profile::new(
            &data,
            &library,
            &[],
            std::slice::from_ref(&youtube),
            &history,
        );
        assert_eq!(profile.recent[0].id, youtube.id);
        assert_eq!(profile.radio_seed("Reed songs", 0).unwrap(), "Sky songs");
        let radio = profile.rank(
            library
                .iter()
                .cloned()
                .chain([youtube.clone(), skipped.clone()]),
            &library[..1],
            None,
            None,
            8,
        );
        assert_eq!(radio[0].id, "c");
        assert_eq!(radio.len(), 3);
        assert!(!radio
            .iter()
            .any(|s| s.artist == "Echo" || s.artist == "Quiet" || s.id == "a"));
        let mut discovery = Discovery::default();
        discovery.configure(profile);
        let day = discovery.daily_mix(91);
        assert!(day.iter().any(|s| s.id == youtube.id));
        assert!(day
            .iter()
            .all(|s| s.artist != "Quiet" && s.artist != "Echo"));
        assert_eq!(day.len(), 4);
        let mut second = history.clone();
        second[0].skipped = false;
        second[0].seconds = 180.;
        second[0].ratio = 1.;
        let after = Profile::new(&data, &library, &[], &[], &second);
        let new = after.rank(library.iter().cloned().chain([skipped]), &[], None, None, 8);
        assert_eq!(new.iter().filter(|s| s.artist == "Echo").count(), 1);
    }
}
