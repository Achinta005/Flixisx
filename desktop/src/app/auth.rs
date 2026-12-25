mod artwork;

use super::*;
use egui::emath::easing::{cubic_out, quadratic_in_out};

const FIELD_HEIGHT: f32 = 94.;
const REMEMBER_HEIGHT: f32 = 46.;

impl FlixisxApp {
    pub(super) fn render_auth(&mut self, ctx: &egui::Context) {
        // Keep the entrance smooth even when the first frame has to decode the photo.
        self.auth_elapsed += ctx.input(|i| i.unstable_dt.clamp(0., 0.05));
        let intro = cubic_out((self.auth_elapsed / 0.45).min(1.));
        if intro < 1. {
            ctx.request_repaint();
        }

        CentralPanel::default()
            .frame(Frame::new().fill(BG_CANVAS))
            .show(ctx, |ui| {
                let mode = ctx.animate_bool_with_time_and_easing(
                    ui.id().with(("signup", self.session_epoch)),
                    self.auth_signup,
                    0.3,
                    quadratic_in_out,
                );
                artwork::paint(ui, &self.assets, self.auth_elapsed, mode);
                let screen = ui.max_rect();
                let (bar, body) =
                    screen.split_top_bottom_at_y(screen.top() + window::CONTROL_HEIGHT);
                window::window_controls(ui, bar);

                let width = (screen.width() * 0.295)
                    .clamp(344., 400.)
                    .min((body.width() - 48.).max(1.));
                let center = (body.right() - (body.width() * 0.235).max(width / 2. + 42.))
                    .max(body.center().x);
                let bounds = Rect::from_x_y_ranges(
                    center - width / 2. - 16. ..=center + width / 2. + 16.,
                    body.y_range(),
                );
                let mut column = ui.new_child(UiBuilder::new().max_rect(bounds));
                column.set_clip_rect(bounds);
                vertical_scroll()
                    .id_salt("auth-form")
                    .auto_shrink([false, false])
                    .show(&mut column, |ui| {
                        let height =
                            145. + (2. + mode) * FIELD_HEIGHT + (1. - mode) * REMEMBER_HEIGHT + 94.;
                        let top =
                            ((screen.height() - height) * 0.5 - window::CONTROL_HEIGHT).max(8.);
                        ui.add_space(top + 14. * (1. - intro));
                        ui.multiply_opacity(intro);
                        Frame::NONE
                            .inner_margin(Margin::symmetric(16, 0))
                            .show(ui, |ui| {
                                ui.set_width(width);
                                ui.spacing_mut().item_spacing.y = 0.;
                                self.auth_form(ui, mode);
                            });
                        ui.add_space(12.);
                    });
            });
    }

    fn auth_form(&mut self, ui: &mut Ui, mode: f32) {
        let logo = row(ui, 36.);
        brand(ui.painter(), logo.left_center());
        ui.add_space(32.);
        let heading = row(ui, 48.);
        let signup = mode > 0.5;
        let fade = (mode * 2. - 1.).abs();
        text(
            ui.painter(),
            heading.left_center() - vec2(1., 0.),
            if signup {
                "Create an account"
            } else {
                "Welcome back"
            },
            display_font(if signup { 33. } else { 37. }),
            INK_PRIMARY.gamma_multiply(fade),
        );
        ui.add_space(29.);

        if mode > 0. {
            reveal(ui, FIELD_HEIGHT, mode, |ui| {
                field(
                    ui,
                    "Full name",
                    "Your name",
                    &mut self.name_input,
                    Field::Name,
                );
            });
        }
        field(
            ui,
            "Email address",
            "name@example.com",
            &mut self.email_input,
            Field::Email,
        );
        let pass = field(
            ui,
            "Password",
            "Enter your password",
            &mut self.password_input,
            Field::Password(&mut self.auth_show_pass),
        );
        if mode < 1. {
            reveal(ui, REMEMBER_HEIGHT, 1. - mode, |ui| {
                remember_me(ui, &mut self.auth_keep_signed_in);
            });
        }

        if let Some(msg) = &self.auth_error {
            ui.label(RichText::new(msg).size(13.).color(DANGER));
            ui.add_space(12.);
        }
        let submit = self.auth_button(ui, signup, fade);
        if fade == 1.
            && !self.auth_busy
            && (submit || pass.lost_focus() && ui.input(|i| i.key_pressed(egui::Key::Enter)))
        {
            self.submit_auth();
        }
        ui.add_space(24.);
        let (prompt, action) = if signup {
            ("Have an account?", "Sign in")
        } else {
            ("New to Flixisx?", "Create account")
        };
        let prompt_font = FontId::proportional(14.);
        let action_font = semibold(14.);
        let w = ui.fonts(|f| {
            f.layout_no_wrap(prompt.into(), prompt_font.clone(), INK_MUTED)
                .size()
                .x
                + f.layout_no_wrap(action.into(), action_font.clone(), ACCENT_SOFT)
                    .size()
                    .x
        });
        ui.horizontal(|ui| {
            ui.multiply_opacity(fade);
            ui.add_space(((ui.available_width() - w - ui.spacing().item_spacing.x) / 2.).max(0.));
            ui.label(RichText::new(prompt).font(prompt_font).color(INK_MUTED));
            if ui
                .link(RichText::new(action).font(action_font).color(ACCENT_SOFT))
                .clicked()
                && !self.auth_busy
            {
                self.auth_signup = !self.auth_signup;
                self.auth_error = None;
                ui.ctx().request_repaint();
            }
        });
    }

