use super::*;

const SEEK_Y: f32 = 91.;

pub(super) fn over_picture(screen: Rect, pos: Pos2) -> bool {
    screen.contains(pos) && pos.y > screen.top() + 82. && pos.y < screen.bottom() - SEEK_Y - 18.
}

fn gradient(p: &Painter, r: Rect, top: u8, bottom: u8) {
    let mut mesh = egui::Mesh::default();
    for (point, alpha) in [
        (r.left_top(), top),
        (r.right_top(), top),
        (r.right_bottom(), bottom),
        (r.left_bottom(), bottom),
    ] {
        mesh.colored_vertex(point, Color32::from_black_alpha(alpha));
    }
    mesh.add_triangle(0, 1, 2);
    mesh.add_triangle(0, 2, 3);
    p.add(mesh);
}

fn button(ui: &mut Ui, center: Pos2, label: &str) -> Response {
    let rect = Rect::from_center_size(center, Vec2::splat(38.));
    let res = hit(ui, rect, label).on_hover_text(label);
    if res.hovered() {
        ui.painter().circle_filled(center, 19., white(35));
    }
    res
}

// Split release tags from the displayed title only. Keep the original name in
// the hover text, search index and library.
fn heading(name: &str) -> (String, Option<&str>) {
    let mut parts = Vec::new();
    for part in name.split_whitespace() {
        let tag = part.trim_matches(['[', ']', '(', ')']);
        if !parts.is_empty()
            && matches!(
                tag.to_ascii_lowercase().as_str(),
                "480p" | "576p" | "720p" | "1080p" | "1440p" | "2160p" | "4k" | "8k"
            )
        {
            return (parts.join(" "), Some(tag));
        }
        parts.push(part);
    }
    (name.to_owned(), None)
}

impl FlixisxApp {
    pub(super) fn resume_prompt(&mut self, ui: &mut Ui, r: Rect, mark: Progress) {
        let ready = self.movie.texture.is_some() && !self.resolving;
        let back = r.left_top() + vec2(42., 44.);
        gradient(
            ui.painter(),
            Rect::from_min_max(r.min, r.right_top() + vec2(0., 100.)),
            160,
            0,
        );
        if button(ui, back, "Back to library  ·  Esc").clicked() {
            self.close_movie(ui.ctx());
            return;
        }
        self.assets
            .icon(ui.painter(), Icon::Back, back, 23., INK_PRIMARY);
        if !ready {
            return;
        }

        let card = Rect::from_center_size(r.center_bottom() - vec2(0., 147.), vec2(492., 182.));
        let inset = card.shrink(24.);
        let p = ui.painter();
        gradient(
            p,
            Rect::from_min_max(r.left_bottom() - vec2(0., 320.), r.max),
            0,
            175,
        );
        p.rect(
            card,
            18,
            Color32::from_rgba_unmultiplied(22, 22, 25, 244),
            Stroke::new(1_f32, white(38)),
            StrokeKind::Inside,
        );
        text(
            p,
            inset.min + vec2(0., 10.),
            "Continue watching?",
            semibold(21.),
            INK_PRIMARY,
        );
        if let Some(track) = &self.current_track {
            clipped(
                p,
                inset.min + vec2(0., 40.),
                inset.width(),
                &heading(title(track)).0,
                FontId::proportional(14.),
                INK_SOFT,
            );
        }
        let at = format_duration(mark.position);
        let time = text(
            p,
            inset.min + vec2(0., 68.),
            &at,
            semibold(12.5),
            ACCENT_SOFT,
        );
        if let Some(fraction) = mark.fraction() {
            let end = p.text(
                pos2(inset.right(), time.center().y),
                Align2::RIGHT_CENTER,
                format_duration(mark.duration),
                semibold(12.5),
                INK_SOFT,
            );
            let start = time.right_center() + vec2(12., -2.);
            let mut bar = Rect::from_min_size(start, vec2(end.left() - 12. - start.x, 4.));
            p.rect_filled(bar, 2, white(55));
            bar.set_width(bar.width() * fraction);
            p.rect_filled(bar, 2, ACCENT);
        }
        if let Some(error) = &self.status_toast {
            clipped(
                p,
                r.left_top() + vec2(80., 44.),
                r.width() - 160.,
                error,
                semibold(14.),
                DANGER,
            );
        }
        let restart = Rect::from_min_size(inset.left_bottom() - vec2(0., 42.), vec2(176., 42.));
        let resume = Rect::from_min_max(restart.right_top() + vec2(12., 0.), inset.max);
        let restart = self.action(ui, restart, Icon::Rewind, "Start over", false);
        let go = self.action(ui, resume, Icon::Play, &format!("Continue at {at}"), true);
        if restart
            || go
            || ui.input_mut(|i| {
                i.consume_key(egui::Modifiers::NONE, Key::Enter)
                    || i.consume_key(egui::Modifiers::NONE, Key::Space)
            })
        {
            self.answer_resume(restart);
        }
    }

