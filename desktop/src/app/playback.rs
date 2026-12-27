use super::*;

fn rail(
    ui: &mut Ui,
    center: Pos2,
    width: f32,
    ratio: f32,
    color: Color32,
    enabled: bool,
) -> Option<f32> {
    let zone = Rect::from_center_size(center, vec2(width, 18.));
    let sense = if enabled {
        Sense::click_and_drag()
    } else {
        Sense::hover()
    };
    let id = ui.next_auto_id();
    ui.skip_ahead_auto_ids(1);
    let res = ui.interact(zone, id, sense);
    let active = enabled && (res.hovered() || res.dragged());
    let ratio = ratio.clamp(0., 1.);
    let bar = Rect::from_center_size(center, vec2(width, if active { 5. } else { 3.5 }));
    let mut fill = bar;
    fill.set_width(width * ratio);
    let p = ui.painter();
    p.rect_filled(bar, 3, Color32::from_rgb(68, 68, 73));
    if ratio > 0. {
        p.rect_filled(fill, 3, color);
    }
    if active || res.has_focus() {
        p.circle_filled(fill.right_center(), 5., INK_PRIMARY);
    }
    if !enabled {
        return None;
    }
    if res.has_focus() {
        if ui.input(|i| i.key_pressed(egui::Key::ArrowLeft)) {
            return Some((ratio - 0.05).max(0.));
        }
        if ui.input(|i| i.key_pressed(egui::Key::ArrowRight)) {
            return Some((ratio + 0.05).min(1.));
        }
    }
    let res = res.on_hover_cursor(egui::CursorIcon::PointingHand);
    if res.clicked() || res.dragged() {
        return res
            .interact_pointer_pos()
            .map(|p| ((p.x - bar.left()) / width).clamp(0., 1.));
    }
    None
}

impl FlixisxApp {
    fn cue(&self) -> Option<Item> {
        self.current_track
            .clone()
            .or_else(|| self.queue.active_entry().map(|e| e.item.clone()))
            .or_else(|| self.queue.entries().first().map(|e| e.item.clone()))
            .or_else(|| {
                self.filtered_tracks()
                    .into_iter()
                    .find_map(|t| self.playable(&t))
            })
    }

    pub(super) fn toggle_play(&mut self) {
        if self.resolving {
            return;
        }
        if self.player.snapshot().active {
            self.player.toggle_pause();
        } else if !self.queue.is_empty() {
            if let Some(idx) = self.queue.active_index() {
                self.play_queue_index(idx);
            } else if let Some(first) = self.queue.first_playable_from(0, |t| self.can_play(t)) {
                self.play_queue_index(first);
            }
        } else if let Some(track) = self.cue() {
            self.play_list(vec![track], 0);
        }
    }

