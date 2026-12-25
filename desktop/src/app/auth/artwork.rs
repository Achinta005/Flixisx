use super::*;
use egui::{epaint::Vertex, Mesh, TextureHandle};

/// The two layers use the same crop. The sharp portrait fades out first, leaving
/// the soft light from the photo to blend into the canvas behind the form.
fn layer(
    p: &Painter,
    rect: Rect,
    tex: &TextureHandle,
    uv: Rect,
    x_stops: &[(f32, f32)],
    y_stops: &[(f32, f32)],
) {
    let mut mesh = Mesh::with_texture(tex.id());
    let stride = x_stops.len() as u32;
    for &(y, vertical) in y_stops {
        for &(x, horizontal) in x_stops {
            let t = vec2(x, y);
            let i = mesh.vertices.len() as u32;
            mesh.vertices.push(Vertex {
                pos: rect.lerp_inside(t),
                uv: uv.lerp_inside(t),
                color: Color32::WHITE.gamma_multiply(horizontal * vertical),
            });
            if i >= stride && i % stride != 0 {
                mesh.add_triangle(i - stride - 1, i - stride, i);
                mesh.add_triangle(i - stride - 1, i, i - 1);
            }
        }
    }
    p.add(mesh);
}

pub(super) fn paint(ui: &Ui, assets: &BundledAssets, elapsed: f32, signup: f32) {
    let ctx = ui.ctx();
    let screen = ui.max_rect();
    let (photo, soft) = assets.auth_art(ctx);
    let zoom = cubic_out((elapsed / 6.).min(1.));
    if elapsed < 6. {
        ctx.request_repaint_after(Duration::from_millis(32));
    }
    let pointer = ui
        .input(|i| i.pointer.hover_pos())
        .unwrap_or(screen.center());
    let pan = ctx.animate_value_with_time(
        ui.id().with("portrait-pan"),
        (pointer.x - screen.center().x) / screen.width(),
        0.45,
    );

    // Anchor the face in the left quarter, even as the window changes aspect.
    let w = screen.width();
    let h = screen.height();
    let height = h.max(0.5 * w) * (1.012 + 0.045 * zoom + 0.025 * signup);
    let size = vec2(w / (height * photo.aspect_ratio()), h / height);
    let anchor = (0.696 - 0.265 * size.x).min(0.625 - 0.1 * size.x);
    let origin = pos2(anchor - pan * 0.014 * size.x, 0.43 * (1. - size.y));
    let uv = Rect::from_min_size(origin, size);

    layer(
        ui.painter(),
        screen,
        soft,
        uv,
        &[
            (0., 1.),
            (0.29, 1.),
            (0.42, 0.88),
            (0.53, 0.44),
            (0.64, 0.1),
            (0.78, 0.),
        ],
        &[(0., 0.85), (0.35, 1.), (0.67, 0.96), (0.88, 0.48), (1., 0.)],
    );
    let mut detail = ui.painter().clone();
    detail.multiply_opacity(cubic_out((elapsed / 0.85).min(1.)));
    layer(
        &detail,
        screen,
        photo,
        uv,
        &[
            (0., 0.75),
            (0.08, 1.),
            (0.32, 1.),
            (0.4, 0.87),
            (0.48, 0.42),
            (0.57, 0.04),
            (0.62, 0.),
        ],
        &[
            (0., 0.72),
            (0.13, 1.),
            (0.63, 1.),
            (0.8, 0.78),
            (0.93, 0.27),
            (1., 0.),
        ],
    );
}
