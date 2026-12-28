use super::*;

fn length(tracks: &[Item]) -> String {
    let n = tracks.len();
    let seconds = tracks.iter().map(|t| t.duration).sum::<f64>();
    let minutes = (seconds / 60.).round() as u64;
    let count = count(n as u64, "track");
    match minutes {
        0 => count,
        1..60 => format!("{count}   •   {minutes} min"),
        _ => format!("{count}   •   {} hr {} min", minutes / 60, minutes % 60),
    }
}

impl FlixisxApp {
    pub(super) fn render_collection(&mut self, ui: &mut Ui) {
        let list = self.filtered_tracks();
        let home = self.tab == NavTab::Home && self.search.trim().is_empty();
        let compact = ui.available_height() < 520. || ui.available_width() < 640.;
        let id = (
            self.mode,
            self.tab,
            &self.search,
            &self.selected_folder,
            self.playlist.as_ref().map(|p| &p.id),
        );
        vertical_scroll()
            .id_salt(id)
            .auto_shrink([false, false])
            .show(ui, |ui| {
                if home
                    && (!list.is_empty()
                        || (self.mode == AppMode::Music && !self.discovery.mix.is_empty()))
                {
                    self.spotlight(ui, &list, compact);
                    ui.add_space(if compact { 10. } else { 16. });
                }
                if home && list.is_empty() && self.library_offline {
                    self.empty(
                        ui,
                        Icon::Link,
                        "You’re offline. Flixisx will reconnect automatically.",
                    );
                    return;
                }
                if home && self.mode == AppMode::Music && !self.library_offline {
                    self.home_shelves(ui);
                    if list.is_empty() {
                        return;
                    }
                }
                if self.mode == AppMode::Movies && self.tab == NavTab::Home {
                    self.folder_filters(ui);
                }
                let can_add = self.playlist.is_some() && self.playlist_items.is_some();
                if list.is_empty() && !can_add {
                    let (icon, msg) = if self.playlist.is_some() && self.playlist_items.is_none() {
                        (Icon::Playlist, "Opening playlist…")
                    } else if !self.search.is_empty() {
                        (Icon::Search, "No matches. Try another search.")
                    } else if self.tab == NavTab::Favourites {
                        (Icon::Heart, "Select the heart on a track to save it here.")
                    } else if self.playlist.is_some() || self.selected_folder.is_some() {
                        (Icon::Folder, "Nothing in here yet.")
                    } else if self.mode == AppMode::Movies {
                        (Icon::Movie, "No movies in your library yet.")
                    } else {
                        (Icon::Music, "No music in your library yet.")
                    };
                    self.empty(ui, icon, msg);
                    return;
                }

                let heading = row(ui, if compact { 48. } else { 56. });
                let name = if home {
                    "Recently added".to_owned()
                } else if !self.search.trim().is_empty() {
                    format!("Search results  ·  {}", list.len())
                } else if self.mode == AppMode::Music {
                    length(&list)
                } else {
                    count(list.len() as u64, "video")
                };
                let shuffle =
                    !home && self.mode == AppMode::Music && list.iter().any(|t| self.can_play(t));
                let button_space = if shuffle { 110. } else { 0. };
                let available = heading.width() - button_space - if can_add { 139. } else { 0. };
                clipped(
                    ui.painter(),
                    heading.left_center(),
                    available,
                    &name,
                    if home {
                        display_font(21.)
                    } else {
                        semibold(14.)
                    },
                    if home { INK_PRIMARY } else { INK_SOFT },
                );
                if let Some(playlist) = self.playlist.as_ref().filter(|_| can_add) {
                    let r = Rect::from_center_size(
                        heading.right_center() - vec2(button_space + 62., 0.),
                        vec2(124., 32.),
                    );
                    if self.action(ui, r, Icon::Add, "Add songs", true) {
                        self.editor =
                            Some(Editor::new(Change::Pick(playlist.id.clone(), Vec::new())));
                    }
                    if list.is_empty() {
                        let msg = if self.search.trim().is_empty() {
                            "Choose Add songs to search your library and YouTube."
                        } else {
                            "No matches. Try another search."
                        };
                        self.empty(ui, Icon::Playlist, msg);
                        return;
                    }
                }
                if home {
                    let rect = Rect::from_center_size(
                        heading.right_center() - vec2(37., 0.),
                        vec2(74., 34.),
                    );
                    let all = hit(ui, rect, "View all");
                    let color = if all.hovered() { ACCENT } else { INK_SOFT };
                    text(
                        ui.painter(),
                        rect.left_center(),
                        "View all",
                        semibold(12.5),
                        color,
                    );
                    self.assets.icon(
                        ui.painter(),
                        Icon::Arrow,
                        rect.right_center() - vec2(10., 0.),
                        16.,
                        color,
                    );
                    if all.clicked() {
                        self.navigate(NavTab::Library);
                    }
                } else if shuffle {
                    let r = Rect::from_center_size(
                        heading.right_center() - vec2(50., 0.),
                        vec2(99., 32.),
                    );
                    if self.action(ui, r, Icon::Shuffle, "Shuffle", false) {
                        let mut order: Vec<_> =
                            list.iter().filter(|t| self.can_play(t)).cloned().collect();
                        fastrand::shuffle(&mut order);
                        self.play_list(order, 0);
                    }
                }

                if self.playlist.is_some() {
                    self.play_copies(ui, &list);
                }
                for (i, track) in list.iter().enumerate() {
                    let r = row(ui, if compact { 55. } else { 61. });
                    if ui.is_rect_visible(r) {
                        ui.push_id((&track.id, i), |ui| {
                            if self.track_row(ui, r, track, i) {
                                self.play_list(list.clone(), i);
                            }
                        });
                    }
                }
                ui.add_space(14.);
            });
    }

