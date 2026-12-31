//! The way in from Kotlin: `local.camera.translate.Native`.

use std::ffi::{CString, c_char, c_void};
use std::panic::{AssertUnwindSafe, catch_unwind};

use jni::JNIEnv;
use jni::objects::{JByteArray, JClass, JFloatArray, JObjectArray, JString};
use jni::sys::{jboolean, jint, jlong, jobjectArray};
use translator_gpu::gl_renderer::GlesRenderer;
use translator_gpu::live_gpu_tick::{frame_from_camera_gray, run_tracker_with_acquire};
use translator_live::live_tracker_pipeline::{PlanarTrackerState, TargetMode};

use crate::{Font, Live, Wanted};

#[link(name = "EGL")]
unsafe extern "C" {
    fn eglGetProcAddress(name: *const c_char) -> *const c_void;
}

unsafe extern "C" {
    fn dlopen(name: *const c_char, flag: i32) -> *mut c_void;
    fn dlsym(library: *mut c_void, name: *const c_char) -> *mut c_void;
}

fn gl(library: *mut c_void, name: &str) -> *const c_void {
    let Ok(name) = CString::new(name) else { return std::ptr::null() };
    if !library.is_null() {
        let found = unsafe { dlsym(library, name.as_ptr()) };
        if !found.is_null() {
            return found;
        }
    }
    unsafe { eglGetProcAddress(name.as_ptr()) }
}

fn string(env: &mut JNIEnv, from: &JString) -> String {
    env.get_string(from).map(Into::into).unwrap_or_default()
}

fn strings(env: &mut JNIEnv, from: &JObjectArray) -> Vec<String> {
    let count = env.get_array_length(from).unwrap_or(0);
    (0..count)
        .map(|i| match env.get_object_array_element(from, i) {
            Ok(one) => {
                let one = JString::from(one);
                let text = string(env, &one);
                let _ = env.delete_local_ref(one);
                text
            }
            Err(_) => String::new(),
        })
        .collect()
}

/// Pairs, one after the other.
fn pairs(env: &mut JNIEnv, all: Vec<(String, String)>) -> jobjectArray {
    let none = std::ptr::null_mut();
    let Ok(array) = env.new_object_array(all.len() as i32 * 2, "java/lang/String", jni::objects::JObject::null()) else { return none };
    for (i, text) in all.into_iter().flat_map(|(a, b)| [a, b]).enumerate() {
        let Ok(text) = env.new_string(text) else { return none };
        if env.set_object_array_element(&array, i as i32, &text).is_err() {
            return none;
        }
        let _ = env.delete_local_ref(text);
    }
    array.into_raw()
}

/// Nothing may unwind into Java. What went wrong becomes an exception there.
fn guard<T>(env: &mut JNIEnv, otherwise: T, work: impl FnOnce(&mut JNIEnv) -> Result<T, String>) -> T {
    let problem = match catch_unwind(AssertUnwindSafe(|| work(env))) {
        Ok(Ok(done)) => return done,
        Ok(Err(problem)) => problem,
        Err(_) => "the reader broke off".into(),
    };
    log::warn!("{problem}");
    let _ = env.throw_new("java/lang/IllegalStateException", problem);
    otherwise
}

/// `files`: detector, reader, characters, then a folder for each step. `fonts`: path, index and weight of each.
#[unsafe(no_mangle)]
pub extern "system" fn Java_local_camera_translate_Native_open(mut env: JNIEnv, _: JClass, from: JString, to: JString, script: JString, files: JObjectArray, fonts: JObjectArray) -> jlong {
    android_logger::init_once(android_logger::Config::default().with_max_level(log::LevelFilter::Info).with_tag("Translate"));
    guard(&mut env, 0, |env| {
        let mut files = strings(env, &files).into_iter().map(Into::into);
        let mut next = || files.next().ok_or("a file is missing");
        let wanted = Wanted { detector: next()?, reader: next()?, characters: next()?, ..Default::default() };
        let fonts = strings(env, &fonts).chunks_exact(3).map(|font| Font { path: font[0].clone().into(), index: font[1].parse().unwrap_or(0), weight: font[2].parse().unwrap_or(400) }).collect();
        let wanted = Wanted { from: string(env, &from), to: string(env, &to), script: string(env, &script), steps: files.collect(), fonts, ..wanted };
        Ok(Box::into_raw(Box::new(Live::open(wanted)?)) as jlong)
    })
}

/// # Safety
/// `live` comes from `open`, and nothing uses it after this.
#[unsafe(no_mangle)]
pub unsafe extern "system" fn Java_local_camera_translate_Native_close(_: JNIEnv, _: JClass, live: jlong) {
    if live != 0 {
        drop(unsafe { Box::from_raw(live as *mut Live) });
    }
}

fn live<'a>(pointer: jlong) -> Option<&'a Live> {
    // Kotlin holds it until `close`
    unsafe { (pointer as *const Live).as_ref() }
}