    fn auth_button(&self, ui: &mut Ui, signup: bool, fade: f32) -> bool {
        let r = row(ui, 50.);
        let label = match (self.auth_busy, signup) {
            (true, _) => "Please wait…",
            (_, true) => "Create account",
            _ => "Sign in",
        };
        let response = hit(ui, r, label);
        let hover = ui.ctx().animate_bool_with_time(
            response.id.with("hover"),
            response.hovered() && !self.auth_busy,
            0.16,
        );
        let press = ui.ctx().animate_bool_with_time(
            response.id.with("down"),
            response.is_pointer_button_down_on(),
            0.08,
        );
        let r = r.translate(vec2(0., press - hover));
        let p = ui.painter();
        let shadow = egui::Shadow {
            offset: [0, 5],
            blur: 24,
            color: ACCENT.gamma_multiply(0.13 + 0.12 * hover),
            ..Default::default()
        };
        p.add(shadow.as_shape(r, 12));
        p.rect_filled(r, 12, ACCENT.lerp_to_gamma(ACCENT_SOFT, 0.6 * hover));
        let center = r.center();
        let label_rect = p.text(
            center - vec2(13., 0.),
            Align2::CENTER_CENTER,
            label,
            semibold(15.),
            BG_CHROME.gamma_multiply(fade),
        );
        let icon = pos2(label_rect.right() + 18. + 3. * hover, center.y);
        if self.auth_busy {
            egui::Spinner::new()
                .color(BG_CHROME)
                .paint_at(ui, Rect::from_center_size(icon, Vec2::splat(18.)));
        } else {
            self.assets
                .icon(p, Icon::Arrow, icon, 19., BG_CHROME.gamma_multiply(fade));
        }
        response.clicked()
    }
}

// Move the surrounding fields first, then fade in the new control once it fits.
fn reveal(ui: &mut Ui, height: f32, progress: f32, contents: impl FnOnce(&mut Ui)) {
    let visible = row(ui, height * progress);
    let opacity = egui::remap_clamp(progress, 0.8..=1., 0.0..=1.0);
    if opacity > 0. {
        let mut child = ui.new_child(UiBuilder::new().max_rect(visible));
        child.multiply_opacity(opacity);
        contents(&mut child);
    }
}

fn remember_me(ui: &mut Ui, checked: &mut bool) {
    ui.spacing_mut().icon_width = 17.;
    ui.spacing_mut().icon_width_inner = 10.;
    ui.spacing_mut().icon_spacing = 9.;
    let selected = ui
        .ctx()
        .animate_bool_with_time(ui.id().with("selected"), *checked, 0.14);
    let widgets = &mut ui.visuals_mut().widgets;
    for style in [
        &mut widgets.inactive,
        &mut widgets.hovered,
        &mut widgets.active,
    ] {
        style.corner_radius = 5.into();
        style.bg_fill = BG_ELEVATED.lerp_to_gamma(ACCENT, selected);
        style.fg_stroke = Stroke::new(1.8_f32, BG_CHROME);
    }
    widgets.inactive.bg_stroke = Stroke::new(1.0_f32, INK_DIM.lerp_to_gamma(ACCENT, selected));
    widgets.hovered.bg_stroke = Stroke::new(1.0_f32, ACCENT_SOFT);
    ui.checkbox(
        checked,
        RichText::new("Keep me signed in")
            .size(13.5)
            .color(INK_SOFT),
    );
}

enum Field<'a> {
    Name,
    Email,
    Password(&'a mut bool),
}

