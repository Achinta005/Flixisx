//! Resolve a catalog reference to an authorized file in the signed-in Flixisx library.
//! Only the file's library identifier reaches the media session API.
use super::*;
use std::collections::HashMap;

#[derive(Clone)]
pub(super) enum CopyStatus {
    Ready(Item),
    Ambiguous(Vec<Item>),
    Missing,
}

#[derive(Default)]
pub(super) struct LibraryCopies {
    files: HashMap<String, Item>,
    titles: HashMap<String, Vec<Item>>,
}

fn key(value: &str) -> String {
    value
        .chars()
        .filter(|c| c.is_alphanumeric())
        .flat_map(char::to_lowercase)
        .collect()
}

impl LibraryCopies {
    pub fn index(library: &[Item]) -> Self {
        let mut index = Self::default();
        for t in library
            .iter()
            .filter(|t| !t.is_video() && t.youtube_id().is_none())
        {
            index.files.insert(t.id.clone(), t.clone());
            if !t.title.trim().is_empty() {
                index
                    .titles
                    .entry(key(title(t)))
                    .or_default()
                    .push(t.clone());
            }
        }
        index
    }

    pub fn status(&self, entry: &Item, links: &HashMap<String, String>) -> CopyStatus {
        let Some(video) = entry.youtube_id() else {
            return if entry.shared() || self.files.contains_key(&entry.id) || entry.is_video() {
                CopyStatus::Ready(entry.clone())
            } else {
                CopyStatus::Missing
            };
        };
        if let Some(id) = links.get(video) {
            return match self.files.get(id) {
                Some(file) => CopyStatus::Ready(file.clone()),
                None => CopyStatus::Missing,
            };
        }
        let Some(matches) = self.titles.get(&key(title(entry))) else {
            return CopyStatus::Missing;
        };
        let artist = key(&entry.artist);
        if !taste::usable_artist(&entry.artist) || artist.is_empty() {
            return CopyStatus::Missing;
        }
        let candidates: Vec<Item> = matches
            .iter()
            .filter(|t| {
                key(&t.artist) == artist
                    && (entry.duration <= 0.
                        || t.duration <= 0.
                        || (entry.duration - t.duration).abs() <= 5.)
            })
            .cloned()
            .collect();
        match candidates.len() {
            0 => CopyStatus::Missing,
            1 => CopyStatus::Ready(candidates.into_iter().next().unwrap()),
            _ => CopyStatus::Ambiguous(candidates),
        }
    }

    fn resolve(&self, entry: &Item, links: &HashMap<String, String>) -> Option<Item> {
        match self.status(entry, links) {
            CopyStatus::Ready(item) => Some(item),
            CopyStatus::Ambiguous(_) | CopyStatus::Missing => None,
        }
    }
}

impl FlixisxApp {
    pub(super) fn copy_status(&self, entry: &Item) -> CopyStatus {
        self.copies.status(entry, &self.config.library_links)
    }

    pub(super) fn playable(&self, entry: &Item) -> Option<Item> {
        self.copies.resolve(entry, &self.config.library_links)
    }

    pub(super) fn can_play(&self, entry: &Item) -> bool {
        self.playable(entry).is_some()
            || entry
                .youtube_id()
                .is_some_and(crate::youtube::YouTubeMusicAdapter::is_valid_video_id)
    }

    pub(super) fn playback_hint(&self, entry: &Item) -> String {
        match self.copy_status(entry) {
            CopyStatus::Ready(t) => format!("Play · {}", t.title),
            CopyStatus::Ambiguous(_) | CopyStatus::Missing if self.can_play(entry) => {
                "Play via YouTube Music".into()
            }
            CopyStatus::Ambiguous(list) => {
                format!("Choose recording ({} matches in library)", list.len())
            }
            CopyStatus::Missing => "Unavailable in library".into(),
        }
    }

