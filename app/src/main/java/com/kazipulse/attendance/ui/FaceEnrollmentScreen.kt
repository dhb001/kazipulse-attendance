package com.kazipulse.attendance.ui

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Cameraswitch
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Face
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.kazipulse.attendance.core.TimeFmt
import com.kazipulse.attendance.core.VectorCodec
import com.kazipulse.attendance.core.Worker
import com.kazipulse.attendance.data.AppRepository
import com.kazipulse.attendance.face.CameraFrames
import com.kazipulse.attendance.face.EnrollmentSession
import com.kazipulse.attendance.face.FaceEngine
import com.kazipulse.attendance.face.ScanFrame
import com.kazipulse.attendance.ui.theme.BarlowCondensed
import com.kazipulse.attendance.ui.theme.Kp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

@Composable
fun FaceEnrollmentScreen(repo: AppRepository, ui: com.kazipulse.attendance.core.AppUi, workerId: String, onDone: () -> Unit) {
    val worker = ui.workers.firstOrNull { it.id == workerId }
    if (worker == null) {
        LaunchedEffect(Unit) { onDone() }
        return
    }
    var step by rememberSaveable(workerId) { mutableStateOf("intro") }
    var consent by rememberSaveable(workerId) { mutableStateOf(worker.consentAt.isNotBlank()) }
    var error by remember { mutableStateOf<String?>(null) }

    BackHandler {
        if (step == "capture") step = "intro" else onDone()
    }

    Column(Modifier.fillMaxSize().background(Kp.Concrete)) {
        KpTopBar(
            title = "Enroll face",
            subtitle = "${worker.name}${if (worker.trade.isNotBlank()) " · ${worker.trade}" else ""}",
            onBack = { if (step == "capture") step = "intro" else onDone() }
        )
        if (step == "intro") {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp)
                    .padding(bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                KpCard {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Avatar(worker.name, size = 52.dp)
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(worker.name, style = MaterialTheme.typography.titleLarge, color = Kp.Ink)
                            Text(
                                if (ui.templates.containsKey(workerId)) "Re-enrolling replaces the saved face for this person." else "Not enrolled yet",
                                style = MaterialTheme.typography.bodySmall,
                                color = Kp.Muted
                            )
                        }
                    }
                }
                KpCard {
                    SectionLabel("HOW IT WORKS")
                    Spacer(Modifier.height(10.dp))
                    StepLine(1, "Hold the phone at the person's eye level, about an arm's length away.")
                    StepLine(2, "Good light on the face. No cap brim or hand covering the face.")
                    StepLine(3, "We capture 3 quick looks. The app checks they match the same person.")
                    Spacer(Modifier.height(4.dp))
                    Row(verticalAlignment = Alignment.Top, modifier = Modifier.padding(top = 6.dp)) {
                        Icon(Icons.Rounded.Lock, contentDescription = null, tint = Kp.Muted, modifier = Modifier.size(15.dp).padding(top = 2.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(
                            "Photos are never saved or uploaded. Each look becomes a numeric face signature (a list of numbers) stored on this phone and in your private Master sheet so other phones can verify the gate. The public sheet never gets it.",
                            style = MaterialTheme.typography.bodySmall,
                            color = Kp.Muted
                        )
                    }
                }
                KpCard(color = Kp.Card) {
                    SectionLabel("CONSENT")
                    Spacer(Modifier.height(6.dp))
                    if (worker.consentAt.isNotBlank()) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Rounded.CheckCircle, contentDescription = null, tint = Kp.Ink, modifier = Modifier.size(20.dp))
                            Spacer(Modifier.width(8.dp))
                            Text(
                                "Consent recorded on ${isoDateLabel(worker.consentAt)}.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = Kp.Ink
                            )
                        }
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "Re-enrolling only needs a fresh capture. The original consent date is kept.",
                            style = MaterialTheme.typography.bodySmall,
                            color = Kp.Muted
                        )
                    } else {
                        CheckRow(checked = consent, onCheckedChange = { consent = it }) {
                            Text(
                                "${worker.name} agrees to have their face used to clock in and out on this phone. They know they can ask for it to be removed at any time.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = Kp.Ink
                            )
                        }
                    }
                }
                if (error != null) {
                    Text(error!!, style = MaterialTheme.typography.bodyMedium, color = Kp.FlareDeep)
                }
                KpPrimaryButton(
                    text = "Start face capture",
                    onClick = { step = "capture" },
                    enabled = consent,
                    icon = Icons.Rounded.Face,
                    modifier = Modifier.fillMaxWidth()
                )
                if (!consent && worker.consentAt.isBlank()) {
                    Text(
                        "Tick the consent box to continue.",
                        style = MaterialTheme.typography.bodySmall,
                        color = Kp.Muted,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        } else {
            EnrollmentCapture(
                repo = repo,
                worker = worker,
                consentChecked = consent,
                onBack = { step = "intro" },
                onSaved = onDone
            )
        }
    }
}

