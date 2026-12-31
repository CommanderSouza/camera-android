//! What Translate needs of translator-rs: one language to read, one to write, and the files of both.

use std::collections::HashMap;
use std::num::NonZeroUsize;
use std::path::{Path, PathBuf};
use std::sync::atomic::{AtomicU64, Ordering};
use std::sync::{Arc, Mutex};

use translator_core::api::LanguageCode;
use translator_core::catalog::PpocrScript;
use translator_core::coords::Quadrant;
use translator_core::cpu::read_cpu_topology;
use translator_core::ocr::{DetectedTextBox, OcrSourceSelection, RecognizedTextLine};
use translator_core::thread_priority::BackgroundPriority;
pub use translator_gpu::gl_renderer::GlesRenderer;
use translator_gpu::live_gpu_tick::{frame_from_camera_gray, run_tracker_with_acquire};
use translator_live::live_session::{LiveOcrHost, LiveRecognizer, LiveTranslator};
use translator_live::live_tracker_pipeline::{LiveTrackerPipeline, PlanarTrackerState};
use translator_ocr::engine::recognize_oriented;
use translator_ocr::ocr_runtime::{build_still_image, detect_boxes_from_still};
use translator_ocr::ppocr::{PpocrEngine, PpocrProfile, PpocrRecognizerSpec};
use translator_raster::live_frame::OrientedImage;
use translator_render::font_provider::{FontHandle, FontProvider, FontRequest};
use translator_translate::bergamot::{BergamotEngine, ModelPaths};
use translator_translate::translate::{TranslationWithAlignment, identity_char_alignments};

#[cfg(target_os = "android")]
mod android;

/// The languages, and where the files of both are.
#[derive(Debug, Clone, Default)]
pub struct Wanted {
    pub from: String,
    pub to: String,
    /// The recognizer's name, as `cj` or `latin`.
    pub script: String,
    pub detector: PathBuf,
    pub reader: PathBuf,
    pub characters: PathBuf,
    /// One folder for each step: one, or two by way of English, or none for a language that is only read.
    pub steps: Vec<PathBuf>,
    pub fonts: Vec<Font>,
}

#[derive(Debug, Clone)]
pub struct Font {
    pub path: PathBuf,
    pub index: u32,
    pub weight: u16,
}

fn script(name: &str) -> Option<PpocrScript> {
    use PpocrScript::*;
    [Arabic, Cj, Cyrillic, Devanagari, El, Eslav, Korean, Latin, Ta, Te, Th].into_iter().find(|s| s.as_slug() == name)
}

fn model(folder: &Path) -> ModelPaths {
    let file = |name: &str| folder.join(name);
    let two = file("trgVocab").exists();
    ModelPaths {
        model: file("model"),
        vocabulary: file(if two { "srcVocab" } else { "vocab" }),
        shortlist: Some(file("lexicalShortlist")),
        target_vocabulary: two.then(|| file("trgVocab")),
    }
}

/// How many texts are remembered with their translations, for the list of them.
const KEPT: usize = 400;

pub struct Host {
    wanted: Wanted,
    script: PpocrScript,
    engine: Arc<PpocrEngine>,
    translator: Mutex<BergamotEngine>,
    keys: Vec<String>,
    /// By translation: what the picture said.
    said: Mutex<HashMap<String, String>>,
}

impl Host {
    pub fn open(wanted: Wanted) -> Result<Self, String> {
        let script = script(&wanted.script).ok_or_else(|| format!("no reader for {}", wanted.script))?;
        let threads = read_cpu_topology().map(|cpu| cpu.performance_cores()).unwrap_or(NonZeroUsize::new(2).unwrap());
        let reader = PpocrRecognizerSpec { script, model_path: wanted.reader.clone(), keys_path: wanted.characters.clone() };
        let engine = PpocrEngine::load(&wanted.detector, None, None, vec![reader], threads, None).map_err(|e| e.to_string())?;
        let mut translator = BergamotEngine::new();
        let mut keys = Vec::new();
        for folder in &wanted.steps {
            let key = folder.to_string_lossy().into_owned();
            translator.load_model_into_cache(&model(folder), &key)?;
            keys.push(key);
        }
        Ok(Self { wanted, script, engine: Arc::new(engine), translator: Mutex::new(translator), keys, said: Mutex::default() })
    }

