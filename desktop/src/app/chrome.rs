use super::tabs::highlight;
use super::*;

impl FlixisxApp {
    pub(super) fn render_sidebar(&mut self, ctx: &egui::Context) {
        let width = super::window::sidebar_width(ctx);
        SidePanel::left("sidebar")
            .resizable(false)
            .exact_width(width)
            .frame(
                Frame::new()
                    .fill(BG_CHROME)
                    .inner_margin(Margin::symmetric(16, 0)),
            )
            .show(ctx, |ui| {
                ui.spacing_mut().item_spacing.y = 0.;
                let r = ui.max_rect();
                line(
                    ui.painter(),
                    r.right_top() + vec2(15., 0.),
                    r.right_bottom() + vec2(15., 0.),
                );
                let movie_mix = self.mode_switch(ui);
                let movies = movie_mix >= 0.5;
                let label_opacity = (2. * movie_mix - 1.).abs();
                ui.add_space(26.);
                for (tab, label, icon) in [
                    (NavTab::Home, "Home", Icon::Home),
                    (
                        NavTab::Library,
                        if movies { "Explore" } else { "Library" },
                        Icon::Library,
                    ),
                    (NavTab::Manage, "Upload & Manage", Icon::Upload),
                    (NavTab::Shared, "Shared with me", Icon::Artist),
                    (NavTab::Playlists, "Playlists", Icon::Playlist),
                    (NavTab::Favourites, "Favourites", Icon::Heart),
                ] {
                    if tab == NavTab::Shared
                        && !self.sharing.available
                        && self.sharing.load_error.is_none()
                    {
                        continue;
                    }
                    if tab == NavTab::Playlists {
                        // Keep the upload entry anchored while the music-only row folds away.
                        let height = 46. * (1. - movie_mix);
                        if !movies {
                            let mut rect = row(ui, height);
                            rect.set_height(height.min(42.));
                            ui.set_opacity(label_opacity);
                            self.nav_button(ui, rect, tab, label, icon);
                            ui.set_opacity(1.);
                        } else {
                            ui.add_space(height);
                        }
                        continue;
                    }
                    let rect = row(ui, 42.);
                    if tab == NavTab::Library {
                        ui.set_opacity(label_opacity);
                    }
                    self.nav_button(ui, rect, tab, label, icon);
                    ui.set_opacity(1.);
                    ui.add_space(4.);
                }

                let settings =
                    Rect::from_min_size(r.left_bottom() - vec2(0., 121.), vec2(r.width(), 42.));
                let free = settings.top() - ui.cursor().top();
                if free > 110. {
                    ui.set_opacity(label_opacity);
                    self.shortcuts(
                        ui,
                        movies,
                        ((free - 65.) / 46.).floor().clamp(1., 6.) as usize,
                    );
                    ui.set_opacity(1.);
                }
                self.nav_button(ui, settings, NavTab::Settings, "Settings", Icon::Settings);
                let account =
                    Rect::from_min_size(r.left_bottom() - vec2(0., 69.), vec2(r.width(), 69.));
                let p = ui.painter();
                line(
                    p,
                    account.left_top() + vec2(8., 0.),
                    account.right_top() - vec2(8., 0.),
                );
                let email = self.config.email.as_deref().unwrap_or("My account");
                let name = email.split('@').next().unwrap_or(email);
                let avatar = account.left_center() + vec2(26., 0.);
                p.circle_filled(avatar, 17., Color32::from_rgb(73, 42, 34));
                p.text(
                    avatar,
                    Align2::CENTER_CENTER,
                    name.chars()
                        .next()
                        .unwrap_or('F')
                        .to_uppercase()
                        .to_string(),
                    semibold(15.),
                    ACCENT_SOFT,
                );
                let x = avatar + vec2(29., -9.);
                clipped(p, x, r.width() - 60., name, semibold(13.), INK_PRIMARY);
                let (color, state) =
                    if self.mode == AppMode::Movies && !crate::embedded::Movie::available() {
                        (DANGER, "libmpv missing")
                    } else if self.mode == AppMode::Music && !self.mpv_available {
                        (DANGER, "mpv missing")
                    } else if self.library_offline {
                        (INK_MUTED, "Offline")
                    } else if self.loading && !self.silent_sync {
                        (INK_MUTED, "Syncing…")
                    } else {
                        (SUCCESS, "Signed in")
                    };
                p.circle_filled(x + vec2(3., 20.), 3., color);
                text(
                    p,
                    x + vec2(13., 20.),
                    state,
                    FontId::proportional(11.5),
                    INK_MUTED,
                );
                if hit(ui, account, "Account settings")
                    .on_hover_text(email)
                    .clicked()
                {
                    self.navigate(NavTab::Settings);
                }
            });
    }

