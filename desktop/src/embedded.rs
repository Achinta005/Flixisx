//! libmpv's render API targets an egui texture. No native child window or
//! window-system handle is needed, including on Wayland.
use anyhow::{anyhow, bail, Context, Result};
use egui::{Color32, ColorImage};
use libloading::Library;
use std::{
    ffi::{c_char, c_int, c_void, CStr, CString},
    ptr,
    sync::{
        atomic::{AtomicBool, AtomicU64, Ordering},
        Arc, Mutex, OnceLock,
    },
    thread::{self, JoinHandle},
    time::Duration,
};

type Handle = *mut c_void;

pub enum MovieStatus {
    Playing,
    Ended,
    Stopped,
}

type Callback = unsafe extern "C" fn(Handle);
#[repr(C)]
struct Param(c_int, Handle);
#[repr(C)]
struct Event {
    kind: c_int,
    error: c_int,
    userdata: u64,
    data: Handle,
}

// Stable libmpv client.h and render.h ABI. Keep the library loaded as long as
// any mpv handle, callback or function pointer can be used.
struct Api {
    _library: Library,
    create: unsafe extern "C" fn() -> Handle,
    option: unsafe extern "C" fn(Handle, *const c_char, *const c_char) -> c_int,
    init: unsafe extern "C" fn(Handle) -> c_int,
    destroy: unsafe extern "C" fn(Handle),
    command: unsafe extern "C" fn(Handle, *const *const c_char) -> c_int,
    event: unsafe extern "C" fn(Handle, f64) -> *const Event,
    error: unsafe extern "C" fn(c_int) -> *const c_char,
    create_renderer: unsafe extern "C" fn(*mut Handle, Handle, *mut Param) -> c_int,
    callback: unsafe extern "C" fn(Handle, Option<Callback>, Handle),
    update: unsafe extern "C" fn(Handle) -> u64,
    render: unsafe extern "C" fn(Handle, *mut Param) -> c_int,
    free: unsafe extern "C" fn(Handle),
}

impl Api {
    fn get() -> Result<&'static Self> {
        static LIB: OnceLock<Result<Api, String>> = OnceLock::new();
        LIB.get_or_init(|| Self::load().map_err(|e| e.to_string()))
            .as_ref()
            .map_err(|e| anyhow!("{e}"))
    }

    fn load() -> Result<Self> {
        let name = if cfg!(windows) {
            "libmpv-2.dll"
        } else if cfg!(target_os = "macos") {
            "libmpv.2.dylib"
        } else {
            "libmpv.so.2"
        };
        // SAFETY: only load the platform's libmpv ABI 2 library. The fallback
        // is an absolute path in the development checkout, never a media URL.
        unsafe {
            let lib = Library::new(name)
                .or_else(|e| {
                    if cfg!(debug_assertions) {
                        Library::new(
                            std::path::Path::new(env!("CARGO_MANIFEST_DIR"))
                                .join(".native")
                                .join(name),
                        )
                    } else {
                        Err(e)
                    }
                })
                .with_context(|| format!("Install {name} to watch video inside Flixisx."))?;
            let version: libloading::Symbol<unsafe extern "C" fn() -> std::ffi::c_ulong> =
                lib.get(b"mpv_client_api_version")?;
            if version() >> 16 != 2 {
                bail!("The installed libmpv version is incompatible.");
            }
            Ok(Self {
                create: *lib.get(b"mpv_create")?,
                option: *lib.get(b"mpv_set_option_string")?,
                init: *lib.get(b"mpv_initialize")?,
                destroy: *lib.get(b"mpv_terminate_destroy")?,
                command: *lib.get(b"mpv_command")?,
                event: *lib.get(b"mpv_wait_event")?,
                error: *lib.get(b"mpv_error_string")?,
                create_renderer: *lib.get(b"mpv_render_context_create")?,
                callback: *lib.get(b"mpv_render_context_set_update_callback")?,
                update: *lib.get(b"mpv_render_context_update")?,
                render: *lib.get(b"mpv_render_context_render")?,
                free: *lib.get(b"mpv_render_context_free")?,
                _library: lib,
            })
        }
    }
    fn check(&self, code: c_int) -> Result<()> {
        if code < 0 {
            // SAFETY: libmpv returns a permanent, nul-terminated string.
            let msg = unsafe { CStr::from_ptr((self.error)(code)) }.to_string_lossy();
            bail!("Movie playback failed. {msg}");
        }
        Ok(())
    }
}