    pub fn translate(&self, texts: &[String]) -> Result<Vec<TranslationWithAlignment>, String> {
        let translator = self.translator.lock().map_err(|_| "translator lost")?;
        let done = match self.keys.as_slice() {
            [] => texts.iter().map(|text| TranslationWithAlignment { source_text: text.clone(), translated_text: text.clone(), alignments: identity_char_alignments(text) }).collect(),
            [only] => translator.translate_multiple_with_alignment(texts, only)?,
            [first, second, ..] => translator.pivot_multiple_with_alignment(first, second, texts)?,
        };
        if let Ok(mut said) = self.said.lock() {
            if said.len() > KEPT {
                said.clear();
            }
            said.extend(done.iter().map(|one| (one.translated_text.trim().to_owned(), one.source_text.clone())));
        }
        Ok(done)
    }

    /// Reads one picture, line by line, and translates each: what was read, and what it means.
    pub fn picture(&self, rgba: &[u8], width: u32, height: u32) -> Result<Vec<(String, String)>, String> {
        let still = build_still_image(rgba, width, height, 1600).map_err(|e| e.to_string())?;
        let boxes = detect_boxes_from_still(&self.engine, &still, width, height).map_err(|e| e.to_string())?;
        let scripts = vec![self.script; boxes.len()];
        let lines = self.engine.recognize_text_in_boxes_image(&still.rgb, &boxes, &scripts, PpocrProfile::Still, None).map_err(|e| e.to_string())?;
        let texts: Vec<String> = lines.into_iter().map(|line| line.text.trim().to_owned()).filter(|text| !text.is_empty()).collect();
        if texts.is_empty() {
            return Ok(Vec::new());
        }
        let done = self.translate(&texts)?;
        Ok(texts.into_iter().zip(done.into_iter().map(|one| one.translated_text)).collect())
    }
}

impl LiveRecognizer for Host {
    fn recognize(&self, oriented: &OrientedImage, boxes: &[DetectedTextBox], _: &OcrSourceSelection, canonical_quadrant: Option<Quadrant>) -> Result<Vec<RecognizedTextLine>, String> {
        let _behind = BackgroundPriority::enter();
        recognize_oriented(&self.engine, oriented, boxes, Some(self.script), canonical_quadrant).map_err(|e| e.to_string())
    }
}

impl LiveTranslator for Host {
    fn translate_mixed_texts_with_alignment(&self, inputs: &[String], _: Option<&str>, _: &str, _: &[LanguageCode]) -> Result<Vec<TranslationWithAlignment>, String> {
        self.translate(inputs)
    }
}

impl LiveOcrHost for Host {
    fn ppocr_engine(&self) -> Result<Arc<PpocrEngine>, String> {
        Ok(Arc::clone(&self.engine))
    }
    fn orient_script(&self, _: &str, _: bool) -> Option<PpocrScript> {
        Some(self.script)
    }
    fn available_language_codes(&self) -> Vec<LanguageCode> {
        vec![self.wanted.from.as_str().into(), self.wanted.to.as_str().into()]
    }
}

/// The app has already put the phone's fonts in order for the language that is written.
struct Fonts(Vec<Font>);

