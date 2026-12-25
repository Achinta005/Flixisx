//! The title bar shares a row with library navigation. Native move and
//! resize commands keep snapping and multi-monitor behavior in the compositor.
mod corners;
pub(super) use corners::CornerMask;

use super::*;
use egui::{viewport::ResizeDirection, CursorIcon, ViewportCommand};

pub(super) fn sidebar_width(ctx: &egui::Context) -> f32 {
    (ctx.screen_rect().width() * 0.18).clamp(204., 242.)
}

const BUTTON: f32 = 42.;
const EDGE: f32 = 5.;
const RADIUS: f32 = 16.;
const CORNER_GRIP: f32 = 12.;
pub(super) const CONTROL_HEIGHT: f32 = 40.;

pub(super) fn is_windowed(ctx: &egui::Context) -> bool {
    ctx.input(|i| {
        let viewport = i.viewport();
        !viewport.maximized.unwrap_or(false) && !viewport.fullscreen.unwrap_or(false)
    })
}

impl FlixisxApp {
    pub(super) fn window_header(&mut self, ctx: &egui::Context, library: bool) {
        let height = if library {
            if ctx.screen_rect().height() < 700. {
                68.
            } else {
                80.
            }
        } else {
            CONTROL_HEIGHT
        };
        TopBottomPanel::top("native-header")
            .resizable(false)
            .show_separator_line(false)
            .exact_height(height)
            .frame(Frame::new().fill(if library { BG_CANVAS } else { BG_CHROME }))
            .show(ctx, |ui| {
                let r = ui.max_rect();
                let end = window_controls(ui, r);
                if library {
                    let divider = pos2(end - 10., r.center().y);
                    let sidebar = Rect::from_min_size(r.min, vec2(sidebar_width(ctx), height));
                    ui.painter().rect_filled(sidebar, 0, BG_CHROME);
                    line(
                        ui.painter(),
                        sidebar.right_top() - vec2(1., 0.),
                        sidebar.right_bottom() - vec2(1., 0.),
                    );
                    brand(ui.painter(), sidebar.left_center() + vec2(28., 0.));
                    if cfg!(debug_assertions) {
                        let badge = Rect::from_center_size(
                            sidebar.left_center() + vec2(169., 0.),
                            vec2(35., 19.),
                        );
                        ui.painter()
                            .rect_filled(badge, 5, ACCENT.gamma_multiply(0.13));
                        ui.painter().text(
                            badge.center(),
                            Align2::CENTER_CENTER,
                            "DEV",
                            semibold(10.),
                            ACCENT_SOFT,
                        );
                    }
                    let pad = if r.width() - sidebar.width() > 860. {
                        32.
                    } else {
                        20.
                    };
                    let content = Rect::from_min_max(
                        sidebar.right_top() + vec2(pad, 0.),
                        pos2(divider.x - 18., r.bottom()),
                    );
                    self.library_header(ui, content);
                    line(
                        ui.painter(),
                        divider - vec2(0., 13.),
                        divider + vec2(0., 13.),
                    );
                } else {
                    self.assets.icon(
                        ui.painter(),
                        Icon::Wave,
                        r.left_center() + vec2(24., 0.),
                        18.,
                        ACCENT,
                    );
                    text(
                        ui.painter(),
                        r.left_center() + vec2(42., 0.),
                        crate::APP_TITLE,
                        semibold(13.),
                        INK_SOFT,
                    );
                }
            });
    }
}