    fn mode_switch(&mut self, ui: &mut Ui) -> f32 {
        let rect = row(ui, 40.);
        ui.painter().rect_filled(rect, 10, BG_SURFACE);
        let inner = rect.shrink(4.);
        let size = vec2(inner.width() * 0.5, inner.height());
        let slide = highlight(ui, ui.id().with("mode"), self.mode == AppMode::Movies, 0.48);
        let thumb = Rect::from_min_size(inner.min + vec2(slide * size.x, 0.), size);
        ui.painter()
            .rect_filled(thumb, 7, Color32::from_rgb(50, 50, 54));
        for (i, (mode, icon, name)) in [
            (AppMode::Music, Icon::Music, "Music"),
            (AppMode::Movies, Icon::Movie, "Movies"),
        ]
        .into_iter()
        .enumerate()
        {
            let r = Rect::from_min_size(inner.min + vec2(i as f32 * size.x, 0.), size);
            let res = hit(ui, r, name);
            let active = self.mode == mode;
            let weight = if mode == AppMode::Movies {
                slide
            } else {
                1. - slide
            };
            let hover = highlight(ui, res.id.with("hover"), res.hovered(), 0.18);
            let color = INK_MUTED.lerp_to_gamma(INK_PRIMARY, weight.max(hover));
            let center = r.center();
            self.assets
                .icon(ui.painter(), icon, center - vec2(22., 0.), 16., color);
            text(
                ui.painter(),
                center - vec2(8., 0.),
                name,
                semibold(12.5),
                color,
            );
            if !active && res.clicked() {
                self.mode = mode;
                ui.ctx().request_repaint();
                self.config.last_mode = name.to_lowercase();
                self.navigate(NavTab::Home);
                self.save_config();
            }
        }
        slide
    }

    fn nav_button(&mut self, ui: &mut Ui, r: Rect, tab: NavTab, label: &str, icon: Icon) {
        let response = hit(ui, r, label);
        let p = ui.painter();
        let id = ui.id().with(("navigation", tab));
        let active = highlight(ui, id, self.tab == tab, 0.36);
        let hover = highlight(ui, id.with("hover"), response.hovered(), 0.18);
        p.rect_filled(r, 9, BG_SURFACE.gamma_multiply(hover * (1. - active)));
        p.rect_filled(r, 9, ACCENT.gamma_multiply(0.13 * active));
        let color = INK_SOFT
            .lerp_to_gamma(INK_PRIMARY, hover)
            .lerp_to_gamma(ACCENT, active);
        self.assets
            .icon(p, icon, r.left_center() + vec2(23., 0.), 20., color);
        text(
            p,
            r.left_center() + vec2(46., 0.),
            label,
            semibold(if tab == NavTab::Manage && r.width() < 190. {
                13.
            } else {
                14.
            }),
            color,
        );
        if response.clicked() && (tab != NavTab::Playlists || self.mode == AppMode::Music) {
            self.navigate(tab);
        }
    }