struct Surface {
    dimensions: AtomicU64,
    stop: AtomicBool,
    failed: AtomicBool,
    latest: Mutex<Option<ColorImage>>,
}
impl Surface {
    fn resize(&self, width: usize, height: usize) {
        let scale = (1920. / width.max(1) as f32)
            .min(1080. / height.max(1) as f32)
            .min(1.);
        let width = ((width as f32 * scale) as u64).clamp(16, 1920);
        let height = ((height as f32 * scale) as u64).clamp(16, 1080);
        self.dimensions
            .store((width << 32) | height, Ordering::Relaxed);
    }
}

struct Renderer {
    api: &'static Api,
    raw: Handle,
}
// SAFETY: the render API permits moving a software context to another
// thread. Only the render worker uses it after the move.
unsafe impl Send for Renderer {}
impl Drop for Renderer {
    fn drop(&mut self) {
        // SAFETY: this is the sole owner and the core outlives the worker.
        unsafe {
            (self.api.free)(self.raw);
        }
    }
}

unsafe extern "C" fn wake(data: Handle) {
    // SAFETY: the pinned thread handle is alive until the callback is removed.
    unsafe {
        (&*data.cast::<thread::Thread>()).unpark();
    }
}

impl Renderer {
    fn run(self, surface: Arc<Surface>) {
        let task = Box::new(thread::current());
        // SAFETY: only unpark is called from mpv's callback. No egui locks,
        // waits or client API calls may block this render thread.
        unsafe {
            (self.api.callback)(
                self.raw,
                Some(wake),
                ptr::from_ref(task.as_ref()).cast_mut().cast(),
            );
        }
        let mut previous = 0;
        let mut buffer = Vec::<u32>::new();
        while !surface.stop.load(Ordering::Acquire) {
            let dims = surface.dimensions.load(Ordering::Relaxed);
            // SAFETY: the worker has exclusive access to the live context.
            let redraw = unsafe { (self.api.update)(self.raw) } & 1 != 0;
            if redraw || previous != dims && previous != 0 {
                previous = dims;
                let width = (dims >> 32) as usize;
                let height = (dims as u32) as usize;
                let mut size = [width as c_int, height as c_int];
                let mut stride = width * 4;
                buffer.resize(width * height, 0);
                let mut params = [
                    Param(17, size.as_mut_ptr().cast()),
                    Param(18, c"rgb0".as_ptr().cast_mut().cast()),
                    Param(19, ptr::from_mut(&mut stride).cast()),
                    Param(20, buffer.as_mut_ptr().cast()),
                    Param(0, ptr::null_mut()),
                ];
                // SAFETY: MPV_RENDER_PARAM_SW_* take a two-int size, RGB0,
                // size_t stride and an aligned writable width*height*4 buffer.
                if unsafe { (self.api.render)(self.raw, params.as_mut_ptr()) } < 0 {
                    surface.failed.store(true, Ordering::Release);
                    break;
                }
                for pixel in &mut buffer {
                    *pixel |= u32::from_ne_bytes([0, 0, 0, 255]);
                }
                let image = ColorImage {
                    size: [width, height],
                    pixels: bytemuck::cast_slice::<u32, Color32>(&buffer).to_vec(),
                };
                if let Ok(mut latest) = surface.latest.lock() {
                    *latest = Some(image);
                }
            }
            thread::park_timeout(Duration::from_millis(50));
        }
        // SAFETY: libmpv serializes removal against active callbacks.
        unsafe {
            (self.api.callback)(self.raw, None, ptr::null_mut());
        }
        drop(self);
        drop(task);
    }
}

pub struct Movie {
    api: &'static Api,
    core: Handle,
    surface: Arc<Surface>,
    worker: Option<JoinHandle<()>>,
}