/// While the lens moves nothing is read, and what was read is forgotten.
#[unsafe(no_mangle)]
pub extern "system" fn Java_local_camera_translate_Native_reads(_: JNIEnv, _: JClass, pointer: jlong, on: jboolean) {
    if let Some(live) = live(pointer) {
        live.pipeline.set_target_mode(if on != 0 { TargetMode::Active } else { TargetMode::Suppressed });
    }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_local_camera_translate_Native_again(_: JNIEnv, _: JClass, pointer: jlong) {
    if let Some(live) = live(pointer) {
        live.pipeline.reset();
    }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_local_camera_translate_Native_texts(mut env: JNIEnv, _: JClass, pointer: jlong, anchor: jlong) -> jobjectArray {
    let all = live(pointer).map(|live| live.texts(anchor as u64)).unwrap_or_default();
    pairs(&mut env, all)
}

/// The last look at the picture: how many texts were found and read, and how many milliseconds it took. Null if there was none since.
#[unsafe(no_mangle)]
pub extern "system" fn Java_local_camera_translate_Native_told<'a>(env: JNIEnv<'a>, _: JClass<'a>, pointer: jlong) -> JString<'a> {
    let text = live(pointer).and_then(|live| live.pipeline.last_acquire_telemetry()).map(|told| {
        let what = if told.is_refresh { "again" } else { "first" };
        let end = if let Some(error) = &told.error { format!(", {error}") } else if told.canceled { ", broken off".into() } else { String::new() };
        format!("{what}: {} found, {} read, {} empty, {} known, {:.0} ms{end}", told.detected_count, told.rec_ok_count, told.rec_empty_count, told.cache_hits, told.total_ms)
    });
    text.and_then(|text| env.new_string(text).ok()).unwrap_or_default()
}

/// Reads one picture without the camera. RGBA, row by row.
#[unsafe(no_mangle)]
pub extern "system" fn Java_local_camera_translate_Native_picture(mut env: JNIEnv, _: JClass, pointer: jlong, rgba: JByteArray, width: jint, height: jint) -> jobjectArray {
    guard(&mut env, std::ptr::null_mut(), |env| {
        let live = live(pointer).ok_or("closed")?;
        let bytes = env.convert_byte_array(&rgba).map_err(|e| e.to_string())?;
        let all = live.host.picture(&bytes, width as u32, height as u32)?;
        Ok(pairs(env, all))
    })
}

/// On the thread that draws, with its context current.
#[unsafe(no_mangle)]
pub extern "system" fn Java_local_camera_translate_Native_painter(_: JNIEnv, _: JClass) -> jlong {
    let library = unsafe { dlopen(c"libGLESv3.so".as_ptr(), 2) };
    match GlesRenderer::new(|name| gl(library, name)) {
        Ok(painter) => Box::into_raw(Box::new(painter)) as jlong,
        Err(e) => {
            log::error!("No painter: {e:?}");
            0
        }
    }
}

/// # Safety
/// `painter` comes from `painter`, on the same thread.
#[unsafe(no_mangle)]
pub unsafe extern "system" fn Java_local_camera_translate_Native_done(_: JNIEnv, _: JClass, painter: jlong) {
    if painter != 0 {
        drop(unsafe { Box::from_raw(painter as *mut GlesRenderer) });
    }
}

/// Draws one picture of the camera with the translations over it. `out` gets the state, the anchor and the scale.
/// Without a reader (`pointer` 0) it is only the picture.
#[unsafe(no_mangle)]
#[allow(clippy::too_many_arguments)]
pub extern "system" fn Java_local_camera_translate_Native_draw(
    mut env: JNIEnv, _: JClass, pointer: jlong, painter: jlong, texture: jint, width: jint, height: jint, surface_width: jint, surface_height: jint, uv: JFloatArray, display: JFloatArray, at: jlong,
    out: JFloatArray,
) -> jboolean {
    if painter == 0 || texture <= 0 || width <= 0 || height <= 0 || surface_width <= 0 || surface_height <= 0 {
        return 0;
    }
    guard(&mut env, 0, |env| {
        let painter = unsafe { &mut *(painter as *mut GlesRenderer) };
        let (mut to_camera, mut to_screen) = ([0f32; 9], [0f32; 9]);
        env.get_float_array_region(&uv, 0, &mut to_camera).map_err(|e| e.to_string())?;
        env.get_float_array_region(&display, 0, &mut to_screen).map_err(|e| e.to_string())?;
        let (w, h, sw, sh) = (width as u32, height as u32, surface_width as u32, surface_height as u32);
        let Some(live) = live(pointer) else {
            painter.set_camera_external(texture as u32, to_camera);
            return Ok(painter.present_camera(&to_screen, None, w, h, sw, sh) as jboolean);
        };
        // The letters at half of what the screen has: the rest is hidden by the turning
        live.pipeline.set_overlay_oversample(0.5 * sw.max(sh) as f32 / w.max(h) as f32);
        let Some(frame) = frame_from_camera_gray(painter, texture as u32, w, h, to_camera, to_screen) else { return Ok(0) };
        let told = run_tracker_with_acquire(&live.pipeline, painter, &frame, w, h, sw, sh, to_screen, at as u64).map_err(|e| e.to_string())?;
        let state = match told.state {
            PlanarTrackerState::Idle => 0,
            PlanarTrackerState::Acquiring => 1,
            PlanarTrackerState::Locked => 2,
            PlanarTrackerState::Lost => 3,
        };
        env.set_float_array_region(&out, 0, &[state as f32, told.anchor_id as f32, told.scale]).map_err(|e| e.to_string())?;
        Ok((told.composite_bytes > 0) as jboolean)
    })
}