/// Paint only the buttons, leaving the draggable area transparent. Returns the
/// right edge available to navigation on screens that have a header.
pub(super) fn window_controls(ui: &mut Ui, bar: Rect) -> f32 {
    let maximized = ui.input(|i| i.viewport().maximized.unwrap_or(false));
    let end = bar.right() - 3. * BUTTON - 12.;
    let drag = Rect::from_min_max(
        bar.min + vec2(CORNER_GRIP, EDGE),
        pos2(end, bar.bottom() - EDGE),
    );
    let response = ui.interact(drag, ui.id().with("title-drag"), Sense::click_and_drag());
    if response.double_clicked() {
        ui.ctx()
            .send_viewport_cmd(ViewportCommand::Maximized(!maximized));
    } else if response.drag_started_by(egui::PointerButton::Primary) {
        ui.ctx().send_viewport_cmd(ViewportCommand::StartDrag);
    }
    let start = pos2(end, bar.center().y);
    let controls = [
        ("Minimize", ViewportCommand::Minimized(true)),
        (
            if maximized { "Restore" } else { "Maximize" },
            ViewportCommand::Maximized(!maximized),
        ),
        ("Close", ViewportCommand::Close),
    ];
    for (index, (name, command)) in controls.into_iter().enumerate() {
        let c = start + vec2(BUTTON * (index as f32 + 0.5), 0.);
        let zone = Rect::from_center_size(c, vec2(BUTTON - 4., 30.));
        let res = hit(ui, zone, name).on_hover_text(name);
        let p = ui.painter();
        if res.hovered() {
            p.rect_filled(
                zone,
                8,
                if index == 2 {
                    Color32::from_rgb(201, 51, 54)
                } else {
                    white(24)
                },
            );
        }
        let stroke = Stroke::new(
            1.45_f32,
            if res.hovered() {
                Color32::WHITE
            } else {
                INK_SOFT
            },
        );
        match index {
            0 => {
                p.line_segment([c - vec2(5.5, 0.), c + vec2(5.5, 0.)], stroke);
            }
            1 => {
                let size = if maximized { 9. } else { 10. };
                if maximized {
                    p.add(egui::Shape::line(
                        vec![
                            c + vec2(-3., -4.),
                            c + vec2(-3., -6.),
                            c + vec2(6., -6.),
                            c + vec2(6., 3.),
                            c + vec2(4., 3.),
                        ],
                        stroke,
                    ));
                }
                p.rect_stroke(
                    Rect::from_center_size(
                        if maximized { c + vec2(-1., 1.) } else { c },
                        Vec2::splat(size),
                    ),
                    2,
                    stroke,
                    StrokeKind::Middle,
                );
            }
            _ => {
                for d in [vec2(5., 5.), vec2(5., -5.)] {
                    p.line_segment([c - d, c + d], stroke);
                }
            }
        }
        if res.clicked() {
            ui.ctx().send_viewport_cmd(command);
        }
    }
    end
}

fn resize_target(r: Rect, p: Pos2) -> Option<(ResizeDirection, CursorIcon)> {
    use ResizeDirection::*;
    if !r.contains(p) {
        return None;
    }
    // Keep a usable diagonal grip inside the visible curve.
    let distance = (p - r.min).min(r.max - p);
    let corner = distance.x.max(distance.y) < CORNER_GRIP;
    let x = if !corner && distance.x >= EDGE {
        0
    } else if p.x < r.center().x {
        -1
    } else {
        1
    };
    let y = if !corner && distance.y >= EDGE {
        0
    } else if p.y < r.center().y {
        -1
    } else {
        1
    };
    Some(match (x, y) {
        (-1, -1) => (NorthWest, CursorIcon::ResizeNorthWest),
        (1, -1) => (NorthEast, CursorIcon::ResizeNorthEast),
        (-1, 1) => (SouthWest, CursorIcon::ResizeSouthWest),
        (1, 1) => (SouthEast, CursorIcon::ResizeSouthEast),
        (-1, 0) => (West, CursorIcon::ResizeWest),
        (1, 0) => (East, CursorIcon::ResizeEast),
        (0, -1) => (North, CursorIcon::ResizeNorth),
        (0, 1) => (South, CursorIcon::ResizeSouth),
        _ => return None,
    })
}