    pub(super) fn movie_overlay(&mut self, ui: &mut Ui, r: Rect, snap: &PlayerSnapshot, now: f64) {
        let p = ui.painter();
        gradient(
            p,
            Rect::from_min_max(r.min, r.right_top() + vec2(0., 132.)),
            202,
            0,
        );
        let split = r.bottom() - 86.;
        gradient(
            p,
            Rect::from_x_y_ranges(r.x_range(), r.bottom() - 188. ..=split),
            0,
            151,
        );
        gradient(
            p,
            Rect::from_x_y_ranges(r.x_range(), split..=r.bottom()),
            151,
            233,
        );

        self.movie_header(ui, r, snap);
        if self.current_track.is_none() {
            return;
        }
        self.movie_timeline(ui, r, snap);
        let y = r.bottom() - 46.;
        self.movie_transport(ui, pos2(r.center().x, y), snap);
        self.movie_sound(ui, pos2(r.left() + 42., y), snap, r.width());
        self.movie_tools(ui, pos2(r.right() - 42., y));

        let error = self.status_toast.as_deref();
        let hint = self
            .movie
            .hint
            .as_ref()
            .filter(|(_, end)| *end > now)
            .map(|(s, _)| s.as_str());
        if let Some(msg) = error.or(hint) {
            let w = (ui
                .painter()
                .layout_no_wrap(msg.to_string(), semibold(13.), INK_PRIMARY)
                .size()
                .x
                + if error.is_some() { 68. } else { 36. })
            .min(r.width() - 96.);
            let zone = Rect::from_center_size(r.center_top() + vec2(0., 110.), vec2(w, 40.));
            ui.painter()
                .rect_filled(zone, 12, Color32::from_black_alpha(215));
            clipped(
                ui.painter(),
                zone.left_center() + vec2(18., 0.),
                w - if error.is_some() { 58. } else { 32. },
                msg,
                semibold(13.),
                if error.is_some() { DANGER } else { INK_PRIMARY },
            );
            if error.is_some()
                && self
                    .icon_button(
                        ui,
                        zone.right_center() - vec2(20., 0.),
                        Icon::Close,
                        "Dismiss",
                        INK_SOFT,
                    )
                    .clicked()
            {
                self.status_toast = None;
                self.movie.pending_click = None;
            }
        }
    }

    fn movie_header(&mut self, ui: &mut Ui, r: Rect, snap: &PlayerSnapshot) {
        let Some(track) = self.current_track.clone() else {
            return;
        };
        let back = r.left_top() + vec2(42., 44.);
        if button(ui, back, "Back to library  ·  Esc").clicked() {
            self.close_movie(ui.ctx());
            return;
        }
        self.assets
            .icon(ui.painter(), Icon::Back, back, 23., INK_PRIMARY);
        let (name, quality) = heading(title(&track));
        let start = back + vec2(40., -10.);
        let w = r.width() - 250.;
        clipped(ui.painter(), start, w, &name, semibold(20.), INK_PRIMARY);
        ui.interact(
            Rect::from_min_size(start - vec2(0., 14.), vec2(w, 28.)),
            ui.id().with("movie-name"),
            Sense::hover(),
        )
        .on_hover_text(title(&track));
        let mut details = if self.resolving {
            "Connecting".to_string()
        } else {
            snap.engine_mode.clone()
        };
        if let Some(tag) = quality {
            details.push_str("    ·    ");
            details.push_str(tag);
        }
        if self.movie.videos.len() > 1 {
            details.push_str(&format!(
                "    ·    {} of {}",
                self.movie.index + 1,
                self.movie.videos.len()
            ));
        }
        clipped(
            ui.painter(),
            start + vec2(0., 25.),
            w,
            &details,
            FontId::proportional(13.),
            white(195),
        );
        let more = r.right_top() + vec2(-42., 44.);
        self.favourite(ui, more - vec2(48., 0.), &track);
        if button(ui, more, "Player menu  ·  Right-click").clicked() {
            self.movie.menu = Some(Menu::at(ui.ctx(), more + vec2(-276., 24.)));
        }
        self.assets
            .icon(ui.painter(), Icon::More, more, 22., INK_PRIMARY);
    }

