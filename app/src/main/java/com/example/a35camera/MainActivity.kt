package com.example.a35camera

import android.Manifest
import android.annotation.SuppressLint
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas as AndroidCanvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.hardware.camera2.CameraCharacteristics
import android.media.MediaActionSound
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.util.Log
import android.view.MotionEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.OptIn
import androidx.camera.camera2.interop.Camera2CameraInfo
import androidx.camera.camera2.interop.ExperimentalCamera2Interop
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.Preview
import androidx.camera.core.SessionConfig
import androidx.camera.extensions.ExtensionMode
import androidx.camera.extensions.ExtensionSessionConfig
import androidx.camera.extensions.ExtensionsManager
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.video.FallbackStrategy
import androidx.camera.video.MediaStoreOutputOptions
import androidx.camera.video.Quality
import androidx.camera.video.QualitySelector
import androidx.camera.video.Recorder
import androidx.camera.video.Recording
import androidx.camera.video.VideoCapture
import androidx.camera.video.VideoRecordEvent
import androidx.camera.view.PreviewView
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Cameraswitch
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.FilterVintage
import androidx.compose.material.icons.rounded.FlashAuto
import androidx.compose.material.icons.rounded.FlashOff
import androidx.compose.material.icons.rounded.FlashOn
import androidx.compose.material.icons.rounded.GridOn
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Timer
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.segmentation.Segmentation
import com.google.mlkit.vision.segmentation.selfie.SelfieSegmenterOptions
import kotlinx.coroutines.delay
import kotlinx.coroutines.guava.await
import java.io.File
import kotlin.math.roundToInt

private val IosYellow = Color(0xFFFFD60A)
private val IosRed = Color(0xFFFF3B30)
private val BackZoomLevels = listOf(0.5f to ".5", 1.0f to "1x", 2.0f to "2x", 3.0f to "3x")
private val FStops = listOf(1.4f, 2.0f, 2.8f, 4.0f, 5.6f, 8.0f, 16.0f)

enum class CameraMode(val label: String) {
    VIDEO("VIDEO"),
    PHOTO("PHOTO"),
    PORTRAIT("PORTRAIT"),
    NIGHT("NIGHT")
}

enum class FlashState(val label: String, val mode: Int) {
    AUTO("AUTO", ImageCapture.FLASH_MODE_AUTO),
    ON("ON", ImageCapture.FLASH_MODE_ON),
    OFF("OFF", ImageCapture.FLASH_MODE_OFF)
}

enum class AspectMode(val label: String, val ratio: Float) {
    RATIO_4_3("4:3", 3f / 4f),
    RATIO_16_9("16:9", 9f / 16f),
    RATIO_1_1("1:1", 1f)
}

enum class PhotoFilter(val label: String) {
    NATURAL("Original"),
    VIVID("Vivid"),
    WARM("Warm"),
    MONO("Mono")
}

data class CameraSettings(
    val showGrid: Boolean = true,
    val shutterSoundEnabled: Boolean = true,
    val use4KVideo: Boolean = false,
    val preferAutoIsp: Boolean = true
)

class CameraController(private val context: Context) {
    private var cameraProvider: ProcessCameraProvider? = null
    private var extensionsManager: ExtensionsManager? = null
    private var camera: Camera? = null
    private var imageCapture: ImageCapture? = null
    private var videoCapture: VideoCapture<Recorder>? = null
    private var activeRecording: Recording? = null

    private val segmenter = Segmentation.getClient(
        SelfieSegmenterOptions.Builder()
            .setDetectorMode(SelfieSegmenterOptions.SINGLE_IMAGE_MODE)
            .build()
    )

    private val shutterSound = MediaActionSound().apply {
        load(MediaActionSound.SHUTTER_CLICK)
        load(MediaActionSound.START_VIDEO_RECORDING)
        load(MediaActionSound.STOP_VIDEO_RECORDING)
    }

    @OptIn(ExperimentalCamera2Interop::class)
    private fun findUltraWideSelector(provider: ProcessCameraProvider): CameraSelector? {
        for (info in provider.availableCameraInfos) {
            val cam2 = Camera2CameraInfo.from(info)
            val facing = cam2.getCameraCharacteristic(CameraCharacteristics.LENS_FACING)
            val focals = cam2.getCameraCharacteristic(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)
            if (facing == CameraCharacteristics.LENS_FACING_BACK && focals != null && focals.any { it < 2.6f }) {
                return info.cameraSelector
            }
        }
        return null
    }