pub(super) fn resize_edges(ctx: &egui::Context) {
    let (Some(pos), pressed) = ctx.input(|i| (i.pointer.hover_pos(), i.pointer.primary_pressed()))
    else {
        return;
    };
    if let Some((dir, cursor)) = resize_target(ctx.screen_rect(), pos) {
        ctx.set_cursor_icon(cursor);
        if pressed {
            ctx.send_viewport_cmd(ViewportCommand::BeginResize(dir));
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use egui::{Event, PointerButton, RawInput, ViewportId};

    #[test]
    fn rounding_and_resize_are_only_active_for_floating_windows() {
        let ctx = egui::Context::default();
        for (maximized, fullscreen) in [(false, false), (true, false), (false, true)] {
            let mut input = RawInput::default();
            let viewport = input.viewports.get_mut(&ViewportId::ROOT).unwrap();
            viewport.maximized = Some(maximized);
            viewport.fullscreen = Some(fullscreen);
            let _ = ctx.run(input, |ctx| {
                assert_eq!(is_windowed(ctx), !maximized && !fullscreen);
            });
        }
    }

    #[test]
    fn diagonal_resize_grips_extend_inside_the_curves() {
        let r = Rect::from_min_size(Pos2::ZERO, vec2(1280., 800.));
        for (p, direction) in [
            (r.left_top() + vec2(8., 8.), ResizeDirection::NorthWest),
            (r.right_top() + vec2(-8., 8.), ResizeDirection::NorthEast),
            (r.left_bottom() + vec2(8., -8.), ResizeDirection::SouthWest),
            (r.right_bottom() - vec2(8., 8.), ResizeDirection::SouthEast),
        ] {
            assert_eq!(resize_target(r, p).unwrap().0, direction);
        }
        assert!(resize_target(r, pos2(640., 8.)).is_none());
        assert!(resize_target(r, pos2(1266., 8.)).is_none());
    }

    #[test]
    fn controls_send_window_commands_and_leave_the_center_draggable() {
        let ctx = egui::Context::default();
        let screen = Rect::from_min_size(Pos2::ZERO, vec2(1280., 800.));
        let mut time = 1.;
        let mut pointer = |x: f32, pressed: Option<bool>| {
            let pos = pos2(x, 20.);
            let mut events = vec![Event::PointerMoved(pos)];
            if let Some(pressed) = pressed {
                events.push(Event::PointerButton {
                    pos,
                    button: PointerButton::Primary,
                    pressed,
                    modifiers: Default::default(),
                });
            }
            time += 0.02;
            let raw = RawInput {
                screen_rect: Some(screen),
                time: Some(time),
                events,
                ..Default::default()
            };
            let out = ctx.run(raw, |ctx| {
                CentralPanel::default().frame(Frame::NONE).show(ctx, |ui| {
                    window_controls(ui, screen.split_top_bottom_at_y(CONTROL_HEIGHT).0);
                });
            });
            out.viewport_output[&ViewportId::ROOT]
                .commands
                .last()
                .cloned()
        };
        pointer(640., None);
        pointer(640., Some(true));
        assert!(matches!(
            pointer(680., None),
            Some(ViewportCommand::StartDrag)
        ));
        pointer(680., Some(false));
        let mut click = |x| {
            pointer(x, Some(true));
            pointer(x, Some(false))
        };
        click(640.);
        assert!(matches!(
            click(640.),
            Some(ViewportCommand::Maximized(true))
        ));
        assert!(matches!(
            click(1163.),
            Some(ViewportCommand::Minimized(true))
        ));
        assert!(matches!(
            click(1205.),
            Some(ViewportCommand::Maximized(true))
        ));
        assert!(matches!(click(1247.), Some(ViewportCommand::Close)));
        assert!(resize_target(screen, pos2(640., 20.)).is_none());
        assert!(matches!(
            resize_target(screen, pos2(1279., 799.)),
            Some((ResizeDirection::SouthEast, _))
        ));
    }
}
