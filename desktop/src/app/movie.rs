//! Dedicated movie surface. The video always fills the viewport, regardless
//! of which controls or menus are visible.
mod history;
mod menu;
mod overlay;
#[cfg(test)]
mod tests;

use super::*;
use crate::{models::MediaTrackOption, player::PlayerSnapshot};
use egui::{Key, TextureHandle, TextureOptions, ViewportCommand};
use history::Progress;
pub(super) use history::VideoHistory;
use menu::{Menu, Page};

const RATES: [f32; 7] = [0.5, 0.75, 1., 1.25, 1.5, 1.75, 2.];
const NORMAL: usize = 2;

#[derive(Clone, Copy)]
enum Action {
    Share,
    Back,
    Fullscreen,
    Play,
    Skip(i32),
    Volume(f32),
    Mute,
    Audio(i64),
    Subtitle(Option<i64>),
    LoadSubtitle,
    Speed(usize),
    Movie(usize),
    Open(Page),
}

#[derive(Default)]
pub(super) struct Screen {
    pub(super) resume: Option<Progress>,
    checkpoint: Option<Instant>,
    texture: Option<TextureHandle>,
    full: bool,
    last_input: Option<f64>,
    pending_click: Option<(f64, Pos2)>,
    menu: Option<Menu>,
    hint: Option<(String, f64)>,
    rate: usize,
    caption_position: Option<u8>,
    videos: Vec<Item>,
    index: usize,
}

impl Screen {
    pub(super) fn is_fullscreen(&self) -> bool {
        self.full
    }

    pub(super) fn set_playlist(&mut self, list: Vec<Item>, index: usize) {
        self.index = list[..index].iter().filter(|t| t.is_video()).count();
        self.videos = list.into_iter().filter(|t| t.is_video()).collect();
    }

    pub(super) fn reset(&mut self) {
        *self = Self {
            full: self.full,
            rate: NORMAL,
            videos: std::mem::take(&mut self.videos),
            index: self.index,
            ..Default::default()
        };
    }

    fn fullscreen(&mut self, ctx: &egui::Context) {
        self.full = !self.full;
        self.pending_click = None;
        self.last_input = None;
        self.menu = None;
        // egui-winit requests borderless fullscreen. Toggling the decorations
        // separately also subtracts the title bar height on Wayland on exit.
        ctx.send_viewport_cmd(ViewportCommand::Fullscreen(self.full));
    }

    pub(super) fn leave(&mut self, ctx: &egui::Context) {
        if self.full {
            self.fullscreen(ctx);
        }
        if self.texture.is_some() || !self.videos.is_empty() {
            *self = Self::default();
        }
    }

    // Defer the first click so a double click never sends a transient pause to mpv.
    fn click(&mut self, now: f64, point: Pos2, delay: f64) -> bool {
        if self
            .pending_click
            .take()
            .is_some_and(|(deadline, first)| now <= deadline && first.distance(point) <= 12.)
        {
            true
        } else {
            self.pending_click = Some((now + delay, point));
            false
        }
    }

    fn show_hint(&mut self, ctx: &egui::Context, label: impl Into<String>) {
        self.hint = Some((label.into(), ctx.input(|i| i.time) + 1.25));
    }
}

fn cycle_track(tracks: &[MediaTrackOption], allow_off: bool) -> Option<i64> {
    match tracks.iter().position(|t| t.selected) {
        Some(i) if i + 1 < tracks.len() => Some(tracks[i + 1].id),
        Some(_) if allow_off => None,
        _ => tracks.first().map(|t| t.id),
    }
}

impl FlixisxApp {
    fn answer_resume(&mut self, restart: bool) {
        if let Err(err) = self.player.continue_video(restart) {
            self.status_toast = Some(err.to_string());
            return;
        }
        if restart {
            self.clear_video_progress();
        }
        self.movie.resume = None;
        self.movie.last_input = None;
        self.status_toast = None;
    }

