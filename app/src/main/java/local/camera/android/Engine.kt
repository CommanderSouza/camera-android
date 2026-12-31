package local.camera.android

import android.Manifest.permission
import android.annotation.SuppressLint
import android.app.ActivityManager
import android.content.Context
import android.graphics.ImageFormat
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CameraMetadata
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.CaptureResult
import android.hardware.camera2.TotalCaptureResult
import android.media.MediaActionSound
import android.net.Uri
import android.os.SystemClock
import android.util.Log
import android.util.Range
import android.util.Size
import android.view.Surface
import androidx.camera.camera2.interop.applyCamera2InteropAsync
import androidx.camera.camera2.interop.camera2Interop
import androidx.camera.core.AspectRatio
import androidx.camera.core.CameraControl
import androidx.camera.core.CameraInfo
import androidx.camera.core.CameraState
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.core.MirrorMode
import androidx.camera.core.Preview
import androidx.camera.core.SessionConfig
import androidx.camera.core.SurfaceOrientedMeteringPointFactory
import androidx.camera.core.SurfaceRequest
import androidx.camera.core.UseCase
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.lifecycle.awaitInstance
import androidx.camera.video.FallbackStrategy
import androidx.camera.video.MediaStoreOutputOptions
import androidx.camera.video.QualitySelector
import androidx.camera.video.Recorder
import androidx.camera.video.Recording
import androidx.camera.video.VideoCapture
import androidx.camera.video.VideoRecordEvent
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LiveData
import androidx.lifecycle.Observer
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import local.camera.core.Exposure
import local.camera.core.Exposures
import local.camera.core.Lens
import local.camera.core.Names
import local.camera.core.Page
import local.camera.core.Side
import local.camera.core.Steady
import local.camera.scan.Finder
import local.camera.translate.Look
import org.fairscan.imageprocessing.Quad
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** What the screen is told once. */
sealed interface Event {
    /** The picture is being made now. */
    data object Click : Event
    /** [plain]: it was to be made of several pictures, and is only one. */
    data class Saved(val uri: Uri?, val video: Boolean, val plain: Boolean = false) : Event
    data class Failed(val video: Boolean) : Event
    /** A photo for the pages of a scan: how far it has to be turned to be upright, and the lens, as `Scans.add` wants them. */
    class Paper(val photo: ByteArray, val turned: Int, val lens: Pair<Float, Float>?) : Event
}

/**
 * The camera, by way of CameraX. Everything here runs on the main thread, except what the camera itself calls.
 */
class Engine(private val context: Context, private val owner: LifecycleOwner, mode: Mode, front: Boolean) : DefaultLifecycleObserver {
    private val states = MutableStateFlow(State(mode, front))
    val state: StateFlow<State> = states.asStateFlow()

    /** Where the preview wants to be drawn. */
    private val requests = MutableStateFlow<SurfaceRequest?>(null)
    val surface: StateFlow<SurfaceRequest?> = requests.asStateFlow()

    private val seeing = MutableStateFlow(Seen())
    val seen: StateFlow<Seen> = seeing.asStateFlow()

    private val sheet = MutableStateFlow<Quad?>(null)

    /** The corners of the page in the preview, from 0 to 1. */
    val page: StateFlow<Quad?> = sheet.asStateFlow()

    /** The degrees that the camera's picture is turned from the upright phone. */
    val turned: Int get() = bound?.camera?.info?.sensorRotationDegrees ?: 90

    private val told = MutableSharedFlow<Event>(extraBufferCapacity = 8)
    val events: SharedFlow<Event> = told.asSharedFlow()

    private var settings = Settings.of(context)
    private var provider: ProcessCameraProvider? = null
    private var cameras: List<Camera> = emptyList()
    private var bound: Bound? = null
    private var recording: Recording? = null
    private var job: Job? = null
    private val sound = MediaActionSound()
    private val series = Series({ bound?.control }, ::apply)

    /** Lights the screen up for a selfie. The preview lends it. */
    var screenFlash: ImageCapture.ScreenFlash? = null
        set(value) {
            field = value
            flash()
        }

    /** What is in use now. */
    private class Bound(val camera: Camera, val control: CameraControl, val status: LiveData<CameraState>, val preview: Preview, val photo: ImageCapture?, val stream: ImageAnalysis?, val video: VideoCapture<Recorder>?)

    private data class Plan(val raw: Boolean, val full: Boolean, val fast: Boolean, val steady: Boolean) {
        val extras: Set<Dropped> get() = setOfNotNull(Dropped.Raw.takeIf { raw }, Dropped.Full.takeIf { full }, Dropped.Fast.takeIf { fast }, Dropped.Steady.takeIf { steady })
    }