    fn spotlight(&mut self, ui: &mut Ui, list: &[Item], compact: bool) {
        let movies = self.mode == AppMode::Movies;
        let has_likes = self
            .favourites
            .iter()
            .any(|t| !t.is_video() && t.youtube_id().is_none());
        let pages = if movies {
            list.len().min(5)
        } else if list.is_empty() {
            1
        } else if has_likes {
            3
        } else {
            2
        };
        self.slide %= pages;
        let mut mix;
        let (art, label, heading, sub, button) = if movies {
            let t = &list[self.slide];
            mix = list.to_owned();
            mix.rotate_left(self.slide);
            (
                Art::Cinema,
                "MOVIE SPOTLIGHT",
                title(t),
                format_duration(t.duration),
                "Watch",
            )
        } else if self.slide == 0 {
            let day = SystemTime::now()
                .duration_since(SystemTime::UNIX_EPOCH)
                .unwrap_or_default()
                .as_secs()
                / 86400;
            mix = self.discovery.daily_mix(day);
            if mix.is_empty() {
                // Muted and skipped songs are still available in the user's own library.
                mix = list.to_owned();
                (
                    Art::Record,
                    "YOUR LIBRARY",
                    "All tracks",
                    length(&mix),
                    "Play all",
                )
            } else {
                (
                    Art::Mix,
                    "MADE FOR YOU",
                    "Daily Mix",
                    length(&mix),
                    "Play mix",
                )
            }
        } else if self.slide == 1 {
            mix = list.to_owned();
            (
                Art::Record,
                "YOUR LIBRARY",
                "All tracks",
                length(&mix),
                "Play all",
            )
        } else {
            mix = self
                .favourites
                .iter()
                .filter(|t| !t.is_video() && t.youtube_id().is_none())
                .cloned()
                .collect();
            (
                Art::Favourites,
                "SAVED BY YOU",
                "Favourites",
                length(&mix),
                "Play all",
            )
        };
        let height = if compact {
            182.
        } else if movies {
            (ui.available_width() * 0.245).clamp(216., 364.)
        } else {
            (ui.available_width() * 0.224).clamp(210., 300.)
        };
        let r = row(ui, height);
        let p = ui.painter();
        let tex = self.assets.photo(ui.ctx());
        draw_cover_image(p, r, tex, 17.into(), Color32::WHITE);
        if !matches!(art, Art::Mix) {
            p.rect_filled(r, 17, Color32::from_black_alpha(134));
        }
        let x = r.left() + if compact { 24. } else { 36. };
        let top = r.center().y - if compact { 58. } else { 78. };
        self.assets
            .icon(p, Icon::Wave, pos2(x + 9., top), 19., ACCENT_SOFT);
        caps(p, pos2(x + 26., top), label, ACCENT_SOFT);
        let size = if movies {
            let target = if compact { 29. } else { 42. };
            let w = p
                .layout_no_wrap(heading.to_owned(), display_font(target), INK_PRIMARY)
                .size()
                .x;
            (target * r.width() * 0.65 / w.max(1.)).clamp(22., target)
        } else if compact {
            40.
        } else {
            55.
        };
        clipped(
            p,
            pos2(x - 2., top + if compact { 33. } else { 44. }),
            r.width() * 0.65,
            heading,
            display_font(size),
            Color32::WHITE,
        );
        text(
            p,
            pos2(x + 1., top + if compact { 72. } else { 96. }),
            &sub,
            FontId::proportional(14.),
            white(213),
        );

        let y = r.center().y + if compact { 55. } else { 69. };
        let size = if compact {
            vec2(107., 34.)
        } else {
            vec2(123., 40.)
        };
        let play = Rect::from_center_size(pos2(x + size.x / 2., y), size);
        if self.action(ui, play, Icon::Play, button, true) {
            self.play_list(mix.clone(), 0);
        }
        if !movies && mix.len() > 1 {
            let shuffle = play.translate(vec2(size.x + 12., 0.));
            if self.action(ui, shuffle, Icon::Shuffle, "Shuffle", false) {
                fastrand::shuffle(&mut mix);
                self.play_list(mix, 0);
            }
        }
        if pages > 1 {
            let center = r.right_bottom() - vec2(40., 37.);
            for (next, icon, name) in [
                (false, Icon::Left, "Previous feature"),
                (true, Icon::Right, "Next feature"),
            ] {
                let c = if next { center } else { center - vec2(40., 0.) };
                let resp = hit(ui, Rect::from_center_size(c, Vec2::splat(34.)), name);
                let p = ui.painter();
                p.circle_filled(
                    c,
                    16.5,
                    if resp.hovered() {
                        BG_ELEVATED
                    } else {
                        Color32::from_black_alpha(106)
                    },
                );
                p.circle_stroke(c, 16., Stroke::new(1.0_f32, white(96)));
                self.assets.icon(p, icon, c, 18., INK_PRIMARY);
                if resp.clicked() {
                    self.slide = (self.slide + if next { 1 } else { pages - 1 }) % pages;
                }
            }
            if r.width() > 530. {
                let mut x = center.x - 76.;
                for i in (0..pages).rev() {
                    let (w, color) = if i == self.slide {
                        (17., INK_PRIMARY)
                    } else {
                        (5., white(100))
                    };
                    let dot = Rect::from_center_size(pos2(x - w / 2., center.y), vec2(w, 5.));
                    ui.painter().rect_filled(dot, 3, color);
                    x -= w + 6.;
                }
            }
        }
    }