    fn shortcuts(&mut self, ui: &mut Ui, movies: bool, limit: usize) {
        let artists = if movies {
            Vec::new()
        } else {
            self.discovery
                .sidebar_artists(&self.tracks, &self.favourites)
                .to_vec()
        };
        let playlists = !movies && !self.playlists.is_empty();
        if !movies && !playlists && artists.is_empty() {
            return;
        }
        let folders: Vec<_> = self
            .folders
            .iter()
            .filter(|f| f.kind.as_deref() == Some("video"))
            .take(limit)
            .cloned()
            .collect();
        if movies && folders.is_empty() {
            return;
        }
        ui.add_space(18.);
        let label = row(ui, 46.);
        let p = ui.painter();
        line(
            p,
            label.left_top() + vec2(9., 0.),
            label.right_top() - vec2(9., 0.),
        );
        let lists_mix = highlight(
            ui,
            ui.id().with("shortcuts"),
            self.discovery.show_playlists,
            0.36,
        );
        let has_lists = playlists && (artists.is_empty() || lists_mix >= 0.5);
        let at = label.left_center() + vec2(12., 4.);
        if playlists && !artists.is_empty() {
            for (offset, title, lists) in [(0., "ARTISTS", false), (76., "PLAYLISTS", true)] {
                let start = at + vec2(offset, 0.);
                let rect = Rect::from_center_size(start + vec2(33., 0.), vec2(76., 30.));
                let res = hit(ui, rect, title);
                let selected = if lists { lists_mix } else { 1. - lists_mix };
                let base = if res.hovered() {
                    INK_PRIMARY
                } else {
                    INK_MUTED
                };
                let color = base.lerp_to_gamma(ACCENT_SOFT, selected);
                caps(ui.painter(), start, title, color);
                if res.clicked() {
                    self.discovery.show_playlists = lists;
                    ui.ctx().request_repaint();
                }
            }
            ui.multiply_opacity((2. * lists_mix - 1.).abs());
        } else {
            let title = if movies {
                "CATEGORIES"
            } else if has_lists {
                "YOUR PLAYLISTS"
            } else {
                "ARTISTS"
            };
            caps(p, at, title, INK_DIM);
        }
        for i in 0..limit {
            let (name, cover) = if movies {
                let Some(folder) = folders.get(i) else { break };
                (folder.name.clone(), None)
            } else if has_lists {
                let Some(playlist) = self.playlists.get(i) else {
                    break;
                };
                (playlist.name.clone(), None)
            } else {
                let Some((name, track)) = artists.get(i) else {
                    break;
                };
                (name.clone(), Some(track))
            };
            let r = row(ui, 46.);
            let res = hit(ui, r, &name).on_hover_text(&name);
            let p = ui.painter();
            if res.hovered() {
                p.rect_filled(r, 8, BG_SURFACE);
            }
            let art = Rect::from_center_size(r.left_center() + vec2(24., 0.), Vec2::splat(32.));
            if let Some(track) = cover {
                self.cover(p, art, track, 16);
                if track.youtube_id().is_some() {
                    let badge = art.right_bottom() - vec2(4., 5.);
                    p.circle_filled(badge, 8., BG_CHROME);
                    self.assets.icon(p, Icon::Youtube, badge, 12., INK_PRIMARY);
                }
            } else if movies {
                self.assets
                    .icon(p, Icon::Folder, art.center(), 19., INK_MUTED);
            } else {
                draw_cover_image(
                    p,
                    art,
                    self.assets.photo(ui.ctx()),
                    6.into(),
                    Color32::WHITE,
                );
            }
            clipped(
                p,
                r.left_center() + vec2(52., 0.),
                r.width() - 59.,
                &name,
                FontId::proportional(13.),
                INK_SOFT,
            );
            if res.clicked() && movies == (self.mode == AppMode::Movies) {
                if movies {
                    if self.tab != NavTab::Manage {
                        self.navigate(NavTab::Library);
                    }
                    self.search.clear();
                    self.selected_folder = Some(folders[i].id.clone());
                } else if has_lists {
                    self.open_playlist(self.playlists[i].clone());
                } else {
                    self.navigate(NavTab::Library);
                    self.search = name;
                }
            }
        }
    }

    pub(super) fn render_main(&mut self, ctx: &egui::Context) {
        let padding = if ctx.available_rect().width() > 860. {
            32
        } else {
            20
        };
        CentralPanel::default()
            .frame(
                Frame::new()
                    .fill(BG_CANVAS)
                    .inner_margin(Margin::symmetric(padding, 0)),
            )
            .show(ctx, |ui| {
                ui.spacing_mut().item_spacing.y = 0.;
                if let Some(msg) = &self.status_toast {
                    let r = row(ui, 40.);
                    clipped(
                        ui.painter(),
                        r.left_center(),
                        r.width() - 38.,
                        msg,
                        FontId::proportional(13.),
                        DANGER,
                    );
                    let close = self.icon_button(
                        ui,
                        r.right_center() - vec2(16., 0.),
                        Icon::Close,
                        "Dismiss",
                        INK_MUTED,
                    );
                    if close.clicked() {
                        self.status_toast = None;
                    } else {
                        ui.interact(r, ui.id().with("error"), Sense::hover())
                            .on_hover_text(msg);
                    }
                }
                let manager = highlight(
                    ui,
                    ui.id().with("upload-header"),
                    self.tab == NavTab::Manage,
                    0.42,
                );
                if self.tab == NavTab::Settings {
                    self.settings_tabs(ui);
                } else if self.tab == NavTab::Manage {
                    ui.set_opacity(manager);
                    self.upload_header(ui);
                    ui.set_opacity(1.);
                } else if self.tab == NavTab::Library {
                    match self.mode {
                        AppMode::Music => self.library_tabs(ui),
                        AppMode::Movies => self.folder_filters(ui),
                    }
                }
                let page = egui::Id::new((
                    self.mode,
                    self.tab,
                    self.library_view,
                    self.settings.filter,
                    &self.selected_folder,
                ));
                let mut transition = std::mem::take(&mut self.transition);
                transition.show(ui, page, |ui| match self.tab {
                    NavTab::Shared => self.shared_view(ui),
                    NavTab::Settings => self.render_settings(ui),
                    NavTab::Manage => self.upload_manager(ui),
                    NavTab::Home
                        if self.mode == AppMode::Music && !self.search.trim().is_empty() =>
                    {
                        self.songs(ui)
                    }
                    NavTab::Library if self.mode == AppMode::Music => self.library(ui),
                    NavTab::Playlists if self.playlist.is_none() => self.render_playlists(ui),
                    _ => self.render_collection(ui),
                });
                if self.config.token.is_some() {
                    self.transition = transition;
                }
            });
    }

