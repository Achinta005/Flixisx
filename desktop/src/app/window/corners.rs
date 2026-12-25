//! Clip the composed frame, including edge-to-edge artwork, video and overlays.
//! Four small triangles cover the corners without copying the framebuffer.
use super::RADIUS;
use eframe::{
    egui_glow::{CallbackFn, ShaderVersion},
    glow::{self, HasContext},
};
use std::sync::Arc;

const VERTEX: &str = r#"
uniform vec3 window_px; // width, height, radius
const vec2 offsets[3] = vec2[3](vec2(0,0), vec2(1,0), vec2(0,1));
void main() {
    int corner = gl_VertexID / 3;
    vec2 sign_xy = vec2(corner % 2, corner / 2) * 2.0 - 1.0;
    vec2 inset = offsets[gl_VertexID % 3] * (window_px.z + 1.0);
    gl_Position = vec4(sign_xy * (1.0 - 2.0 * inset / window_px.xy), 0.0, 1.0);
}
"#;

const FRAGMENT: &str = r#"
#ifdef GL_ES
precision highp float;
#endif
uniform vec3 window_px;
out vec4 color;
void main() {
    vec2 edge = min(gl_FragCoord.xy, window_px.xy - gl_FragCoord.xy);
    float distance_inside = window_px.z - length(max(window_px.z - edge, vec2(0.0)));
    color = vec4(smoothstep(-0.7, 0.7, distance_inside));
}
"#;

pub(in crate::app) struct CornerMask {
    program: glow::Program,
    vao: glow::VertexArray,
    callback: Arc<CallbackFn>,
}

impl CornerMask {
    pub(in crate::app) fn new(gl: &glow::Context) -> Result<Self, String> {
        let version = ShaderVersion::get(gl);
        if !version.is_new_shader_interface() {
            return Err("the graphics driver lacks gl_VertexID".into());
        }

        // SAFETY: eframe supplies the current context at creation, paint and exit.
        // The program has no vertex attributes and needs only an empty VAO.
        unsafe {
            let program = gl.create_program()?;
            let setup = || {
                for (kind, source) in [
                    (glow::VERTEX_SHADER, VERTEX),
                    (glow::FRAGMENT_SHADER, FRAGMENT),
                ] {
                    let shader = gl.create_shader(kind)?;
                    gl.shader_source(
                        shader,
                        &format!("{}{source}", version.version_declaration()),
                    );
                    gl.compile_shader(shader);
                    if !gl.get_shader_compile_status(shader) {
                        let error = gl.get_shader_info_log(shader);
                        gl.delete_shader(shader);
                        return Err(error);
                    }
                    gl.attach_shader(program, shader);
                    gl.delete_shader(shader);
                }
                gl.link_program(program);
                if !gl.get_program_link_status(program) {
                    return Err(gl.get_program_info_log(program));
                }
                gl.create_vertex_array()
            };
            let vao = setup().inspect_err(|_| gl.delete_program(program))?;
            let size = gl.get_uniform_location(program, "window_px");
            let callback = Arc::new(CallbackFn::new(move |info, painter| {
                let gl = painter.gl();
                let [width, height] = info.screen_size_px;
                gl.use_program(Some(program));
                gl.bind_vertex_array(Some(vao));
                gl.uniform_3_f32(
                    size.as_ref(),
                    width as f32,
                    height as f32,
                    RADIUS * info.pixels_per_point,
                );
                // Scale premultiplied RGB and alpha together at the antialiased edge.
                // egui_glow restores its own blend state and VAO after each callback.
                gl.blend_func(glow::ZERO, glow::SRC_ALPHA);
                gl.draw_arrays(glow::TRIANGLES, 0, 12);
            }));
            Ok(Self {
                program,
                vao,
                callback,
            })
        }
    }

    pub(in crate::app) fn paint(&self, ctx: &egui::Context) {
        ctx.debug_painter().add(egui::PaintCallback {
            rect: ctx.screen_rect(),
            callback: self.callback.clone(),
        });
    }

    pub(in crate::app) fn destroy(self, gl: &glow::Context) {
        // SAFETY: called once by eframe on exit after the last paint.
        unsafe {
            gl.delete_vertex_array(self.vao);
            gl.delete_program(self.program);
        }
    }
}