    pub(super) fn close_movie(&mut self, ctx: &egui::Context) {
        self.save_video_progress();
        self.stream_request += 1;
        self.resolving = false;
        self.resolving_target = None;
        self.player.stop();
        self.movie.leave(ctx);
        self.current_track = None;
        self.drawer = None;
    }

    fn movie_volume(&mut self, volume: f32) {
        let volume = volume.clamp(0., 1.);
        if volume == self.config.volume {
            return;
        }
        if volume == 0. {
            self.unmute_volume = self.config.volume;
        }
        self.config.volume = volume;
        self.player.set_volume(volume);
        self.save_config();
    }

    fn movie_action(&mut self, ctx: &egui::Context, action: Action) {
        self.movie.pending_click = None;
        self.movie.last_input = None;
        let previous = self.movie.menu.take();
        match action {
            Action::Share => {
                if let Some(t) = self.current_track.clone().filter(|t| !t.shared()) {
                    self.open_share("video", &t.id, title(&t));
                }
            }
            Action::Back => self.close_movie(ctx),
            Action::Fullscreen => self.movie.fullscreen(ctx),
            Action::Open(page) => {
                let mut menu = previous.unwrap_or_else(|| Menu::control(ctx, page));
                menu.page = page;
                self.movie.menu = Some(menu);
            }
            Action::Movie(index) => {
                if let Some(track) = self.movie.videos.get(index).cloned() {
                    self.movie.index = index;
                    self.start_video(track);
                }
            }
            _ if self.resolving => (),
            Action::Play => {
                self.player.toggle_pause();
                self.save_video_progress();
            }
            Action::Skip(delta) => {
                self.player.seek_relative(delta as f64);
                if self.player.snapshot().paused {
                    self.save_video_progress();
                }
                self.movie.show_hint(
                    ctx,
                    format!(
                        "{delta:+} s   ·   {}",
                        format_duration(self.player.snapshot().position)
                    ),
                );
            }
            Action::Volume(_) | Action::Mute => {
                let volume = match action {
                    Action::Volume(delta) => self.config.volume + delta,
                    _ if self.config.volume > 0. => 0.,
                    _ => self.unmute_volume,
                };
                self.movie_volume(volume);
                self.movie.show_hint(
                    ctx,
                    if self.config.volume == 0. {
                        "Muted".to_owned()
                    } else {
                        format!("Volume   {:.0}%", self.config.volume * 100.)
                    },
                );
            }
            Action::Speed(index) => {
                let speed = RATES[index];
                match self.player.set_speed(speed) {
                    Ok(()) => {
                        self.movie.rate = index;
                        self.movie.show_hint(ctx, format!("Speed   {speed}×"));
                    }
                    Err(e) => self.status_toast = Some(e.to_string()),
                }
            }
            Action::Audio(id) => {
                if self.player.set_audio_track(id) {
                    self.movie.show_hint(
                        ctx,
                        track_hint("Audio", &self.player.snapshot().audio_tracks),
                    );
                }
            }
            Action::Subtitle(id) => {
                if self.player.set_sub_track(id) {
                    self.movie.show_hint(
                        ctx,
                        track_hint("Subtitles", &self.player.snapshot().sub_tracks),
                    );
                }
            }
            Action::LoadSubtitle => self.pick_subtitle(),
        }
    }