    pub(super) fn library_header(&mut self, ui: &mut Ui, header: Rect) {
        let name = match self.tab {
            NavTab::Home => "Home",
            NavTab::Library if self.mode == AppMode::Movies => "Explore",
            NavTab::Library => "Library",
            NavTab::Favourites => "Favourites",
            NavTab::Shared => "Shared with me",
            NavTab::Playlists => "Playlists",
            NavTab::Settings => "Settings",
            NavTab::Manage if self.mode == AppMode::Music && header.width() < 540. => "Music",
            NavTab::Manage if self.mode == AppMode::Music => "Manage music",
            NavTab::Manage if header.width() < 540. => "Videos",
            NavTab::Manage => "Manage videos",
        };
        let w = (header.width() * 0.36).clamp(146., 350.);
        let mut start = header.left_center();
        if let Some(list) = &self.playlist {
            let back = self.icon_button(
                ui,
                start + vec2(14., 0.),
                Icon::Back,
                "All playlists",
                INK_SOFT,
            );
            start.x += 40.;
            clipped(
                ui.painter(),
                start,
                header.right() - start.x - w - 16.,
                &list.name,
                display_font(23.),
                INK_PRIMARY,
            );
            if back.clicked() {
                self.navigate(NavTab::Playlists);
            }
        } else {
            text(
                ui.painter(),
                start,
                name,
                display_font(if header.width() < 500. { 22. } else { 27. }),
                INK_PRIMARY,
            );
        }
        let field = Rect::from_center_size(header.right_center() - vec2(w / 2., 0.), vec2(w, 38.));
        let id = ui.make_persistent_id("library-search");
        if ui.input_mut(|i| i.consume_key(egui::Modifiers::COMMAND, egui::Key::K)) {
            ui.memory_mut(|mem| mem.request_focus(id));
        }
        let focused = ui.memory(|m| m.has_focus(id));
        let focus = hit(ui, field, "Search").on_hover_cursor(egui::CursorIcon::Text);
        let p = ui.painter();
        p.rect_filled(field, 19, BG_ELEVATED);
        if focused {
            p.rect_stroke(field, 19, Stroke::new(1.0_f32, ACCENT), StrokeKind::Inside);
        }
        self.assets.icon(
            p,
            Icon::Search,
            field.left_center() + vec2(21., 0.),
            17.,
            INK_MUTED,
        );
        let hint = match (self.mode, self.tab, self.library_view) {
            (_, NavTab::Settings, _) => "Search settings",
            (AppMode::Movies, _, _) => "Search movies",
            (AppMode::Music, NavTab::Manage, _) if w >= 250. => "Search uploaded songs",
            (_, NavTab::Playlists, _) if self.playlist.is_none() => "Search playlists",
            (_, NavTab::Library, LibraryView::Albums) if self.group.is_none() => "Search albums",
            (_, NavTab::Library, LibraryView::Artists) if self.group.is_none() => "Search artists",
            (_, NavTab::Library, LibraryView::Folders) if w < 285. => "Search folders",
            (_, NavTab::Library, LibraryView::Folders) => "Search folders and songs",
            (_, NavTab::Library | NavTab::Home, _) if self.group.is_none() && w >= 290. => {
                "Search library and YouTube"
            }
            _ => "Search songs",
        };
        let show_key = self.search.is_empty() && !focused && w >= 260.;
        let end = if show_key { 60. } else { 36. };
        let input = Rect::from_min_max(field.min + vec2(36., 0.), field.max - vec2(end, 0.));
        let mut inner = ui.new_child(
            UiBuilder::new()
                .max_rect(input)
                .layout(Layout::left_to_right(Align::Center)),
        );
        let response = inner.add(
            TextEdit::singleline(&mut self.search)
                .id(id)
                .frame(false)
                .margin(Margin::ZERO)
                .desired_width(input.width())
                .font(FontId::proportional(13.))
                .hint_text(RichText::new(hint).color(INK_MUTED).size(13.)),
        );
        let p = ui.painter();
        if focus.clicked() {
            response.request_focus();
        }
        if response.lost_focus() && ui.input(|i| i.key_pressed(egui::Key::Escape)) {
            self.search.clear();
        }
        if response.changed()
            || (response.lost_focus() && ui.input(|i| i.key_pressed(egui::Key::Escape)))
        {
            self.discovery.clear();
        }
        if show_key {
            let cap = Rect::from_center_size(field.right_center() - vec2(32., 0.), vec2(42., 21.));
            p.rect_stroke(cap, 5, Stroke::new(1.0_f32, white(38)), StrokeKind::Inside);
            p.text(
                cap.center(),
                Align2::CENTER_CENTER,
                if cfg!(target_os = "macos") {
                    "Cmd K"
                } else {
                    "Ctrl K"
                },
                semibold(10.),
                INK_MUTED,
            );
        } else if !self.search.is_empty()
            && self
                .icon_button(
                    ui,
                    field.right_center() - vec2(19., 0.),
                    Icon::Close,
                    "Clear search",
                    INK_MUTED,
                )
                .clicked()
        {
            self.search.clear();
            self.discovery.clear();
            response.request_focus();
        }
    }
}

