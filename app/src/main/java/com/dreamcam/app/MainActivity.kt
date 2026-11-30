package com.dreamcam.app

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.MotionEvent
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import java.util.concurrent.Executors

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(
                colorScheme = darkColorScheme(
                    primary = Color(0xFFFFCA58),
                    background = Color(0xFF0E0C09),
                    surface = Color(0xFF1A1611)
                )
            ) {
                DreamCamRoot()
            }
        }
    }
}

@Composable
fun DreamCamRoot() {
    val context = LocalContext.current
    val requiredPermissions = remember {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            arrayOf(Manifest.permission.CAMERA, Manifest.permission.WRITE_EXTERNAL_STORAGE)
        } else {
            arrayOf(Manifest.permission.CAMERA)
        }
    }

    var hasPermissions by remember {
        mutableStateOf(
            requiredPermissions.all {
                ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED
            }
        )
    }

    val launcher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        hasPermissions = grants.values.all { it }
    }

    LaunchedEffect(Unit) {
        if (!hasPermissions) {
            launcher.launch(requiredPermissions)
        }
    }

    if (hasPermissions) {
        DreamCameraScreen()
    } else {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color(0xFF0E0C09)),
            contentAlignment = Alignment.Center
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    text = "DreamCam",
                    color = Color(0xFFFFD87A),
                    fontSize = 28.sp,
                    fontWeight = FontWeight.Bold
                )
                Spacer(modifier = Modifier.height(10.dp))
                Text(
                    text = "100% offline vintage camera needs camera access",
                    color = Color(0xFFBFB49F),
                    fontSize = 14.sp
                )
                Spacer(modifier = Modifier.height(20.dp))
                Button(
                    onClick = { launcher.launch(requiredPermissions) },
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFFFCA58))
                ) {
                    Text("Allow Camera", color = Color(0xFF1A140B), fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

@Composable
fun DreamCameraScreen() {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val workerExecutor = remember { Executors.newSingleThreadExecutor() }

    var useFrontCamera by remember { mutableStateOf(false) }
    var flashEnabled by remember { mutableStateOf(false) }
    var dateStampEnabled by remember { mutableStateOf(true) }
    var autoMindClick by remember { mutableStateOf(false) }

    // null = Auto Mind chooses the vintage look dynamically
    var manualMood by remember { mutableStateOf<DreamMood?>(null) }
    var sceneReading by remember {
        mutableStateOf(
            SceneReading(128f, 30f, 10f, DreamMood.GOLDEN_HAZE, "Reading light...", false)
        )
    }

    var isCapturing by remember { mutableStateOf(false) }
    var showShutterFlash by remember { mutableStateOf(false) }
    var steadyFrames by remember { mutableIntStateOf(0) }
    var lastAutoShotMs by remember { mutableLongStateOf(0L) }

    val activeMood = manualMood ?: sceneReading.suggestedMood

    val previewView = remember {
        PreviewView(context).apply {
            scaleType = PreviewView.ScaleType.FILL_CENTER
        }
    }
    var cameraRef by remember { mutableStateOf<Camera?>(null) }
    var imageCaptureRef by remember { mutableStateOf<ImageCapture?>(null) }

    fun takeDreamPhoto() {
        val capture = imageCaptureRef ?: return
        if (isCapturing) return
        isCapturing = true
        showShutterFlash = true

        capture.flashMode = if (flashEnabled) ImageCapture.FLASH_MODE_ON else ImageCapture.FLASH_MODE_OFF

        capture.takePicture(
            workerExecutor,
            object : ImageCapture.OnImageCapturedCallback() {
                override fun onCaptureSuccess(image: ImageProxy) {
                    try {
                        val rotation = image.imageInfo.rotationDegrees
                        val rawBitmap = image.toBitmap()
                        val dreamy = DreamEngine.processDreamPhoto(
                            source = rawBitmap,
                            rotationDegrees = rotation,
                            isFrontCamera = useFrontCamera,
                            mood = activeMood,
                            addDateStamp = dateStampEnabled
                        )
                        val saved = DreamEngine.saveToGallery(context, dreamy)
                        rawBitmap.recycle()
                        dreamy.recycle()

                        ContextCompat.getMainExecutor(context).execute {
                            isCapturing = false
                            showShutterFlash = false
                            val msg = if (saved) "Saved • ${activeMood.label}" else "Could not save photo"
                            Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                        }
                    } catch (_: Exception) {
                        ContextCompat.getMainExecutor(context).execute {
                            isCapturing = false
                            showShutterFlash = false
                            Toast.makeText(context, "Capture failed", Toast.LENGTH_SHORT).show()
                        }
                    } finally {
                        image.close()
                    }
                }

                override fun onError(exception: ImageCaptureException) {
                    ContextCompat.getMainExecutor(context).execute {
                        isCapturing = false
                        showShutterFlash = false
                        Toast.makeText(context, "Camera error", Toast.LENGTH_SHORT).show()
                    }
                }
            }
        )
    }

    // Bind CameraX whenever front/back camera changes
    LaunchedEffect(useFrontCamera) {
        val providerFuture = ProcessCameraProvider.getInstance(context)
        providerFuture.addListener({
            val cameraProvider = providerFuture.get()
            val preview = Preview.Builder().build().also {
                it.surfaceProvider = previewView.surfaceProvider
            }

            val capture = ImageCapture.Builder()
                .setCaptureMode(ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY)
                .build()

            var prevSample: IntArray? = null
            var lastAnalyzeMs = 0L

            val analyzer = ImageAnalysis.Builder()
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                .build()

            analyzer.setAnalyzer(workerExecutor) { proxy ->
                val now = System.currentTimeMillis()
                if (now - lastAnalyzeMs >= 260L) {
                    lastAnalyzeMs = now
                    val (reading, sample) = DreamEngine.analyzeLuma(proxy.planes[0].buffer, prevSample)
                    prevSample = sample
                    ContextCompat.getMainExecutor(context).execute {
                        sceneReading = reading
                    }
                }
                proxy.close()
            }

            val selector = if (useFrontCamera) {
                CameraSelector.DEFAULT_FRONT_CAMERA
            } else {
                CameraSelector.DEFAULT_BACK_CAMERA
            }

            try {
                cameraProvider.unbindAll()
                cameraRef = cameraProvider.bindToLifecycle(
                    lifecycleOwner,
                    selector,
                    preview,
                    capture,
                    analyzer
                )
                imageCaptureRef = capture
            } catch (_: Exception) {
                Toast.makeText(context, "Could not start camera", Toast.LENGTH_SHORT).show()
            }
        }, ContextCompat.getMainExecutor(context))
    }

    // Autonomous "Mind Click" trigger when scene is calm & balanced
    LaunchedEffect(sceneReading, autoMindClick, isCapturing) {
        if (!autoMindClick || isCapturing) {
            steadyFrames = 0
            return@LaunchedEffect
        }
        val now = System.currentTimeMillis()
        if (sceneReading.isSteadyAndLit && (now - lastAutoShotMs) > 4500L) {
            steadyFrames += 1
            if (steadyFrames >= 6) {
                steadyFrames = 0
                lastAutoShotMs = now
                takeDreamPhoto()
            }
        } else {
            steadyFrames = 0
        }
    }

    DisposableEffect(Unit) {
        onDispose { workerExecutor.shutdown() }
    }

    Box(modifier = Modifier.fillMaxSize().background(Color.Black)) {
        // Live camera viewfinder with tap-to-focus
        AndroidView(
            factory = {
                previewView.apply {
                    setOnTouchListener { _, event ->
                        if (event.action == MotionEvent.ACTION_UP) {
                            val point = meteringPointFactory.createPoint(event.x, event.y)
                            val action = FocusMeteringAction.Builder(point).build()
                            cameraRef?.cameraControl?.startFocusAndMetering(action)
                        }
                        true
                    }
                }
            },
            modifier = Modifier.fillMaxSize()
        )

        // Subtle live warm dreamy tint + soft vignette overlay
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color(activeMood.previewTint))
                .background(
                    Brush.radialGradient(
                        colors = listOf(Color.Transparent, Color(0x551A1206)),
                        radius = 1350f
                    )
                )
        )

        // Warm shutter blink animation
        AnimatedVisibility(
            visible = showShutterFlash,
            enter = fadeIn(),
            exit = fadeOut()
        ) {
            Box(modifier = Modifier.fillMaxSize().background(Color(0xAAFFF3D1)))
        }

        // Top controls & Mind status badge
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(horizontal = 16.dp, vertical = 12.dp)
                .align(Alignment.TopCenter),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                SmallChip(
                    text = if (flashEnabled) "FLASH ON" else "FLASH OFF",
                    active = flashEnabled,
                    onClick = { flashEnabled = !flashEnabled }
                )
                SmallChip(
                    text = if (dateStampEnabled) "'26 DATE" else "NO DATE",
                    active = dateStampEnabled,
                    onClick = { dateStampEnabled = !dateStampEnabled }
                )
                SmallChip(
                    text = if (autoMindClick) "MIND CLICK ON" else "MIND CLICK",
                    active = autoMindClick,
                    onClick = {
                        autoMindClick = !autoMindClick
                        steadyFrames = 0
                    }
                )
            }

            Spacer(modifier = Modifier.height(10.dp))

            val mindStatus = when {
                isCapturing -> "Developing vintage film..."
                autoMindClick && steadyFrames >= 3 -> "Mind locked • Holding steady..."
                manualMood == null -> "MIND: ${sceneReading.thought}"
                else -> "LOCKED: ${activeMood.label}"
            }

            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(20.dp))
                    .background(Color(0x9914100A))
                    .border(1.dp, Color(0x66FFD56B), RoundedCornerShape(20.dp))
                    .padding(horizontal = 14.dp, vertical = 6.dp)
            ) {
                Text(
                    text = mindStatus,
                    color = Color(0xFFFFE399),
                    fontSize = 12.sp,
                    fontFamily = FontFamily.Monospace
                )
            }
        }

        // Bottom mood selector & shutter dock
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.BottomCenter)
                .background(
                    Brush.verticalGradient(
                        listOf(Color.Transparent, Color(0xCC0D0A06), Color(0xF20D0A06))
                    )
                )
                .navigationBarsPadding()
                .padding(bottom = 22.dp, top = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            // Mood pills (AUTO MIND + 4 dreamy yellow/vintage presets)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                SmallChip(
                    text = "AUTO MIND",
                    active = manualMood == null,
                    onClick = { manualMood = null }
                )
                DreamMood.entries.forEach { mood ->
                    SmallChip(
                        text = mood.label.uppercase(),
                        active = manualMood == mood,
                        onClick = { manualMood = mood }
                    )
                }
            }

            Spacer(modifier = Modifier.height(22.dp))

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 32.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "OFFLINE",
                    color = Color(0x88FFE399),
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace
                )

                // Retro gold-ring shutter button
                Box(
                    modifier = Modifier
                        .size(76.dp)
                        .clip(CircleShape)
                        .border(3.dp, Color(0xFFFFD670), CircleShape)
                        .padding(6.dp)
                        .clip(CircleShape)
                        .background(if (isCapturing) Color(0xFFFFA726) else Color(0xFFFFF2CC))
                        .clickable(enabled = !isCapturing) { takeDreamPhoto() }
                )

                SmallChip(
                    text = "FLIP",
                    active = false,
                    onClick = { useFrontCamera = !useFrontCamera }
                )
            }
        }
    }
}

@Composable
private fun SmallChip(
    text: String,
    active: Boolean,
    onClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(18.dp))
            .background(if (active) Color(0xFFFFCA58) else Color(0x8818130C))
            .border(
                width = 1.dp,
                color = if (active) Color(0xFFFFE59E) else Color(0x55FFFFFF),
                shape = RoundedCornerShape(18.dp)
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 7.dp)
    ) {
        Text(
            text = text,
            color = if (active) Color(0xFF1A1308) else Color(0xFFF5EBDC),
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            fontFamily = FontFamily.Monospace
        )
    }
}
