use super::discover::Results;
use super::*;
use crate::catalog::Collection;
use std::collections::BTreeMap;

#[derive(Default, Copy, Clone, PartialEq, Eq, Hash)]
pub(super) enum LibraryView {
    #[default]
    Songs,
    Albums,
    Artists,
    Folders,
}

impl LibraryView {
    fn keys(self, t: &Track) -> Vec<&str> {
        match self {
            Self::Albums => vec![t.album.trim()],
            Self::Artists => t.artist.split([',', ';']).map(str::trim).collect(),
            _ => Vec::new(),
        }
    }
    pub(super) fn matches(self, t: &Track, group: &str) -> bool {
        self.keys(t)
            .iter()
            .any(|key| key.eq_ignore_ascii_case(group))
    }
}

impl FlixisxApp {
    pub(super) fn collection_grid(&mut self, ui: &mut Ui, collections: &[Collection]) {
        let cols = (ui.available_width() / 166.).floor().clamp(2., 6.) as usize;
        for chunk in collections.chunks(cols) {
            let width = (ui.available_width() - 14. * (cols - 1) as f32) / cols as f32;
            let strip = row(ui, width + 66.);
            if !ui.is_rect_visible(strip) {
                continue;
            }
            for (i, c) in chunk.iter().enumerate() {
                let art = Rect::from_min_size(
                    strip.min + vec2(i as f32 * (width + 14.), 0.),
                    Vec2::splat(width),
                );
                let rect = Rect::from_min_size(art.min, vec2(width, width + 52.));
                let res = hit(ui, rect, &c.title).on_hover_text(&c.title);
                let p = ui.painter();
                let round = matches!(c.kind, Kind::Artist | Kind::Channel);
                let radius = if round { (width / 2.) as u8 } else { 10 };
                let tex = c.art.as_deref().filter(|u| !u.is_empty()).and_then(|url| {
                    self.covers
                        .get(&self.rt, &self.api, &format!("catalog:{}", c.id), Some(url))
                });
                if let Some(tex) = tex {
                    draw_cover_image(p, art, tex, radius.into(), Color32::WHITE);
                } else {
                    p.rect_filled(art, radius, cover_tint(&c.id));
                    self.assets.icon(
                        p,
                        if round { Icon::Artist } else { Icon::Disc },
                        art.center(),
                        36.,
                        INK_MUTED,
                    );
                }
                clipped(
                    p,
                    art.left_bottom() + vec2(1., 17.),
                    width - 2.,
                    &c.title,
                    semibold(14.),
                    if res.hovered() { ACCENT } else { INK_PRIMARY },
                );
                let sub = c
                    .subtitle
                    .as_deref()
                    .filter(|s| !s.is_empty())
                    .unwrap_or(c.kind.label());
                clipped(
                    p,
                    art.left_bottom() + vec2(1., 37.),
                    width - 2.,
                    sub,
                    FontId::proportional(12.),
                    INK_MUTED,
                );
                if res.clicked() {
                    self.open_collection(c);
                }
            }
        }
    }
    pub(super) fn library_tabs(&mut self, ui: &mut Ui) {
        if let Some(view) = self.tabs(
            ui,
            self.library_view,
            &[
                (LibraryView::Songs, Icon::Music, "Songs"),
                (LibraryView::Albums, Icon::Disc, "Albums"),
                (LibraryView::Artists, Icon::Artist, "Artists"),
                (LibraryView::Folders, Icon::Folder, "Folders"),
            ],
        ) {
            self.discovery.clear();
            if view == LibraryView::Folders || self.library_view == LibraryView::Folders {
                self.search.clear();
            }
            self.library_view = view;
            self.selected_folder = None;
            self.group = None;
        }
    }

