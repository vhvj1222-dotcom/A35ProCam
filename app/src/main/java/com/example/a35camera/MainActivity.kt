package com.example.a35camera

import android.Manifest
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.Preview
import androidx.camera.core.SessionConfig
import androidx.camera.extensions.ExtensionMode
import androidx.camera.extensions.ExtensionSessionConfig
import androidx.camera.extensions.ExtensionsManager
import androidx.camera.lifecycle.ProcessCameraProvider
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
import androidx.compose.material.icons.rounded.FlashOff
import androidx.compose.material.icons.rounded.FlashOn
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.guava.await

private val IosYellow = Color(0xFFFFD60A)
private val ZoomLevels = listOf(0.5f to ".5", 1.0f to "1x", 2.0f to "2x", 3.0f to "3x")

enum class CameraMode(val label: String, val extensionMode: Int) {
    PHOTO("PHOTO", ExtensionMode.HDR),
    PORTRAIT("PORTRAIT", ExtensionMode.BOKEH)
}

class CameraController(private val context: Context) {
    private var cameraProvider: ProcessCameraProvider? = null
    private var extensionsManager: ExtensionsManager? = null
    private var camera: Camera? = null
    private var imageCapture: ImageCapture? = null

    suspend fun bindCamera(
        lifecycleOwner: LifecycleOwner,
        surfaceProvider: Preview.SurfaceProvider,
        mode: CameraMode,
        initialZoom: Float,
        onStatusUpdate: (String) -> Unit
    ) {
        val provider = cameraProvider ?: ProcessCameraProvider.getInstance(context).await().also {
            cameraProvider = it
        }
        val extManager = extensionsManager ?: ExtensionsManager.getInstanceAsync(context, provider).await().also {
            extensionsManager = it
        }

        val selector = CameraSelector.DEFAULT_BACK_CAMERA
        val preview = Preview.Builder().build().apply {
            this.surfaceProvider = surfaceProvider
        }
        val capture = ImageCapture.Builder()
            .setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY)
            .build()
        imageCapture = capture

        provider.unbindAll()

        val isSupported = extManager.isExtensionAvailable(selector, mode.extensionMode)
        camera = if (isSupported) {
            val extConfig = ExtensionSessionConfig.Builder(mode.extensionMode, extManager)
                .addUseCase(preview)
                .addUseCase(capture)
                .build()
            onStatusUpdate("Exynos ISP: ${mode.label}")
            provider.bindToLifecycle(lifecycleOwner, selector, extConfig)
        } else {
            val fallbackConfig = SessionConfig(useCases = listOf(preview, capture))
            onStatusUpdate("Standard ${mode.label}")
            provider.bindToLifecycle(lifecycleOwner, selector, fallbackConfig)
        }

