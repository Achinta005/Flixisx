use crate::theme::{ACCENT, INK_PRIMARY};
use egui::{
    pos2, vec2, Color32, ColorImage, CornerRadius, Painter, Pos2, Rect, TextureHandle,
    TextureOptions,
};
use std::collections::{HashMap, HashSet};
use std::sync::mpsc::{self, Receiver, Sender};
use std::sync::OnceLock;
use tokio::runtime::Handle;

// Row-major order in assets/icons.cjs.
#[derive(Clone, Copy)]
pub enum Icon {
    Home,
    Library,
    Heart,
    Playlist,
    Settings,
    Music,
    Movie,
    Search,
    Refresh,
    Left,
    Right,
    Play,
    Pause,
    Shuffle,
    Previous,
    Next,
    Rewind,
    Forward,
    Volume,
    Muted,
    Queue,
    Tracks,
    Close,
    More,
    Liked,
    Arrow,
    Folder,
    Wave,
    Disc,
    Add,
    Check,
    Back = 31,
    Youtube,
    Plus,
    NewFolder,
    Upload,
    Trash,
    External,
    Artist,
    Remove,
    Expand,
    Collapse,
    Captions,
    Link,
    Unlink,
    Speed = 46,
    Headphones,
}

#[derive(Clone, Copy)]
pub enum Art {
    Mix,
    Record,
    Cinema,
    Favourites,
}

pub struct BundledAssets {
    icons: TextureHandle,
    photo: OnceLock<TextureHandle>,
    auth_blur: OnceLock<TextureHandle>,
}

const MIX_PNG: &[u8] = include_bytes!("../assets/daily-mix.png");

fn texture(ctx: &egui::Context, name: &str, data: &[u8]) -> TextureHandle {
    let img = image::load_from_memory(data).expect("invalid bundled artwork");
    upload(ctx, name, img)
}

fn upload(ctx: &egui::Context, name: &str, mut img: image::DynamicImage) -> TextureHandle {
    let limit = ctx.input(|i| i.max_texture_side) as u32;
    if img.width().max(img.height()) > limit {
        img = img.thumbnail(limit, limit);
    }
    let img = img.into_rgba8();
    let size = [img.width() as usize, img.height() as usize];
    ctx.load_texture(
        name,
        ColorImage::from_rgba_unmultiplied(size, img.as_raw()),
        TextureOptions::LINEAR,
    )
}

impl BundledAssets {
    pub fn load(ctx: &egui::Context) -> Self {
        Self {
            icons: texture(ctx, "icons", include_bytes!("../assets/icons.png")),
            photo: OnceLock::new(),
            auth_blur: OnceLock::new(),
        }
    }

    pub fn photo(&self, ctx: &egui::Context) -> &TextureHandle {
        self.photo.get_or_init(|| texture(ctx, "photo", MIX_PNG))
    }

    pub fn auth_art(&self, ctx: &egui::Context) -> (&TextureHandle, &TextureHandle) {
        let blur = self.auth_blur.get_or_init(|| {
            // Blur a small copy once and reuse the full-resolution decode for the library.
            let photo = image::load_from_memory(MIX_PNG).expect("invalid mix artwork");
            let soft = photo.thumbnail(144, 48).blur(2.4);
            self.photo.get_or_init(|| upload(ctx, "photo", photo));
            upload(ctx, "auth-blur", soft)
        });
        (self.photo(ctx), blur)
    }

    pub fn icon(&self, painter: &Painter, icon: Icon, center: Pos2, size: f32, color: Color32) {
        let i = icon as usize;
        let uv = Rect::from_min_size(
            pos2((i % 8) as f32 / 8.0, (i / 8) as f32 / 6.0),
            vec2(1.0 / 8.0, 1.0 / 6.0),
        );
        painter.image(
            self.icons.id(),
            Rect::from_center_size(center, vec2(size, size)),
            uv,
            color,
        );
    }
}

/// Download and decode album artwork off the UI thread.
pub struct CoverCache {
    textures: HashMap<String, TextureHandle>,
    last_used: HashMap<String, u64>,
    frame: u64,
    in_flight: HashSet<String>,
    failed: HashSet<String>,
    tx: Sender<(String, Option<ColorImage>)>,
    rx: Receiver<(String, Option<ColorImage>)>,
    client: reqwest::Client,
}

impl CoverCache {
    pub fn new() -> Self {
        let (tx, rx) = mpsc::channel();
        let client = reqwest::Client::builder()
            .user_agent("FlixisxDesktop/3.0.0")
            .timeout(std::time::Duration::from_secs(12))
            .build()
            .unwrap_or_default();
        Self {
            textures: HashMap::new(),
            last_used: HashMap::new(),
            frame: 0,
            in_flight: HashSet::new(),
            failed: HashSet::new(),
            tx,
            rx,
            client,
        }
    }

    pub fn bytes(&self) -> u64 {
        self.textures.values().map(|texture| texture.byte_size() as u64).sum()
    }

    pub fn poll(&mut self, ctx: &egui::Context) {
        self.frame += 1;
        while let Ok((id, img_opt)) = self.rx.try_recv() {
            self.in_flight.remove(&id);
            if let Some(color) = img_opt {
                let tex = ctx.load_texture(format!("cover_{id}"), color, TextureOptions::LINEAR);
                // Long scroll sessions should not keep every decoded cover on the GPU.
                if self.textures.len() >= 256 {
                    if let Some(old) = self
                        .last_used
                        .iter()
                        .min_by_key(|(_, frame)| *frame)
                        .map(|(id, _)| id.clone())
                    {
                        self.last_used.remove(&old);
                        self.textures.remove(&old);
                    }
                }
                self.last_used.insert(id.clone(), self.frame);
                self.textures.insert(id, tex);
                ctx.request_repaint();
            } else {
                self.failed.insert(id);
            }
        }
    }

