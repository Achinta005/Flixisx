use super::*;
use egui::{scroll_area::ScrollBarVisibility, style::ScrollAnimation, Id};

const SLIDE: f32 = 0.42;
const GAP: f32 = 32.;
const ICON_SPACE: f32 = 27.;
const BASELINE: f32 = 42.;

pub(super) fn highlight(ui: &Ui, id: Id, active: bool, duration: f32) -> f32 {
    ui.ctx().animate_bool_with_time_and_easing(
        id,
        active,
        duration,
        egui::emath::easing::quadratic_in_out,
    )
}

// Position and width are relative to the scrolling strip. Retarget from the
// current pose so a second click mid-slide never snaps back to the last tab.
#[derive(Clone, Copy)]
struct Indicator {
    from: Vec2,
    to: Vec2,
    progress: f32,
}

impl Indicator {
    fn pose(&self) -> Vec2 {
        let t = egui::emath::easing::quadratic_in_out(self.progress);
        self.from + (self.to - self.from) * t
    }

    fn advance(&mut self, target: Vec2, dt: f32) {
        if target != self.to {
            self.from = self.pose();
            self.to = target;
            self.progress = 0.;
        }
        self.progress = (self.progress + dt / SLIDE).min(1.);
    }
}

fn underline(ui: &Ui, id: Id, origin: Pos2, target: Vec2) {
    let dt = ui.input(|i| i.stable_dt.min(0.05));
    let state = ui.data_mut(|d| {
        let state = d.get_temp_mut_or_insert_with(id, || Indicator {
            from: target,
            to: target,
            progress: 1.,
        });
        state.advance(target, dt);
        *state
    });
    if state.progress < 1. {
        ui.ctx().request_repaint();
    }
    let pose = state.pose();
    let center = origin + vec2(pose.x + pose.y * 0.5, BASELINE);
    let p = ui.painter();
    let stroke = Stroke::new(2.5_f32, ACCENT);
    for side in [-1., 1.] {
        p.line_segment(
            [
                center + vec2(side * 14., 0.),
                center + vec2(side * (pose.y * 0.5 - 1.), 0.),
            ],
            stroke,
        );
    }
    // Echo the five bars in the wordmark, with a single pulse during the slide.
    let pulse = 4. * state.progress * (1. - state.progress);
    for (i, height) in [4., 8., 13., 8., 4.].into_iter().enumerate() {
        let bar = center + vec2((i as f32 - 2.) * 4., 0.);
        p.rect_filled(
            Rect::from_center_size(bar, vec2(2.5, height * (1. + 0.45 * pulse))),
            2,
            ACCENT,
        );
    }
}

fn fade_edge(p: &Painter, bounds: Rect, direction: f32) {
    let x = if direction > 0. {
        bounds.left()
    } else {
        bounds.right()
    };
    let mut mesh = egui::Mesh::default();
    for y in [bounds.top(), bounds.bottom()] {
        mesh.colored_vertex(pos2(x, y), BG_CANVAS);
        mesh.colored_vertex(pos2(x + direction * 24., y), Color32::TRANSPARENT);
    }
    mesh.add_triangle(0, 1, 2);
    mesh.add_triangle(2, 1, 3);
    p.add(mesh);
}