    pub(super) fn render_player_bar(&mut self, ctx: &egui::Context) {
        let snap = self.player.snapshot();
        let current = self.cue();
        let playing = snap.active && !snap.paused;
        if self.editor.is_none()
            && !self.sharing_open()
            && !self.upload_modal_visible()
            && !ctx.wants_keyboard_input()
            && ctx.input_mut(|i| i.consume_key(egui::Modifiers::NONE, egui::Key::Space))
        {
            self.toggle_play();
        }
        TopBottomPanel::bottom("player")
            .exact_height(92.)
            .resizable(false)
            .frame(Frame::new().fill(BG_SURFACE))
            .show(ctx, |ui| {
                let r = ui.max_rect();
                line(ui.painter(), r.left_top(), r.right_top());
                let center = r.center();
                let width = (r.width() * 0.40).min(640.);
                let side = (r.width() - width) / 2.;
                let art = Rect::from_center_size(r.left_center() + vec2(51., 0.), Vec2::splat(54.));
                if let Some(t) = current.as_ref() {
                    let open_zone = Rect::from_min_max(
                        art.min - vec2(4., 4.),
                        pos2(r.left() + side - 52., art.max.y + 4.),
                    );
                    let open_res = hit(ui, open_zone, "Open full player")
                        .on_hover_text("Open full playback view");
                    let p = ui.painter();
                    if open_res.hovered() {
                        p.rect_filled(open_zone, 8, BG_HIGH.gamma_multiply(0.55));
                    }
                    self.cover(p, art, t, 8);
                    let at = art.right_center() + vec2(14., 0.);
                    clipped(
                        p,
                        at - vec2(0., 10.),
                        side - 148.,
                        title(t),
                        semibold(14.),
                        if open_res.hovered() {
                            ACCENT_SOFT
                        } else {
                            INK_PRIMARY
                        },
                    );
                    clipped(
                        p,
                        at + vec2(0., 11.),
                        side - 148.,
                        if self.resolving {
                            "Connecting…"
                        } else if t.is_video() && snap.active {
                            &snap.engine_mode
                        } else {
                            artist(t)
                        },
                        FontId::proportional(12.),
                        INK_MUTED,
                    );
                    if open_res.clicked() {
                        self.now_playing = true;
                    }
                    self.favourite(ui, r.left_center() + vec2(side - 30., 0.), t);
                } else {
                    let p = ui.painter();
                    p.rect_filled(art, 8, BG_HIGH);
                    self.assets.icon(p, Icon::Music, art.center(), 22., INK_DIM);
                    text(
                        p,
                        art.right_center() + vec2(14., 0.),
                        "Nothing playing",
                        semibold(13.),
                        INK_MUTED,
                    );
                }

                let center_controls = center - vec2(0., 11.);
                for (right, direction) in [(false, -1.), (true, 1.)] {
                    let pos = center_controls + vec2(49. * direction, 0.);
                    let step = self.config.skip_seconds;
                    let (skip, seek, action) = if right {
                        (Icon::Next, Icon::Forward, "Next track")
                    } else {
                        (Icon::Previous, Icon::Rewind, "Previous track")
                    };
                    let enabled = if right {
                        self.queue.has_next_playable(|t| self.can_play(t))
                    } else {
                        self.queue.has_prev_playable(|t| self.can_play(t))
                    };
                    let button = pos + vec2(44. * direction, 0.);
                    if enabled {
                        if self
                            .icon_button(ui, button, skip, action, INK_PRIMARY)
                            .clicked()
                        {
                            if right {
                                self.next_track();
                            } else {
                                self.prev_track();
                            }
                        }
                    } else {
                        self.assets.icon(ui.painter(), skip, button, 18., INK_DIM);
                    }
                    let color = if snap.active { INK_SOFT } else { INK_DIM };
                    let label =
                        format!("{} {step} seconds", if right { "Forward" } else { "Back" });
                    if snap.active {
                        let resp = hit(ui, Rect::from_center_size(pos, Vec2::splat(32.)), &label)
                            .on_hover_text(label);
                        if resp.hovered() {
                            ui.painter().circle_filled(pos, 16., BG_HIGH);
                        }
                        if resp.clicked() {
                            self.player.seek_relative(step as f64 * direction as f64);
                        }
                    }
                    self.assets.icon(ui.painter(), seek, pos, 22., color);
                    ui.painter().text(
                        pos + vec2(0., 0.5),
                        Align2::CENTER_CENTER,
                        step.to_string(),
                        semibold(8.),
                        color,
                    );
                }
                let play = Rect::from_center_size(center_controls, Vec2::splat(42.));
                let label = if playing { "Pause" } else { "Play" };
                let res = hit(ui, play, label).on_hover_text(format!("{label}  ·  Space"));
                ui.painter().circle_filled(
                    play.center(),
                    if res.hovered() { 22. } else { 21. },
                    if current.is_some() {
                        INK_PRIMARY
                    } else {
                        INK_DIM
                    },
                );
                if self.resolving {
                    ui.put(play.shrink(11.), egui::Spinner::new().color(BG_CHROME));
                } else {
                    let (icon, offset) = if playing {
                        (Icon::Pause, 0.)
                    } else {
                        (Icon::Play, 1.)
                    };
                    self.assets.icon(
                        ui.painter(),
                        icon,
                        play.center() + vec2(offset, 0.),
                        21.,
                        BG_CHROME,
                    );
                }
                if res.clicked() {
                    self.toggle_play();
                }

                let time = center + vec2(0., 24.);
                let duration = if snap.active {
                    snap.duration
                } else {
                    current.as_ref().map_or(0., |t| t.duration)
                };
                let position = if snap.active { snap.position } else { 0. };
                let ratio = if duration > 0. {
                    (position / duration) as f32
                } else {
                    0.
                };
                let rail_width = width - if duration >= 3600. { 122. } else { 88. };
                if let Some(next) = rail(
                    ui,
                    time,
                    rail_width,
                    ratio,
                    ACCENT,
                    snap.active && duration > 0.,
                ) {
                    self.player.seek_absolute(next as f64 * duration);
                }
                let p = ui.painter();
                let offset = vec2(rail_width / 2. + 12., 0.);
                p.text(
                    time - offset,
                    Align2::RIGHT_CENTER,
                    format_duration(position),
                    FontId::proportional(11.),
                    INK_MUTED,
                );
                text(
                    p,
                    time + offset,
                    &format_duration(duration),
                    FontId::proportional(11.),
                    INK_MUTED,
                );
                self.player_tools(ui, r.right_center(), side);
            });
    }