    private val camera: Camera? get() {
        val now = state.value
        val side = now.side ?: return null
        val lens = side.lens(now.zoom, bound?.camera?.id)
        return cameras.find { it.id == lens.id }
    }

    /** Photos are made of a series of pictures. */
    private val inSeries: Boolean get() = state.value.let { !noSeries && it.can.series && (it.mode == Mode.Night || it.mode == Mode.Photo && settings.hdr) }

    /** The camera gave no pictures for a series. Photos are taken plainly then, until something else is chosen. */
    private var noSeries = false

    init {
        owner.lifecycle.addObserver(this)
        owner.lifecycleScope.launch { Darkroom.waiting.collect { count -> states.update { it.copy(merging = count) } } }
        owner.lifecycleScope.launch { Settings.follow(context).drop(1).collect(::changed) }
        owner.lifecycleScope.launch {
            val found = try {
                ProcessCameraProvider.awaitInstance(context)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "No CameraX", e)
                trouble(Trouble.Failed)
                return@launch
            }
            provider = found
            start()
        }
    }

    /** Looks for the cameras and opens one; again after the permission is there. */
    fun start() {
        if (!context.has(permission.CAMERA)) return trouble(Trouble.Permission)
        val provider = provider ?: return
        if (cameras.isEmpty()) {
            val manager = context.getSystemService(CameraManager::class.java)
            cameras = provider.availableCameraInfos.mapNotNull { info -> runCatching { Camera(info, manager) }.onFailure { Log.w(TAG, "A camera without a description", it) }.getOrNull() }
        }
        if (state.value.mode.reads) states.update { it.copy(front = false) }
        val sides = listOf(false, true).associateWith { front -> Side.of(cameras.map { it.sensor }, front) }
        val front = if (sides[state.value.front] != null) state.value.front else !state.value.front
        val side = sides[front] ?: return trouble(Trouble.NoCamera)
        states.update { it.copy(front = front, side = side, flips = sides.values.all { it != null }, trouble = null) }
        bind()
    }

    override fun onStart(owner: LifecycleOwner) {
        Where.ask(context)
        // It may have been allowed in Android's settings, or another app may have given the camera back
        if (state.value.trouble != null) start()
    }

    override fun onStop(owner: LifecycleOwner) {
        cancel()
        recording?.stop()
        states.update { it.copy(still = false) }
    }

    override fun onDestroy(owner: LifecycleOwner) {
        sound.release()
    }

    private fun trouble(what: Trouble) = states.update { it.copy(trouble = what, work = Work.Nothing) }

    // The camera's use cases

    private fun bind() {
        val provider = provider ?: return
        val camera = camera ?: return
        val now = state.value
        val can = camera.can(settings)
        val video = now.mode == Mode.Video
        states.update { it.copy(can = can, dropped = emptySet(), locked = false, bias = 0, torch = false, still = false) }
        val still = now.mode == Mode.Photo && !inSeries
        val wanted = Plan(settings.raw && can.raw && still, settings.full && can.full && still, video && settings.fast && can.fast, video && settings.steady && can.steady)
        release()
        // With each one that fails, a little less; the last is what every phone does
        val plans = listOf(wanted, wanted.copy(steady = false), wanted.copy(fast = false), wanted.copy(full = false), wanted.copy(raw = false), Plan(raw = false, full = false, fast = false, steady = false)).distinct()
        for (plan in plans) {
            val done = try {
                open(provider, camera, plan)
            } catch (e: RuntimeException) {
                Log.w(TAG, "Not with $plan", e)
                provider.unbindAll()
                continue
            }
            bound = done
            done.status.observe(owner, watcher)
            states.update { it.copy(dropped = wanted.extras - plan.extras, trouble = null) }
            apply()
            zoomTo(now.zoom)
            flash()
            return
        }
        trouble(Trouble.Failed)
    }

    private fun release() {
        bound?.status?.removeObserver(watcher)
        bound = null
        seeing.value = Seen()
        sheet.value = null
        held = null
        provider?.unbindAll()
    }

    private fun open(provider: ProcessCameraProvider, camera: Camera, plan: Plan): Bound {
        val now = state.value
        val video = now.mode == Mode.Video
        val shape = AspectRatioStrategy(if (video || settings.wide && !now.mode.reads) AspectRatio.RATIO_16_9 else AspectRatio.RATIO_4_3, AspectRatioStrategy.FALLBACK_RULE_AUTO)
        val turned = turn
        val preview = Preview.Builder().setResolutionSelector(ResolutionSelector.Builder().setAspectRatioStrategy(shape).build()).build()
        preview.setSurfaceProvider { requests.value = it }
        val cases = mutableListOf<UseCase>(preview)
        var photo: ImageCapture? = null
        var stream: ImageAnalysis? = null
        var movie: VideoCapture<Recorder>? = null
        when {
            video -> {
                val size = now.can.sizes.pick(settings.size) ?: VideoSize.Hd
                val recorder = Recorder.Builder().setQualitySelector(QualitySelector.from(size.quality, FallbackStrategy.lowerQualityOrHigherThan(size.quality)))
                // CameraX doesn't know of these 60, and would save them in the room of 30
                if (plan.fast && !camera.says60) recorder.setTargetVideoEncodingBitRate(when (size) {
                    VideoSize.Uhd -> 72_000_000
                    VideoSize.Fhd -> 28_000_000
                    VideoSize.Hd -> 16_000_000
                })
                movie = VideoCapture.Builder(recorder.build()).setVideoStabilizationEnabled(plan.steady).setTargetRotation(turned)
                    .setMirrorMode(if (settings.mirror) MirrorMode.MIRROR_MODE_ON_FRONT_ONLY else MirrorMode.MIRROR_MODE_OFF).build()
                cases += movie
            }
            now.mode == Mode.Translate -> {}
            now.mode == Mode.Scan -> {
                val small = ResolutionSelector.Builder().setAspectRatioStrategy(shape).setResolutionStrategy(ResolutionStrategy(Size(640, 480), ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER)).build()
                // Upright as the screen is, whichever way the phone is held
                stream = ImageAnalysis.Builder().setResolutionSelector(small).setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888).setTargetRotation(Surface.ROTATION_0).build()
                stream.setAnalyzer(looker, look())
                val large = ResolutionSelector.Builder().setAspectRatioStrategy(shape).setResolutionStrategy(ResolutionStrategy.HIGHEST_AVAILABLE_STRATEGY).build()
                photo = ImageCapture.Builder().setResolutionSelector(large).setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY).setJpegQuality(Shots.QUALITY).setTargetRotation(turned).build()
                cases += stream
                cases += photo
            }
            inSeries -> {
                val large = ResolutionSelector.Builder().setAspectRatioStrategy(shape).setResolutionStrategy(ResolutionStrategy(Size(4096, 3072), ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER)).build()
                stream = ImageAnalysis.Builder().setResolutionSelector(large).setBackpressureStrategy(ImageAnalysis.STRATEGY_BLOCK_PRODUCER).setImageQueueDepth(5).setTargetRotation(turned).build()
                stream.setAnalyzer(worker, series)
                cases += stream
            }
            else -> {
                val size = ResolutionSelector.Builder().setAspectRatioStrategy(shape).setResolutionStrategy(ResolutionStrategy.HIGHEST_AVAILABLE_STRATEGY)
                if (plan.full) size.setAllowedResolutionMode(ResolutionSelector.PREFER_HIGHER_RESOLUTION_OVER_CAPTURE_RATE)
                photo = ImageCapture.Builder().setResolutionSelector(size.build()).setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY).setJpegQuality(Shots.QUALITY).setTargetRotation(turned)
                    .setOutputFormat(if (plan.raw) ImageCapture.OUTPUT_FORMAT_RAW_JPEG else ImageCapture.OUTPUT_FORMAT_JPEG).camera2Interop {
                        // The preview can't wait that long, see apply()
                        now.manual.exposure?.takeIf { it.time > LONGEST_PREVIEW }?.let {
                            stillCaptureRequest[CaptureRequest.CONTROL_AE_MODE] = CameraMetadata.CONTROL_AE_MODE_OFF
                            stillCaptureRequest[CaptureRequest.SENSOR_SENSITIVITY] = it.iso
                            stillCaptureRequest[CaptureRequest.SENSOR_EXPOSURE_TIME] = it.time
                        }
                    }.build()
                cases += photo
            }
        }
        val config = SessionConfig.Builder(cases).camera2Interop {
            setRepeatingCaptureCallback(worker, results)
            if (plan.fast && !camera.says60) captureRequest[CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE] = Range(60, 60)
        }
        if (plan.fast && camera.says60) config.setFrameRateRange(Range(60, 60))
        val opened = provider.bindToLifecycle(owner, camera.info.cameraSelector, config.build())
        return Bound(camera, opened.cameraControl, opened.cameraInfo.cameraState, preview, photo, stream, movie)
    }

    private val watcher = Observer<CameraState> { now ->
        when (now.error?.code) {
            null -> if (now.type == CameraState.Type.OPEN && state.value.trouble != null) states.update { it.copy(trouble = null) }
            CameraState.ERROR_CAMERA_IN_USE, CameraState.ERROR_MAX_CAMERAS_IN_USE -> trouble(Trouble.InUse)
            CameraState.ERROR_CAMERA_DISABLED, CameraState.ERROR_DO_NOT_DISTURB_MODE_ENABLED -> trouble(Trouble.Disabled)
            CameraState.ERROR_STREAM_CONFIG, CameraState.ERROR_CAMERA_FATAL_ERROR -> trouble(Trouble.Failed)
            // CameraX tries these again by itself
            else -> {}
        }
    }

    /** What the camera says about each picture of the preview. Told to the screen a few times a second. */
    private val results = object : CameraCaptureSession.CaptureCallback() {
        private var last = 0L

        override fun onCaptureCompleted(session: CameraCaptureSession, request: CaptureRequest, result: TotalCaptureResult) {
            series.seen(result)
            val now = SystemClock.elapsedRealtime()
            val focusing = result.get(CaptureResult.CONTROL_AF_STATE).let { it == CameraMetadata.CONTROL_AF_STATE_PASSIVE_SCAN || it == CameraMetadata.CONTROL_AF_STATE_ACTIVE_SCAN }
            if (now - last < 150 && focusing == seeing.value.focusing) return
            last = now
            val iso = result.get(CaptureResult.SENSOR_SENSITIVITY)
            val time = result.get(CaptureResult.SENSOR_EXPOSURE_TIME)
            // Some cameras brighten the picture after the sensor; that is part of what it took
            val boost = (result.get(CaptureResult.CONTROL_POST_RAW_SENSITIVITY_BOOST) ?: 100) / 100f
            seeing.value = Seen(if (iso == null || time == null || time <= 0) null else Exposure((iso * boost).toInt(), time), result.get(CaptureResult.LENS_FOCUS_DISTANCE), focusing)
        }
    }

    /** Sets what is set by hand, or leaves it to the camera. */
    private fun apply() {
        val bound = bound ?: return
        val (exposure, own, white) = state.value.manual
        val focus = own ?: held?.now
        val locked = state.value.locked
        bound.control.applyCamera2InteropAsync {
            clearAllCaptureRequestOptions()
            if (exposure != null) {
                // A long exposure would make the preview stand still: it gets the same light from more sensitivity
                val shown = bound.camera.limits?.let { if (exposure.time > LONGEST_PREVIEW) Exposures.shift(exposure.copy(time = LONGEST_PREVIEW), Exposures.stops(exposure, exposure.copy(time = LONGEST_PREVIEW)), it, LONGEST_PREVIEW) else exposure } ?: exposure
                captureRequest[CaptureRequest.CONTROL_AE_MODE] = CameraMetadata.CONTROL_AE_MODE_OFF
                captureRequest[CaptureRequest.SENSOR_SENSITIVITY] = shown.iso
                captureRequest[CaptureRequest.SENSOR_EXPOSURE_TIME] = shown.time
            } else if (locked) captureRequest[CaptureRequest.CONTROL_AE_LOCK] = true
            if (focus != null) {
                captureRequest[CaptureRequest.CONTROL_AF_MODE] = CameraMetadata.CONTROL_AF_MODE_OFF
                captureRequest[CaptureRequest.LENS_FOCUS_DISTANCE] = focus
            }
            if (white != White.Auto) captureRequest[CaptureRequest.CONTROL_AWB_MODE] = white.mode
        }
    }

    // What the screen asks for

    fun mode(mode: Mode) {
        if (state.value.recording || mode == state.value.mode) return
        cancel()
        noSeries = false
        states.update { it.copy(mode = mode, manual = Manual(), front = it.front && !mode.reads) }
        states.update { it.copy(side = Side.of(cameras.map { camera -> camera.sensor }, it.front) ?: it.side, zoom = if (mode.reads) it.zoom.coerceAtLeast(1f) else it.zoom) }
        bind()
    }

    fun flip() {
        val now = state.value
        if (!now.flips || !now.idle) return
        val side = Side.of(cameras.map { it.sensor }, !now.front) ?: return
        states.update { it.copy(front = !now.front, side = side, zoom = 1f, manual = Manual()) }
        bind()
    }

    /** As the picture of the main camera would be, [zoom] times larger. */
    fun zoom(zoom: Float) {
        val side = state.value.side ?: return
        val using = bound?.camera ?: return
        // No other camera can go on with a video
        val busy = state.value.work != Work.Nothing
        val own = side.lenses.find { it.id == using.id } ?: return
        val to = if (busy) zoom.coerceIn(own.from, own.to) else zoom.coerceIn(side.from, side.to)
        states.update { it.copy(zoom = to) }
        if (!busy && side.lens(to, using.id).id != using.id) {
            states.update { it.copy(manual = Manual(white = it.manual.white)) }
            bind()
        } else zoomTo(to)
    }

    private fun zoomTo(zoom: Float) {
        val bound = bound ?: return
        val lens = state.value.side?.lenses?.find { it.id == bound.camera.id } ?: return
        bound.control.setZoomRatio(ratio(zoom, lens))
    }

    private fun ratio(zoom: Float, lens: Lens) = state.value.side?.ratio(zoom, lens) ?: 1f

    /** Focuses and measures at a point of the preview's own picture, which is [width] by [height]; with [lock], it stays so. */
    fun focus(x: Float, y: Float, width: Int, height: Int, lock: Boolean = false) {
        val bound = bound ?: return
        val now = state.value
        if (now.trouble != null) return
        if (now.locked || now.bias != 0) {
            states.update { it.copy(locked = false) }
            bias(0)
            apply()
        }
        if (held != null) {
            held = null
            apply()
        }
        val point = SurfaceOrientedMeteringPointFactory(width.toFloat(), height.toFloat()).createPoint(x, y)
        // A lens that is set by hand stays where it is
        val what = FocusMeteringAction.FLAG_AE or if (now.manual.focus == null) FocusMeteringAction.FLAG_AF else 0
        val action = FocusMeteringAction.Builder(point, what)
        if (lock) action.disableAutoCancel() else action.setAutoCancelDuration(6, TimeUnit.SECONDS)
        val done = bound.control.startFocusAndMetering(action.build())
        if (lock) done.addListener({
            if (this.bound === bound) {
                states.update { it.copy(locked = true) }
                apply()
            }
        }, context.mainExecutor)
    }

    fun unlock() {
        bound?.control?.cancelFocusAndMetering()
        states.update { it.copy(locked = false) }
        bias(0)
        apply()
    }

    /** Brighter or darker than the camera would make it, in its own steps. */
    fun bias(steps: Int) {
        val to = steps.coerceIn(state.value.can.bias.first, state.value.can.bias.last)
        states.update { it.copy(bias = to) }
        bound?.control?.setExposureCompensationIndex(to)
    }

    fun manual(manual: Manual) {
        val before = state.value.manual.exposure
        states.update { it.copy(manual = manual, locked = false, bias = if (manual.exposure != null) 0 else it.bias) }
        val long = { exposure: Exposure? -> exposure?.takeIf { it.time > LONGEST_PREVIEW } }
        // Only a new ImageCapture takes another exposure than the preview's
        if (long(before) != long(manual.exposure) && bound?.photo != null) bind() else apply()
    }

    fun torch(on: Boolean) {
        bound?.control?.enableTorch(on)
        states.update { it.copy(torch = on) }
    }

    /** Which way the phone is held, in degrees clockwise. */
    fun turned(degrees: Int) {
        turn = when (degrees) {
            90 -> Surface.ROTATION_270
            180 -> Surface.ROTATION_180
            270 -> Surface.ROTATION_90
            else -> Surface.ROTATION_0
        }
        bound?.photo?.targetRotation = turn
        if (state.value.mode != Mode.Scan) bound?.stream?.targetRotation = turn
        // A video that has begun stays as it is
        if (recording == null) bound?.video?.targetRotation = turn
    }

    private var turn = Surface.ROTATION_0

    private fun changed(new: Settings) {
        val old = settings
        settings = new
        if (old.place != new.place) if (new.place) Where.ask(context) else Where.forget()
        val mode = state.value.mode
        val again = when (mode) {
            Mode.Video -> old.size != new.size || old.fast != new.fast || old.steady != new.steady || old.mirror != new.mirror
            Mode.Photo -> old.hdr != new.hdr || old.wide != new.wide || old.raw != new.raw || old.full != new.full
            Mode.Night -> old.wide != new.wide
            Mode.Scan, Mode.Translate -> false
        }
        if (again) noSeries = false
        if (again && !state.value.recording) bind() else flash()
    }

    private fun flash() {
        val photo = bound?.photo ?: return
        // A flash would shine back from the paper; there is a light instead
        if (state.value.mode == Mode.Scan) return
        val own = state.value.can.flash
        val screen = screenFlash
        when {
            own -> photo.flashMode = when (settings.flash) {
                Flash.Off -> ImageCapture.FLASH_MODE_OFF
                Flash.Auto -> ImageCapture.FLASH_MODE_AUTO
                Flash.On -> ImageCapture.FLASH_MODE_ON
            }
            state.value.front && screen != null && settings.flash == Flash.On -> {
                photo.screenFlash = screen
                photo.flashMode = ImageCapture.FLASH_MODE_SCREEN
            }
            else -> photo.flashMode = ImageCapture.FLASH_MODE_OFF
        }
    }

    // Photos

    /** The shutter: takes a photo, or begins or ends a video. Again while the timer runs, it stops that. */
    fun shutter() {
        val now = state.value
        when {
            now.work is Work.Waiting -> cancel()
            now.work is Work.Recording -> recording?.stop()
            !now.idle || bound == null -> {}
            now.mode == Mode.Translate -> states.update { it.copy(still = !it.still) }
            now.mode == Mode.Scan -> takePage()
            else -> job = owner.lifecycleScope.launch {
                for (left in settings.timer downTo 1) {
                    states.update { it.copy(work = Work.Waiting(left)) }
                    delay(1000)
                }
                states.update { it.copy(work = Work.Nothing) }
                when {
                    now.mode == Mode.Video -> record()
                    bound?.stream != null -> takeSeries()
                    else -> takePhoto()
                }
            }
        }
    }

    private fun cancel() {
        if (state.value.work is Work.Waiting) {
            job?.cancel()
            states.update { it.copy(work = Work.Nothing) }
        }
    }

    private fun click() {
        told.tryEmit(Event.Click)
        if (settings.click || CameraInfo.mustPlayShutterSound()) sound.play(MediaActionSound.SHUTTER_CLICK)
    }

    private suspend fun takePhoto() {
        val bound = bound ?: return
        val photo = bound.photo ?: return
        // A moment for the lens to arrive, if it is on its way
        val until = SystemClock.elapsedRealtime() + 700
        while (seeing.value.focusing && SystemClock.elapsedRealtime() < until) delay(30)
        val name = Names.photo(System.currentTimeMillis())
        val about = ImageCapture.Metadata().apply {
            isReversedHorizontal = state.value.front && settings.mirror
            if (settings.place) location = Where.now
        }
        Where.ask(context)
        fun to(end: String, type: String) = ImageCapture.OutputFileOptions.Builder(context.contentResolver, Shots.photos, Shots.values("$name.$end", type)).setMetadata(about).build()
        val time = (state.value.manual.exposure ?: seeing.value.exposure)?.time ?: 0
        val full = settings.full && state.value.can.full && Dropped.Full !in state.value.dropped
        states.update { it.copy(work = Work.Taking()) }
        val callback = object : ImageCapture.OnImageSavedCallback {
            override fun onCaptureStarted() {
                click()
                // The next one can be asked for while this one is saved
                if (time < Exposures.SECOND / 4 && !full) idle()
            }

            override fun onImageSaved(results: ImageCapture.OutputFileResults) {
                // The raw one comes by itself
                if (results.imageFormat == ImageFormat.RAW_SENSOR) return
                idle()
                told.tryEmit(Event.Saved(results.savedUri, false, noSeries))
            }

            override fun onError(e: ImageCaptureException) {
                Log.w(TAG, "No photo", e)
                idle()
                told.tryEmit(Event.Failed(false))
            }
        }
        if (photo.outputFormat == ImageCapture.OUTPUT_FORMAT_RAW_JPEG) photo.takePicture(to("dng", Shots.DNG), to("jpg", "image/jpeg"), context.mainExecutor, callback)
        else photo.takePicture(to("jpg", "image/jpeg"), context.mainExecutor, callback)
    }

    private fun takePage() {
        val bound = bound ?: return
        val photo = bound.photo ?: return
        states.update { it.copy(work = Work.Taking()) }
        val side = state.value.side
        val zoom = side?.lenses?.find { it.id == bound.camera.id }?.let { ratio(state.value.zoom, it) } ?: 1f
        val lens = bound.camera.sensor.takeIf { it.focal > 0 && it.width > 0 }?.let { it.focal * zoom to it.width }
        photo.takePicture(context.mainExecutor, object : ImageCapture.OnImageCapturedCallback() {
            override fun onCaptureStarted() = click()

            override fun onCaptureSuccess(image: ImageProxy) {
                val bytes = image.use { taken -> taken.planes[0].buffer.let { from -> ByteArray(from.remaining()).also(from::get) } }
                idle()
                told.tryEmit(Event.Paper(bytes, image.imageInfo.rotationDegrees, lens))
            }

            override fun onError(e: ImageCaptureException) {
                Log.w(TAG, "No page", e)
                idle()
                told.tryEmit(Event.Failed(false))
            }
        })
    }

    /** Looks for a page in the preview. */
    private fun look() = object : ImageAnalysis.Analyzer {
        private val steady = Steady()
        private var broken = false

        override fun analyze(image: ImageProxy): Unit = image.use {
            if (broken) return
            val found = try {
                Finder.of(context).find(it.toBitmap(), quick = true)
            } catch (e: Throwable) {
                // Without its libraries it can still take the photo
                Log.w(TAG, "No page can be looked for", e)
                broken = true
                null
            }
            val turned = it.imageInfo.rotationDegrees
            sheet.value = steady.next(found?.let { page -> Page.turn(page.corners, turned) })
        }
    }

    /**
     * Where the lens stays while a text is held: at which distance it was, in dioptres, when the text had [scale] on [anchor].
     */
    private class Held(val anchor: Long, val from: Float, val scale: Float, val now: Float, val at: Long)

    private var held: Held? = null
    private var smooth = 0f

    /**
     * Follows the text that is being translated with the lens, as a search for the focus would blur it and lose it: a text that gets
     * larger comes nearer, and by as much. After Offline Translator. A touch hands the focus back to the camera.
     */
    fun follow(look: Look) {
        if (state.value.mode != Mode.Translate || look.state != Look.State.Held || look.scale <= 0) return
        val near = state.value.can.near
        val old = held
        if (near <= 0) return
        smooth = if (old == null || old.anchor != look.anchor) look.scale else smooth + 0.2f * (look.scale - smooth)
        val now = SystemClock.elapsedRealtime()
        val new = when {
            old == null -> {
                val seen = seeing.value
                Held(look.anchor, seen.focus?.takeIf { !seen.focusing } ?: return, smooth, seen.focus, now)
            }
            // Another text, but the phone is where it was
            old.anchor != look.anchor -> Held(look.anchor, old.now, smooth, old.now, now)
            else -> {
                val to = (old.from * smooth / old.scale).coerceIn(0f, near)
                if (kotlin.math.abs(to - old.now) < 0.15f || now - old.at < 100) return
                Held(old.anchor, old.from, old.scale, to, now)
            }
        }
        held = new
        if (new.now != old?.now) apply()
    }

    private fun idle() = states.update { if (it.work is Work.Taking) it.copy(work = Work.Nothing) else it }

    /** Pictures that a phone has the memory for. */
    private val most: Int by lazy {
        val memory = ActivityManager.MemoryInfo().also { context.getSystemService(ActivityManager::class.java).getMemoryInfo(it) }.totalMem
        when {
            memory > 7_000_000_000 -> 15
            memory > 5_000_000_000 -> 10
            else -> 6
        }
    }

    private suspend fun takeSeries() {
        val bound = bound ?: return
        val limits = bound.camera.limits ?: return
        val now = state.value
        val seen = now.manual.exposure ?: seeing.value.exposure
        if (now.merging >= Darkroom.ROOM || seen == null) return
        val night = now.mode == Mode.Night
        val exposures = when {
            !night -> Exposures.bracket(seen, limits, bound.camera.longest)
            now.manual.exposure != null -> List(Exposures.night(seen, limits, seen.time, most).frames) { limits.fit(seen) }
            else -> Exposures.night(seen, limits, bound.camera.longest, most).let { plan -> List(plan.frames) { plan.exposure } }
        }
        states.update { it.copy(work = Work.Taking(0f)) }
        click()
        val place = if (settings.place) Where.now else null
        Where.ask(context)
        val at = System.currentTimeMillis()
        val began = SystemClock.elapsedRealtime()
        val taken = try {
            series.take(exposures, night && bound.camera.quiet) { part -> states.update { if (it.work is Work.Taking) it.copy(work = Work.Taking(part)) else it } }
        } finally {
            idle()
        }
        val what = "${now.mode} on ${bound.camera.id}: wanted ${exposures.size} from ${exposures.first()} to ${exposures.last()}, ${series.told}, ${SystemClock.elapsedRealtime() - began} ms"
        if (taken == null) {
            Journal.add(context, "$what, no picture")
            noSeries = true
            bind()
            return takePhoto()
        }
        val frames = taken.frames
        val base = frames[if (frames.size == 3 && !night) 1 else 0].exposure
        val camera = bound.camera
        val zoom = state.value.side?.lenses?.find { it.id == camera.id }?.let { ratio(now.zoom, it) } ?: 1f
        val about = Shots.About(taken.rotation, now.front && settings.mirror, base.iso, base.time, camera.aperture, camera.focal, camera.equivalent(zoom), at, place)
        val name = Names.photo(at)
        val app = context.applicationContext
        var plain = frames.size < exposures.size && !night
        Darkroom.develop(app, {
            val from = SystemClock.elapsedRealtime()
            val pictures = frames.map { it.yuv }
            val size = "${pictures[0].width}x${pictures[0].height}"
            val photo = try {
                try {
                    if (!night && pictures.size == 3) Merge.hdr(pictures[0], pictures[1], pictures[2], base) else Merge.night(pictures, base)
                } catch (e: Throwable) {
                    // Better one of them than none
                    Journal.add(app, "$what, $size not merged", e)
                    plain = true
                    Merge.one(pictures[if (pictures.size == 3 && !night) 1 else 0])
                }
            } finally {
                frames.forEach(Frame::close)
            }
            val merged = SystemClock.elapsedRealtime()
            val large = "${photo.width}x${photo.height}"
            try {
                Shots.save(app, photo, name, about)
            } finally {
                photo.recycle()
            }.also { Journal.add(app, "$what, $size to $large in ${merged - from} ms, saved in ${SystemClock.elapsedRealtime() - merged} ms") }
        }) { result ->
            result.onFailure { Journal.add(app, "$what, not saved", it) }
            told.tryEmit(result.fold({ Event.Saved(it, false, plain) }, { Event.Failed(false) }))
        }
    }

    // Videos

    @SuppressLint("MissingPermission")
    private fun record() {
        val video = bound?.video ?: return
        val hears = settings.sound && context.has(permission.RECORD_AUDIO)
        val name = Names.video(System.currentTimeMillis())
        val place = if (settings.place) Where.now else null
        val pending = video.output.prepareRecording(context, MediaStoreOutputOptions.Builder(context.contentResolver, Shots.videos).setContentValues(Shots.values("$name.mp4", "video/mp4")).setLocation(place).build())
        if (settings.click || CameraInfo.mustPlayShutterSound()) sound.play(MediaActionSound.START_VIDEO_RECORDING)
        recording = (if (hears) pending.withAudioEnabled() else pending).start(context.mainExecutor) { event ->
            when (event) {
                is VideoRecordEvent.Finalize -> finished(event)
                else -> {
                    val stats = event.recordingStats
                    val paused = event is VideoRecordEvent.Pause || event !is VideoRecordEvent.Resume && (state.value.work as? Work.Recording)?.paused == true
                    states.update { it.copy(work = Work.Recording(stats.recordedDurationNanos / Exposures.SECOND, paused, !hears || stats.audioStats.hasError())) }
                }
            }
        }
    }

    fun pause() {
        val now = state.value.work as? Work.Recording ?: return
        if (now.paused) recording?.resume() else recording?.pause()
    }

    private fun finished(event: VideoRecordEvent.Finalize) {
        recording = null
        states.update { it.copy(work = Work.Nothing) }
        // It may have been turned meanwhile
        bound?.video?.targetRotation = turn
        if (settings.click || CameraInfo.mustPlayShutterSound()) runCatching { sound.play(MediaActionSound.STOP_VIDEO_RECORDING) }
        // An early end, as when the storage is full, still leaves a video
        val kept = !event.hasError() || event.error in setOf(VideoRecordEvent.Finalize.ERROR_SOURCE_INACTIVE, VideoRecordEvent.Finalize.ERROR_INSUFFICIENT_STORAGE, VideoRecordEvent.Finalize.ERROR_FILE_SIZE_LIMIT_REACHED)
        if (!kept) Log.w(TAG, "No video: ${event.error}", event.cause)
        told.tryEmit(if (kept) Event.Saved(event.outputResults.outputUri, true) else Event.Failed(true))
    }

    private companion object {
        const val TAG = "Camera"
        const val LONGEST_PREVIEW = Exposures.SECOND / 8

        // Never shut down, as the camera still calls while it closes
        val worker: Executor = Executors.newSingleThreadExecutor { Thread(it, "camera") }
        val looker: Executor = Executors.newSingleThreadExecutor { Thread(it, "pages") }
    }
}