impl Movie {
    pub fn available() -> bool {
        Api::get().is_ok()
    }
    pub fn play(url: &str, ipc: &str, volume: f32, resume: Option<f64>) -> Result<Self> {
        let api = Api::get()?;
        // SAFETY: the client is exclusively owned and released by Movie::drop.
        let core = unsafe { (api.create)() };
        if core.is_null() {
            bail!("Unable to initialise the embedded video player.");
        }
        let mut movie = Self {
            api,
            core,
            worker: None,
            surface: Arc::new(Surface {
                dimensions: AtomicU64::new(0),
                stop: AtomicBool::new(false),
                failed: AtomicBool::new(false),
                latest: Mutex::new(None),
            }),
        };
        movie.surface.resize(1280, 720);
        let pct = (volume.clamp(0., 1.) * 100.).round().to_string();
        for (key, value) in [
            ("config", "no"),
            ("terminal", "no"),
            ("osc", "no"),
            ("ytdl", "no"),
            ("load-scripts", "no"),
            ("input-default-bindings", "no"),
            ("sub-auto", "no"),
            ("vo", "libmpv"),
            ("input-ipc-server", ipc),
            ("volume", pct.as_str()),
            ("cache", "yes"),
            ("demuxer-max-bytes", "150MiB"),
            ("hwdec", "auto-copy"),
        ] {
            movie.set(key, value)?;
        }
        // Seek before the first frame, including on remote range streams.
        if let Some(seconds) = resume {
            movie.set("start", &format!("{seconds:.3}"))?;
            movie.set("pause", "yes")?;
        }
        #[cfg(test)]
        movie.set("ao", "null")?;
        let mut renderer = ptr::null_mut();
        let mut params = [
            Param(1, c"sw".as_ptr().cast_mut().cast()),
            Param(0, ptr::null_mut()),
        ];
        // SAFETY: mpv receives a valid client, a writable context pointer
        // and a terminated parameter list that remains live for this call.
        unsafe {
            api.check((api.init)(core))?;
            api.check((api.create_renderer)(
                &mut renderer,
                core,
                params.as_mut_ptr(),
            ))?;
        }
        let render = Renderer { api, raw: renderer };
        let surface = movie.surface.clone();
        movie.worker = Some(
            thread::Builder::new()
                .name("flixisx-video".into())
                .spawn(move || render.run(surface))?,
        );
        let path = CString::new(url)?;
        let args = [c"loadfile".as_ptr(), path.as_ptr(), ptr::null()];
        // SAFETY: the argument strings live through the synchronous call.
        unsafe {
            api.check((api.command)(core, args.as_ptr()))?;
        }
        Ok(movie)
    }

    fn set(&self, name: &str, value: &str) -> Result<()> {
        let (key, value) = (CString::new(name)?, CString::new(value)?);
        // SAFETY: both strings and the client handle live across the call.
        unsafe {
            self.api
                .check((self.api.option)(self.core, key.as_ptr(), value.as_ptr()))
        }
        .with_context(|| format!("Could not configure the video option {name}."))
    }

    pub fn frame(&self, size: [usize; 2]) -> Option<ColorImage> {
        self.surface.resize(size[0], size[1]);
        self.surface.latest.lock().ok()?.take()
    }

    pub fn status(&self) -> Result<MovieStatus> {
        if self.surface.failed.load(Ordering::Acquire) {
            bail!("Unable to render the video frame.");
        }
        loop {
            // SAFETY: event fields are inspected before the next mpv_wait_event.
            let ev = unsafe { &*(self.api.event)(self.core, 0.) };
            match ev.kind {
                0 => return Ok(MovieStatus::Playing),
                1 => return Ok(MovieStatus::Stopped),
                7 if !ev.data.is_null() => {
                    // SAFETY: MPV_EVENT_END_FILE starts with two ints (reason,error).
                    let [reason, error] = unsafe { *ev.data.cast::<[c_int; 2]>() };
                    if reason == 5 {
                        continue;
                    } // playlist redirect
                    self.api.check(error)?;
                    // Only MPV_END_FILE_REASON_EOF completes the video.
                    return Ok(if reason == 0 {
                        MovieStatus::Ended
                    } else {
                        MovieStatus::Stopped
                    });
                }
                _ => {}
            }
        }
    }
}

impl Drop for Movie {
    fn drop(&mut self) {
        self.surface.stop.store(true, Ordering::Release);
        if let Some(worker) = self.worker.take() {
            worker.thread().unpark();
            let _ = worker.join();
        }
        // SAFETY: the renderer and callbacks are gone. This is the final use.
        unsafe {
            (self.api.destroy)(self.core);
        }
    }
}