        setZoom(initialZoom)
    }

    fun setZoom(targetZoom: Float) {
        val cam = camera ?: return
        val zoomState = cam.cameraInfo.zoomState.value
        val minZoom = zoomState?.minZoomRatio ?: 0.5f
        val maxZoom = zoomState?.maxZoomRatio ?: 10.0f
        cam.cameraControl.setZoomRatio(targetZoom.coerceIn(minZoom, maxZoom))
    }

    fun toggleFlash(enabled: Boolean) {
        imageCapture?.flashMode = if (enabled) ImageCapture.FLASH_MODE_ON else ImageCapture.FLASH_MODE_OFF
    }

    fun takePhoto(onSaved: (String) -> Unit, onError: (String) -> Unit) {
        val capture = imageCapture ?: return
        val name = "A35_${System.currentTimeMillis()}.jpg"
        val contentValues = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, "image/jpeg")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/A35ProCam")
            }
        }
        val outputOptions = ImageCapture.OutputFileOptions.Builder(
            context.contentResolver,
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
            contentValues
        ).build()

        capture.takePicture(
            outputOptions,
            ContextCompat.getMainExecutor(context),
            object : ImageCapture.OnImageSavedCallback {
                override fun onImageSaved(outputFileResults: ImageCapture.OutputFileResults) {
                    onSaved("Saved to Gallery")
                }

                override fun onError(exception: ImageCaptureException) {
                    Log.e("A35Cam", "Capture error", exception)
                    onError("Capture error")
                }
            }
        )
    }
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            var hasPermission by remember {
                mutableStateOf(
                    ContextCompat.checkSelfPermission(
                        this, Manifest.permission.CAMERA
                    ) == PackageManager.PERMISSION_GRANTED
                )
            }
            val launcher = rememberLauncherForActivityResult(
                ActivityResultContracts.RequestPermission()
            ) { granted -> hasPermission = granted }

            LaunchedEffect(Unit) {
                if (!hasPermission) launcher.launch(Manifest.permission.CAMERA)
            }

            if (hasPermission) {
                IphoneCameraScreen()
            } else {
                Box(
                    modifier = Modifier.fillMaxSize().background(Color.Black),
                    contentAlignment = Alignment.Center
                ) {
                    Text("مطلوب صلاحية الكاميرا للتشغيل", color = Color.White)
                }
            }
        }
    }
}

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
    var activeZoom by remember { mutableFloatStateOf(2.0f) }
    var flashOn by remember { mutableStateOf(false) }
    var statusText by remember { mutableStateOf("جاري التشغيل...") }
    var isShutterPressed by remember { mutableStateOf(false) }

    LaunchedEffect(currentMode) {
        val zoom = if (currentMode == CameraMode.PORTRAIT && activeZoom < 1.0f) 2.0f else activeZoom
        activeZoom = zoom
        controller.bindCamera(
            lifecycleOwner = lifecycleOwner,
            surfaceProvider = previewView.surfaceProvider,
            mode = currentMode,
            initialZoom = zoom,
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
                .padding(horizontal = 20.dp, vertical = 12.dp),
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

            Text(
                text = statusText,
                color = Color.White.copy(alpha = 0.75f),
                fontSize = 11.sp,
                modifier = Modifier
                    .clip(RoundedCornerShape(12.dp))
                    .background(Color.White.copy(alpha = 0.1f))
                    .padding(horizontal = 10.dp, vertical = 4.dp)
            )
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(3f / 4f)
                .clip(RoundedCornerShape(4.dp)),
            contentAlignment = Alignment.BottomCenter
        ) {
            AndroidView(factory = { previewView }, modifier = Modifier.fillMaxSize())

            Row(
                modifier = Modifier
                    .padding(bottom = 16.dp)
                    .clip(RoundedCornerShape(24.dp))
                    .background(Color.Black.copy(alpha = 0.45f))
                    .padding(horizontal = 6.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                ZoomLevels.forEach { (ratio, label) ->
                    val isSelected = activeZoom == ratio
                    Box(
                        modifier = Modifier
                            .size(if (isSelected) 36.dp else 30.dp)
                            .clip(CircleShape)
                            .background(if (isSelected) Color.Black.copy(alpha = 0.7f) else Color.Transparent)
                            .clickable {
                                activeZoom = ratio
                                controller.setZoom(ratio)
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

        Spacer(modifier = Modifier.weight(1f))

        Row(
            horizontalArrangement = Arrangement.spacedBy(24.dp),
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(bottom = 20.dp)
        ) {
            CameraMode.entries.forEach { mode ->
                val selected = currentMode == mode
                Text(
                    text = mode.label,
                    color = if (selected) IosYellow else Color.White.copy(alpha = 0.65f),
                    fontSize = 13.sp,
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.SemiBold,
                    letterSpacing = 1.sp,
                    modifier = Modifier.clickable {
                        currentMode = mode
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    }
                )
            }
        }

        val shutterScale by animateFloatAsState(if (isShutterPressed) 0.88f else 1.0f, label = "shutter")
        Box(
            modifier = Modifier
                .padding(bottom = 28.dp)
                .size(74.dp)
                .clip(CircleShape)
                .border(4.dp, Color.White, CircleShape)
                .padding(6.dp)
                .scale(shutterScale)
                .clip(CircleShape)
                .background(Color.White)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null
                ) {
                    isShutterPressed = true
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    controller.takePhoto(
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
        )
    }
}
