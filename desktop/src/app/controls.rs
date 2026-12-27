use super::*;

pub(super) fn count(n: u64, noun: &str) -> String {
    format!("{n} {noun}{}", if n == 1 { "" } else { "s" })
}

pub(super) fn white(alpha: u8) -> Color32 {
    Color32::from_rgba_premultiplied(alpha, alpha, alpha, alpha)
}

pub(super) fn vertical_scroll() -> ScrollArea {
    ScrollArea::vertical()
        .scroll_bar_visibility(egui::scroll_area::ScrollBarVisibility::AlwaysHidden)
}

pub(super) fn row(ui: &mut Ui, h: f32) -> Rect {
    ui.allocate_exact_size(vec2(ui.available_width(), h), Sense::hover())
        .0
}

pub(super) fn line(p: &Painter, from: Pos2, to: Pos2) {
    p.line_segment([from, to], Stroke::new(1.0_f32, BORDER));
}

pub(super) fn text(p: &Painter, at: Pos2, label: &str, font: FontId, color: Color32) -> Rect {
    p.text(at, Align2::LEFT_CENTER, label, font, color)
}

pub(super) fn clipped(
    p: &Painter,
    at: Pos2,
    max_width: f32,
    label: &str,
    font: FontId,
    color: Color32,
) {
    if max_width < 8.0 {
        return;
    }
    let mut job = egui::text::LayoutJob::simple_singleline(label.to_owned(), font, color);
    job.wrap = egui::text::TextWrapping::truncate_at_width(max_width);
    let galley = p.layout_job(job);
    let origin = at - vec2(0., galley.size().y * 0.5);
    p.galley(origin, galley, color);
}

pub(super) fn caps(p: &Painter, at: Pos2, label: &str, color: Color32) {
    let mut job = egui::text::LayoutJob::simple_singleline(label.to_owned(), semibold(10.5), color);
    job.sections[0].format.extra_letter_spacing = 1.55;
    let galley = p.layout_job(job);
    p.galley(at - vec2(0., galley.size().y * 0.5), galley, color);
}

// Painted buttons retain tab focus, keyboard activation and an accessible name.
pub(super) fn hit(ui: &mut Ui, rect: Rect, label: &str) -> Response {
    let id = ui.next_auto_id();
    ui.skip_ahead_auto_ids(1);
    let resp = ui
        .interact(rect, id, Sense::click())
        .on_hover_cursor(egui::CursorIcon::PointingHand);
    resp.widget_info(|| {
        egui::WidgetInfo::labeled(egui::WidgetType::Button, ui.is_enabled(), label)
    });
    if resp.has_focus() {
        ui.painter().rect_stroke(
            rect.expand(1.),
            8,
            Stroke::new(1.0_f32, ACCENT),
            StrokeKind::Outside,
        );
    }
    resp
}

pub(super) fn title(track: &Track) -> &str {
    let full = track.title.trim();
    if full.is_empty() {
        return "Untitled";
    }
    if track.is_video() {
        return full;
    }
    // Leave the original metadata intact for search, playback and the details menu.
    let head = full.split_once('|').map_or(full, |(s, _)| s.trim_end());
    let short = [
        " (Official Video)",
        " (Full Video)",
        " (Video)",
        " - Lyrical",
        " (Lyrical)",
    ]
    .iter()
    .filter_map(|tag| head.split_once(tag).map(|(s, _)| s))
    .min_by_key(|s| s.len())
    .unwrap_or(head)
    .trim();
    if short.is_empty() {
        full
    } else {
        short
    }
}

pub(super) fn artist(track: &Track) -> &str {
    if !track.artist.trim().is_empty() {
        &track.artist
    } else if track.is_video() {
        "Video"
    } else if !track.album.is_empty() {
        &track.album
    } else {
        "Unknown artist"
    }
}

impl FlixisxApp {
    pub(super) fn icon_button(
        &self,
        ui: &mut Ui,
        center: Pos2,
        icon: Icon,
        label: &str,
        color: Color32,
    ) -> Response {
        let rect = Rect::from_center_size(center, Vec2::splat(32.));
        let resp = hit(ui, rect, label).on_hover_text(label);
        let tint = if resp.hovered() {
            ui.painter().circle_filled(center, 16., white(16));
            INK_PRIMARY
        } else {
            color
        };
        self.assets.icon(ui.painter(), icon, center, 18., tint);
        resp
    }

    pub(super) fn cover(&mut self, p: &Painter, rect: Rect, track: &Track, radius: u8) {
        let youtube_art = track
            .youtube_id()
            .map(|id| format!("https://i.ytimg.com/vi/{id}/hqdefault.jpg"));
        let cover_id = if track.shared() {
            format!("shared:{}", track.id)
        } else {
            track.id.clone()
        };
        if let Some(tex) = self.covers.get(
            &self.rt,
            &self.api,
            &cover_id,
            track
                .external_artwork_url
                .as_deref()
                .filter(|s| !s.is_empty())
                .or(youtube_art.as_deref()),
        ) {
            draw_cover_image(p, rect, tex, radius.into(), Color32::WHITE);
        } else {
            p.rect_filled(rect, radius, cover_tint(&track.title));
            let icon = if track.is_video() {
                Icon::Movie
            } else {
                Icon::Disc
            };
            self.assets
                .icon(p, icon, rect.center(), rect.height() * 0.55, white(160));
        }
    }

    pub(super) fn favourite(&mut self, ui: &mut Ui, center: Pos2, track: &Item) {
        if track.shared() {
            return;
        }
        let liked = self.favourites.iter().any(|t| t.id == track.id);
        let (icon, label, color) = if liked {
            (Icon::Liked, "Remove from favourites", ACCENT)
        } else {
            (Icon::Heart, "Add to favourites", INK_MUTED)
        };
        if self.pending_favourites.contains(&track.id) {
            ui.put(
                Rect::from_center_size(center, Vec2::splat(16.)),
                egui::Spinner::new().color(ACCENT),
            );
        } else if self.icon_button(ui, center, icon, label, color).clicked() {
            // A snapshot already in flight may predate this change.
            self.refresh_queued |= self.loading;
            self.pending_favourites.insert(track.id.clone());
            let track = track.clone();
            let api = self.api.clone();
            let tx = self.tx.clone();
            self.rt.spawn(async move {
                let result = api
                    .toggle_favourite(&track)
                    .await
                    .map_err(|e| e.to_string());
                let _ = tx.send(AppEvent::Favourite(track, result));
            });
        }
    }
}