impl FontProvider for Fonts {
    fn locate(&self, request: &FontRequest) -> Vec<FontHandle> {
        let weight = if request.bold { 700 } else { 400 };
        let mut files: Vec<&Font> = Vec::new();
        for font in &self.0 {
            match files.iter_mut().find(|other| other.path == font.path && other.index == font.index) {
                Some(other) => {
                    if font.weight.abs_diff(weight) < other.weight.abs_diff(weight) {
                        *other = font
                    }
                }
                None => files.push(font),
            }
        }
        files.into_iter().map(|font| FontHandle::new(font.path.clone(), font.index).with_weight(font.weight)).collect()
    }
}

/// The live picture and its reader.
pub struct Live {
    pub host: Arc<Host>,
    pub pipeline: Arc<LiveTrackerPipeline>,
    /// The text that was drawn last.
    followed: AtomicU64,
}

impl Live {
    pub fn open(wanted: Wanted) -> Result<Self, String> {
        let fonts = Arc::new(Fonts(wanted.fonts.clone()));
        let (from, to) = (wanted.from.clone(), wanted.to.clone());
        let host = Arc::new(Host::open(wanted)?);
        let pipeline = LiveTrackerPipeline::new(Arc::clone(&host) as Arc<dyn LiveOcrHost>, fonts);
        pipeline.set_languages(&from, &to, false);
        // Dark enough that the letters below don't get in the way
        pipeline.session().set_overlay_bg([28, 28, 30, 235]);
        Ok(Self { host, pipeline, followed: AtomicU64::new(u64::MAX) })
    }

    /// The texts that are shown now: what was read, and its translation.
    pub fn texts(&self, anchor: u64) -> Vec<(String, String)> {
        let said = self.host.said.lock().map(|said| said.clone()).unwrap_or_default();
        self.pipeline
            .session()
            .block_display_texts(anchor)
            .into_iter()
            .filter(|(_, text)| !text.trim().is_empty())
            .map(|(_, text)| (said.get(text.trim()).cloned().unwrap_or_default(), text))
            .collect()
    }
}

/// What came of [`draw`]: whether there is a new picture, what the reader does (nothing, reading, following a text, lost it), which text it follows, and how much larger that has become.
#[derive(Default)]
pub struct Drawn {
    pub new: bool,
    pub state: u8,
    pub anchor: u64,
    pub scale: f32,
}

/// Draws one picture of the camera, an external texture, with the translations over it. Without a reader it is only the picture.
/// `small` is the size at which it reads and follows. On the thread that `painter` was made on, with its context current.
#[allow(clippy::too_many_arguments)]
pub fn draw(live: Option<&Live>, painter: &mut GlesRenderer, texture: u32, small: (u32, u32), surface: (u32, u32), to_camera: [f32; 9], to_screen: [f32; 9], at: u64) -> Result<Drawn, String> {
    let ((w, h), (sw, sh)) = (small, surface);
    let Some(live) = live else {
        painter.set_camera_external(texture, to_camera);
        return Ok(Drawn { new: painter.present_camera(&to_screen, None, w, h, sw, sh), ..Default::default() });
    };
    // The letters at half of what the screen has: the rest is hidden by the turning
    live.pipeline.set_overlay_oversample(0.5 * sw.max(sh) as f32 / w.max(h) as f32);
    let Some(frame) = frame_from_camera_gray(painter, texture, w, h, to_camera, to_screen) else { return Ok(Drawn::default()) };
    let told = run_tracker_with_acquire(&live.pipeline, painter, &frame, w, h, sw, sh, to_screen, at).map_err(|e| e.to_string())?;
    // A text that is found while a picture is being drawn would count as drawn with it, though it wasn't, and never show
    if live.followed.swap(told.anchor_id, Ordering::Relaxed) != told.anchor_id {
        painter.set_overlay_baked_version(u64::MAX);
    }
    let state = match told.state {
        PlanarTrackerState::Idle => 0,
        PlanarTrackerState::Acquiring => 1,
        PlanarTrackerState::Locked => 2,
        PlanarTrackerState::Lost => 3,
    };
    Ok(Drawn { new: told.composite_bytes > 0, state, anchor: told.anchor_id, scale: told.scale })
}
