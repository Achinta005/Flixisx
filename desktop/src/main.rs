mod api;
mod app;
mod assets;
mod catalog;
mod config;
mod embedded;
mod models;
mod player;
mod relay;
mod theme;
mod youtube;

use app::FlixisxApp;
use eframe::egui;

// The production ID also names the Linux launcher and the existing profile.
const APP_ID: &str = if cfg!(debug_assertions) {
    "flixisx-dev"
} else {
    "flixisx"
};
const APP_TITLE: &str = if cfg!(debug_assertions) {
    "Flixisx Dev"
} else {
    "Flixisx"
};

fn main() -> eframe::Result<()> {
    let runtime = tokio::runtime::Builder::new_multi_thread()
        .enable_all()
        .build()
        .expect("Failed to start Tokio runtime");
    let handle = runtime.handle().clone();
    let _tokio_guard = runtime.enter();

    let native_options = eframe::NativeOptions {
        viewport: egui::ViewportBuilder::default()
            .with_title(APP_TITLE)
            .with_app_id(APP_ID)
            .with_decorations(false)
            .with_transparent(true)
            .with_inner_size([1280.0, 800.0])
            .with_min_inner_size([920.0, 620.0])
            .with_icon(assets::app_icon()),
        ..Default::default()
    };

    eframe::run_native(
        APP_TITLE,
        native_options,
        Box::new(move |cc| {
            theme::apply_theme(&cc.egui_ctx);
            Ok(Box::new(FlixisxApp::new(cc, handle)))
        }),
    )
}