    suspend fun bindCamera(
        lifecycleOwner: LifecycleOwner,
        surfaceProvider: Preview.SurfaceProvider,
        mode: CameraMode,
        isFrontCamera: Boolean,
        requestedZoom: Float,
        flashState: FlashState,
        settings: CameraSettings,
        onStatusUpdate: (String) -> Unit
    ) {
        val provider = cameraProvider ?: ProcessCameraProvider.getInstance(context).await().also {
            cameraProvider = it
        }
        val extManager = extensionsManager ?: ExtensionsManager.getInstanceAsync(context, provider).await().also {
            extensionsManager = it
        }

        val baseSelector = if (isFrontCamera) {
            CameraSelector.DEFAULT_FRONT_CAMERA
        } else {
            CameraSelector.DEFAULT_BACK_CAMERA
        }

        val preview = Preview.Builder().build().apply {
            this.surfaceProvider = surfaceProvider
        }

        provider.unbindAll()

        if (mode == CameraMode.VIDEO) {
            val quality = if (settings.use4KVideo) Quality.UHD else Quality.FHD
            val recorder = Recorder.Builder()
                .setQualitySelector(QualitySelector.from(quality, FallbackStrategy.higherQualityOrLowerThan(Quality.FHD)))
                .build()
            val vCapture = VideoCapture.withOutput(recorder)
            videoCapture = vCapture
            imageCapture = null

            val selector = if (!isFrontCamera && requestedZoom <= 0.6f) {
                findUltraWideSelector(provider) ?: baseSelector
            } else {
                baseSelector
            }

            val sessionConfig = SessionConfig(useCases = listOf(preview, vCapture))
            camera = provider.bindToLifecycle(lifecycleOwner, selector, sessionConfig)
            onStatusUpdate(if (settings.use4KVideo) "4K UHD" else "HD 1080p")
            if (selector == baseSelector) setZoom(requestedZoom)
            return
        }

        val capture = ImageCapture.Builder()
            .setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY)
            .setFlashMode(flashState.mode)
            .build()
        imageCapture = capture
        videoCapture = null

        val useUltraWidePhysical = !isFrontCamera && requestedZoom <= 0.6f
        val selector = if (useUltraWidePhysical) {
            findUltraWideSelector(provider) ?: baseSelector
        } else {
            baseSelector
        }

        val extMode = when (mode) {
            CameraMode.PHOTO -> if (settings.preferAutoIsp) ExtensionMode.AUTO else ExtensionMode.HDR
            CameraMode.PORTRAIT -> ExtensionMode.HDR
            CameraMode.NIGHT -> ExtensionMode.NIGHT
            CameraMode.VIDEO -> null
        }

        val isSupported = extMode != null && extManager.isExtensionAvailable(selector, extMode)
        camera = if (isSupported && extMode != null) {
            val extConfig = ExtensionSessionConfig.Builder(extMode, extManager)
                .addUseCase(preview)
                .addUseCase(capture)
                .build()
            val ispLabel = if (mode == CameraMode.PHOTO && settings.preferAutoIsp) "AI ISP" else "HDR"
            onStatusUpdate("$ispLabel · ${mode.label}")
            provider.bindToLifecycle(lifecycleOwner, selector, extConfig)
        } else {
            val fallbackConfig = SessionConfig(useCases = listOf(preview, capture))
            onStatusUpdate(mode.label)
            provider.bindToLifecycle(lifecycleOwner, selector, fallbackConfig)
        }