    pub(super) fn action(
        &self,
        ui: &mut Ui,
        rect: Rect,
        icon: Icon,
        label: &str,
        primary: bool,
    ) -> bool {
        let res = hit(ui, rect, label);
        let p = ui.painter();
        let color = if primary {
            p.rect_filled(rect, 22, if res.hovered() { ACCENT_SOFT } else { ACCENT });
            BG_CHROME
        } else {
            p.rect_filled(rect, 22, white(if res.hovered() { 44 } else { 19 }));
            p.rect_stroke(
                rect,
                22,
                Stroke::new(1.0_f32, white(72)),
                StrokeKind::Inside,
            );
            INK_PRIMARY
        };
        let font = semibold(if rect.height() < 36. { 12. } else { 13.5 });
        let width = p
            .layout_no_wrap(label.to_owned(), font.clone(), color)
            .size()
            .x;
        let center = rect.center() - vec2(width / 2. + 4., 0.);
        self.assets.icon(p, icon, center, 17., color);
        text(p, center + vec2(16., 0.), label, font, color);
        res.clicked()
    }

    pub(super) fn track_row(&mut self, ui: &mut Ui, r: Rect, track: &Item, i: usize) -> bool {
        let playable = self.playable(track);
        let can_play = self.can_play(track);
        let current = self
            .current_track
            .as_ref()
            .is_some_and(|t| t.id == track.id || playable.as_ref().is_some_and(|p| p.id == t.id));
        let compact = r.width() < 530.;
        let response = hit(
            ui,
            Rect::from_min_max(r.min, r.max - vec2(153., 0.)),
            &track.title,
        );
        let youtube = track.youtube_id().is_some();
        let hovered = response.hovered();
        let p = ui.painter();
        let hot = ui.ctx().animate_bool_with_time(
            response.id.with("hover"),
            hovered || ui.rect_contains_pointer(r),
            0.12,
        );
        if current || hot > 0. {
            let tint = if current {
                ACCENT.gamma_multiply(0.09)
            } else {
                white((11. * hot) as u8)
            };
            p.rect_filled(r, 9, tint);
        }
        let num = r.left_center() + vec2(18., 0.);
        if hovered {
            self.assets.icon(
                p,
                if !can_play { Icon::Link } else { Icon::Play },
                num,
                16.,
                INK_PRIMARY,
            );
        } else if current && self.player.snapshot().active {
            let t = if self.player.snapshot().paused {
                0.
            } else {
                self.started_at.elapsed().as_secs_f64()
            };
            paint_equalizer(p, Rect::from_center_size(num, Vec2::splat(17.)), t, ACCENT);
        } else {
            p.text(
                num,
                Align2::CENTER_CENTER,
                format!("{:02}", i + 1),
                FontId::proportional(12.),
                INK_DIM,
            );
        }
        let w = if track.is_video() && !compact {
            72.
        } else {
            42.
        };
        let art = Rect::from_center_size(r.left_center() + vec2(42. + w / 2., 0.), vec2(w, 42.));
        self.cover(p, art, track, 6);
        let saved = self.video_history.get(&self.config, track);
        if let Some(fraction) = saved.and_then(|mark| mark.fraction()) {
            let mut bar = Rect::from_min_size(
                art.left_bottom() + vec2(3., -5.),
                vec2(art.width() - 6., 3.),
            );
            p.rect_filled(bar, 2, Color32::from_black_alpha(175));
            bar.set_width(bar.width() * fraction);
            p.rect_filled(bar, 2, ACCENT);
        }
        let resume = saved.map(|mark| format!("Resume at {}", format_duration(mark.position)));
        let start = art.right_center() + vec2(14., 0.);
        let space = r.right() - start.x - if compact { 151. } else { 245. };
        clipped(
            p,
            start - vec2(0., 10.),
            space,
            title(track),
            semibold(14.),
            if current { ACCENT } else { INK_PRIMARY },
        );
        clipped(
            p,
            start + vec2(0., 11.),
            space,
            resume.as_deref().unwrap_or_else(|| artist(track)),
            FontId::proportional(12.),
            if resume.is_some() {
                ACCENT_SOFT
            } else {
                INK_MUTED
            },
        );
        if !compact && (track.size > 0 || youtube) {
            p.text(
                r.right_center() - vec2(169., 0.),
                Align2::RIGHT_CENTER,
                if youtube && playable.is_some() {
                    "In library".into()
                } else if youtube {
                    "YouTube".to_string()
                } else {
                    format_size(track.size)
                },
                FontId::proportional(12.),
                INK_DIM,
            );
        }
        p.text(
            r.right_center() - vec2(58., 0.),
            Align2::RIGHT_CENTER,
            format_duration(
                saved
                    .filter(|mark| mark.duration > 0.)
                    .map_or(track.duration, |mark| mark.duration),
            ),
            FontId::proportional(12.5),
            INK_SOFT,
        );
        let clicked = response.clicked();
        if youtube {
            response.on_hover_text(self.playback_hint(track));
        } else if track.title != title(track)
            || compact
            || track.title.chars().count() as f32 * 9.0 > space
        {
            response.on_hover_text(format!("{}\n{}", track.title, artist(track)));
        }
        self.favourite(ui, r.right_center() - vec2(131., 0.), track);
        let more = self.icon_button(
            ui,
            r.right_center() - vec2(18., 0.),
            Icon::More,
            "Track options",
            INK_MUTED,
        );
        let popup = more.id.with("options");
        if more.clicked() {
            ui.memory_mut(|m| m.toggle_popup(popup));
        }
        let mut play = clicked;
        egui::popup::popup_below_widget(
            ui,
            popup,
            &more,
            egui::PopupCloseBehavior::CloseOnClick,
            |ui| {
                ui.set_width(234.);
                ui.spacing_mut().item_spacing.y = 6.;
                ui.label(RichText::new(&track.title).font(semibold(13.)));
                ui.label(
                    RichText::new(format!(
                        "{}   ·   {}",
                        artist(track),
                        if youtube {
                            "YouTube Music".to_string()
                        } else {
                            format_size(track.size)
                        }
                    ))
                    .size(12.)
                    .color(INK_MUTED),
                );
                ui.separator();
                let mut options = Vec::new();
                if playable.is_some() {
                    options.push((
                        Icon::Play,
                        if youtube {
                            "Play library copy"
                        } else {
                            "Play now"
                        },
                    ));
                    options.push((Icon::Queue, "Add to queue"));
                }
                if let Some(id) = track.youtube_id() {
                    options.push((Icon::Link, "Choose library copy"));
                    if self.config.library_links.contains_key(id) {
                        options.push((Icon::Unlink, "Remove manual link"));
                    }
                    options.push((Icon::External, "Find on YouTube Music"));
                }
                if track.is_video() && !track.shared() {
                    options.push((Icon::Folder, "Set category"));
                    options.push((Icon::Trash, "Omit video"));
                    if self.sharing.available {
                        options.push((Icon::Artist, "Share video"));
                    }
                }
                if !track.is_video() && !track.shared() {
                    options.push((Icon::Add, "Add to playlist"));
                }
                if self.playlist.is_some() {
                    options.push((Icon::Remove, "Remove from playlist"));
                }
                for (icon, label) in options {
                    let rect = row(ui, 34.);
                    let resp = hit(ui, rect, label);
                    if resp.hovered() {
                        ui.painter().rect_filled(rect, 6, BG_HIGH);
                    }
                    self.assets.icon(
                        ui.painter(),
                        icon,
                        rect.left_center() + vec2(16., 0.),
                        16.,
                        INK_SOFT,
                    );
                    text(
                        ui.painter(),
                        rect.left_center() + vec2(34., 0.),
                        label,
                        semibold(13.),
                        INK_PRIMARY,
                    );
                    if resp.clicked() {
                        match icon {
                            Icon::Folder => {
                                self.editor =
                                    Some(Editor::new(Change::CategorizeVideo(track.clone())))
                            }
                            Icon::Trash => {
                                self.editor = Some(Editor::new(Change::OmitVideo(track.clone())))
                            }
                            Icon::Artist => self.open_share("video", &track.id, title(track)),
                            Icon::Add => self.editor = Some(Editor::add(vec![track.clone()])),
                            Icon::Remove => {
                                if let Some(p) = &self.playlist {
                                    self.editor =
                                        Some(Editor::new(Change::Remove(p.clone(), track.clone())));
                                }
                            }
                            Icon::Link => {
                                self.editor = Some(Editor::new(Change::Link(track.clone())))
                            }
                            Icon::Unlink => {
                                if let Some(id) = track.youtube_id() {
                                    self.config.library_links.remove(id);
                                    self.save_config();
                                }
                            }
                            Icon::External => Self::open_youtube(ui, track),
                            Icon::Queue => {
                                if let Some(copy) = &playable {
                                    self.queue.push(copy.clone());
                                }
                                self.drawer = Some(Drawer::Queue);
                            }
                            _ => play = true,
                        }
                    }
                }
            },
        );
        play
    }

