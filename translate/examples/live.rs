//! The live view on a computer: a picture held before a camera that moves, drawn as on the phone, and each second or so written down.
//! `cargo run --release --example live -- ja-en cj <readers> <steps> <folder with libEGL.so and libGLESv2.so> <font> picture out`

use std::ffi::{CString, c_char, c_void};
use std::path::Path;
use std::ptr::{null, null_mut};
use std::time::{Duration, Instant};

use image::{Rgba, RgbaImage, imageops};
use translate::{Font, GlesRenderer, Live, Wanted, draw};

unsafe extern "C" {
    fn dlopen(name: *const c_char, flag: i32) -> *mut c_void;
    fn dlsym(library: *mut c_void, name: *const c_char) -> *mut c_void;
}

const EXTERNAL: u32 = 0x8D65;
const PLAIN: u32 = 0x0DE1;
/// What the phone's view has, and what the camera sends, which lies on its side.
const VIEW: (u32, u32) = (1032, 1376);
const CAMERA: (u32, u32) = (1600, 1200);

struct Library(*mut c_void);

impl Library {
    fn open(path: &Path) -> Self {
        let name = CString::new(path.to_str().unwrap()).unwrap();
        let library = unsafe { dlopen(name.as_ptr(), 0x102) };
        assert!(!library.is_null(), "{path:?}");
        Self(library)
    }
    fn at(&self, name: &str) -> *const c_void {
        let name = CString::new(name).unwrap();
        unsafe { dlsym(self.0, name.as_ptr()) }
    }
}

macro_rules! call {
    ($find:expr, $name:literal, ($($kind:ty),*) $(-> $back:ty)?, $($value:expr),*) => {{
        let found = $find($name);
        assert!(!found.is_null(), $name);
        let function: unsafe extern "C" fn($($kind),*) $(-> $back)? = unsafe { std::mem::transmute(found) };
        unsafe { function($($value),*) }
    }};
}

type Any = *mut c_void;