        if (!useUltraWidePhysical || selector == baseSelector) {
            setZoom(requestedZoom)
        }
    }

    fun setZoom(targetZoom: Float) {
        val cam = camera ?: return
        val zoomState = cam.cameraInfo.zoomState.value
        val minZoom = zoomState?.minZoomRatio ?: 0.5f
        val maxZoom = zoomState?.maxZoomRatio ?: 10.0f
        cam.cameraControl.setZoomRatio(targetZoom.coerceIn(minZoom, maxZoom))
    }

    fun setExposure(normalizedValue: Float) {
        val cam = camera ?: return
        val range = cam.cameraInfo.exposureState.exposureCompensationRange
        if (range.lower == range.upper) return
        val index = (normalizedValue * range.upper).roundToInt().coerceIn(range.lower, range.upper)
        cam.cameraControl.setExposureCompensationIndex(index)
    }

    fun focusAt(previewView: PreviewView, x: Float, y: Float) {
        val cam = camera ?: return
        val point = previewView.meteringPointFactory.createPoint(x, y)
        val action = FocusMeteringAction.Builder(point).build()
        cam.cameraControl.startFocusAndMetering(action)
    }

    fun updateFlash(flashState: FlashState) {
        imageCapture?.flashMode = flashState.mode
        camera?.cameraControl?.enableTorch(flashState == FlashState.ON && videoCapture != null)
    }

    fun takePhoto(
        mode: CameraMode,
        fStop: Float,
        filter: PhotoFilter,
        toneX: Float,
        toneY: Float,
        playSound: Boolean,
        onSaved: (Uri, ImageBitmap?, String) -> Unit,
        onError: (String) -> Unit
    ) {
        val capture = imageCapture ?: return
        if (playSound) shutterSound.play(MediaActionSound.SHUTTER_CLICK)

        val tempFile = File.createTempFile("a35_raw_", ".jpg", context.cacheDir)
        val outputOptions = ImageCapture.OutputFileOptions.Builder(tempFile).build()

        capture.takePicture(
            outputOptions,
            ContextCompat.getMainExecutor(context),
            object : ImageCapture.OnImageSavedCallback {
                override fun onImageSaved(outputFileResults: ImageCapture.OutputFileResults) {
                    if (mode == CameraMode.PORTRAIT && fStop < 16.0f) {
                        processPortraitAndSave(tempFile, fStop, filter, toneX, toneY, onSaved, onError)
                    } else {
                        saveFilteredToGallery(tempFile, filter, toneX, toneY, onSaved, onError)
                    }
                }

                override fun onError(exception: ImageCaptureException) {
                    Log.e("A35Cam", "Capture error", exception)
                    onError("Capture error")
                }
            }
        )
    }

    private fun processPortraitAndSave(
        sourceFile: File,
        fStop: Float,
        filter: PhotoFilter,
        toneX: Float,
        toneY: Float,
        onSaved: (Uri, ImageBitmap?, String) -> Unit,
        onError: (String) -> Unit
    ) {
        val srcBitmap = BitmapFactory.decodeFile(sourceFile.absolutePath) ?: run {
            onError("Decode failed")
            return
        }

        segmenter.process(InputImage.fromBitmap(srcBitmap, 0))
            .addOnSuccessListener { mask ->
                try {
                    val mW = mask.width
                    val mH = mask.height
                    val buffer = mask.buffer
                    buffer.rewind()

                    val maskPixels = IntArray(mW * mH)
                    for (i in maskPixels.indices) {
                        val fg = buffer.float.coerceIn(0f, 1f)
                        val feathered = ((fg - 0.15f) / 0.7f).coerceIn(0f, 1f)
                        maskPixels[i] = ((feathered * 255f).toInt()) shl 24
                    }
                    val rawMask = Bitmap.createBitmap(maskPixels, mW, mH, Bitmap.Config.ARGB_8888)
                    val scaledMask = Bitmap.createScaledBitmap(rawMask, srcBitmap.width, srcBitmap.height, true)
                    rawMask.recycle()

                    val blurStrength = ((16.0f - fStop) / 14.6f).coerceIn(0.15f, 1.0f)
                    val downFactor = (4 + (blurStrength * 14).toInt()).coerceAtLeast(4)
                    val pass1 = Bitmap.createScaledBitmap(
                        srcBitmap,
                        (srcBitmap.width / downFactor).coerceAtLeast(24),
                        (srcBitmap.height / downFactor).coerceAtLeast(24),
                        true
                    )
                    val pass2 = Bitmap.createScaledBitmap(
                        pass1,
                        (pass1.width / 2).coerceAtLeast(16),
                        (pass1.height / 2).coerceAtLeast(16),
                        true
                    )
                    pass1.recycle()
                    val blurredBg = Bitmap.createScaledBitmap(pass2, srcBitmap.width, srcBitmap.height, true)
                    pass2.recycle()

                    val fgCutout = Bitmap.createBitmap(srcBitmap.width, srcBitmap.height, Bitmap.Config.ARGB_8888)
                    val fgCanvas = AndroidCanvas(fgCutout)
                    fgCanvas.drawBitmap(srcBitmap, 0f, 0f, null)
                    val maskPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
                        xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN)
                    }
                    fgCanvas.drawBitmap(scaledMask, 0f, 0f, maskPaint)
                    scaledMask.recycle()

                    val finalBmp = Bitmap.createBitmap(srcBitmap.width, srcBitmap.height, Bitmap.Config.ARGB_8888)
                    val outCanvas = AndroidCanvas(finalBmp)
                    val hasColorEdit = filter != PhotoFilter.NATURAL || toneX != 0f || toneY != 0f
                    val filterPaint = if (hasColorEdit) {
                        Paint().apply { colorFilter = ColorMatrixColorFilter(createColorMatrix(filter, toneX, toneY)) }
                    } else null
                    outCanvas.drawBitmap(blurredBg, 0f, 0f, filterPaint)
                    outCanvas.drawBitmap(fgCutout, 0f, 0f, filterPaint)

                    blurredBg.recycle()
                    fgCutout.recycle()
                    srcBitmap.recycle()

                    val thumb = Bitmap.createScaledBitmap(finalBmp, 128, 128, true).asImageBitmap()
                    saveBitmapToGallery(finalBmp, thumb, "ƒ/$fStop", onSaved, onError)
                    finalBmp.recycle()
                    sourceFile.delete()
                } catch (e: Exception) {
                    srcBitmap.recycle()
                    saveFilteredToGallery(sourceFile, filter, toneX, toneY, onSaved, onError)
                }
            }
            .addOnFailureListener {
                srcBitmap.recycle()
                saveFilteredToGallery(sourceFile, filter, toneX, toneY, onSaved, onError)
            }
    }

    private fun saveBitmapToGallery(
        bitmap: Bitmap,
        thumb: ImageBitmap?,
        tag: String,
        onSaved: (Uri, ImageBitmap?, String) -> Unit,
        onError: (String) -> Unit
    ) {
        try {
            val name = "A35_${System.currentTimeMillis()}.jpg"
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, name)
                put(MediaStore.MediaColumns.MIME_TYPE, "image/jpeg")
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/A35ProCam")
                }
            }
            val uri = context.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                ?: throw IllegalStateException("MediaStore failed")
            context.contentResolver.openOutputStream(uri)?.use { out ->
                bitmap.compress(Bitmap.CompressFormat.JPEG, 95, out)
            }
            onSaved(uri, thumb, "Saved ($tag)")
        } catch (e: Exception) {
            onError("Save failed")
        }
    }

    private fun saveFilteredToGallery(
        sourceFile: File,
        filter: PhotoFilter,
        toneX: Float,
        toneY: Float,
        onSaved: (Uri, ImageBitmap?, String) -> Unit,
        onError: (String) -> Unit
    ) {
        try {
            val name = "A35_${System.currentTimeMillis()}.jpg"
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, name)
                put(MediaStore.MediaColumns.MIME_TYPE, "image/jpeg")
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/A35ProCam")
                }
            }
            val uri = context.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                ?: throw IllegalStateException("MediaStore failed")

            val thumbOpts = BitmapFactory.Options().apply { inSampleSize = 16 }
            val thumbBmp = BitmapFactory.decodeFile(sourceFile.absolutePath, thumbOpts)?.asImageBitmap()

            val hasColorEdit = filter != PhotoFilter.NATURAL || toneX != 0f || toneY != 0f
            if (!hasColorEdit) {
                context.contentResolver.openOutputStream(uri)?.use { out ->
                    sourceFile.inputStream().use { input -> input.copyTo(out) }
                }
            } else {
                val bitmap = BitmapFactory.decodeFile(sourceFile.absolutePath)
                val outBitmap = Bitmap.createBitmap(bitmap.width, bitmap.height, Bitmap.Config.ARGB_8888)
                val canvas = AndroidCanvas(outBitmap)
                val paint = Paint().apply {
                    colorFilter = ColorMatrixColorFilter(createColorMatrix(filter, toneX, toneY))
                }
                canvas.drawBitmap(bitmap, 0f, 0f, paint)
                context.contentResolver.openOutputStream(uri)?.use { out ->
                    outBitmap.compress(Bitmap.CompressFormat.JPEG, 95, out)
                }
                bitmap.recycle()
                outBitmap.recycle()
            }
            sourceFile.delete()
            onSaved(uri, thumbBmp, "Saved (${filter.label})")
        } catch (e: Exception) {
            onError("Save failed")
        }
    }

    private fun createColorMatrix(filter: PhotoFilter, toneX: Float, toneY: Float): ColorMatrix {
        val base = when (filter) {
            PhotoFilter.NATURAL -> ColorMatrix()
            PhotoFilter.VIVID -> ColorMatrix().apply { setSaturation(1.35f) }
            PhotoFilter.MONO -> ColorMatrix().apply { setSaturation(0f) }
            PhotoFilter.WARM -> ColorMatrix(
                floatArrayOf(
                    1.08f, 0f, 0f, 0f, 12f,
                    0f, 1.02f, 0f, 0f, 4f,
                    0f, 0f, 0.90f, 0f, -8f,
                    0f, 0f, 0f, 1f, 0f
                )
            )
        }

        if (toneX != 0f || toneY != 0f) {
            val warmth = toneX * 22f
            val contrast = 1f + (toneY * 0.25f) // down = higher contrast, up = softer highlights
            val shift = (-0.5f * contrast + 0.5f) * 255f
            val toneMatrix = ColorMatrix(
                floatArrayOf(
                    contrast, 0f, 0f, 0f, shift + warmth,
                    0f, contrast, 0f, 0f, shift + warmth * 0.25f,
                    0f, 0f, contrast, 0f, shift - warmth,
                    0f, 0f, 0f, 1f, 0f
                )
            )
            base.postConcat(toneMatrix)
        }
        return base
    }

    @SuppressLint("MissingPermission")
    fun toggleVideoRecording(
        playSound: Boolean,
        onRecordingStarted: () -> Unit,
        onRecordingStopped: (Uri?, String) -> Unit,
        onError: (String) -> Unit
    ) {
        val currentRec = activeRecording
        if (currentRec != null) {
            currentRec.stop()
            activeRecording = null
            if (playSound) shutterSound.play(MediaActionSound.STOP_VIDEO_RECORDING)
            return
        }

        val vCapture = videoCapture ?: return
        val name = "A35_VID_${System.currentTimeMillis()}.mp4"
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, "video/mp4")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(MediaStore.Video.Media.RELATIVE_PATH, "Movies/A35ProCam")
            }
        }
        val outputOptions = MediaStoreOutputOptions.Builder(
            context.contentResolver,
            MediaStore.Video.Media.EXTERNAL_CONTENT_URI
        ).setContentValues(values).build()

        val hasAudio = ContextCompat.checkSelfPermission(
            context, Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED

        if (playSound) shutterSound.play(MediaActionSound.START_VIDEO_RECORDING)
        val pending = vCapture.output.prepareRecording(context, outputOptions).apply {
            if (hasAudio) withAudioEnabled()
        }

        activeRecording = pending.start(ContextCompat.getMainExecutor(context)) { event ->
            when (event) {
                is VideoRecordEvent.Start -> onRecordingStarted()
                is VideoRecordEvent.Finalize -> {
                    activeRecording = null
                    if (event.hasError()) onError("Video error")
                    else onRecordingStopped(event.outputResults.outputUri, "Video Saved")
                }
            }
        }
    }
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            val permissions = arrayOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO)
            var hasCamera by remember {
                mutableStateOf(
                    ContextCompat.checkSelfPermission(
                        this, Manifest.permission.CAMERA
                    ) == PackageManager.PERMISSION_GRANTED
                )
            }
            val launcher = rememberLauncherForActivityResult(
                ActivityResultContracts.RequestMultiplePermissions()
            ) { result ->
                hasCamera = result[Manifest.permission.CAMERA] == true
            }

            LaunchedEffect(Unit) { launcher.launch(permissions) }

            if (hasCamera) {
                IphoneCameraApp()
            } else {
                Box(
                    modifier = Modifier.fillMaxSize().background(Color.Black),
                    contentAlignment = Alignment.Center
                ) {
                    Text("مطلوب صلاحية الكاميرا والميكروفون", color = Color.White)
                }
            }
        }
    }
}