    pub(super) fn library(&mut self, ui: &mut Ui) {
        if self.discovery.browsing() {
            self.collection_detail(ui);
            return;
        }
        match self.library_view {
            LibraryView::Folders => self.render_folders(ui),
            LibraryView::Songs => self.songs(ui),
            _ if self.group.is_none() => self.render_groups(ui),
            _ => {
                let head = row(ui, 48.);
                let back = self.icon_button(
                    ui,
                    head.left_center() + vec2(16., 0.),
                    Icon::Back,
                    "Back",
                    INK_SOFT,
                );
                clipped(
                    ui.painter(),
                    head.left_center() + vec2(42., 0.),
                    head.width() - 50.,
                    self.group.as_deref().unwrap_or_default(),
                    display_font(19.),
                    INK_PRIMARY,
                );
                if back.clicked() {
                    self.group = None;
                }
                self.render_collection(ui);
            }
        }
    }

    fn render_groups(&mut self, ui: &mut Ui) {
        let by_artist = self.library_view == LibraryView::Artists;
        let mut groups: BTreeMap<String, (&str, usize, &Item)> = BTreeMap::new();
        let q = self.search.trim().to_lowercase();
        for track in self.tracks.iter().filter(|t| !t.is_video()) {
            for label in self.library_view.keys(track) {
                if label.is_empty() || !label.to_lowercase().contains(&q) {
                    continue;
                }
                groups
                    .entry(label.to_lowercase())
                    .or_insert((label, 0, track))
                    .1 += 1;
            }
        }
        let kind = if by_artist { Kind::Artist } else { Kind::Album };
        let groups: Vec<_> = groups
            .into_values()
            .map(|(name, n, t)| (name.to_owned(), n, t.clone()))
            .collect();
        let results = self.results(kind, &self.search.clone(), false);
        vertical_scroll()
            .id_salt(("groups", self.library_view, self.search.clone()))
            .show(ui, |ui| {
                if !groups.is_empty() {
                    self.local_groups(ui, groups, by_artist);
                }
                self.catalog_grid(ui, kind, &results);
            });
    }

    fn section(&self, ui: &mut Ui, name: &str) -> Rect {
        let r = row(ui, 50.);
        clipped(
            ui.painter(),
            r.left_center(),
            r.width() - 88.,
            name,
            display_font(20.),
            INK_PRIMARY,
        );
        r
    }

    fn pager(&self, ui: &mut Ui, h: Rect, mut offset: usize, total: usize, cols: usize) -> usize {
        let end = total.saturating_sub(cols);
        offset = offset.min(end);
        if end > 0 {
            for (icon, shift, name) in [
                (Icon::Left, 54., "Previous page"),
                (Icon::Right, 17., "Next page"),
            ] {
                let prev = shift > 20.;
                let enabled = if prev { offset > 0 } else { offset < end };
                if self
                    .icon_button(
                        ui,
                        h.right_center() - vec2(shift, 0.),
                        icon,
                        name,
                        if enabled { INK_PRIMARY } else { INK_DIM },
                    )
                    .clicked()
                {
                    offset = if prev {
                        offset.saturating_sub(cols)
                    } else {
                        (offset + cols).min(end)
                    };
                }
            }
        }
        offset
    }

    fn local_groups(&mut self, ui: &mut Ui, groups: Vec<(String, usize, Item)>, artists: bool) {
        let h = self.section(
            ui,
            if artists {
                "Your artists"
            } else {
                "Your albums"
            },
        );
        let cols = (h.width() / 212.).floor().clamp(1., 5.) as usize;
        let offset = self.pager(ui, h, self.discovery.group_offset, groups.len(), cols);
        self.discovery.group_offset = offset;
        let width = (h.width() + 10.) / cols as f32 - 10.;
        let band = row(ui, 72.);
        for (i, (name, n, t)) in groups.into_iter().skip(offset).take(cols).enumerate() {
            let r = Rect::from_min_size(
                band.min + vec2((width + 10.) * i as f32, 0.),
                vec2(width, 64.),
            );
            let res = hit(ui, r, &name).on_hover_text(&name);
            let p = ui.painter();
            p.rect_filled(r, 10, if res.hovered() { BG_HIGH } else { BG_ELEVATED });
            let art = Rect::from_min_size(r.min + vec2(7., 7.), Vec2::splat(50.));
            self.cover(p, art, &t, if artists { 25 } else { 6 });
            let at = art.right_center() + vec2(12., -10.);
            clipped(
                p,
                at,
                width - 80.,
                &name,
                semibold(14.),
                if res.hovered() {
                    ACCENT_SOFT
                } else {
                    INK_PRIMARY
                },
            );
            clipped(
                p,
                at + vec2(0., 21.),
                width - 80.,
                &count(n as u64, "song"),
                FontId::proportional(12.),
                INK_MUTED,
            );
            if res.clicked() {
                self.group = Some(name);
                self.search.clear();
                self.discovery.clear();
            }
        }
    }

