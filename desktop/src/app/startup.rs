use super::*;

#[derive(Default)]
pub(super) struct Startup {
    elapsed: f32,
    exit: f32,
}

impl Startup {
    pub(super) fn show(&mut self, ctx: &egui::Context, loading: bool) -> bool {
        let dt = ctx.input(|i| i.stable_dt.clamp(0., 0.05));
        self.elapsed += dt;
        if !loading && self.elapsed >= 0.75 {
            self.exit += dt;
        }
        ctx.request_repaint();
        if self.exit >= 0.28 {
            return false;
        }
        CentralPanel::default()
            .frame(Frame::new().fill(BG_CANVAS))
            .show(ctx, |ui| {
                let bounds = ui.max_rect();
                window::window_controls(
                    ui,
                    Rect::from_min_size(bounds.min, vec2(bounds.width(), window::CONTROL_HEIGHT)),
                );
                let t = self.elapsed;
                let intro = egui::emath::easing::cubic_out((t / 0.46).min(1.));
                let visibility = intro * (1. - self.exit / 0.28);
                let center = bounds.center() + vec2(0., -44. + (1. - intro) * 16.);
                let mut p = ui.painter().clone();
                p.set_opacity(visibility);
                let radius = 230. + 24. * (t * 2.).sin();
                let mut glow = egui::Mesh::default();
                glow.colored_vertex(center, ACCENT.gamma_multiply(0.115));
                for i in 0..=64 {
                    let d = Vec2::angled(std::f32::consts::TAU * i as f32 / 64.);
                    glow.colored_vertex(
                        center + vec2(d.x * 1.6, d.y) * radius,
                        Color32::TRANSPARENT,
                    );
                    if i > 0 {
                        glow.add_triangle(0, i, i + 1);
                    }
                }
                p.add(glow);
                for (i, base) in [28., 48., 68., 43., 24.].into_iter().enumerate() {
                    let h = base * (0.92 + (t * 6.4 - i as f32 * 1.1).sin() * 0.26);
                    p.rect_filled(
                        Rect::from_center_size(
                            center + vec2((i as f32 - 2.) * 14., 0.),
                            vec2(9., h),
                        ),
                        5,
                        ACCENT,
                    );
                }
                p.text(
                    center + vec2(0., 72.),
                    Align2::CENTER_CENTER,
                    "Flixisx",
                    display_font(36.),
                    INK_PRIMARY,
                );
                p.text(
                    center + vec2(0., 115.),
                    Align2::CENTER_CENTER,
                    "Opening Flixisx…",
                    FontId::proportional(14.),
                    INK_MUTED,
                );
            });
        true
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn slow_start_stays_on_one_screen_until_library_finishes() {
        let ctx = egui::Context::default();
        crate::theme::apply_theme(&ctx);
        let mut startup = Startup::default();
        let mut frame = |n: u32, loading| {
            let mut visible = false;
            let input = egui::RawInput {
                time: Some(f64::from(n) / 30.),
                predicted_dt: 1. / 30.,
                ..Default::default()
            };
            let _ = ctx.run(input, |ctx| visible = startup.show(ctx, loading));
            visible
        };
        for n in 0..150 {
            assert!(frame(n, true));
        }
        assert!(frame(150, false));
        assert!((151..170).any(|n| !frame(n, false)));
    }

    #[tokio::test]
    async fn background_sync_waits_for_edits_and_retries_after_an_error() {
        let ctx = egui::Context::default();
        let mut app = FlixisxApp::with_config(&ctx, Handle::current(), AppConfig::default());
        app.config.token = Some("test".into());
        app.api = FlixisxApi::new("http://localhost:0", None);
        app.tx
            .send(AppEvent::LibraryLoaded {
                tracks: vec![Track {
                    id: "abc".into(),
                    ..Default::default()
                }],
                folders: Some(vec![]),
                playlists: Some(vec![]),
                favourites: Some(Default::default()),
                taste: Some(Box::default()),
            })
            .unwrap();
        app.process_events();
        let due = app.next_sync.unwrap();
        assert!(due.duration_since(Instant::now()).as_secs() >= 299);
        app.poll_library(due - Duration::from_secs(1));
        assert!(!app.loading);
        app.pending_favourites.insert("abc".into());
        app.poll_library(due);
        assert!(!app.loading);
        app.pending_favourites.clear();
        app.poll_library(due);
        assert!(app.silent_sync && app.loading);
        // Simulate a timeout without opening any sockets.
        app.tx.send(AppEvent::LibraryErr("offline".into())).unwrap();
        app.process_events();
        assert!(app.library_offline && !app.loading);
        assert_eq!(app.tracks[0].id, "abc");
        assert!(app.notice.is_none() && app.status_toast.is_none());
        assert!(app.next_sync.unwrap() <= Instant::now() + Duration::from_secs(60));
    }
}