@SuppressLint("ClickableViewAccessibility")
@Composable
fun IphoneCameraApp() {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val haptic = LocalHapticFeedback.current

    val prefs = remember { context.getSharedPreferences("a35_cam_prefs", Context.MODE_PRIVATE) }
    var settings by remember {
        mutableStateOf(
            CameraSettings(
                showGrid = prefs.getBoolean("grid", true),
                shutterSoundEnabled = prefs.getBoolean("sound", true),
                use4KVideo = prefs.getBoolean("4k", false),
                preferAutoIsp = prefs.getBoolean("auto_isp", true)
            )
        )
    }
    var showSettingsPage by remember { mutableStateOf(false) }

    val controller = remember { CameraController(context) }
    val previewView = remember {
        PreviewView(context).apply { scaleType = PreviewView.ScaleType.FIT_CENTER }
    }

    var currentMode by remember { mutableStateOf(CameraMode.PORTRAIT) }
    var isFrontCamera by remember { mutableStateOf(false) }
    var activeZoom by remember { mutableFloatStateOf(2.0f) }
    var fStopIndex by remember { mutableIntStateOf(1) }
    var flashState by remember { mutableStateOf(FlashState.AUTO) }
    var aspectMode by remember { mutableStateOf(AspectMode.RATIO_4_3) }
    var timerSeconds by remember { mutableIntStateOf(0) }
    var countdownRemaining by remember { mutableIntStateOf(0) }
    var activeFilter by remember { mutableStateOf(PhotoFilter.NATURAL) }
    var toneX by remember { mutableFloatStateOf(0f) } // -1 Cool .. +1 Warm
    var toneY by remember { mutableFloatStateOf(0f) } // -1 Soft Highlights .. +1 Rich Contrast
    var showTopDrawer by remember { mutableStateOf(false) }
    var showDepthSlider by remember { mutableStateOf(false) }
    var showColorPad by remember { mutableStateOf(false) }
    var exposureValue by remember { mutableFloatStateOf(0f) }
    var isRecording by remember { mutableStateOf(false) }
    var recordingSeconds by remember { mutableIntStateOf(0) }
    var statusText by remember { mutableStateOf("AI ISP") }
    var focusPoint by remember { mutableStateOf<Offset?>(null) }
    var lastMediaUri by remember { mutableStateOf<Uri?>(null) }
    var lastThumb by remember { mutableStateOf<ImageBitmap?>(null) }
    var isShutterPressed by remember { mutableStateOf(false) }

    val currentFStop = FStops[fStopIndex]
    val isUltraWide = !isFrontCamera && activeZoom <= 0.6f

    LaunchedEffect(isRecording) {
        if (isRecording) {
            recordingSeconds = 0
            while (isRecording) {
                delay(1000)
                recordingSeconds++
            }
        }
    }

    LaunchedEffect(focusPoint) {
        if (focusPoint != null) {
            delay(2500)
            focusPoint = null
        }
    }

    LaunchedEffect(countdownRemaining) {
        if (countdownRemaining > 0) {
            delay(1000)
            countdownRemaining--
            if (countdownRemaining == 0) {
                controller.takePhoto(
                    mode = currentMode,
                    fStop = currentFStop,
                    filter = activeFilter,
                    toneX = toneX,
                    toneY = toneY,
                    playSound = settings.shutterSoundEnabled,
                    onSaved = { uri, thumb, msg ->
                        lastMediaUri = uri
                        if (thumb != null) lastThumb = thumb
                        statusText = msg
                    },
                    onError = { statusText = it }
                )
            }
        }
    }

    LaunchedEffect(currentMode, isFrontCamera, isUltraWide, settings.use4KVideo, settings.preferAutoIsp) {
        val targetZoom = when {
            isFrontCamera -> 1.0f
            currentMode == CameraMode.PORTRAIT && activeZoom < 1.0f -> 2.0f
            else -> activeZoom
        }
        activeZoom = targetZoom
        controller.bindCamera(
            lifecycleOwner = lifecycleOwner,
            surfaceProvider = previewView.surfaceProvider,
            mode = currentMode,
            isFrontCamera = isFrontCamera,
            requestedZoom = targetZoom,
            flashState = flashState,
            settings = settings,
            onStatusUpdate = { statusText = it }
        )
    }

    if (showSettingsPage) {
        CameraSettingsScreen(
            settings = settings,
            onUpdate = { updated ->
                settings = updated
                prefs.edit()
                    .putBoolean("grid", updated.showGrid)
                    .putBoolean("sound", updated.shutterSoundEnabled)
                    .putBoolean("4k", updated.use4KVideo)
                    .putBoolean("auto_isp", updated.preferAutoIsp)
                    .apply()
            },
            onClose = { showSettingsPage = false }
        )
        return
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .systemBarsPadding(),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = {
                val next = FlashState.entries[(flashState.ordinal + 1) % FlashState.entries.size]
                flashState = next
                controller.updateFlash(next)
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            }) {
                Icon(
                    imageVector = when (flashState) {
                        FlashState.AUTO -> Icons.Rounded.FlashAuto
                        FlashState.ON -> Icons.Rounded.FlashOn
                        FlashState.OFF -> Icons.Rounded.FlashOff
                    },
                    contentDescription = "Flash",
                    tint = if (flashState == FlashState.ON) IosYellow else Color.White
                )
            }

            if (isRecording) {
                Text(
                    text = String.format("%02d:%02d", recordingSeconds / 60, recordingSeconds % 60),
                    color = Color.White,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier
                        .clip(RoundedCornerShape(12.dp))
                        .background(IosRed)
                        .padding(horizontal = 12.dp, vertical = 4.dp)
                )
            } else {
                IconButton(onClick = {
                    showTopDrawer = !showTopDrawer
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                }) {
                    Icon(
                        imageVector = if (showTopDrawer) Icons.Rounded.ExpandMore else Icons.Rounded.ExpandLess,
                        contentDescription = "Tools",
                        tint = Color.White
                    )
                }
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                if (currentMode == CameraMode.PORTRAIT) {
                    Text(
                        text = "ƒ$currentFStop",
                        color = if (showDepthSlider) Color.Black else IosYellow,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier
                            .padding(end = 6.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(if (showDepthSlider) IosYellow else Color.White.copy(alpha = 0.14f))
                            .clickable {
                                showDepthSlider = !showDepthSlider
                                showColorPad = false
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            }
                            .padding(horizontal = 10.dp, vertical = 5.dp)
                    )
                }
                Text(
                    text = statusText,
                    color = Color.White.copy(alpha = 0.7f),
                    fontSize = 10.sp
                )
            }
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            contentAlignment = Alignment.Center
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(aspectMode.ratio)
                    .clip(RoundedCornerShape(4.dp)),
                contentAlignment = Alignment.BottomCenter
            ) {
                AndroidView(
                    factory = {
                        previewView.apply {
                            setOnTouchListener { _, event ->
                                if (event.action == MotionEvent.ACTION_UP) {
                                    focusPoint = Offset(event.x, event.y)
                                    controller.focusAt(previewView, event.x, event.y)
                                }
                                true
                            }
                        }
                    },
                    modifier = Modifier.fillMaxSize()
                )

                if (settings.showGrid) {
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        val w = size.width
                        val h = size.height
                        val c = Color.White.copy(alpha = 0.28f)
                        drawLine(c, Offset(w / 3f, 0f), Offset(w / 3f, h), 1f)
                        drawLine(c, Offset(2f * w / 3f, 0f), Offset(2f * w / 3f, h), 1f)
                        drawLine(c, Offset(0f, h / 3f), Offset(w, h / 3f), 1f)
                        drawLine(c, Offset(0f, 2f * h / 3f), Offset(w, 2f * h / 3f), 1f)
                    }
                }

                focusPoint?.let { pt ->
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .offset { IntOffset(pt.x.roundToInt() - 36, pt.y.roundToInt() - 36) }
                            .size(72.dp)
                            .border(1.5.dp, IosYellow)
                    )
                    Slider(
                        value = exposureValue,
                        onValueChange = {
                            exposureValue = it
                            controller.setExposure(it)
                        },
                        valueRange = -1f..1f,
                        colors = SliderDefaults.colors(thumbColor = IosYellow, activeTrackColor = IosYellow),
                        modifier = Modifier
                            .align(Alignment.CenterEnd)
                            .width(120.dp)
                            .padding(end = 12.dp)
                    )
                }

                if (countdownRemaining > 0) {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text(
                            text = "$countdownRemaining",
                            color = Color.White,
                            fontSize = 84.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }

                if (showDepthSlider && currentMode == CameraMode.PORTRAIT) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth(0.85f)
                            .padding(bottom = 68.dp)
                            .clip(RoundedCornerShape(18.dp))
                            .background(Color.Black.copy(alpha = 0.65f))
                            .padding(horizontal = 16.dp, vertical = 8.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text("قوة العزل: ƒ/$currentFStop", color = IosYellow, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        Slider(
                            value = fStopIndex.toFloat(),
                            onValueChange = { fStopIndex = it.roundToInt().coerceIn(0, FStops.lastIndex) },
                            valueRange = 0f..FStops.lastIndex.toFloat(),
                            steps = FStops.size - 2,
                            colors = SliderDefaults.colors(thumbColor = IosYellow, activeTrackColor = IosYellow)
                        )
                    }
                }

                // iPhone 2D Color/Tone Pad + Filter Presets
                if (showColorPad && currentMode != CameraMode.VIDEO) {
                    Column(
                        modifier = Modifier
                            .padding(bottom = 66.dp)
                            .clip(RoundedCornerShape(18.dp))
                            .background(Color.Black.copy(alpha = 0.78f))
                            .padding(12.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            modifier = Modifier.padding(bottom = 10.dp)
                        ) {
                            PhotoFilter.entries.forEach { filter ->
                                val selected = activeFilter == filter
                                Text(
                                    text = filter.label,
                                    color = if (selected) IosYellow else Color.White,
                                    fontSize = 11.sp,
                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                                    modifier = Modifier.clickable {
                                        activeFilter = filter
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    }
                                )
                            }
                        }

                        Box(
                            modifier = Modifier
                                .size(140.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(Color(0xFF222224))
                                .border(1.dp, Color.White.copy(alpha = 0.25f), RoundedCornerShape(12.dp))
                                .pointerInput(Unit) {
                                    detectTapGestures { offset ->
                                        toneX = ((offset.x / size.width) * 2f - 1f).coerceIn(-1f, 1f)
                                        toneY = ((offset.y / size.height) * 2f - 1f).coerceIn(-1f, 1f)
                                    }
                                }
                                .pointerInput(Unit) {
                                    detectDragGestures { change, _ ->
                                        change.consume()
                                        toneX = ((change.position.x / size.width) * 2f - 1f).coerceIn(-1f, 1f)
                                        toneY = ((change.position.y / size.height) * 2f - 1f).coerceIn(-1f, 1f)
                                    }
                                }
                        ) {
                            Canvas(modifier = Modifier.fillMaxSize()) {
                                val step = size.width / 4f
                                val lineCol = Color.White.copy(alpha = 0.15f)
                                for (i in 1..3) {
                                    drawLine(lineCol, Offset(step * i, 0f), Offset(step * i, size.height), 1f)
                                    drawLine(lineCol, Offset(0f, step * i), Offset(size.width, step * i), 1f)
                                }
                                val dotX = ((toneX + 1f) / 2f) * size.width
                                val dotY = ((toneY + 1f) / 2f) * size.height
                                drawCircle(IosYellow, radius = 9.dp.toPx(), center = Offset(dotX, dotY))
                                drawCircle(Color.White, radius = 4.dp.toPx(), center = Offset(dotX, dotY))
                            }
                        }

                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = "إعادة ضبط الألوان",
                            color = IosYellow,
                            fontSize = 11.sp,
                            modifier = Modifier.clickable {
                                toneX = 0f
                                toneY = 0f
                                activeFilter = PhotoFilter.NATURAL
                            }
                        )
                    }
                }

                if (!isFrontCamera) {
                    Row(
                        modifier = Modifier
                            .padding(bottom = 14.dp)
                            .clip(RoundedCornerShape(24.dp))
                            .background(Color.Black.copy(alpha = 0.45f))
                            .padding(horizontal = 6.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        BackZoomLevels.forEach { (ratio, label) ->
                            val isSelected = activeZoom == ratio
                            Box(
                                modifier = Modifier
                                    .size(if (isSelected) 36.dp else 30.dp)
                                    .clip(CircleShape)
                                    .background(if (isSelected) Color.Black.copy(alpha = 0.7f) else Color.Transparent)
                                    .clickable {
                                        val wasUltraWide = activeZoom <= 0.6f
                                        val goingUltraWide = ratio <= 0.6f
                                        activeZoom = ratio
                                        if (wasUltraWide == goingUltraWide) controller.setZoom(ratio)
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    },
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = if (isSelected && !label.endsWith("x")) "${label}x" else label,
                                    color = if (isSelected) IosYellow else Color.White,
                                    fontSize = if (isSelected) 13.sp else 11.sp,
                                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium
                                )
                            }
                        }
                    }
                }
            }
        }

        AnimatedVisibility(visible = showTopDrawer) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color(0xFF141414))
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = aspectMode.label,
                    color = IosYellow,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.clickable {
                        aspectMode = AspectMode.entries[(aspectMode.ordinal + 1) % AspectMode.entries.size]
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    }
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.clickable {
                        timerSeconds = when (timerSeconds) {
                            0 -> 3
                            3 -> 10
                            else -> 0
                        }
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    }
                ) {
                    Icon(Icons.Rounded.Timer, contentDescription = "Timer", tint = if (timerSeconds > 0) IosYellow else Color.White, modifier = Modifier.size(20.dp))
                    if (timerSeconds > 0) {
                        Text("${timerSeconds}s", color = IosYellow, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    }
                }
                IconButton(onClick = {
                    showColorPad = !showColorPad
                    showDepthSlider = false
                }) {
                    Icon(
                        Icons.Rounded.FilterVintage,
                        contentDescription = "Color Pad",
                        tint = if (activeFilter != PhotoFilter.NATURAL || toneX != 0f || toneY != 0f || showColorPad) IosYellow else Color.White
                    )
                }
                IconButton(onClick = {
                    val updated = settings.copy(showGrid = !settings.showGrid)
                    settings = updated
                    prefs.edit().putBoolean("grid", updated.showGrid).apply()
                }) {
                    Icon(Icons.Rounded.GridOn, contentDescription = "Grid", tint = if (settings.showGrid) IosYellow else Color.White)
                }
                IconButton(onClick = { showSettingsPage = true }) {
                    Icon(Icons.Rounded.Settings, contentDescription = "Settings", tint = Color.White)
                }
            }
        }

        Row(
            horizontalArrangement = Arrangement.spacedBy(20.dp),
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(top = 10.dp, bottom = 14.dp)
        ) {
            CameraMode.entries.forEach { mode ->
                val selected = currentMode == mode
                Text(
                    text = mode.label,
                    color = if (selected) IosYellow else Color.White.copy(alpha = 0.65f),
                    fontSize = 13.sp,
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.SemiBold,
                    letterSpacing = 1.sp,
                    modifier = Modifier.clickable(enabled = !isRecording) {
                        currentMode = mode
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    }
                )
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 32.dp, vertical = 16.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(Color.White.copy(alpha = 0.14f))
                    .clickable {
                        lastMediaUri?.let { uri ->
                            val intent = Intent(Intent.ACTION_VIEW, uri).apply {
                                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            }
                            runCatching { context.startActivity(intent) }
                        }
                    },
                contentAlignment = Alignment.Center
            ) {
                if (lastThumb != null) {
                    Image(
                        bitmap = lastThumb!!,
                        contentDescription = "Last Photo",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    Icon(Icons.Rounded.PhotoLibrary, contentDescription = "Gallery", tint = Color.White)
                }
            }

            val shutterScale by animateFloatAsState(if (isShutterPressed) 0.88f else 1.0f, label = "shutter")
            val isVideo = currentMode == CameraMode.VIDEO
            Box(
                modifier = Modifier
                    .size(74.dp)
                    .clip(CircleShape)
                    .border(4.dp, Color.White, CircleShape)
                    .padding(6.dp)
                    .scale(shutterScale),
                contentAlignment = Alignment.Center
            ) {
                Box(
                    modifier = Modifier
                        .size(if (isRecording) 30.dp else 56.dp)
                        .clip(if (isRecording) RoundedCornerShape(8.dp) else CircleShape)
                        .background(if (isVideo) IosRed else Color.White)
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null
                        ) {
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            if (isVideo) {
                                controller.toggleVideoRecording(
                                    playSound = settings.shutterSoundEnabled,
                                    onRecordingStarted = { isRecording = true },
                                    onRecordingStopped = { uri, msg ->
                                        isRecording = false
                                        lastMediaUri = uri
                                        statusText = msg
                                    },
                                    onError = { err ->
                                        isRecording = false
                                        statusText = err
                                    }
                                )
                            } else if (timerSeconds > 0 && countdownRemaining == 0) {
                                countdownRemaining = timerSeconds
                            } else if (countdownRemaining == 0) {
                                isShutterPressed = true
                                controller.takePhoto(
                                    mode = currentMode,
                                    fStop = currentFStop,
                                    filter = activeFilter,
                                    toneX = toneX,
                                    toneY = toneY,
                                    playSound = settings.shutterSoundEnabled,
                                    onSaved = { uri, thumb, msg ->
                                        lastMediaUri = uri
                                        if (thumb != null) lastThumb = thumb
                                        statusText = msg
                                        isShutterPressed = false
                                    },
                                    onError = { err ->
                                        statusText = err
                                        isShutterPressed = false
                                    }
                                )
                            }
                        }
                )
            }

            IconButton(
                onClick = {
                    if (!isRecording) {
                        isFrontCamera = !isFrontCamera
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    }
                },
                modifier = Modifier
                    .size(46.dp)
                    .clip(CircleShape)
                    .background(Color.White.copy(alpha = 0.14f))
            ) {
                Icon(Icons.Rounded.Cameraswitch, contentDescription = "Switch Camera", tint = Color.White)
            }
        }
    }
}