    fn movie_timeline(&mut self, ui: &mut Ui, r: Rect, snap: &PlayerSnapshot) {
        let start = pos2(r.left() + 32., r.bottom() - SEEK_Y);
        let width = r.width() - 64.;
        let zone = Rect::from_center_size(start + vec2(width / 2., 0.), vec2(width, 26.));
        let live = snap.duration > 0. && snap.active;
        let resp = ui.interact(
            zone,
            ui.id().with("movie-seek"),
            if live {
                Sense::click_and_drag()
            } else {
                Sense::hover()
            },
        );
        resp.widget_info(|| {
            egui::WidgetInfo::labeled(egui::WidgetType::Slider, live, "Seek video")
        });
        let active = live && (resp.hovered() || resp.dragged() || resp.drag_stopped());
        let ratio = if live {
            (snap.position / snap.duration).clamp(0., 1.) as f32
        } else {
            0.
        };
        let hover = resp
            .interact_pointer_pos()
            .or_else(|| resp.hover_pos())
            .map(|pos| ((pos.x - start.x) / width).clamp(0., 1.))
            .unwrap_or(ratio);
        let dragging = resp.dragged() || resp.drag_stopped() || resp.clicked();
        // Preview continuously, then issue one seek on release even for long Drive videos.
        if live && (resp.clicked() || resp.drag_stopped()) {
            self.player.seek_absolute(snap.duration * hover as f64);
            if snap.paused {
                self.save_video_progress();
            }
        }
        let filled = if dragging { hover } else { ratio };
        let p = ui.painter();
        let h = if active { 6. } else { 4. };
        let segment = |fraction: f32, tint| {
            if fraction > 0. {
                p.rect_filled(
                    Rect::from_min_size(start - vec2(0., h / 2.), vec2(width * fraction, h)),
                    3,
                    tint,
                );
            }
        };
        segment(1., white(73));
        if active {
            ui.ctx().set_cursor_icon(egui::CursorIcon::PointingHand);
            segment(hover, white(90));
            let badge = Rect::from_center_size(
                start + vec2((hover * width).clamp(32., width - 32.), -30.),
                vec2(78., 30.),
            );
            p.rect_filled(badge, 8, Color32::from_black_alpha(224));
            p.text(
                badge.center(),
                Align2::CENTER_CENTER,
                format_duration(snap.duration * hover as f64),
                semibold(13.),
                INK_PRIMARY,
            );
        }
        segment(filled, ACCENT);
        if live {
            p.circle_filled(
                start + vec2(width * filled, 0.),
                if active { 7. } else { 5. },
                ACCENT,
            );
        }
    }

    fn movie_transport(&mut self, ui: &mut Ui, center: Pos2, snap: &PlayerSnapshot) {
        let step = self.config.skip_seconds as i32;
        for forward in [false, true] {
            let dir = if forward { 1. } else { -1. };
            let jump = center + vec2(dir * 64., 0.);
            let label = if forward {
                format!("Forward {step} seconds  ·  →")
            } else {
                format!("Back {step} seconds  ·  ←")
            };
            if button(ui, jump, &label).clicked() {
                self.movie_action(ui.ctx(), Action::Skip(if forward { step } else { -step }));
            }
            self.assets.icon(
                ui.painter(),
                if forward { Icon::Forward } else { Icon::Rewind },
                jump,
                28.,
                INK_PRIMARY,
            );
            ui.painter().text(
                jump + vec2(0., 1.),
                Align2::CENTER_CENTER,
                step,
                semibold(10.),
                INK_PRIMARY,
            );

            if self.movie.videos.len() > 1 {
                let pos = center + vec2(dir * 116., 0.);
                let (idx, icon, name) = if forward {
                    (self.movie.index + 1, Icon::Next, "Next video  ·  N")
                } else {
                    (
                        self.movie.index.wrapping_sub(1),
                        Icon::Previous,
                        "Previous video  ·  P",
                    )
                };
                let enabled = idx < self.movie.videos.len();
                if enabled && button(ui, pos, name).clicked() {
                    self.movie_action(ui.ctx(), Action::Movie(idx));
                }
                self.assets.icon(
                    ui.painter(),
                    icon,
                    pos,
                    21.,
                    if enabled { INK_PRIMARY } else { white(85) },
                );
            }
        }
        let paused = snap.paused;
        let label = if paused {
            "Play  ·  Space"
        } else {
            "Pause  ·  Space"
        };
        let play =
            hit(ui, Rect::from_center_size(center, Vec2::splat(50.)), label).on_hover_text(label);
        ui.painter()
            .circle_filled(center, if play.hovered() { 26. } else { 24. }, INK_PRIMARY);
        self.assets.icon(
            ui.painter(),
            if paused { Icon::Play } else { Icon::Pause },
            center + vec2(if paused { 1.5 } else { 0. }, 0.),
            23.,
            BG_CHROME,
        );
        if play.clicked() {
            self.movie_action(ui.ctx(), Action::Play);
        }
    }