fn main() {
    let args: Vec<String> = std::env::args().skip(1).collect();
    let [pair, script, readers, steps, libraries, font, picture, out] = args.as_slice() else { panic!("pair, script, readers, steps, libraries, font, picture, out") };
    let readers = Path::new(readers);
    let steps: Vec<_> = pair.split(',').map(|one| Path::new(steps).join(one)).collect();
    let wanted = Wanted {
        from: pair.split('-').next().unwrap().into(),
        to: pair.rsplit('-').next().unwrap().into(),
        script: script.clone(),
        detector: readers.join("detector"),
        reader: readers.join(script).join("reader"),
        characters: readers.join(script).join("characters"),
        steps,
        fonts: vec![Font { path: font.into(), index: 0, weight: 400 }],
    };
    let began = Instant::now();
    let live = Live::open(wanted).unwrap();
    println!("open in {} ms", began.elapsed().as_millis());

    let libraries = Path::new(libraries);
    let (gl, egl) = (Library::open(&libraries.join("libGLESv2.so")), Library::open(&libraries.join("libEGL.so")));
    let egl = |name: &str| egl.at(name);
    let proc = |name: &str| {
        let found = gl.at(name);
        if !found.is_null() { found } else { let name = CString::new(name).unwrap(); call!(egl, "eglGetProcAddress", (*const c_char) -> *const c_void, name.as_ptr()) }
    };
    let display = call!(egl, "eglGetDisplay", (Any) -> Any, null_mut());
    assert_eq!(1, call!(egl, "eglInitialize", (Any, *mut i32, *mut i32) -> u32, display, null_mut(), null_mut()));
    let (mut config, mut count) = (null_mut(), 0);
    let wished = [0x3040, 0x40, 0x3033, 1, 0x3024, 8, 0x3023, 8, 0x3022, 8, 0x3021, 8, 0x3038];
    call!(egl, "eglChooseConfig", (Any, *const i32, *mut Any, i32, *mut i32) -> u32, display, wished.as_ptr(), &mut config, 1, &mut count);
    assert_eq!(1, count);
    let context = call!(egl, "eglCreateContext", (Any, Any, Any, *const i32) -> Any, display, config, null_mut(), [0x3098, 3, 0x3038].as_ptr());
    let surface = call!(egl, "eglCreatePbufferSurface", (Any, Any, *const i32) -> Any, display, config, [0x3057, VIEW.0 as i32, 0x3056, VIEW.1 as i32, 0x3038].as_ptr());
    assert_eq!(1, call!(egl, "eglMakeCurrent", (Any, Any, Any, Any) -> u32, display, surface, surface, context));

    let mut names = [0u32; 2];
    call!(proc, "glGenTextures", (i32, *mut u32), 2, names.as_mut_ptr());
    let [plain, camera] = names;
    call!(proc, "glBindTexture", (u32, u32), PLAIN, plain);
    let (wide, high) = (CAMERA.0 as i32, CAMERA.1 as i32);
    call!(proc, "glTexImage2D", (u32, i32, i32, i32, i32, i32, u32, u32, *const c_void), PLAIN, 0, 0x8058, wide, high, 0, 0x1908, 0x1401, null());
    for name in [0x2801, 0x2800] {
        call!(proc, "glTexParameteri", (u32, u32, i32), PLAIN, name, 0x2601);
    }
    let image = call!(proc, "eglCreateImageKHR", (Any, Any, u32, usize, *const i32) -> Any, display, context, 0x30B1, plain as usize, [0x30BC, 0, 0x3038].as_ptr());
    assert!(!image.is_null(), "no image");
    call!(proc, "glBindTexture", (u32, u32), EXTERNAL, camera);
    call!(proc, "glEGLImageTargetTexture2DOES", (u32, Any), EXTERNAL, image);
    for name in [0x2801, 0x2800] {
        call!(proc, "glTexParameteri", (u32, u32, i32), EXTERNAL, name, 0x2601);
    }

    let mut painter = GlesRenderer::new(|name| proc(name)).unwrap();
    let scene = image::open(picture).unwrap().to_rgba8();
    let by = 1000. / VIEW.1 as f32;
    let small = ((VIEW.0 as f32 * by) as u32, 1000);
    // As core/Turned.kt gives them for a camera that is turned by 90 degrees
    let to_camera = [0., -1., 1., -1., 0., 1., 0., 0., 1.];
    let to_screen = [2. / small.0 as f32, 0., -1., 0., 2. / small.1 as f32, -1., 0., 0., 1.];
    let start = Instant::now();
    let mut before = 9;
    let mut spent = Duration::ZERO;
    for frame in 0..200u32 {
        // A hand that isn't quite still, and comes nearer
        let t = frame as f32 / 30.;
        let zoom = 1. + 0.0015 * frame as f32;
        let (dx, dy) = (14. * (t * 1.3).sin(), 10. * (t * 1.7).cos());
        let upright = RgbaImage::from_fn(CAMERA.1, CAMERA.0, |x, y| {
            let at = |v: u32, size: u32, other: u32, by: f32| ((v as f32 - size as f32 / 2.) / zoom + by) + other as f32 / 2.;
            let (x, y) = (at(x, CAMERA.1, scene.width(), dx), at(y, CAMERA.0, scene.height(), dy));
            imageops::interpolate_bilinear(&scene, x.max(0.), y.max(0.)).unwrap_or(Rgba([96, 80, 64, 255]))
        });
        let lying = imageops::rotate270(&upright);
        call!(proc, "glBindTexture", (u32, u32), PLAIN, plain);
        call!(proc, "glTexSubImage2D", (u32, i32, i32, i32, i32, i32, u32, u32, *const c_void), PLAIN, 0, 0, 0, wide, high, 0x1908, 0x1401, lying.as_ptr().cast());
        call!(proc, "glFinish", (),);
        let one = Instant::now();
        let drawn = draw(Some(&live), &mut painter, camera, small, VIEW, to_camera, to_screen, frame as u64 * 33_333_333).unwrap();
        call!(proc, "glFinish", (),);
        spent += one.elapsed();
        if drawn.state != before {
            println!("{frame} at {} ms: state {}, anchor {}, scale {}", start.elapsed().as_millis(), drawn.state, drawn.anchor, drawn.scale);
        }
        if frame % 50 == 49 {
            let mut seen = RgbaImage::new(VIEW.0, VIEW.1);
            call!(proc, "glReadPixels", (i32, i32, i32, i32, u32, u32, *mut c_void), 0, 0, VIEW.0 as i32, VIEW.1 as i32, 0x1908, 0x1401, seen.as_mut_ptr().cast());
            imageops::flip_vertical_in_place(&mut seen);
            seen.save(format!("{out}-{frame}.png")).unwrap();
            println!("{frame}: scale {:.2}", drawn.scale);
        }
        before = drawn.state;
        if frame == 199 {
            for (read, meant) in live.texts(drawn.anchor) {
                println!("  {read}  =>  {meant}");
            }
        }
    }
    println!("{} ms a picture", spent.as_millis() / 200);
    if let Some(told) = live.pipeline.last_acquire_telemetry() {
        println!("last look: {} found, {} read, {:.0} ms", told.detected_count, told.rec_ok_count, told.total_ms);
    }
}