    fn movie_keys(&mut self, ctx: &egui::Context, snap: &PlayerSnapshot) {
        let step = self.config.skip_seconds as i32;
        let pressed = |key: Key| {
            ctx.input_mut(|i| {
                let repeating = i
                    .events
                    .iter()
                    .any(|ev| matches!(ev, egui::Event::Key {key:k, repeat:true, ..} if *k==key));
                i.consume_key(egui::Modifiers::NONE, key)
                    && (!repeating
                        || matches!(
                            key,
                            Key::ArrowLeft | Key::ArrowRight | Key::ArrowDown | Key::ArrowUp
                        ))
            })
        };
        let action = if pressed(Key::Escape) {
            if self.movie.menu.take().is_some() {
                return;
            }
            if self.movie.full {
                Action::Fullscreen
            } else {
                Action::Back
            }
        } else if pressed(Key::F) {
            Action::Fullscreen
        } else if pressed(Key::Space) {
            Action::Play
        } else if pressed(Key::ArrowLeft) {
            Action::Skip(-step)
        } else if pressed(Key::ArrowRight) {
            Action::Skip(step)
        } else if pressed(Key::ArrowUp) {
            Action::Volume(0.05)
        } else if pressed(Key::ArrowDown) {
            Action::Volume(-0.05)
        } else if pressed(Key::M) {
            Action::Mute
        } else if pressed(Key::OpenBracket) {
            Action::Speed(self.movie.rate.saturating_sub(1))
        } else if pressed(Key::CloseBracket) {
            Action::Speed((self.movie.rate + 1).min(RATES.len() - 1))
        } else if pressed(Key::Equals) {
            Action::Speed(NORMAL)
        } else if pressed(Key::B) {
            let Some(id) = cycle_track(&snap.audio_tracks, false) else {
                self.movie.show_hint(ctx, "No audio tracks");
                return;
            };
            Action::Audio(id)
        } else if pressed(Key::V) {
            if snap.sub_tracks.is_empty() {
                self.movie
                    .show_hint(ctx, "No subtitles   ·   Press C to load a file");
                return;
            }
            Action::Subtitle(cycle_track(&snap.sub_tracks, true))
        } else if pressed(Key::C) {
            if self
                .movie
                .menu
                .take()
                .is_some_and(|m| m.page == Page::Tracks)
            {
                return;
            }
            Action::Open(Page::Tracks)
        } else if pressed(Key::N) {
            Action::Movie(self.movie.index + 1)
        } else if pressed(Key::P) && self.movie.index > 0 {
            Action::Movie(self.movie.index - 1)
        } else {
            return;
        };
        self.movie_action(ctx, action);
    }

    fn movie_pointer(&mut self, ctx: &egui::Context, now: f64) {
        let (pos, primary, secondary, wheel) = ctx.input(|i| {
            (
                i.pointer.interact_pos(),
                i.pointer.primary_clicked(),
                i.pointer.secondary_clicked(),
                i.raw_scroll_delta.y,
            )
        });
        if let Some(pos) = pos {
            if secondary {
                self.movie.pending_click = None;
                self.movie.menu = Some(Menu::at(ctx, pos));
            } else if self.movie.menu.is_none() {
                if wheel.abs() > 0. {
                    self.movie_action(ctx, Action::Volume(0.05 * wheel.signum()));
                }
                if primary && overlay::over_picture(ctx.available_rect(), pos) {
                    let delay = ctx.options(|o| o.input_options.max_double_click_delay);
                    if self.movie.click(now, pos, delay) {
                        self.movie_action(ctx, Action::Fullscreen);
                    } else {
                        ctx.request_repaint_after(Duration::from_secs_f64(delay));
                    }
                }
            }
        }
        if self.movie.pending_click.is_some_and(|(end, _)| now >= end)
            && !ctx.input(|i| i.pointer.primary_down())
        {
            self.movie_action(ctx, Action::Play);
        }
    }