    pub(super) fn open_youtube(ui: &Ui, track: &Track) {
        let mut url = reqwest::Url::parse("https://music.youtube.com/search").unwrap();
        url.query_pairs_mut()
            .append_pair("q", &format!("{} {}", track.title, track.artist));
        ui.ctx().open_url(egui::OpenUrl::new_tab(url.to_string()));
    }

    pub(super) fn video_category_path(&self, id: &str) -> String {
        self.video_category_ancestors(id)
            .into_iter()
            .map(|f| f.name.as_str())
            .collect::<Vec<_>>()
            .join(" / ")
    }

    fn video_category_ancestors(&self, id: &str) -> Vec<&Folder> {
        let mut current = Some(id);
        let mut path = Vec::<&Folder>::new();
        while let Some(id) = current {
            let Some(folder) = self
                .folders
                .iter()
                .find(|f| f.id == id && f.kind.as_deref() == Some("video"))
            else {
                break;
            };
            if path.iter().any(|ancestor| ancestor.id == folder.id) {
                break;
            }
            path.push(folder);
            current = folder.parent_id.as_deref();
        }
        path.reverse();
        path
    }

    pub(super) fn video_category_choices(&self) -> Vec<(String, String)> {
        let mut choices: Vec<_> = self
            .folders
            .iter()
            .filter(|f| f.kind.as_deref() == Some("video"))
            .map(|f| (f.id.clone(), self.video_category_path(&f.id)))
            .collect();
        choices.sort_by_key(|(_, path)| path.to_lowercase());
        choices
    }