    fn movie_sound(&mut self, ui: &mut Ui, pos: Pos2, snap: &PlayerSnapshot, width: f32) {
        let volume = self.config.volume;
        let muted = volume == 0.;
        if button(
            ui,
            pos,
            if muted {
                "Unmute  ·  M"
            } else {
                "Mute  ·  M"
            },
        )
        .clicked()
        {
            self.movie_action(ui.ctx(), Action::Mute);
        }
        self.assets.icon(
            ui.painter(),
            if muted { Icon::Muted } else { Icon::Volume },
            pos,
            22.,
            INK_PRIMARY,
        );
        let w = if width < 1040. { 68. } else { 94. };
        let zone = Rect::from_center_size(pos + vec2(23. + w / 2., 0.), vec2(w, 22.));
        let res = ui
            .interact(zone, ui.id().with("movie-volume"), Sense::click_and_drag())
            .on_hover_cursor(egui::CursorIcon::PointingHand)
            .on_hover_text(format!("Volume   {:.0}%", volume * 100.));
        if (res.dragged() || res.clicked()) && !self.resolving {
            if let Some(point) = res.interact_pointer_pos() {
                self.movie_volume((point.x - zone.left()) / w);
            }
        }
        let p = ui.painter();
        let bar = Rect::from_center_size(zone.center(), vec2(w, 3.5));
        let mut fill = bar;
        fill.set_width(w * self.config.volume);
        p.rect_filled(bar, 3, white(90));
        p.rect_filled(fill, 3, INK_PRIMARY);
        if res.hovered() || res.dragged() {
            p.circle_filled(fill.right_center(), 5., INK_PRIMARY);
        }
        let time = zone.right_center() + vec2(22., 0.);
        let used = text(
            p,
            time,
            &format_duration(snap.position),
            semibold(14.),
            INK_PRIMARY,
        );
        text(
            p,
            used.right_center() + vec2(6., 0.),
            &format!("/  {}", format_duration(snap.duration)),
            FontId::proportional(14.),
            white(183),
        );
    }

    fn movie_tools(&mut self, ui: &mut Ui, right: Pos2) {
        let (icon, label) = if self.movie.full {
            (Icon::Collapse, "Exit fullscreen  ·  F")
        } else {
            (Icon::Expand, "Fullscreen  ·  F")
        };
        if button(ui, right, label).clicked() {
            self.movie_action(ui.ctx(), Action::Fullscreen);
        }
        self.assets
            .icon(ui.painter(), icon, right, 21., INK_PRIMARY);
        for (n, page, icon, tip) in [
            (
                1,
                Page::Subtitles,
                Icon::Captions,
                "Subtitles  ·  V to cycle",
            ),
            (
                2,
                Page::Audio,
                Icon::Headphones,
                "Audio track  ·  B to cycle",
            ),
            (3, Page::Videos, Icon::Queue, "Videos in this list"),
        ] {
            if n == 3 && self.movie.videos.len() < 2 {
                continue;
            }
            let pos = right - vec2(n as f32 * 48., 0.);
            let selected = self.movie.menu.is_some_and(|m| m.page == page);
            if button(ui, pos, tip).clicked() {
                self.movie.menu = (!selected).then(|| Menu::control(ui.ctx(), page));
            }
            self.assets.icon(
                ui.painter(),
                icon,
                pos,
                22.,
                if selected { ACCENT } else { INK_PRIMARY },
            );
        }
        let speed = right
            - vec2(
                if self.movie.videos.len() > 1 {
                    201.
                } else {
                    153.
                },
                0.,
            );
        let zone = Rect::from_center_size(speed, vec2(58., 32.));
        let res = hit(ui, zone, "Playback speed").on_hover_text("Playback speed  ·  [  ]");
        let selected = self.movie.menu.is_some_and(|m| m.page == Page::Speed);
        if res.clicked() {
            self.movie.menu = (!selected).then(|| Menu::control(ui.ctx(), Page::Speed));
        }
        ui.painter().rect_filled(
            zone,
            8,
            white(if selected || res.hovered() { 55 } else { 23 }),
        );
        ui.painter().text(
            speed,
            Align2::CENTER_CENTER,
            format!("{}×", RATES[self.movie.rate]),
            semibold(14.),
            if selected { ACCENT_SOFT } else { INK_PRIMARY },
        );
    }
}