    pub(super) fn catalog_grid(&mut self, ui: &mut Ui, kind: Kind, res: &Results) {
        let searching = !self.search.trim().is_empty();
        let heading = if searching {
            format!("{} on YouTube", kind.label())
        } else {
            format!("{} for you", kind.label())
        };
        let r = self.section(ui, &heading);
        self.assets.icon(
            ui.painter(),
            Icon::Youtube,
            r.right_center() - vec2(14., 0.),
            21.,
            INK_MUTED,
        );
        self.collection_grid(ui, &res.collections);
        let bottom = row(ui, 45.);
        if ui.is_rect_visible(bottom.expand(180.)) {
            self.feed_status(ui, bottom, kind, res, res.collections.is_empty());
        }
    }

    fn feed_status(&mut self, ui: &mut Ui, r: Rect, kind: Kind, res: &Results, empty: bool) {
        if let Some(err) = &res.error {
            clipped(
                ui.painter(),
                r.left_center(),
                r.width() - 110.,
                err,
                FontId::proportional(12.),
                INK_MUTED,
            );
            if self.action(
                ui,
                Rect::from_center_size(r.right_center() - vec2(46., 0.), vec2(92., 31.)),
                Icon::Refresh,
                "Retry",
                false,
            ) {
                self.retry(kind, false);
            }
        } else if res.busy {
            ui.put(
                Rect::from_center_size(r.center(), Vec2::splat(20.)),
                egui::Spinner::new().color(ACCENT),
            );
        } else if res.more {
            self.load_page(kind);
        } else if empty {
            text(
                ui.painter(),
                r.left_center(),
                "No matches. Try a different search.",
                FontId::proportional(13.),
                INK_MUTED,
            );
        }
    }

    pub(super) fn songs(&mut self, ui: &mut Ui) {
        let query = self.search.trim().to_owned();
        let mut res = self.results(Kind::Song, &query, false);
        let mut list = self.filtered_tracks();
        list.retain(|t| t.youtube_id().is_none());
        let uploads = list.len();
        list.append(&mut res.songs);
        let heading = row(ui, 48.);
        let title = if !query.is_empty() {
            format!("{} library   ·   {} YouTube", uploads, list.len() - uploads)
        } else {
            format!(
                "{} uploaded   ·   {} from YouTube",
                uploads,
                list.len() - uploads
            )
        };
        clipped(
            ui.painter(),
            heading.left_center(),
            heading.width() - 120.,
            &title,
            semibold(13.),
            INK_SOFT,
        );
        if uploads > 0
            && self.action(
                ui,
                Rect::from_center_size(heading.right_center() - vec2(52., 0.), vec2(104., 32.)),
                Icon::Shuffle,
                "Shuffle",
                false,
            )
        {
            let mut order = list[..uploads].to_vec();
            fastrand::shuffle(&mut order);
            self.play_list(order, 0);
        }
        let size = if ui.available_height() < 465. {
            54.
        } else {
            61.
        };
        let total = list.len();
        vertical_scroll()
            .id_salt(("music-songs", self.tab, &query))
            .auto_shrink([false, false])
            .show_rows(ui, size, total + 1, |ui, rows| {
                if rows.end + 4 >= total && res.more {
                    self.load_page(Kind::Song);
                }
                for i in rows {
                    let r = row(ui, size);
                    if i == total {
                        self.feed_status(ui, r, Kind::Song, &res, total == 0);
                        continue;
                    }
                    let track = &list[i];
                    ui.push_id((&track.id, i), |ui| {
                        if self.track_row(ui, r, track, i) {
                            if i < uploads {
                                self.play_list(list[..uploads].to_vec(), i);
                            } else {
                                self.play_list(list[uploads..].to_vec(), i - uploads);
                            }
                        }
                    });
                }
            });
    }

