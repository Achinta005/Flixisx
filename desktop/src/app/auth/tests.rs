use super::*;
use egui::{Event, FullOutput, PointerButton, RawInput, Shape};

fn click(pos: Pos2) -> Vec<Event> {
    let mut events = vec![Event::PointerMoved(pos)];
    for pressed in [true, false] {
        events.push(Event::PointerButton {
            pos,
            button: PointerButton::Primary,
            pressed,
            modifiers: Default::default(),
        });
    }
    events
}

fn label(frame: &FullOutput, value: &str) -> Option<Pos2> {
    frame.shapes.iter().find_map(|s| match &s.shape {
        Shape::Text(t) if t.galley.text() == value => Some(t.visual_bounding_rect().center()),
        _ => None,
    })
}

#[tokio::test]
async fn auth_controls_and_form_transition_at_minimum_window_size() {
    let ctx = egui::Context::default();
    crate::theme::apply_theme(&ctx);
    let mut app = FlixisxApp::with_config(&ctx, Handle::current(), AppConfig::default());
    let screen = Rect::from_min_size(Pos2::ZERO, vec2(920., 620.));
    let mut time = 0.;
    let mut frame = |app: &mut FlixisxApp, events| {
        time += 0.05;
        ctx.run(
            RawInput {
                time: Some(time),
                screen_rect: Some(screen),
                events,
                ..Default::default()
            },
            |ctx| app.render(ctx),
        )
    };
    // Let the form settle before clicking on its text.
    for _ in 0..10 {
        frame(&mut app, vec![]);
    }
    let signin = frame(&mut app, vec![]);
    assert!(!signin.shapes.iter().any(|s| matches!(&s.shape,
        Shape::Text(t) if t.pos.y < window::CONTROL_HEIGHT
    )));
    let minimize = frame(&mut app, click(pos2(screen.right() - 117., 20.)));
    assert!(minimize.viewport_output[&egui::ViewportId::ROOT]
        .commands
        .iter()
        .any(|cmd| matches!(cmd, egui::ViewportCommand::Minimized(true))));
    assert!(label(&signin, "Welcome back").is_some());
    frame(
        &mut app,
        click(label(&signin, "Keep me signed in").unwrap()),
    );
    assert!(!app.auth_keep_signed_in);
    let password = label(&signin, "Enter your password").unwrap();
    frame(&mut app, click(password));
    let masked = frame(&mut app, vec![Event::Text("test-only".into())]);
    assert_eq!(app.password_input, "test-only");
    assert!(label(&masked, "test-only").is_none());
    frame(&mut app, click(pos2(851., password.y)));
    let shown = frame(&mut app, vec![]);
    assert!(label(&shown, "test-only").is_some());

    frame(&mut app, click(label(&signin, "Sign in").unwrap()));
    assert!(app.auth_error.is_some());
    let error = frame(&mut app, vec![]);
    frame(&mut app, click(label(&error, "Create account").unwrap()));
    assert!(app.auth_signup && app.auth_error.is_none());
    let during = frame(&mut app, vec![]);
    for _ in 0..8 {
        frame(&mut app, vec![]);
    }
    let signup = frame(&mut app, vec![]);
    let email_y = |out| label(out, "Email address").unwrap().y;
    assert!(email_y(&signin) < email_y(&during) && email_y(&during) < email_y(&signup));
    assert!(label(&signup, "Full name").is_some());
    assert!(label(&signup, "Keep me signed in").is_none());
    let back = label(&signup, "Sign in").unwrap();
    assert!(screen.contains(back));
    frame(&mut app, click(back));
    assert!(!app.auth_signup);
}