    pub(super) fn play_copies(&mut self, ui: &mut Ui, items: &[Item]) {
        if !items.iter().any(|t| t.youtube_id().is_some()) {
            return;
        }
        let available = items.iter().filter(|t| self.can_play(t)).count();
        let in_library = items.iter().filter(|t| self.playable(t).is_some()).count();
        let r = row(ui, 48.);
        let info = if available == 0 {
            "Unavailable in library · add audio files to play.".to_owned()
        } else if in_library == items.len() {
            format!("{in_library} of {} available in your library", items.len())
        } else if in_library > 0 {
            format!(
                "{in_library} in library · {} playable via YouTube Music",
                available - in_library
            )
        } else {
            format!("{available} playable via YouTube Music")
        };
        clipped(
            ui.painter(),
            r.left_center(),
            r.width() - if available == 0 { 0. } else { 151. },
            &info,
            semibold(13.),
            INK_SOFT,
        );
        if available > 0
            && self.action(
                ui,
                Rect::from_center_size(r.right_center() - vec2(68., 0.), vec2(136., 32.)),
                Icon::Play,
                "Play all",
                true,
            )
        {
            if let Some(first) = items.iter().position(|t| self.can_play(t)) {
                self.play_list(items.to_vec(), first);
            }
        }
    }

    pub(super) fn choose_copy(
        &self,
        ui: &mut Ui,
        entry: &Item,
        query: &mut String,
        target: &mut Option<String>,
    ) {
        ui.label(
            RichText::new(format!("{}  ·  {}", title(entry), artist(entry))).font(semibold(14.)),
        );
        ui.label("Choose your uploaded copy to play this song in Flixisx. The link is saved for this account on this device.");
        ui.add(
            TextEdit::singleline(query)
                .hint_text("Search uploaded songs")
                .desired_width(f32::INFINITY)
                .margin(Margin::symmetric(12, 10)),
        );
        let filter = query.trim().to_lowercase();
        let mut candidates: Vec<_> = self
            .tracks
            .iter()
            .filter(|t| !t.is_video() && t.youtube_id().is_none())
            .filter(|t| {
                filter.is_empty()
                    || t.title.to_lowercase().contains(&filter)
                    || t.artist.to_lowercase().contains(&filter)
            })
            .collect();
        let title_key = key(title(entry));
        candidates.sort_by_cached_key(|t| key(title(t)) != title_key);
        if candidates.is_empty() {
            ui.label("No matching upload. Add your file in Library → Folders.");
        } else {
            vertical_scroll()
                .max_height(180.)
                .id_salt(("copies", &filter))
                .show(ui, |ui| {
                    for song in candidates {
                        let name = format!(
                            "{}  ·  {}  ·  {}",
                            title(song),
                            artist(song),
                            format_duration(song.duration)
                        );
                        if ui
                            .selectable_label(target.as_ref() == Some(&song.id), &name)
                            .clicked()
                        {
                            *target = Some(song.id.clone());
                        }
                    }
                });
        }
        if ui.link("Find on YouTube Music ↗").clicked() {
            Self::open_youtube(ui, entry);
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    fn entry(id: &str, artist: &str, duration: f64) -> Item {
        Arc::new(Track {
            id: id.into(),
            title: "Lost in the city".into(),
            artist: artist.into(),
            duration,
            ..Default::default()
        })
    }
    #[test]
    fn matching_is_limited_to_unambiguous_library_files() {
        let yt = entry("youtube:abcdefghijk", "Singer", 201.);
        let a = entry("a", "Singer", 202.);
        let b = entry("b", "Singer", 203.);
        let mut links = HashMap::new();
        let copies = LibraryCopies::index(&[
            yt.clone(),
            a.clone(),
            entry("c", "Other", 201.),
            entry("d", "Singer", 260.),
        ]);
        assert!(matches!(copies.status(&yt, &links), CopyStatus::Ready(ref x) if x.id == "a"));
        let copies = LibraryCopies::index(&[a, b, yt.clone()]);
        assert!(
            matches!(copies.status(&yt, &links), CopyStatus::Ambiguous(ref list) if list.len() == 2)
        );
        links.insert("abcdefghijk".into(), "b".into());
        assert!(matches!(copies.status(&yt, &links), CopyStatus::Ready(ref x) if x.id == "b"));
        links.insert("abcdefghijk".into(), yt.id.clone());
        assert!(matches!(copies.status(&yt, &links), CopyStatus::Missing));
    }
}
