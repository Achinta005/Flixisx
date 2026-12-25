use super::*;
use crate::models::MediaKind;
use egui::{Event, PointerButton, RawInput, ViewportId};

fn video(id: &str) -> Item {
    Arc::new(Track {
        id: id.into(),
        kind: MediaKind::Video,
        title: "Test movie".into(),
        ..Default::default()
    })
}

#[test]
fn video_navigation_preserves_the_selected_occurrence_and_excludes_audio() {
    let mut movie = Screen::default();
    let first = video("first");
    movie.set_playlist(
        vec![
            first.clone(),
            Arc::new(Track::default()),
            video("second"),
            first,
        ],
        3,
    );
    movie.reset();
    assert_eq!(movie.index, 2);
    assert_eq!(movie.videos.len(), 3);
    assert_eq!(movie.videos[movie.index].id, "first");
    assert_eq!(RATES[movie.rate], 1.);
}

#[test]
fn audio_wraps_while_subtitles_include_off() {
    let tracks = |id| {
        [4, 9].map(|n| MediaTrackOption {
            id: n,
            label: n.to_string(),
            lang: None,
            selected: n == id,
        })
    };
    assert_eq!(cycle_track(&tracks(4), false), Some(9));
    assert_eq!(cycle_track(&tracks(9), false), Some(4));
    assert_eq!(cycle_track(&tracks(9), true), None);
    assert_eq!(cycle_track(&tracks(-1), true), Some(4));
    assert_eq!(cycle_track(&[], true), None);
}

#[tokio::test]
async fn fullscreen_clicks_context_menu_and_escape_are_independent() {
    let ctx = egui::Context::default();
    crate::theme::apply_theme(&ctx);
    let mut app = FlixisxApp::with_config(&ctx, Handle::current(), AppConfig::default());
    let clip = video("v");
    app.current_track = Some(clip.clone());
    app.movie.set_playlist(vec![clip], 0);
    app.movie.reset();
    app.resolving = true;
    let mut time = 1.;
    let mut frame = |app: &mut FlixisxApp, events: Vec<Event>| {
        time += 0.025;
        let raw = RawInput {
            time: Some(time),
            events,
            screen_rect: Some(Rect::from_min_size(Pos2::ZERO, vec2(1280., 800.))),
            ..Default::default()
        };
        let out = ctx.run(raw, |ctx| app.render_movie(ctx));
        out.viewport_output[&ViewportId::ROOT]
            .commands
            .iter()
            .find_map(|cmd| match cmd {
                ViewportCommand::Fullscreen(full) => Some(*full),
                _ => None,
            })
    };
    let key = |key| {
        [true, false]
            .map(|pressed| Event::Key {
                key,
                physical_key: None,
                pressed,
                repeat: false,
                modifiers: Default::default(),
            })
            .to_vec()
    };
    let click = |button| {
        [true, false]
            .map(|pressed| Event::PointerButton {
                pos: pos2(500., 350.),
                button,
                pressed,
                modifiers: Default::default(),
            })
            .to_vec()
    };
    frame(&mut app, Vec::new());
    assert_eq!(frame(&mut app, key(Key::F)), Some(true));
    assert_eq!(frame(&mut app, click(PointerButton::Primary)), None);
    assert!(app.movie.pending_click.is_some());
    assert_eq!(frame(&mut app, click(PointerButton::Primary)), Some(false));
    assert!(app.movie.pending_click.is_none());
    assert_eq!(frame(&mut app, key(Key::F)), Some(true));
    frame(&mut app, click(PointerButton::Secondary));
    assert!(app.movie.menu.is_some_and(|m| m.page == Page::Main));
    assert_eq!(frame(&mut app, key(Key::Escape)), None);
    assert!(app.movie.menu.is_none() && app.movie.full);
    assert_eq!(frame(&mut app, key(Key::Escape)), Some(false));
    assert!(app.current_track.is_some());
    frame(&mut app, key(Key::Escape));
    assert!(app.current_track.is_none() && !app.resolving);
}