@Composable
private fun StepLine(number: Int, text: String) {
    Row(modifier = Modifier.padding(vertical = 4.dp), verticalAlignment = Alignment.Top) {
        Box(Modifier.size(22.dp).clip(CircleShape).background(Kp.HiVis), contentAlignment = Alignment.Center) {
            Text(
                number.toString(),
                style = MaterialTheme.typography.labelMedium.copy(fontFamily = BarlowCondensed, fontWeight = FontWeight.ExtraBold, fontSize = 14.sp),
                color = Kp.Ink
            )
        }
        Spacer(Modifier.width(10.dp))
        Text(text, style = MaterialTheme.typography.bodyMedium, color = Kp.Ink, modifier = Modifier.weight(1f))
    }
}

@Composable
private fun EnrollmentCapture(
    repo: AppRepository,
    worker: Worker,
    consentChecked: Boolean,
    onBack: () -> Unit,
    onSaved: () -> Unit
) {
    val context = LocalContext.current
    var hasPermission by remember {
        mutableStateOf(ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED)
    }
    var askedOnce by rememberSaveable { mutableStateOf(false) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted -> hasPermission = granted }
    LaunchedEffect(Unit) {
        if (!hasPermission && !askedOnce) {
            askedOnce = true
            launcher.launch(Manifest.permission.CAMERA)
        }
    }
    if (!hasPermission) {
        Column(
            modifier = Modifier.fillMaxSize().padding(horizontal = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Text("Camera access is needed", style = MaterialTheme.typography.headlineSmall, color = Kp.Ink)
            Spacer(Modifier.height(8.dp))
            Text(
                "Face enrollment uses the camera to look at the person 3 times. Nothing is saved as a photo.",
                style = MaterialTheme.typography.bodyMedium,
                color = Kp.Muted,
                textAlign = TextAlign.Center
            )
            Spacer(Modifier.height(16.dp))
            KpPrimaryButton(text = "Allow camera", onClick = { launcher.launch(Manifest.permission.CAMERA) }, modifier = Modifier.fillMaxWidth())
            Spacer(Modifier.height(8.dp))
            TextButton(onClick = onBack) { Text("Back", color = Kp.Muted) }
        }
        return
    }
    EnrollmentCamera(repo, worker, consentChecked, onBack, onSaved)
}

@Composable
private fun EnrollmentCamera(
    repo: AppRepository,
    worker: Worker,
    consentChecked: Boolean,
    onBack: () -> Unit,
    onSaved: () -> Unit
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()

    val engine = remember { FaceEngine(context) }
    var ready by remember { mutableStateOf(false) }
    var engineError by remember { mutableStateOf<String?>(null) }
    var cameraError by remember { mutableStateOf<String?>(null) }
    var lensFacing by rememberSaveable { mutableStateOf(CameraSelector.LENS_FACING_BACK) }

    LaunchedEffect(engine) {
        val result = withContext(Dispatchers.IO) { runCatching { engine.awaitReady() } }
        if (result.isSuccess) ready = true else engineError = "The face engine could not start on this phone. Close other camera apps and try again."
    }

    val session = remember(worker.id) { EnrollmentSession(requiredSamples = 3, minPairwiseCosine = 0.45) }
    val sessionRef = remember { AtomicReference(session) }
    val pausedRef = remember { AtomicBoolean(true) }
    val capturedFlow = remember { MutableStateFlow(0) }
    val hintFlow = remember { MutableStateFlow("Line up the person's face inside the frame") }
    val captured by capturedFlow.collectAsState()
    val hint by hintFlow.collectAsState()
    var vectors by remember { mutableStateOf<List<FloatArray>>(emptyList()) }
    var saving by remember { mutableStateOf(false) }
    var saveError by remember { mutableStateOf<String?>(null) }
    val reviewing = captured >= 3

    val previewView = remember {
        PreviewView(context).apply {
            scaleType = PreviewView.ScaleType.FILL_CENTER
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
        }
    }
    val preview = remember { Preview.Builder().build() }

    fun setHint(text: String) {
        if (hintFlow.value != text) hintFlow.value = text
    }

    val analysis = remember(engine) {
        val a = ImageAnalysis.Builder()
            .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
            .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
            .setResolutionSelector(
                ResolutionSelector.Builder()
                    .setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY)
                    .setResolutionStrategy(ResolutionStrategy(android.util.Size(640, 480), ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER))
                    .build()
            )
            .build()
        var streak = 0
        a.setAnalyzer(engine.executor) { image: ImageProxy ->
            try {
                if (pausedRef.get() || capturedFlow.value >= 3) return@setAnalyzer
                val bitmap: Bitmap = CameraFrames.toUprightBitmap(image) ?: return@setAnalyzer
                try {
                    when (val frame = engine.analyze(bitmap)) {
                        is ScanFrame.Ready -> {
                            when (val result = sessionRef.get().add(frame.embedding)) {
                                is EnrollmentSession.AddResult.Added -> {
                                    streak = 0
                                    if (result.count == 1) {
                                        setHint("Good. Sample 1 captured — look straight again")
                                    } else {
                                        setHint("Sample ${result.count} captured — one more")
                                    }
                                    pausedRef.set(true)
                                    capturedFlow.value = result.count
                                }
                                is EnrollmentSession.AddResult.Inconsistent -> {
                                    streak++
                                    setHint("That look didn't match the earlier ones. Same person, facing the camera, steady light.")
                                    if (streak == 4) {
                                        // Give the operator a clear way out if the first sample was the bad one.
                                        setHint("Still not matching. Tap \"Restart samples\" below and start again.")
                                    }
                                }
                                EnrollmentSession.AddResult.Complete -> pausedRef.set(true)
                            }
                        }
                        is ScanFrame.Rejected -> setHint(frame.hint)
                        is ScanFrame.NoFace -> setHint("Line up the person's face inside the frame")
                        is ScanFrame.Error -> setHint(frame.message)
                    }
                } finally {
                    bitmap.recycle()
                }
            } catch (e: Throwable) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                setHint("Scanner hiccup. Hold steady.")
            } finally {
                image.close()
            }
        }
        a
    }

    // Resume scanning between samples and after a restart.
    LaunchedEffect(captured, ready, cameraError, engineError) {
        if (captured in 1..2) {
            delay(700)
        }
        val vectorsNow = if (captured >= 3) {
            val copy = sessionRef.get().vectors()
            vectors = copy
            copy
        } else null
        if (captured >= 3) {
            pausedRef.set(true)
        } else {
            pausedRef.set(!(ready && cameraError == null && engineError == null))
        }
        if (vectorsNow != null) setHint("All 3 samples captured")
    }

    SideEffect {
        if (!ready || cameraError != null || engineError != null) pausedRef.set(true)
    }

    DisposableEffect(engine, lensFacing) {
        var provider: ProcessCameraProvider? = null
        var active = true
        val future = ProcessCameraProvider.getInstance(context)
        val executor = ContextCompat.getMainExecutor(context)
        future.addListener({
            if (!active) return@addListener
            try {
                val p = future.get()
                provider = p
                p.unbindAll()
                preview.setSurfaceProvider(previewView.surfaceProvider)
                val selector = CameraSelector.Builder().requireLensFacing(lensFacing).build()
                try {
                    p.bindToLifecycle(lifecycleOwner, selector, preview, analysis)
                    cameraError = null
                } catch (e: IllegalArgumentException) {
                    val other = if (lensFacing == CameraSelector.LENS_FACING_FRONT) CameraSelector.LENS_FACING_BACK else CameraSelector.LENS_FACING_FRONT
                    p.bindToLifecycle(lifecycleOwner, CameraSelector.Builder().requireLensFacing(other).build(), preview, analysis)
                    lensFacing = other
                    cameraError = null
                }
            } catch (e: Exception) {
                cameraError = "Camera could not start. Close other apps using the camera and try again."
            }
        }, executor)
        onDispose {
            active = false
            pausedRef.set(true)
            runCatching { preview.setSurfaceProvider(null) }
            // Keep the analyzer attached: flipping the lens rebinds the same analysis case, and
            // clearing it here would leave the preview live but no frames scanned. The analyzer is
            // cleared once, when the engine itself is disposed below.
            runCatching { provider?.unbindAll() }
        }
    }

    DisposableEffect(engine) {
        onDispose {
            pausedRef.set(true)
            runCatching { analysis.clearAnalyzer() }
            engine.close()
        }
    }

    Column(Modifier.fillMaxSize().imePadding()) {
        // Progress row
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            repeat(3) { index ->
                val done = index < captured
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(12.dp))
                        .background(if (done) Kp.HiVis else Kp.Card)
                        .border(1.dp, if (done) Kp.HiVis else Kp.Border, RoundedCornerShape(12.dp))
                        .padding(vertical = 8.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        if (done) Icons.Rounded.Check else Icons.Rounded.Face,
                        contentDescription = null,
                        tint = if (done) Kp.Ink else Kp.Muted,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(5.dp))
                    Text(
                        "Sample ${index + 1}",
                        style = MaterialTheme.typography.labelMedium,
                        color = if (done) Kp.Ink else Kp.Muted
                    )
                }
                if (index < 2) Spacer(Modifier.width(8.dp))
            }
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .padding(horizontal = 16.dp)
                .clip(RoundedCornerShape(28.dp))
                .background(Kp.Ink)
        ) {
            AndroidView(factory = { previewView }, modifier = Modifier.fillMaxSize())

            if (!reviewing) {
                Canvas(Modifier.fillMaxSize()) {
                    val w = size.width
                    val h = size.height
                    val cw = w * 0.66f
                    val ch = cw * 1.22f
                    val left = (w - cw) / 2f
                    val top = (h - ch) / 2f - h * 0.02f
                    val len = cw * 0.16f
                    val stroke = 5.dp.toPx()
                    // Draw a rough oval guide plus corner brackets.
                    drawOval(
                        color = Kp.HiVis.copy(alpha = 0.55f),
                        topLeft = Offset(left + cw * 0.08f, top + ch * 0.06f),
                        size = androidx.compose.ui.geometry.Size(cw * 0.84f, ch * 0.88f),
                        style = androidx.compose.ui.graphics.drawscope.Stroke(width = 2.5.dp.toPx())
                    )
                    fun corner(x: Float, y: Float, dx: Float, dy: Float) {
                        drawLine(Kp.HiVis, Offset(x, y), Offset(x + dx, y), strokeWidth = stroke, cap = StrokeCap.Round)
                        drawLine(Kp.HiVis, Offset(x, y), Offset(x, y + dy), strokeWidth = stroke, cap = StrokeCap.Round)
                    }
                    corner(left, top, len, len)
                    corner(left + cw, top, -len, len)
                    corner(left, top + ch, len, -len)
                    corner(left + cw, top + ch, -len, -len)
                }
            }

            if (!reviewing) {
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(16.dp)
                        .clip(RoundedCornerShape(50))
                        .background(Color(0xCC15201C))
                        .padding(horizontal = 16.dp, vertical = 10.dp)
                ) {
                    Text(
                        when {
                            engineError != null -> engineError!!
                            cameraError != null -> cameraError!!
                            !ready -> "Starting face engine…"
                            else -> hint
                        },
                        style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                        color = Kp.White,
                        textAlign = TextAlign.Center,
                        maxLines = 3
                    )
                }
            }

            if (reviewing) {
                Box(
                    modifier = Modifier.fillMaxSize().background(Kp.Ink.copy(alpha = 0.95f)),
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Box(Modifier.size(72.dp).clip(CircleShape).background(Kp.HiVis), contentAlignment = Alignment.Center) {
                            Icon(Icons.Rounded.CheckCircle, contentDescription = null, tint = Kp.Ink, modifier = Modifier.size(42.dp))
                        }
                        Spacer(Modifier.height(16.dp))
                        Text(
                            "3 SAMPLES CAPTURED",
                            style = MaterialTheme.typography.headlineMedium.copy(
                                fontFamily = BarlowCondensed,
                                fontWeight = FontWeight.ExtraBold,
                                letterSpacing = 0.8.sp,
                                color = Kp.HiVis
                            )
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(
                            "All three looks matched each other, so they are very likely the same person. Save to make ${worker.name.split(" ").first()} face-ready at the gate.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = Kp.MutedLight,
                            textAlign = TextAlign.Center
                        )
                        if (saveError != null) {
                            Spacer(Modifier.height(12.dp))
                            Text(saveError!!, style = MaterialTheme.typography.bodyMedium, color = Kp.Flare, textAlign = TextAlign.Center)
                        }
                        Spacer(Modifier.height(22.dp))
                        KpPrimaryButton(
                            text = if (saving) "Saving…" else "Save face",
                            onClick = {
                                if (saving) return@KpPrimaryButton
                                saving = true
                                saveError = null
                                val encoded = vectors.map { VectorCodec.encode(it) }
                                scope.launch {
                                    val err = withContext(Dispatchers.IO) {
                                        repo.saveTemplate(worker.id, encoded, consentChecked)
                                    }
                                    saving = false
                                    if (err != null) saveError = err else onSaved()
                                }
                            },
                            enabled = !saving && vectors.size == 3,
                            loading = saving,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Spacer(Modifier.height(10.dp))
                        KpSecondaryButton(
                            text = "Retake samples",
                            onClick = {
                                if (saving) return@KpSecondaryButton
                                saveError = null
                                vectors = emptyList()
                                capturedFlow.value = 0
                                sessionRef.get().reset()
                                setHint("Line up the person's face inside the frame")
                            },
                            contentColor = Kp.White,
                            borderColor = Kp.White,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(14.dp))
                    .background(Kp.Card)
                    .border(1.dp, Kp.Border, RoundedCornerShape(14.dp))
                    .clickable(enabled = captured < 3) {
                        lensFacing = if (lensFacing == CameraSelector.LENS_FACING_FRONT) CameraSelector.LENS_FACING_BACK else CameraSelector.LENS_FACING_FRONT
                    }
                    .padding(horizontal = 12.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(Icons.Rounded.Cameraswitch, contentDescription = null, tint = Kp.Ink, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(if (lensFacing == CameraSelector.LENS_FACING_FRONT) "Front camera" else "Back camera", style = MaterialTheme.typography.labelMedium, color = Kp.Ink)
            }
            Spacer(Modifier.weight(1f))
            if (!reviewing && captured > 0) {
                TextButton(onClick = {
                    vectors = emptyList()
                    capturedFlow.value = 0
                    sessionRef.get().reset()
                    setHint("Line up the person's face inside the frame")
                }) {
                    Icon(Icons.Rounded.Close, contentDescription = null, tint = Kp.Muted, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Restart samples", style = MaterialTheme.typography.labelMedium, color = Kp.Muted)
                }
            } else {
                Text(
                    "Photos are never stored",
                    style = MaterialTheme.typography.bodySmall,
                    color = Kp.Muted
                )
            }
        }
    }
}