    fn video_category_filters(&mut self, ui: &mut Ui) {
        let selected = self.selected_folder.clone();
        let parent = selected.as_deref().filter(|id| !id.is_empty());
        let path: Vec<_> = parent
            .map(|id| {
                self.video_category_ancestors(id)
                    .into_iter()
                    .map(|folder| (folder.id.clone(), folder.name.clone()))
                    .collect()
            })
            .unwrap_or_default();
        let mut children: Vec<_> = self
            .folders
            .iter()
            .filter(|f| f.kind.as_deref() == Some("video") && f.parent_id.as_deref() == parent)
            .cloned()
            .collect();
        children.sort_by_key(|f| f.name.to_lowercase());
        let mut destination = selected.clone();
        egui::Frame::new()
            .fill(BG_ELEVATED)
            .stroke(Stroke::new(1_f32, white(21)))
            .corner_radius(12)
            .inner_margin(Margin::symmetric(12, 9))
            .show(ui, |ui| {
                ui.horizontal_wrapped(|ui| {
                    if ui
                        .selectable_label(selected.is_none(), "All videos")
                        .clicked()
                    {
                        destination = None;
                    }
                    if ui
                        .selectable_label(selected.as_deref() == Some(""), "Uncategorized")
                        .clicked()
                    {
                        destination = Some(String::new());
                    }
                    for (id, name) in &path {
                        ui.label(RichText::new("/").color(INK_MUTED));
                        if ui
                            .selectable_label(selected.as_ref() == Some(id), name)
                            .clicked()
                        {
                            destination = Some(id.clone());
                        }
                    }
                    if self.tab == NavTab::Library {
                        let action = if parent.is_some() {
                            "+ New subcategory"
                        } else {
                            "+ New category"
                        };
                        if ui
                            .button(RichText::new(action).color(ACCENT_SOFT))
                            .clicked()
                        {
                            self.editor =
                                Some(Editor::new(Change::NewCategory(parent.map(str::to_owned))));
                        }
                    }
                });
                if !children.is_empty() {
                    ui.add_space(6.);
                    egui::ScrollArea::horizontal()
                        .id_salt("movie-category-children")
                        .show(ui, |ui| {
                            ui.horizontal(|ui| {
                                for child in &children {
                                    let (tile, _) =
                                        ui.allocate_exact_size(vec2(164., 50.), Sense::hover());
                                    let response = hit(ui, tile, &child.name)
                                        .on_hover_text(self.video_category_path(&child.id));
                                    let painter = ui.painter();
                                    let fill = if response.hovered() {
                                        BG_HIGH
                                    } else {
                                        BG_SURFACE
                                    };
                                    painter.rect_filled(tile, 9, fill);
                                    painter.rect_stroke(
                                        tile,
                                        9,
                                        Stroke::new(1_f32, white(24)),
                                        StrokeKind::Inside,
                                    );
                                    self.assets.icon(
                                        painter,
                                        Icon::Folder,
                                        tile.left_center() + vec2(17., 0.),
                                        17.,
                                        ACCENT_SOFT,
                                    );
                                    clipped(
                                        painter,
                                        tile.left_center() + vec2(31., 0.),
                                        112.,
                                        &child.name,
                                        semibold(13.),
                                        INK_PRIMARY,
                                    );
                                    self.assets.icon(
                                        painter,
                                        Icon::Arrow,
                                        tile.right_center() - vec2(12., 0.),
                                        12.,
                                        INK_MUTED,
                                    );
                                    if response.clicked() {
                                        destination = Some(child.id.clone());
                                    }
                                }
                            });
                        });
                }
            });
        self.selected_folder = destination;
    }