@Composable
fun CameraSettingsScreen(
    settings: CameraSettings,
    onUpdate: (CameraSettings) -> Unit,
    onClose: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF0E0E0E))
            .systemBarsPadding()
            .padding(20.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("إعدادات الكاميرا", color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold)
            IconButton(onClick = onClose) {
                Icon(Icons.Rounded.Close, contentDescription = "Close", tint = IosYellow)
            }
        }

        Spacer(modifier = Modifier.height(24.dp))

        SettingsToggleRow("شبكة التصوير (Grid 3×3)", settings.showGrid) {
            onUpdate(settings.copy(showGrid = it))
        }
        SettingsToggleRow("صوت الغالق والتصوير", settings.shutterSoundEnabled) {
            onUpdate(settings.copy(shutterSoundEnabled = it))
        }
        SettingsToggleRow("تسجيل فيديو 4K UHD", settings.use4KVideo) {
            onUpdate(settings.copy(use4KVideo = it))
        }
        SettingsToggleRow("معالجة المعالج الذكية (Auto AI vs HDR)", settings.preferAutoIsp) {
            onUpdate(settings.copy(preferAutoIsp = it))
        }
    }
}

@Composable
fun SettingsToggleRow(title: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 10.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(Color(0xFF1C1C1E))
            .padding(horizontal = 16.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(title, color = Color.White, fontSize = 14.sp, modifier = Modifier.weight(1f))
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(checkedThumbColor = Color.Black, checkedTrackColor = IosYellow)
        )
    }
}