    pub fn get(
        &mut self,
        rt: &Handle,
        api: &crate::api::FlixisxApi,
        track_id: &str,
        external_url: Option<&str>,
    ) -> Option<&TextureHandle> {
        if let Some(tex) = self.textures.get(track_id) {
            if let Some(frame) = self.last_used.get_mut(track_id) {
                *frame = self.frame;
            }
            return Some(tex);
        }
        if self.in_flight.len() >= 16
            || self.in_flight.contains(track_id)
            || self.failed.contains(track_id)
        {
            return None;
        }
        self.in_flight.insert(track_id.to_string());
        let id = track_id.to_string();
        let external = external_url.filter(|s| !s.is_empty()).map(str::to_owned);
        let api = api.clone();
        let client = self.client.clone();
        let tx = self.tx.clone();
        rt.spawn(async move {
            // Never attach the user's session to a third-party artwork URL.
            let response = match external {
                Some(url) => client.get(url).send().await.ok(),
                None => api.cover(&id).await.ok(),
            };
            let result = match response {
                Some(resp) if resp.status().is_success() => match resp.bytes().await {
                    Ok(bytes) => image::load_from_memory(&bytes).ok().map(|img| {
                        let thumb = img.thumbnail(192, 192).to_rgba8();
                        let size = [thumb.width() as usize, thumb.height() as usize];
                        ColorImage::from_rgba_unmultiplied(size, thumb.as_raw())
                    }),
                    Err(_) => None,
                },
                _ => None,
            };
            let _ = tx.send((id, result));
        });
        None
    }
}

/// Draws a texture filling `rect` identically to CSS `object-fit: cover` (zero black bars or distortion).
pub fn draw_cover_image(
    painter: &egui::Painter,
    rect: Rect,
    tex: &TextureHandle,
    rounding: CornerRadius,
    tint: Color32,
) {
    let tex_size = tex.size_vec2();
    if tex_size.x <= 0.0 || tex_size.y <= 0.0 || rect.width() <= 0.0 || rect.height() <= 0.0 {
        return;
    }
    let tex_aspect = tex_size.x / tex_size.y;
    let rect_aspect = rect.width() / rect.height();

    let uv = if rect_aspect > tex_aspect {
        // Container is wider than image: crop top & bottom evenly
        let visible_h = tex_aspect / rect_aspect;
        let pad = (1.0 - visible_h) * 0.5;
        Rect::from_min_max(pos2(0.0, pad), pos2(1.0, 1.0 - pad))
    } else {
        // Container is taller than image: crop left & right evenly
        let visible_w = rect_aspect / tex_aspect;
        let pad = (1.0 - visible_w) * 0.5;
        Rect::from_min_max(pos2(pad, 0.0), pos2(1.0 - pad, 1.0))
    };

    painter.add(egui::epaint::RectShape::filled(rect, rounding, tint).with_texture(tex.id(), uv));
}

/// The packaged desktop launcher and the running window share one icon.
pub fn app_icon() -> egui::IconData {
    let image = image::load_from_memory(include_bytes!("../assets/flixisx.png"))
        .expect("invalid Flixisx application icon")
        .into_rgba8();
    egui::IconData {
        width: image.width(),
        height: image.height(),
        rgba: image.into_raw(),
    }
}

pub fn brand(p: &Painter, origin: Pos2) {
    for (i, height) in [13., 23., 32., 20., 11.].into_iter().enumerate() {
        let center = origin + vec2(2.5 + i as f32 * 6.8, 0.0);
        p.rect_filled(Rect::from_center_size(center, vec2(4.6, height)), 3, ACCENT);
    }
    p.text(
        origin + vec2(43., -1.),
        egui::Align2::LEFT_CENTER,
        "Flixisx",
        crate::theme::display_font(23.),
        INK_PRIMARY,
    );
}

pub fn paint_equalizer(painter: &egui::Painter, rect: Rect, time_secs: f64, color: Color32) {
    let bar_w = (rect.width() * 0.14).max(2.0);
    let gap = (rect.width() - bar_w * 4.0) / 5.0;
    let freqs = [6.2_f64, 4.7, 7.1, 5.4];
    let phases = [0.0_f64, 1.3, 2.6, 0.8];
    for i in 0..4 {
        let wave = ((time_secs * freqs[i] + phases[i]).sin() * 0.5 + 0.5) as f32;
        let h = rect.height() * (0.25 + 0.70 * wave);
        let x = rect.left() + gap + (i as f32) * (bar_w + gap);
        let y = rect.bottom() - h;
        painter.rect_filled(
            Rect::from_min_size(pos2(x, y), vec2(bar_w, h)),
            CornerRadius::same(2),
            color,
        );
    }
}

/// Deterministic editorial tint for track cards without artwork.
pub fn cover_tint(seed: &str) -> Color32 {
    let palette = [
        Color32::from_rgb(44, 28, 72),
        Color32::from_rgb(20, 56, 62),
        Color32::from_rgb(56, 26, 58),
        Color32::from_rgb(28, 36, 68),
        Color32::from_rgb(38, 30, 52),
    ];
    let hash = seed
        .bytes()
        .fold(0usize, |acc, b| acc.wrapping_add(b as usize));
    palette[hash % palette.len()]
}