#[derive(Default)]
pub(super) struct PageTransition {
    route: Option<egui::Id>,
    progress: f32,
    outgoing: Vec<egui::epaint::ClippedShape>,
}

impl PageTransition {
    fn show(&mut self, ui: &mut Ui, route: egui::Id, draw: impl FnOnce(&mut Ui)) {
        if self.route != Some(route) {
            self.progress = if self.route.is_none() { 1. } else { 0. };
            self.route = Some(route);
        }
        let dt = ui.input(|i| i.stable_dt.min(0.05));
        self.progress = (self.progress + dt / 0.52).min(1.);
        let t = self.progress;
        let bounds = ui.available_rect_before_wrap();
        let clip = ui.clip_rect().intersect(bounds.expand2(vec2(4., 0.)));
        let offset = 14. * (1. - egui::emath::easing::cubic_out(t));
        // Move the whole viewport so responsive layouts don't change mid-slide.
        let mut content = ui.new_child(
            UiBuilder::new()
                .id_salt("page")
                .max_rect(bounds.translate(vec2(0., offset))),
        );
        content.set_clip_rect(clip);
        if t < 1. {
            if t < 0.48 && !self.outgoing.is_empty() {
                let mut painter = ui.painter().with_clip_rect(clip);
                painter.set_opacity(1. - egui::emath::easing::quadratic_in_out(t / 0.48));
                for item in &self.outgoing {
                    painter
                        .with_clip_rect(item.clip_rect)
                        .add(item.shape.clone());
                }
            }
            let fade = if self.outgoing.is_empty() {
                t
            } else {
                egui::remap_clamp(t, 0.12..=1., 0.0..=1.)
            };
            content.multiply_opacity(egui::emath::easing::quadratic_out(fade));
            ui.ctx().request_repaint();
        }

        // Capture only visible paint on press or keyboard focus. The old page
        // never runs twice, handles input, or starts another network request.
        let capture = t >= 0.48
            && (ui.input(|i| i.pointer.primary_down()) || ui.memory(|m| m.focused().is_some()));
        let start = capture.then(|| ui.painter().add(egui::Shape::Noop).0 + 1);
        draw(&mut content);
        if t >= 1. || capture {
            self.outgoing.clear();
        }
        if let Some(start) = start {
            let layer = ui.layer_id();
            ui.ctx().graphics(|layers| {
                if let Some(list) = layers.get(layer) {
                    self.outgoing.extend(
                        list.all_entries()
                            .skip(start)
                            .filter(|s| s.clip_rect.intersects(s.shape.visual_bounding_rect()))
                            .cloned(),
                    );
                }
            });
        }
    }
}