    fn player_tools(&mut self, ui: &mut Ui, end: Pos2, side: f32) {
        for (drawer, icon, x, label) in [
            (Drawer::Queue, Icon::Queue, 74., "Play queue"),
            (Drawer::Tracks, Icon::Tracks, 114., "Audio and subtitles"),
        ] {
            let active = self.drawer == Some(drawer);
            let center = end - vec2(x, 0.);
            if self
                .icon_button(
                    ui,
                    center,
                    icon,
                    label,
                    if active { ACCENT } else { INK_SOFT },
                )
                .clicked()
            {
                self.drawer = if active { None } else { Some(drawer) };
            }
            if active {
                ui.painter()
                    .circle_filled(center + vec2(0., 15.), 2., ACCENT);
            }
        }
        if self
            .icon_button(
                ui,
                end - vec2(30., 0.),
                Icon::Close,
                "Close player",
                INK_MUTED,
            )
            .clicked()
        {
            self.stream_request += 1;
            self.finish_listen(false);
            self.player.stop();
            self.resolving = false;
            self.resolving_target = None;
            self.current_track = None;
            self.now_playing = false;
            self.drawer = None;
            self.queue.clear();
            self.config.last_session = None;
            self.save_config();
        }
        let divider = end - vec2(142., 0.);
        line(
            ui.painter(),
            divider - vec2(0., 11.),
            divider + vec2(0., 11.),
        );
        let width = (side - 223.).clamp(60., 102.);
        let volume = self.config.volume;
        let muted = volume <= 0.;
        let (icon, label) = if muted {
            (Icon::Muted, "Unmute")
        } else {
            (Icon::Volume, "Mute")
        };
        let toggle = self.icon_button(ui, end - vec2(182. + width, 0.), icon, label, INK_SOFT);
        let change = rail(
            ui,
            end - vec2(160. + width / 2., 0.),
            width,
            volume,
            INK_SOFT,
            true,
        );
        if toggle.clicked() {
            self.config.volume = if muted {
                self.unmute_volume
            } else {
                self.unmute_volume = volume;
                0.
            };
        } else if let Some(next) = change {
            self.config.volume = next;
        }
        if volume != self.config.volume {
            self.player.set_volume(self.config.volume);
            self.save_config();
        }
    }