fn field(ui: &mut Ui, label: &str, hint: &str, value: &mut String, kind: Field<'_>) -> Response {
    let start = ui.cursor().top();
    let caption = ui.label(RichText::new(label).font(semibold(13.5)).color(INK_SOFT));
    ui.add_space(8.);
    let background = ui.painter().add(egui::Shape::Noop);
    let password = matches!(kind, Field::Password(_));
    let secret = matches!(&kind, Field::Password(show) if !**show);
    let margin = Margin {
        left: 46,
        right: if password { 48 } else { 16 },
        ..Default::default()
    };
    let res = ui
        .add(
            TextEdit::singleline(value)
                .id_salt(label)
                .frame(false)
                .password(secret)
                .margin(margin)
                .vertical_align(Align::Center)
                .desired_width(f32::INFINITY)
                .min_size(vec2(0., 50.))
                .font(FontId::proportional(14.5))
                .hint_text(RichText::new(hint).size(14.5).color(INK_MUTED)),
        )
        .labelled_by(caption.id);
    // TextEdit returns the text bounds, excluding the icon gutters.
    let r = res.rect + margin;
    let focus = ui
        .ctx()
        .animate_bool_with_time(res.id.with("focus"), res.has_focus(), 0.18);
    let hover = ui
        .ctx()
        .animate_bool_with_time(res.id.with("hover"), res.hovered(), 0.15);
    let p = ui.painter();
    let border = white(28)
        .lerp_to_gamma(white(60), hover)
        .lerp_to_gamma(ACCENT, focus);
    p.set(
        background,
        egui::epaint::RectShape::filled(r, 12, white(15 + (hover * 5.) as u8)),
    );
    if focus > 0. {
        p.rect_stroke(
            r.expand(1.),
            13,
            Stroke::new(3.0_f32, ACCENT.gamma_multiply(0.14 * focus)),
            StrokeKind::Outside,
        );
    }
    p.rect_stroke(
        r,
        12,
        Stroke::new(1. + 0.4 * focus, border),
        StrokeKind::Inside,
    );
    let c = r.left_center() + vec2(24., 0.);
    let stroke = Stroke::new(1.5_f32, INK_MUTED.lerp_to_gamma(ACCENT_SOFT, focus));
    match kind {
        Field::Name => {
            p.circle_stroke(c - vec2(0., 4.), 3.5, stroke);
            p.add(egui::Shape::line(
                vec![
                    c + vec2(-7., 7.),
                    c + vec2(-6., 4.),
                    c + vec2(-3., 2.),
                    c + vec2(3., 2.),
                    c + vec2(6., 4.),
                    c + vec2(7., 7.),
                ],
                stroke,
            ));
        }
        Field::Email => {
            p.rect_stroke(
                Rect::from_center_size(c, vec2(17., 13.)),
                3,
                stroke,
                StrokeKind::Middle,
            );
            p.add(egui::Shape::line(
                vec![c + vec2(-8., -4.), c + vec2(0., 1.5), c + vec2(8., -4.)],
                stroke,
            ));
        }
        Field::Password(show) => {
            p.rect_stroke(
                Rect::from_center_size(c + vec2(0., 3.), vec2(15., 10.)),
                3,
                stroke,
                StrokeKind::Middle,
            );
            p.add(egui::epaint::CubicBezierShape::from_points_stroke(
                [
                    c + vec2(-4.5, -2.),
                    c + vec2(-4.5, -11.),
                    c + vec2(4.5, -11.),
                    c + vec2(4.5, -2.),
                ],
                false,
                Color32::TRANSPARENT,
                stroke,
            ));
            password_toggle(ui, r.right_center() - vec2(25., 0.), show);
        }
    }
    ui.add_space((FIELD_HEIGHT - (ui.cursor().top() - start)).max(0.));
    res
}

fn password_toggle(ui: &mut Ui, c: Pos2, show: &mut bool) {
    let label = if *show {
        "Hide password"
    } else {
        "Show password"
    };
    let response = hit(ui, Rect::from_center_size(c, Vec2::splat(34.)), label).on_hover_text(label);
    if response.clicked() {
        *show = !*show;
    }
    let p = ui.painter();
    let stroke = Stroke::new(
        1.5_f32,
        if response.hovered() {
            INK_PRIMARY
        } else {
            INK_MUTED
        },
    );
    for dy in [8., -8.] {
        p.add(egui::epaint::CubicBezierShape::from_points_stroke(
            [
                c - vec2(9., 0.),
                c + vec2(-5., dy),
                c + vec2(5., dy),
                c + vec2(9., 0.),
            ],
            false,
            Color32::TRANSPARENT,
            stroke,
        ));
    }
    p.circle_stroke(c, 2.5, stroke);
    if *show {
        p.line_segment([c - vec2(8., 8.), c + vec2(8., 8.)], stroke);
    }
}

#[cfg(test)]
mod tests;