    pub(super) fn folder_filters(&mut self, ui: &mut Ui) {
        if self.mode == AppMode::Movies {
            self.video_category_filters(ui);
            return;
        }
        let mut choices = vec![(None, Icon::Music, "All")];
        choices.extend(
            self.folders
                .iter()
                .filter(|f| f.kind.as_deref() != Some("video"))
                .map(|f| (Some(f.id.as_str()), Icon::Folder, f.name.as_str())),
        );
        if choices.len() > 1 {
            if let Some(id) = self.tabs(ui, self.selected_folder.as_deref(), &choices) {
                self.selected_folder = id.map(str::to_owned);
            }
        }
    }

    pub(super) fn render_playlists(&mut self, ui: &mut Ui) {
        if self.discovery.browsing() {
            self.collection_detail(ui);
            return;
        }
        let head = row(ui, 46.);
        text(
            ui.painter(),
            head.left_center(),
            &count(self.playlists.len() as u64, "playlist"),
            semibold(14.),
            INK_SOFT,
        );
        if self.action(
            ui,
            Rect::from_center_size(head.right_center() - vec2(67., 0.), vec2(134., 34.)),
            Icon::Plus,
            "New playlist",
            true,
        ) {
            self.editor = Some(Editor::new(Change::NewPlaylist(Vec::new())));
        }
        let q = self.search.trim().to_lowercase();
        let lists: Vec<_> = self
            .playlists
            .iter()
            .filter(|l| {
                l.name.to_lowercase().contains(&q) || l.description.to_lowercase().contains(&q)
            })
            .cloned()
            .collect();
        let res = self.results(Kind::Playlist, &self.search.clone(), false);
        vertical_scroll().id_salt(("playlists", &q)).show(ui, |ui| {
            if lists.is_empty() {
                let hint = if q.is_empty() {
                    "Create a playlist with uploads and YouTube songs."
                } else {
                    "No matching saved playlists."
                };
                let r = row(ui, 47.);
                clipped(
                    ui.painter(),
                    r.left_center(),
                    r.width(),
                    hint,
                    FontId::proportional(13.),
                    INK_MUTED,
                );
            }
            for list in lists {
                let r = row(ui, 80.);
                let res = hit(ui, r, &list.name);
                let p = ui.painter();
                if res.hovered() {
                    p.rect_filled(r, 10, BG_ELEVATED);
                }
                let art = Rect::from_center_size(r.left_center() + vec2(37., 0.), Vec2::splat(56.));
                p.rect_filled(art, 8, cover_tint(&list.name));
                self.assets
                    .icon(p, Icon::Playlist, art.center(), 24., INK_PRIMARY);
                clipped(
                    p,
                    art.right_center() + vec2(16., -10.),
                    r.width() - 135.,
                    &list.name,
                    semibold(15.),
                    INK_PRIMARY,
                );
                text(
                    p,
                    art.right_center() + vec2(16., 12.),
                    &format!(
                        "{}   ·   {}",
                        count(list.track_count, "track"),
                        format_duration(list.total_duration)
                    ),
                    FontId::proportional(12.),
                    INK_MUTED,
                );
                self.assets.icon(
                    p,
                    Icon::Right,
                    r.right_center() - vec2(22., 0.),
                    18.,
                    INK_MUTED,
                );
                if res.clicked() {
                    self.open_playlist(list);
                    return;
                }
            }
            ui.add_space(10.);
            self.catalog_grid(ui, Kind::Playlist, &res);
        });
    }