    pub(super) fn render_now_playing(&mut self, ctx: &egui::Context) {
        let Some(track) = self.current_track.clone() else {
            self.now_playing = false;
            return;
        };
        if self.editor.is_none() && !self.upload_modal_visible() && !ctx.wants_keyboard_input() {
            if ctx.input_mut(|i| i.consume_key(egui::Modifiers::NONE, egui::Key::Escape)) {
                self.now_playing = false;
                return;
            }
            if ctx.input_mut(|i| i.consume_key(egui::Modifiers::NONE, egui::Key::Space)) {
                self.toggle_play();
            }
        }
        let snap = self.player.snapshot();
        let playing = snap.active && !snap.paused;
        let tint = cover_tint(&track.id);

        CentralPanel::default()
            .frame(Frame::new().fill(BG_CHROME))
            .show(ctx, |ui| {
                let full = ui.max_rect();
                // Subtle ambient glow derived from the track artwork tint.
                ui.painter().rect_filled(full, 0, BG_CHROME);
                ui.painter().circle_filled(
                    pos2(full.left() + full.width() * 0.28, full.center().y),
                    full.height() * 0.58,
                    tint.gamma_multiply(0.22),
                );
                ui.painter()
                    .rect_filled(full, 0, Color32::from_black_alpha(115));

                // Top header bar
                let header =
                    Rect::from_min_size(full.min + vec2(28., 18.), vec2(full.width() - 56., 44.));
                let back_rect =
                    Rect::from_center_size(header.left_center() + vec2(18., 0.), Vec2::splat(36.));
                let back = hit(ui, back_rect, "Close full player").on_hover_text("Back (Esc)");
                if back.hovered() {
                    ui.painter().circle_filled(back_rect.center(), 18., BG_HIGH);
                }
                self.assets.icon(
                    ui.painter(),
                    Icon::Back,
                    back_rect.center(),
                    18.,
                    INK_PRIMARY,
                );
                if back.clicked() {
                    self.now_playing = false;
                }

                let source_text = self
                    .queue
                    .context()
                    .map(|c| c.source_label.as_str())
                    .filter(|s| !s.is_empty())
                    .unwrap_or("Playing from queue");
                caps(
                    ui.painter(),
                    header.left_center() + vec2(52., -8.),
                    "NOW PLAYING",
                    INK_MUTED,
                );
                clipped(
                    ui.painter(),
                    header.left_center() + vec2(52., 9.),
                    header.width() * 0.45,
                    source_text,
                    semibold(14.),
                    INK_PRIMARY,
                );

                let mode_label = if self.resolving {
                    "Connecting…"
                } else if !snap.engine_mode.is_empty() {
                    snap.engine_mode.as_str()
                } else if track.youtube_id().is_some() {
                    "YouTube Music"
                } else {
                    "Library"
                };
                let badge = Rect::from_min_size(
                    pos2(header.right() - 134., header.center().y - 14.),
                    vec2(134., 28.),
                );
                ui.painter()
                    .rect_filled(badge, 14, BG_ELEVATED.gamma_multiply(0.85));
                ui.painter().text(
                    badge.center(),
                    Align2::CENTER_CENTER,
                    mode_label,
                    semibold(11.5),
                    if mode_label.contains("YouTube") {
                        ACCENT_SOFT
                    } else {
                        INK_SOFT
                    },
                );

                // Two-column body: player on left, smart queue on right
                let body = Rect::from_min_max(
                    pos2(full.left() + 34., header.bottom() + 18.),
                    pos2(full.right() - 34., full.bottom() - 28.),
                );
                let queue_w = (body.width() * 0.36).clamp(290., 400.);
                let gap = 36.;
                let left =
                    Rect::from_min_max(body.min, pos2(body.right() - queue_w - gap, body.bottom()));
                let right = Rect::from_min_max(pos2(left.right() + gap, body.top()), body.max);

                // --- Left column: large artwork + info + scrub + controls ---
                let art_size = (left.width() * 0.62)
                    .min(left.height() - 235.)
                    .clamp(190., 360.);
                let art = Rect::from_center_size(
                    pos2(left.center().x, left.top() + art_size * 0.5 + 8.),
                    Vec2::splat(art_size),
                );
                ui.painter().rect_filled(
                    art.translate(vec2(0., 12.)),
                    18,
                    Color32::from_black_alpha(110),
                );
                self.cover(ui.painter(), art, &track, 16);

                let info_y = art.bottom() + 26.;
                let info_w = (left.width() - 48.).min(500.);
                let info_left = left.center().x - info_w * 0.5;
                clipped(
                    ui.painter(),
                    pos2(info_left, info_y),
                    info_w - 42.,
                    title(&track),
                    display_font(25.),
                    INK_PRIMARY,
                );
                clipped(
                    ui.painter(),
                    pos2(info_left, info_y + 28.),
                    info_w - 42.,
                    artist(&track),
                    semibold(15.),
                    INK_SOFT,
                );
                self.favourite(ui, pos2(info_left + info_w - 18., info_y + 12.), &track);

                // Scrub bar
                let dur = if snap.active {
                    snap.duration
                } else {
                    track.duration
                };
                let pos = if snap.active { snap.position } else { 0. };
                let ratio = if dur > 0. { (pos / dur) as f32 } else { 0. };
                let scrub_y = info_y + 68.;
                if let Some(next) = rail(
                    ui,
                    pos2(left.center().x, scrub_y),
                    info_w,
                    ratio,
                    ACCENT,
                    snap.active && dur > 0.,
                ) {
                    self.player.seek_absolute(next as f64 * dur);
                }
                ui.painter().text(
                    pos2(info_left, scrub_y + 15.),
                    Align2::LEFT_CENTER,
                    format_duration(pos),
                    FontId::proportional(11.5),
                    INK_MUTED,
                );
                ui.painter().text(
                    pos2(info_left + info_w, scrub_y + 15.),
                    Align2::RIGHT_CENTER,
                    format_duration(dur),
                    FontId::proportional(11.5),
                    INK_MUTED,
                );

                // Transport controls
                let ctrl_center = pos2(left.center().x, scrub_y + 52.);
                let step = self.config.skip_seconds;
                for (is_right, dir) in [(false, -1.), (true, 1.)] {
                    let seek_pos = ctrl_center + vec2(62. * dir, 0.);
                    let skip_pos = ctrl_center + vec2(114. * dir, 0.);
                    let (skip_icon, seek_icon, skip_label) = if is_right {
                        (Icon::Next, Icon::Forward, "Next track")
                    } else {
                        (Icon::Previous, Icon::Rewind, "Previous track")
                    };
                    let enabled = if is_right {
                        self.queue.has_next_playable(|t| self.can_play(t))
                    } else {
                        self.queue.has_prev_playable(|t| self.can_play(t))
                    };
                    if enabled {
                        if self
                            .icon_button(ui, skip_pos, skip_icon, skip_label, INK_PRIMARY)
                            .clicked()
                        {
                            if is_right {
                                self.next_track();
                            } else {
                                self.prev_track();
                            }
                        }
                    } else {
                        self.assets
                            .icon(ui.painter(), skip_icon, skip_pos, 20., INK_DIM);
                    }
                    let color = if snap.active { INK_SOFT } else { INK_DIM };
                    if snap.active {
                        let sres = hit(
                            ui,
                            Rect::from_center_size(seek_pos, Vec2::splat(36.)),
                            "Seek",
                        );
                        if sres.hovered() {
                            ui.painter().circle_filled(seek_pos, 18., BG_HIGH);
                        }
                        if sres.clicked() {
                            self.player.seek_relative(step as f64 * dir as f64);
                        }
                    }
                    self.assets
                        .icon(ui.painter(), seek_icon, seek_pos, 24., color);
                    ui.painter().text(
                        seek_pos + vec2(0., 0.5),
                        Align2::CENTER_CENTER,
                        step.to_string(),
                        semibold(8.5),
                        color,
                    );
                }
                let play_rect = Rect::from_center_size(ctrl_center, Vec2::splat(58.));
                let pres = hit(ui, play_rect, if playing { "Pause" } else { "Play" });
                ui.painter().circle_filled(
                    play_rect.center(),
                    if pres.hovered() { 30. } else { 29. },
                    INK_PRIMARY,
                );
                if self.resolving {
                    ui.put(play_rect.shrink(15.), egui::Spinner::new().color(BG_CHROME));
                } else {
                    let (ic, dx) = if playing {
                        (Icon::Pause, 0.)
                    } else {
                        (Icon::Play, 1.5)
                    };
                    self.assets.icon(
                        ui.painter(),
                        ic,
                        play_rect.center() + vec2(dx, 0.),
                        25.,
                        BG_CHROME,
                    );
                }
                if pres.clicked() {
                    self.toggle_play();
                }

                // Volume row
                let vol_y = ctrl_center.y + 46.;
                let vol = self.config.volume;
                let muted = vol <= 0.;
                let vtoggle = self.icon_button(
                    ui,
                    pos2(left.center().x - 92., vol_y),
                    if muted { Icon::Muted } else { Icon::Volume },
                    if muted { "Unmute" } else { "Mute" },
                    INK_SOFT,
                );
                let vchange = rail(
                    ui,
                    pos2(left.center().x + 6., vol_y),
                    156.,
                    vol,
                    INK_SOFT,
                    true,
                );
                if vtoggle.clicked() {
                    self.config.volume = if muted {
                        self.unmute_volume
                    } else {
                        self.unmute_volume = vol;
                        0.
                    };
                } else if let Some(next) = vchange {
                    self.config.volume = next;
                }
                if vol != self.config.volume {
                    self.player.set_volume(self.config.volume);
                    self.save_config();
                }

                // --- Right column: Smart sliding Up Next queue ---
                ui.painter()
                    .rect_filled(right, 16, BG_SURFACE.gamma_multiply(0.86));
                let inner = right.shrink(18.);
                ui.scope_builder(UiBuilder::new().max_rect(inner), |ui| {
                    let qhead = row(ui, 44.);
                    text(
                        ui.painter(),
                        qhead.left_center() - vec2(0., 8.),
                        "Up next",
                        display_font(18.),
                        INK_PRIMARY,
                    );
                    let subtitle = if self.queue.is_refilling() {
                        "Finding similar songs…".to_owned()
                    } else if let Some(ctx) = self.queue.context() {
                        format!("Auto-queue · {}", ctx.label)
                    } else {
                        format!("{} in queue", self.queue.entries().len())
                    };
                    clipped(
                        ui.painter(),
                        qhead.left_center() + vec2(0., 12.),
                        qhead.width() - 32.,
                        &subtitle,
                        FontId::proportional(11.5),
                        ACCENT_SOFT,
                    );
                    if self.queue.is_refilling() {
                        ui.put(
                            Rect::from_center_size(
                                qhead.right_center() - vec2(12., 0.),
                                Vec2::splat(16.),
                            ),
                            egui::Spinner::new().color(ACCENT),
                        );
                    }
                    ui.add_space(6.);
                    vertical_scroll()
                        .id_salt("now-playing-queue")
                        .show(ui, |ui| {
                            let entries: Vec<_> = self.queue.entries().to_vec();
                            let active_occ = self.queue.active_occurrence_id();
                            for (i, entry) in entries.iter().enumerate() {
                                let t = entry.item.clone();
                                let is_cur = active_occ == Some(entry.occurrence_id);
                                let ready = self.can_play(&t);
                                let r = row(ui, 50.);
                                if !ui.is_rect_visible(r) {
                                    continue;
                                }
                                let res = hit(ui, r, &t.title);
                                let p = ui.painter();
                                if is_cur {
                                    p.rect_filled(r, 8, ACCENT.gamma_multiply(0.14));
                                } else if res.hovered() {
                                    p.rect_filled(r, 8, BG_HIGH);
                                }
                                let thumb = Rect::from_center_size(
                                    r.left_center() + vec2(24., 0.),
                                    Vec2::splat(38.),
                                );
                                self.cover(p, thumb, &t, 6);
                                let at = thumb.right_center() + vec2(12., 0.);
                                clipped(
                                    p,
                                    at - vec2(0., 9.),
                                    r.width() - 68.,
                                    title(&t),
                                    semibold(13.),
                                    if is_cur {
                                        ACCENT
                                    } else if ready {
                                        INK_PRIMARY
                                    } else {
                                        INK_DIM
                                    },
                                );
                                clipped(
                                    p,
                                    at + vec2(0., 10.),
                                    r.width() - 68.,
                                    artist(&t),
                                    FontId::proportional(11.5),
                                    INK_MUTED,
                                );
                                if res.clicked() {
                                    self.play_queue_index(i);
                                }
                            }
                        });
                });
            });
    }