impl FlixisxApp {
    pub(super) fn tabs<T: Copy + Eq + std::hash::Hash>(
        &self,
        ui: &mut Ui,
        selected: T,
        choices: &[(T, Icon, &str)],
    ) -> Option<T> {
        let id = ui.id().with(("tabs", self.mode, self.tab));
        let bar = row(ui, 54.);
        let mut width = 0.;
        let mut tabs = Vec::with_capacity(choices.len());
        for &(key, icon, label) in choices {
            let mut job = egui::text::LayoutJob::simple_singleline(
                label.to_owned(),
                semibold(14.5),
                Color32::PLACEHOLDER,
            );
            job.wrap = egui::text::TextWrapping::truncate_at_width(190.);
            let galley = ui.painter().layout_job(job);
            let span = vec2(width, ICON_SPACE + galley.size().x);
            tabs.push((key, icon, label, galley, span));
            width += span.y + GAP;
        }
        width -= GAP;
        let mut viewport = bar;
        if width > bar.width() {
            viewport.max.x -= 74.;
        }
        let selected_id = id.with(selected);
        let reveal = ui.data_mut(|d| {
            let previous = d.get_temp_mut_or_insert_with(id.with("active"), || Id::NULL);
            std::mem::replace(previous, selected_id) != selected_id
        });
        let mut strip = ui.new_child(UiBuilder::new().max_rect(viewport));
        strip.set_clip_rect(ui.clip_rect().intersect(viewport));
        let outer = ui;
        let mut clicked = None;
        ScrollArea::horizontal()
            .id_salt(id)
            .scroll_bar_visibility(ScrollBarVisibility::AlwaysHidden)
            .auto_shrink([false, false])
            .show(&mut strip, |ui| {
                ui.set_min_size(vec2(width, bar.height()));
                let origin = ui.max_rect().left_top();
                let start = origin + vec2(0., BASELINE);
                line(
                    ui.painter(),
                    start,
                    start + vec2(width.max(viewport.width()), 0.),
                );
                let mut page = 0.;
                let mut target = None;
                for (key, icon, label, galley, span) in tabs {
                    let active = key == selected;
                    let tab_id = id.with(key);
                    let r = Rect::from_min_size(origin + vec2(span.x, 0.), vec2(span.y, BASELINE));
                    let response = ui
                        .interact(r, tab_id, Sense::click())
                        .on_hover_cursor(egui::CursorIcon::PointingHand);
                    response.widget_info(|| {
                        egui::WidgetInfo::selected(
                            egui::WidgetType::SelectableLabel,
                            ui.is_enabled(),
                            active,
                            label,
                        )
                    });
                    if active {
                        target = Some(span);
                    }
                    if response.clicked() {
                        clicked = Some(key);
                        ui.ctx().request_repaint();
                    }
                    if (active && reveal) || response.gained_focus() || response.clicked() {
                        if r.left() < viewport.left() + GAP {
                            page = viewport.left() + GAP - r.left();
                        } else if r.right() > viewport.right() - GAP {
                            page = viewport.right() - GAP - r.right();
                        }
                    }
                    if response.has_focus() {
                        ui.painter().rect_stroke(
                            r.shrink(1.),
                            4,
                            Stroke::new(1_f32, ACCENT),
                            StrokeKind::Inside,
                        );
                    }
                    let weight = highlight(ui, tab_id.with("selected"), active, SLIDE);
                    let hover = highlight(ui, tab_id.with("hover"), response.hovered(), 0.18);
                    if !ui.is_rect_visible(r) {
                        continue;
                    }
                    let color = INK_MUTED.lerp_to_gamma(INK_PRIMARY, weight.max(hover));
                    let at = r.left_center() - vec2(0., 3.);
                    self.assets.icon(
                        ui.painter(),
                        icon,
                        at + vec2(9.5, 0.),
                        19.,
                        color.lerp_to_gamma(ACCENT, weight),
                    );
                    if galley.elided {
                        response.on_hover_text(label);
                    }
                    ui.painter().galley(
                        at + vec2(ICON_SPACE, -galley.size().y * 0.5),
                        galley,
                        color,
                    );
                }
                if let Some(span) = target {
                    underline(ui, id.with("indicator"), origin, span);
                }
                if width > viewport.width() {
                    let left = viewport.left() - origin.x;
                    let right = origin.x + width - viewport.right();
                    for (x, icon, label, distance, direction) in [
                        (50., Icon::Left, "Previous tabs", left, 1.),
                        (16., Icon::Right, "Next tabs", right, -1.),
                    ] {
                        let at = bar.right_top() + vec2(-x, 18.);
                        if distance > 0.5 {
                            fade_edge(ui.painter(), viewport, direction);
                            if self.icon_button(outer, at, icon, label, INK_SOFT).clicked() {
                                page = direction * viewport.width() * 0.75;
                            }
                        } else {
                            outer.skip_ahead_auto_ids(1);
                            self.assets.icon(outer.painter(), icon, at, 18., INK_DIM);
                        }
                    }
                    if page != 0. {
                        ui.scroll_with_delta_animation(
                            vec2(page.clamp(-right, left), 0.),
                            ScrollAnimation::duration(SLIDE),
                        );
                    }
                }
            });
        clicked
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn fast_tab_changes_continue_from_the_visible_indicator() {
        let start = vec2(0., 72.);
        let mut indicator = Indicator {
            from: start,
            to: start,
            progress: 1.,
        };
        indicator.advance(vec2(300., 80.), SLIDE * 0.5);
        let middle = indicator.pose();
        assert_eq!(middle, vec2(150., 76.));
        indicator.advance(start, 0.);
        assert_eq!(indicator.pose(), middle);
        indicator.advance(start, SLIDE);
        assert_eq!(indicator.pose(), start);
    }
}
