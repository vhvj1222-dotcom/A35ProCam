package com.example.a35camera

import android.Manifest
import android.annotation.SuppressLint
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.hardware.camera2.CameraCharacteristics
import android.media.MediaActionSound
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
import androidx.camera.video.MediaStoreOutputOptions
import androidx.camera.video.Quality
import androidx.camera.video.QualitySelector
import androidx.camera.video.Recorder
import androidx.camera.video.Recording
import androidx.camera.video.VideoCapture
import androidx.camera.video.VideoRecordEvent
import androidx.camera.view.PreviewView
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Cameraswitch
import androidx.compose.material.icons.rounded.FilterVintage
import androidx.compose.material.icons.rounded.FlashOff
import androidx.compose.material.icons.rounded.FlashOn
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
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

enum class CameraMode(val label: String, val extensionMode: Int?) {
    VIDEO("VIDEO", null),
    PHOTO("PHOTO", ExtensionMode.HDR),
    PORTRAIT("PORTRAIT", ExtensionMode.HDR),
    NIGHT("NIGHT", ExtensionMode.NIGHT)
}

enum class PhotoFilter(val label: String) {
    NATURAL("Natural"),
    VIVID("Vivid"),
    WARM("Warm"),
    MONO("Mono")
}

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
            val recorder = Recorder.Builder()
                .setQualitySelector(QualitySelector.from(Quality.FHD))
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
            onStatusUpdate(if (isFrontCamera) "Selfie Video FHD" else "Video FHD + Audio")
            if (selector == baseSelector) setZoom(requestedZoom)
            return
        }

        val capture = ImageCapture.Builder()
            .setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY)
            .build()
        imageCapture = capture
        videoCapture = null

        val useUltraWidePhysical = !isFrontCamera && requestedZoom <= 0.6f
        val selector = if (useUltraWidePhysical) {
            findUltraWideSelector(provider) ?: baseSelector
        } else {
            baseSelector
        }

        val extMode = mode.extensionMode
        val isSupported = extMode != null && extManager.isExtensionAvailable(selector, extMode)

        camera = if (isSupported && extMode != null) {
            val extConfig = ExtensionSessionConfig.Builder(extMode, extManager)
                .addUseCase(preview)
                .addUseCase(capture)
                .build()
            onStatusUpdate("Exynos HDR: ${mode.label}")
            provider.bindToLifecycle(lifecycleOwner, selector, extConfig)
        } else {
            val fallbackConfig = SessionConfig(useCases = listOf(preview, capture))
            onStatusUpdate("Standard ${mode.label}")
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

    fun focusAt(previewView: PreviewView, x: Float, y: Float) {
        val cam = camera ?: return
        val point = previewView.meteringPointFactory.createPoint(x, y)
        val action = FocusMeteringAction.Builder(point).build()
        cam.cameraControl.startFocusAndMetering(action)
    }

    fun toggleFlash(enabled: Boolean) {
        imageCapture?.flashMode = if (enabled) ImageCapture.FLASH_MODE_ON else ImageCapture.FLASH_MODE_OFF
        camera?.cameraControl?.enableTorch(enabled && videoCapture != null)
    }

    fun takePhoto(
        mode: CameraMode,
        fStop: Float,
        filter: PhotoFilter,
        onSaved: (String) -> Unit,
        onError: (String) -> Unit
    ) {
        val capture = imageCapture ?: return
        shutterSound.play(MediaActionSound.SHUTTER_CLICK)

        val tempFile = File.createTempFile("a35_raw_", ".jpg", context.cacheDir)
        val outputOptions = ImageCapture.OutputFileOptions.Builder(tempFile).build()

        capture.takePicture(
            outputOptions,
            ContextCompat.getMainExecutor(context),
            object : ImageCapture.OnImageSavedCallback {
                override fun onImageSaved(outputFileResults: ImageCapture.OutputFileResults) {
                    if (mode == CameraMode.PORTRAIT && fStop < 16.0f) {
                        processPortraitAndSave(tempFile, fStop, filter, onSaved, onError)
                    } else {
                        saveFilteredToGallery(tempFile, filter, onSaved, onError)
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
        onSaved: (String) -> Unit,
        onError: (String) -> Unit
    ) {
        val srcBitmap = BitmapFactory.decodeFile(sourceFile.absolutePath)
        if (srcBitmap == null) {
            onError("Decode failed")
            return
        }

        val inputImage = InputImage.fromBitmap(srcBitmap, 0)
        segmenter.process(inputImage)
            .addOnSuccessListener { mask ->
                try {
                    val mW = mask.width
                    val mH = mask.height
                    val buffer = mask.buffer
                    buffer.rewind()

                    val maskPixels = IntArray(mW * mH)
                    for (i in maskPixels.indices) {
                        val fg = buffer.float.coerceIn(0f, 1f)
                        val alpha = (fg * 255f).toInt()
                        maskPixels[i] = alpha shl 24
                    }
                    val rawMask = Bitmap.createBitmap(maskPixels, mW, mH, Bitmap.Config.ARGB_8888)
                    val scaledMask = Bitmap.createScaledBitmap(rawMask, srcBitmap.width, srcBitmap.height, true)
                    rawMask.recycle()

                    val blurStrength = ((16.0f - fStop) / 14.6f).coerceIn(0.1f, 1.0f)
                    val downFactor = (4 + (blurStrength * 14).toInt()).coerceAtLeast(4)
                    val smallW = (srcBitmap.width / downFactor).coerceAtLeast(16)
                    val smallH = (srcBitmap.height / downFactor).coerceAtLeast(16)
                    val tiny = Bitmap.createScaledBitmap(srcBitmap, smallW, smallH, true)
                    val blurredBg = Bitmap.createScaledBitmap(tiny, srcBitmap.width, srcBitmap.height, true)
                    tiny.recycle()

                    val fgCutout = Bitmap.createBitmap(srcBitmap.width, srcBitmap.height, Bitmap.Config.ARGB_8888)
                    val fgCanvas = Canvas(fgCutout)
                    fgCanvas.drawBitmap(srcBitmap, 0f, 0f, null)
                    val maskPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                        xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN)
                    }
                    fgCanvas.drawBitmap(scaledMask, 0f, 0f, maskPaint)
                    scaledMask.recycle()

                    val finalBmp = Bitmap.createBitmap(srcBitmap.width, srcBitmap.height, Bitmap.Config.ARGB_8888)
                    val outCanvas = Canvas(finalBmp)
                    val filterPaint = if (filter != PhotoFilter.NATURAL) {
                        Paint().apply { colorFilter = ColorMatrixColorFilter(createColorMatrix(filter)) }
                    } else null
                    outCanvas.drawBitmap(blurredBg, 0f, 0f, filterPaint)
                    outCanvas.drawBitmap(fgCutout, 0f, 0f, filterPaint)

                    blurredBg.recycle()
                    fgCutout.recycle()
                    srcBitmap.recycle()

                    saveBitmapToGallery(finalBmp, "Portrait f/${fStop}", onSaved, onError)
                    finalBmp.recycle()
                    sourceFile.delete()
                } catch (e: Exception) {
                    Log.e("A35Cam", "Portrait error", e)
                    srcBitmap.recycle()
                    saveFilteredToGallery(sourceFile, filter, onSaved, onError)
                }
            }
            .addOnFailureListener {
                srcBitmap.recycle()
                saveFilteredToGallery(sourceFile, filter, onSaved, onError)
            }
    }

    private fun saveBitmapToGallery(
        bitmap: Bitmap,
        tag: String,
        onSaved: (String) -> Unit,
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
            onSaved("Saved ($tag)")
        } catch (e: Exception) {
            onError("Save failed")
        }
    }

    private fun saveFilteredToGallery(
        sourceFile: File,
        filter: PhotoFilter,
        onSaved: (String) -> Unit,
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

            if (filter == PhotoFilter.NATURAL) {
                context.contentResolver.openOutputStream(uri)?.use { out ->
                    sourceFile.inputStream().use { input -> input.copyTo(out) }
                }
            } else {
                val bitmap = BitmapFactory.decodeFile(sourceFile.absolutePath)
                val outBitmap = Bitmap.createBitmap(bitmap.width, bitmap.height, Bitmap.Config.ARGB_8888)
                val canvas = Canvas(outBitmap)
                val paint = Paint().apply { colorFilter = ColorMatrixColorFilter(createColorMatrix(filter)) }
                canvas.drawBitmap(bitmap, 0f, 0f, paint)
                context.contentResolver.openOutputStream(uri)?.use { out ->
                    outBitmap.compress(Bitmap.CompressFormat.JPEG, 95, out)
                }
                bitmap.recycle()
                outBitmap.recycle()
            }
            sourceFile.delete()
            onSaved("Saved (${filter.label})")
        } catch (e: Exception) {
            onError("Save failed")
        }
    }

    private fun createColorMatrix(filter: PhotoFilter): ColorMatrix {
        return when (filter) {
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
    }

    @SuppressLint("MissingPermission")
    fun toggleVideoRecording(
        onRecordingStarted: () -> Unit,
        onRecordingStopped: (String) -> Unit,
        onError: (String) -> Unit
    ) {
        val currentRec = activeRecording
        if (currentRec != null) {
            currentRec.stop()
            activeRecording = null
            shutterSound.play(MediaActionSound.STOP_VIDEO_RECORDING)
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

        shutterSound.play(MediaActionSound.START_VIDEO_RECORDING)
        val pending = vCapture.output.prepareRecording(context, outputOptions).apply {
            if (hasAudio) withAudioEnabled()
        }

        activeRecording = pending.start(ContextCompat.getMainExecutor(context)) { event ->
            when (event) {
                is VideoRecordEvent.Start -> onRecordingStarted()
                is VideoRecordEvent.Finalize -> {
                    activeRecording = null
                    if (event.hasError()) onError("Video error") else onRecordingStopped("Video Saved")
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
                IphoneCameraScreen()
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
fun IphoneCameraScreen() {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val haptic = LocalHapticFeedback.current

    val controller = remember { CameraController(context) }
    val previewView = remember {
        PreviewView(context).apply { scaleType = PreviewView.ScaleType.FIT_CENTER }
    }

    var currentMode by remember { mutableStateOf(CameraMode.PORTRAIT) }
    var isFrontCamera by remember { mutableStateOf(false) }
    var activeZoom by remember { mutableFloatStateOf(2.0f) }
    var fStopIndex by remember { mutableIntStateOf(1) }
    var showDepthSlider by remember { mutableStateOf(false) }
    var activeFilter by remember { mutableStateOf(PhotoFilter.NATURAL) }
    var showFilterBar by remember { mutableStateOf(false) }
    var flashOn by remember { mutableStateOf(false) }
    var isRecording by remember { mutableStateOf(false) }
    var recordingSeconds by remember { mutableIntStateOf(0) }
    var statusText by remember { mutableStateOf("جاري التشغيل...") }
    var focusPoint by remember { mutableStateOf<Offset?>(null) }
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
            delay(1200)
            focusPoint = null
        }
    }

    LaunchedEffect(currentMode, isFrontCamera, isUltraWide) {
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
            onStatusUpdate = { statusText = it }
        )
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
                .padding(horizontal = 16.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = {
                flashOn = !flashOn
                controller.toggleFlash(flashOn)
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            }) {
                Icon(
                    imageVector = if (flashOn) Icons.Rounded.FlashOn else Icons.Rounded.FlashOff,
                    contentDescription = "Flash",
                    tint = if (flashOn) IosYellow else Color.White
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
                Text(
                    text = statusText,
                    color = Color.White.copy(alpha = 0.8f),
                    fontSize = 11.sp,
                    modifier = Modifier
                        .clip(RoundedCornerShape(12.dp))
                        .background(Color.White.copy(alpha = 0.12f))
                        .padding(horizontal = 10.dp, vertical = 4.dp)
                )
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
                                showFilterBar = false
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            }
                            .padding(horizontal = 10.dp, vertical = 5.dp)
                    )
                }

                IconButton(onClick = {
                    showFilterBar = !showFilterBar
                    showDepthSlider = false
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                }) {
                    Icon(
                        imageVector = Icons.Rounded.FilterVintage,
                        contentDescription = "Filters",
                        tint = if (activeFilter != PhotoFilter.NATURAL || showFilterBar) IosYellow else Color.White
                    )
                }
            }
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(3f / 4f)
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

            focusPoint?.let { pt ->
                Box(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .offset { IntOffset(pt.x.roundToInt() - 36, pt.y.roundToInt() - 36) }
                        .size(72.dp)
                        .border(1.5.dp, IosYellow)
                )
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
                    Text(
                        text = "قوة العزل: ƒ/$currentFStop",
                        color = IosYellow,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Slider(
                        value = fStopIndex.toFloat(),
                        onValueChange = { fStopIndex = it.roundToInt().coerceIn(0, FStops.lastIndex) },
                        valueRange = 0f..FStops.lastIndex.toFloat(),
                        steps = FStops.size - 2,
                        colors = SliderDefaults.colors(
                            thumbColor = IosYellow,
                            activeTrackColor = IosYellow
                        )
                    )
                }
            }

            if (showFilterBar && currentMode != CameraMode.VIDEO) {
                Row(
                    modifier = Modifier
                        .padding(bottom = 68.dp)
                        .clip(RoundedCornerShape(18.dp))
                        .background(Color.Black.copy(alpha = 0.6f))
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    PhotoFilter.entries.forEach { filter ->
                        val selected = activeFilter == filter
                        Text(
                            text = filter.label,
                            color = if (selected) IosYellow else Color.White,
                            fontSize = 12.sp,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                            modifier = Modifier.clickable {
                                activeFilter = filter
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            }
                        )
                    }
                }
            }

            if (!isFrontCamera) {
                Row(
                    modifier = Modifier
                        .padding(bottom = 16.dp)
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
                                    if (wasUltraWide == goingUltraWide) {
                                        controller.setZoom(ratio)
                                    }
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

        Spacer(modifier = Modifier.weight(1f))

        Row(
            horizontalArrangement = Arrangement.spacedBy(20.dp),
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(bottom = 18.dp)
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
                .padding(horizontal = 36.dp, vertical = 20.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Spacer(modifier = Modifier.size(46.dp))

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
                                    onRecordingStarted = { isRecording = true },
                                    onRecordingStopped = { msg ->
                                        isRecording = false
                                        statusText = msg
                                    },
                                    onError = { err ->
                                        isRecording = false
                                        statusText = err
                                    }
                                )
                            } else {
                                isShutterPressed = true
                                controller.takePhoto(
                                    mode = currentMode,
                                    fStop = currentFStop,
                                    filter = activeFilter,
                                    onSaved = { msg ->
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
                Icon(
                    imageVector = Icons.Rounded.Cameraswitch,
                    contentDescription = "Switch Camera",
                    tint = Color.White
                )
            }
        }
    }
}