    pub(super) fn home_shelves(&mut self, ui: &mut Ui) {
        let res = self.results(Kind::Song, "", false);
        let recent = self.discovery.profile.recent.clone();
        let mix = self.discovery.mix.clone();
        self.shelf(ui, "Recently played", &recent, true);
        if recent.is_empty() {
            let r = row(ui, 34.);
            text(
                ui.painter(),
                r.left_center(),
                "Songs you play will appear here.",
                FontId::proportional(13.),
                INK_MUTED,
            );
        }
        ui.add_space(10.);
        // Recommendations can arrive later without blocking the library.
        if mix.is_empty() && res.busy {
            return;
        }
        self.shelf(ui, "You may like", &mix, false);
        if res.error.is_some() || mix.is_empty() {
            let r = row(ui, 44.);
            self.feed_status(ui, r, Kind::Song, &res, mix.is_empty());
        }
        ui.add_space(8.);
    }

    fn shelf(&mut self, ui: &mut Ui, label: &str, items: &[Item], recent: bool) {
        let h = self.section(ui, label);
        if items.is_empty() {
            return;
        }
        let cols = if recent {
            (h.width() / 245.).floor().clamp(1., 5.) as usize
        } else {
            (h.width() / 158.).floor().clamp(2., 7.) as usize
        };
        let mut offset = if recent {
            self.discovery.recent_offset
        } else {
            self.discovery.mix_offset
        };
        offset = self.pager(ui, h, offset, items.len(), cols);
        if recent {
            self.discovery.recent_offset = offset;
        } else {
            self.discovery.mix_offset = offset;
        }
        let gap = if recent { 10. } else { 14. };
        let width = (h.width() - gap * (cols - 1) as f32) / cols as f32;
        let strip = row(ui, if recent { 64. } else { width + 51. });
        if !ui.is_rect_visible(strip) {
            return;
        }
        for (i, t) in items.iter().enumerate().skip(offset).take(cols) {
            let r = Rect::from_min_size(
                strip.min + vec2((i - offset) as f32 * (width + gap), 0.),
                vec2(width, strip.height()),
            );
            let youtube = t.youtube_id().is_some();
            let tip = if youtube {
                self.playback_hint(t)
            } else {
                t.title.clone()
            };
            let res = hit(ui, r, &tip).on_hover_text(tip);
            let p = ui.painter();
            let (art, at, space) = if recent {
                p.rect_filled(r, 10, if res.hovered() { BG_HIGH } else { BG_ELEVATED });
                let art = Rect::from_min_size(r.min + vec2(7., 7.), Vec2::splat(50.));
                (art, art.right_center() + vec2(12., -10.), width - 80.)
            } else {
                let art = Rect::from_min_size(r.min, Vec2::splat(width));
                (art, art.left_bottom() + vec2(1., 17.), width - 2.)
            };
            self.cover(p, art, t, if recent { 6 } else { 10 });
            if youtube {
                let badge = art.right_top() + vec2(-15., 15.);
                p.circle_filled(badge, 11., Color32::from_black_alpha(191));
                self.assets.icon(p, Icon::Youtube, badge, 15., INK_PRIMARY);
            }
            if res.hovered() {
                let center = if recent {
                    art.center()
                } else {
                    art.right_bottom() - vec2(26., 26.)
                };
                p.circle_filled(center, 17., ACCENT);
                self.assets.icon(
                    p,
                    if !self.can_play(t) {
                        Icon::Link
                    } else {
                        Icon::Play
                    },
                    center,
                    16.,
                    BG_CHROME,
                );
            }
            clipped(
                p,
                at,
                space,
                title(t),
                semibold(14.),
                if res.hovered() {
                    ACCENT_SOFT
                } else {
                    INK_PRIMARY
                },
            );
            clipped(
                p,
                at + vec2(0., 21.),
                space,
                artist(t),
                FontId::proportional(12.),
                INK_MUTED,
            );
            if res.clicked() {
                self.play_list(items.to_vec(), i);
            }
        }
    }
}