    pub(super) fn render_drawer(&mut self, ctx: &egui::Context) {
        let Some(drawer) = self.drawer else { return };
        let width = (ctx.screen_rect().width() * 0.24).clamp(254., 320.);
        SidePanel::right("drawer")
            .resizable(false)
            .exact_width(width)
            .frame(
                Frame::new()
                    .fill(BG_CHROME)
                    .inner_margin(Margin::symmetric(18, 0)),
            )
            .show(ctx, |ui| {
                let top = row(ui, 74.);
                let heading = if drawer == Drawer::Queue {
                    "Play queue"
                } else {
                    "Audio & subtitles"
                };
                text(
                    ui.painter(),
                    top.left_center(),
                    heading,
                    display_font(18.),
                    INK_PRIMARY,
                );
                if self
                    .icon_button(
                        ui,
                        top.right_center() - vec2(16., 0.),
                        Icon::Close,
                        "Close",
                        INK_SOFT,
                    )
                    .clicked()
                {
                    self.drawer = None;
                }
                vertical_scroll().id_salt(heading).show(ui, |ui| {
                    if drawer == Drawer::Queue {
                        if let Some(ctx) = self.queue.context() {
                            let label = if self.queue.is_refilling() {
                                "Finding similar songs…".to_owned()
                            } else {
                                format!("Auto-queue · {}", ctx.label)
                            };
                            ui.label(
                                RichText::new(label)
                                    .font(FontId::proportional(11.5))
                                    .color(ACCENT_SOFT),
                            );
                            ui.add_space(6.);
                        }
                        if self.queue.is_empty() {
                            ui.label(
                                RichText::new("Play a track or add one from its menu.")
                                    .color(INK_MUTED),
                            );
                        }
                        let entries: Vec<_> = self.queue.entries().to_vec();
                        let active_occ = self.queue.active_occurrence_id();
                        for (i, entry) in entries.iter().enumerate() {
                            let track = entry.item.clone();
                            let current = active_occ == Some(entry.occurrence_id);
                            let ready = self.can_play(&track);
                            let rect = row(ui, 46.);
                            if !ui.is_rect_visible(rect) {
                                continue;
                            }
                            let res = hit(ui, rect, &track.title);
                            let p = ui.painter();
                            if res.hovered() {
                                p.rect_filled(rect, 6, BG_HIGH);
                            }
                            let art = Rect::from_center_size(
                                rect.left_center() + vec2(20., 0.),
                                Vec2::splat(36.),
                            );
                            self.cover(p, art, &track, 6);
                            let at = art.right_center() + vec2(11., 0.);
                            clipped(
                                p,
                                at - vec2(0., 9.),
                                rect.width() - 56.,
                                title(&track),
                                semibold(12.5),
                                if current {
                                    ACCENT
                                } else if ready {
                                    INK_PRIMARY
                                } else {
                                    INK_DIM
                                },
                            );
                            clipped(
                                p,
                                at + vec2(0., 10.),
                                rect.width() - 56.,
                                if ready {
                                    artist(&track)
                                } else {
                                    "Unavailable in library"
                                },
                                FontId::proportional(11.),
                                INK_MUTED,
                            );
                            if res.clicked() {
                                self.play_queue_index(i);
                            }
                        }
                    } else {
                        self.track_controls(ui);
                    }
                });
            });
    }

