use egui::{
    Color32, CornerRadius, FontData, FontDefinitions, FontFamily, FontId, Margin, Stroke, Style,
    Visuals,
};
use std::sync::Arc;

pub const BG_CHROME: Color32 = Color32::from_rgb(13, 13, 15);
pub const BG_CANVAS: Color32 = Color32::from_rgb(18, 18, 20);
pub const BG_SURFACE: Color32 = Color32::from_rgb(25, 25, 28);
pub const BG_ELEVATED: Color32 = Color32::from_rgb(33, 33, 36);
pub const BG_HIGH: Color32 = Color32::from_rgb(45, 45, 49);
pub const BORDER: Color32 = Color32::from_rgb(45, 45, 48);
pub const INK_PRIMARY: Color32 = Color32::from_rgb(249, 248, 246);
pub const INK_SOFT: Color32 = Color32::from_rgb(197, 196, 200);
pub const INK_MUTED: Color32 = Color32::from_rgb(158, 158, 166);
pub const INK_DIM: Color32 = Color32::from_rgb(129, 129, 138);
pub const ACCENT: Color32 = Color32::from_rgb(255, 108, 67);
pub const ACCENT_SOFT: Color32 = Color32::from_rgb(255, 147, 108);
pub const DANGER: Color32 = Color32::from_rgb(255, 130, 126);
pub const SUCCESS: Color32 = Color32::from_rgb(87, 205, 146);

pub fn display_font(size: f32) -> FontId {
    FontId::new(size, FontFamily::Name("display".into()))
}

pub fn semibold(size: f32) -> FontId {
    FontId::new(size, FontFamily::Name("semibold".into()))
}

fn install_fonts(ctx: &egui::Context) {
    // egui does not select variable font weights from RichText::strong().
    let mut fonts = FontDefinitions::default();
    fonts.font_data.insert(
        "inter".into(),
        Arc::new(FontData::from_static(include_bytes!(
            "../../android/app/src/main/res/font/inter.ttf"
        ))),
    );
    let proportional = fonts.families.entry(FontFamily::Proportional).or_default();
    proportional.insert(0, "inter".into());
    let fallbacks = proportional.clone();
    for (name, data) in [
        (
            "display",
            include_bytes!("../assets/jakarta-extrabold.ttf").as_slice(),
        ),
        (
            "semibold",
            include_bytes!("../assets/inter-semibold.ttf").as_slice(),
        ),
    ] {
        fonts
            .font_data
            .insert(name.into(), Arc::new(FontData::from_static(data)));
        let mut family = fallbacks.clone();
        family.insert(0, name.into());
        fonts.families.insert(FontFamily::Name(name.into()), family);
    }
    ctx.set_fonts(fonts);
}

pub fn apply_theme(ctx: &egui::Context) {
    install_fonts(ctx);
    let mut visuals = Visuals::dark();
    visuals.panel_fill = BG_CANVAS;
    visuals.window_fill = BG_SURFACE;
    visuals.extreme_bg_color = BG_CHROME;
    visuals.faint_bg_color = BG_ELEVATED;
    visuals.override_text_color = Some(INK_PRIMARY);
    visuals.hyperlink_color = ACCENT;
    visuals.selection.bg_fill = ACCENT.gamma_multiply(0.32);
    visuals.selection.stroke = Stroke::new(1.0_f32, ACCENT);
    visuals.widgets.noninteractive.bg_stroke = Stroke::new(1.0_f32, BORDER);
    visuals.widgets.inactive.bg_fill = BG_ELEVATED;
    visuals.widgets.inactive.weak_bg_fill = BG_ELEVATED;
    visuals.widgets.inactive.bg_stroke = Stroke::NONE;
    visuals.widgets.inactive.fg_stroke = Stroke::new(1.0_f32, INK_PRIMARY);
    visuals.widgets.hovered.bg_fill = BG_HIGH;
    visuals.widgets.hovered.weak_bg_fill = BG_HIGH;
    visuals.widgets.hovered.bg_stroke = Stroke::new(1.0_f32, INK_DIM);
    visuals.widgets.active.bg_fill = BG_HIGH;
    visuals.widgets.active.bg_stroke = Stroke::new(1.0_f32, ACCENT);
    for widget in [
        &mut visuals.widgets.inactive,
        &mut visuals.widgets.hovered,
        &mut visuals.widgets.active,
    ] {
        widget.corner_radius = CornerRadius::same(8);
        widget.expansion = 0.0;
    }

    let mut style = Style {
        visuals,
        ..Default::default()
    };
    style.spacing.item_spacing = egui::vec2(8.0, 8.0);
    style.spacing.button_padding = egui::vec2(12.0, 7.0);
    style.spacing.window_margin = Margin::same(16);
    style.spacing.slider_rail_height = 3.0;
    // egui also creates its own scroll areas inside controls such as ComboBox.
    style.spacing.scroll.bar_width = 0.;
    style.spacing.scroll.floating_width = 0.;
    style.spacing.scroll.floating_allocated_width = 0.;
    style.animation_time = 0.08;
    style.interaction.selectable_labels = false;
    ctx.set_style(style);
}

pub fn format_duration(seconds: f64) -> String {
    if !seconds.is_finite() || seconds <= 0.0 {
        return "0:00".to_string();
    }
    let total = seconds.floor() as u64;
    let h = total / 3600;
    let m = (total % 3600) / 60;
    let s = total % 60;
    if h > 0 {
        format!("{h}:{m:02}:{s:02}")
    } else {
        format!("{m}:{s:02}")
    }
}

pub fn format_size(bytes: u64) -> String {
    const KB: f64 = 1024.0;
    const MB: f64 = KB * 1024.0;
    const GB: f64 = MB * 1024.0;
    let b = bytes as f64;
    if b >= GB {
        format!("{:.2} GB", b / GB)
    } else if b >= MB {
        format!("{:.1} MB", b / MB)
    } else if b >= KB {
        format!("{:.0} KB", b / KB)
    } else {
        format!("{bytes} B")
    }
}