    pub(super) fn render_movie(&mut self, ctx: &egui::Context) {
        let (now, input) = ctx.input(|i| {
            (
                i.time,
                i.events.iter().any(|e| {
                    matches!(
                        e,
                        egui::Event::PointerMoved(_)
                            | egui::Event::PointerButton { .. }
                            | egui::Event::MouseWheel { .. }
                            | egui::Event::Key { .. }
                    )
                }),
            )
        });
        if self.sharing_open()
            || input
            || self.movie.menu.is_some()
            || ctx.input(|i| i.pointer.any_down())
        {
            self.movie.last_input = Some(now);
        }
        if self.movie.resume.is_some() {
            if ctx.input_mut(|i| i.consume_key(egui::Modifiers::NONE, Key::Escape)) {
                self.close_movie(ctx);
                return;
            }
            if ctx.input_mut(|i| i.consume_key(egui::Modifiers::NONE, Key::F)) {
                self.movie.fullscreen(ctx);
            }
        } else if !self.sharing_open()
            && ctx.input(|i| {
                i.events
                    .iter()
                    .any(|event| matches!(event, egui::Event::Key { pressed: true, .. }))
            })
        {
            self.movie_keys(ctx, &self.player.snapshot());
        }
        if self.current_track.is_none() {
            return;
        }
        if !self.sharing_open() && self.movie.resume.is_none() {
            self.movie_pointer(ctx, now);
        }
        let snap = self.player.snapshot();
        if snap.active
            && !snap.paused
            && self.movie.resume.is_none()
            && self
                .movie
                .checkpoint
                .get_or_insert_with(Instant::now)
                .elapsed()
                >= Duration::from_secs(5)
        {
            self.save_video_progress();
        }
        let elapsed = now - *self.movie.last_input.get_or_insert(now);
        let visible = elapsed < if snap.paused { 4.5 } else { 2.6 }
            || self.movie.resume.is_some()
            || self.resolving
            || self.status_toast.is_some();
        let opacity = ctx.animate_bool_with_time(egui::Id::new("movie-overlay"), visible, 0.18);
        if !visible {
            ctx.set_cursor_icon(egui::CursorIcon::None);
        }
        CentralPanel::default()
            .frame(Frame::new().fill(Color32::BLACK))
            .show(ctx, |ui| {
                let r = ui.max_rect();
                let pixels = r.size() * ctx.pixels_per_point();
                if let Some(frame) = self.player.frame([pixels.x as usize, pixels.y as usize]) {
                    if let Some(texture) = self.movie.texture.as_mut() {
                        texture.set(frame, TextureOptions::LINEAR);
                    } else {
                        self.movie.texture =
                            Some(ctx.load_texture("movie", frame, TextureOptions::LINEAR));
                    }
                }
                if let Some(texture) = &self.movie.texture {
                    ui.painter().image(
                        texture.id(),
                        r,
                        Rect::from_min_max(Pos2::ZERO, pos2(1., 1.)),
                        Color32::WHITE,
                    );
                    // Keep mpv text captions clear of the transport, without resizing the picture.
                    let position = if visible {
                        (100. - 10800. / r.height()).clamp(65., 100.) as u8
                    } else {
                        100
                    };
                    if self.movie.caption_position != Some(position)
                        && !snap.sub_tracks.is_empty()
                        && self.player.set_caption_position(position).is_ok()
                    {
                        self.movie.caption_position = Some(position);
                    }
                } else {
                    ui.put(
                        Rect::from_center_size(r.center(), Vec2::splat(30.)),
                        egui::Spinner::new().color(ACCENT),
                    );
                    ui.painter().text(
                        r.center() + vec2(0., 38.),
                        Align2::CENTER_CENTER,
                        if self.resolving {
                            "Connecting…"
                        } else {
                            "Opening video…"
                        },
                        semibold(13.),
                        INK_SOFT,
                    );
                }
                if let Some(progress) = self.movie.resume {
                    self.resume_prompt(ui, r, progress);
                } else if opacity > 0. {
                    ui.scope(|ui| {
                        ui.set_opacity(opacity);
                        self.movie_overlay(ui, r, &snap, now);
                    });
                }
            });
        if let Some(menu) = self.movie.menu {
            self.movie_menu(ctx, menu, &snap);
        }
    }
}

fn track_hint(label: &str, tracks: &[MediaTrackOption]) -> String {
    let name = tracks
        .iter()
        .find(|t| t.selected)
        .map_or("Off", |t| t.label.as_str());
    format!("{label}   ·   {name}")
}