    pub(super) fn pick_subtitle(&self) {
        let tx = self.tx.clone();
        let id = self.stream_request;
        self.rt.spawn(async move {
            let file = rfd::AsyncFileDialog::new()
                .add_filter(
                    "Subtitles",
                    &["srt", "ass", "ssa", "vtt", "sub", "idx", "sup"],
                )
                .pick_file()
                .await;
            let _ = tx.send(AppEvent::Subtitle(id, file.map(|f| f.path().to_owned())));
        });
    }

    fn track_controls(&mut self, ui: &mut Ui) {
        let snap = self.player.snapshot();
        if !snap.active {
            ui.label(RichText::new("Play music or a video to choose tracks.").color(INK_MUTED));
            return;
        }
        ui.label(RichText::new(&snap.engine_mode).font(semibold(12.)).color(
            if snap.engine_mode.contains("Direct") {
                SUCCESS
            } else {
                INK_SOFT
            },
        ));
        if self.current_track.as_ref().is_some_and(|t| t.is_video())
            && ui
                .add_sized(
                    [ui.available_width(), 34.],
                    Button::new("Load subtitle file…"),
                )
                .clicked()
        {
            self.pick_subtitle();
        }
        for (audio, label, options) in [
            (true, "AUDIO", snap.audio_tracks),
            (false, "SUBTITLES", snap.sub_tracks),
        ] {
            let heading = row(ui, 30.);
            caps(ui.painter(), heading.left_center(), label, INK_MUTED);
            let off = (!audio).then(|| (None, "Off", !options.iter().any(|o| o.selected)));
            for (id, name, selected) in off.into_iter().chain(
                options
                    .iter()
                    .map(|o| (Some(o.id), o.label.as_str(), o.selected)),
            ) {
                let color = if selected { ACCENT } else { INK_SOFT };
                if ui
                    .add_sized(
                        [ui.available_width(), 34.],
                        Button::new(RichText::new(name).color(color)),
                    )
                    .clicked()
                {
                    if audio {
                        if let Some(id) = id {
                            self.player.set_audio_track(id);
                        }
                    } else {
                        self.player.set_sub_track(id);
                    }
                }
            }
            ui.add_space(10.);
        }
    }
}