    pub(super) fn empty(&self, ui: &mut Ui, icon: Icon, msg: &str) {
        let r = row(ui, 218.);
        self.assets
            .icon(ui.painter(), icon, r.center() - vec2(0., 22.), 34., INK_DIM);
        ui.painter().text(
            r.center() + vec2(0., 21.),
            Align2::CENTER_CENTER,
            msg,
            FontId::proportional(14.),
            INK_SOFT,
        );
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn song(id: usize, name: &str) -> Item {
        Arc::new(
            serde_json::from_value(serde_json::json!({
                "_id":id.to_string(), "title": name, "duration": 90
            }))
            .unwrap(),
        )
    }

    #[test]
    fn daily_mix_stays_consistent_and_does_not_reorder_the_library() {
        let library: Vec<_> = (0..48).map(|i| song(i, "Test")).collect();
        let mut discovery = Discovery::default();
        discovery.configure(taste::Profile::new(
            &UnifiedTaste::default(),
            &library,
            &[],
            &[],
            &[],
        ));
        let mut ids = |day| {
            discovery
                .daily_mix(day)
                .iter()
                .map(|s| s.id.clone())
                .collect::<Vec<_>>()
        };
        let first = ids(1);
        assert_eq!(first.len(), 25);
        assert_eq!(first, ids(1));
        assert_ne!(first, ids(2));
        assert_eq!(
            first.iter().collect::<std::collections::HashSet<_>>().len(),
            25
        );
        assert_eq!(library[0].id, "0");
    }

    #[test]
    fn display_titles_keep_versions_and_preserve_original_metadata() {
        let full = "Track (Acoustic) (Full Video) | Credits";
        let track = song(1, full);
        assert_eq!(title(&track), "Track (Acoustic)");
        assert_eq!(track.title, full);
        assert_eq!(title(&song(2, "")), "Untitled");
    }
}
