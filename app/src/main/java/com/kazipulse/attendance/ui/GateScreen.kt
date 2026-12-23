package com.kazipulse.attendance.ui

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Cameraswitch
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Face
import androidx.compose.material.icons.rounded.Flag
import androidx.compose.material.icons.rounded.HourglassTop
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Undo
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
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
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.kazipulse.attendance.core.AppUi
import com.kazipulse.attendance.core.LogOutcome
import com.kazipulse.attendance.core.Site
import com.kazipulse.attendance.core.TimeFmt
import com.kazipulse.attendance.data.AppRepository
import com.kazipulse.attendance.face.CameraFrames
import com.kazipulse.attendance.face.FaceEngine
import com.kazipulse.attendance.face.FaceMatcher
import com.kazipulse.attendance.face.MatchSession
import com.kazipulse.attendance.face.ScanDecision
import com.kazipulse.attendance.face.ScanFrame
import com.kazipulse.attendance.ui.theme.BarlowCondensed
import com.kazipulse.attendance.ui.theme.Kp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

private sealed class GateOverlay {
    data class Success(val eventId: String, val workerName: String, val type: String, val at: Long, val siteName: String) : GateOverlay()
    data class Blocked(val workerName: String, val openSiteName: String, val here: String) : GateOverlay()
    data class Cooldown(val workerName: String, val seconds: Int) : GateOverlay()
    data class Failure(val message: String) : GateOverlay()
}

@Composable
fun GateScreen(repo: AppRepository, ui: AppUi, onGoToSettings: () -> Unit) {
    val activeSites = ui.activeSites
    var siteId by rememberSaveable { mutableStateOf("") }
    val site: Site? = activeSites.firstOrNull { it.id == siteId } ?: activeSites.firstOrNull()
    LaunchedEffect(site?.id) {
        if (site != null && siteId != site.id) siteId = site.id
    }

    Column(Modifier.fillMaxSize()) {
        if (activeSites.size > 1) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp)
                    .padding(bottom = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                activeSites.forEach { s ->
                    val selected = s.id == site?.id
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .background(if (selected) Kp.Ink else Kp.Card)
                            .border(1.dp, if (selected) Kp.Ink else Kp.Border, RoundedCornerShape(50))
                            .clickable { siteId = s.id }
                            .padding(horizontal = 14.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            Icons.Rounded.Flag,
                            contentDescription = null,
                            tint = if (selected) Kp.HiVis else Kp.Muted,
                            modifier = Modifier.size(15.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            s.name,
                            style = MaterialTheme.typography.labelMedium,
                            color = if (selected) Kp.White else Kp.Ink,
                            maxLines = 1
                        )
                    }
                }
            }
        }

        val matcher = remember(ui.templates, ui.workers, site?.id) {
            if (site == null) FaceMatcher(emptyMap()) else MatchSession.buildMatcher(ui.templates, ui.workers, site.id)
        }
        val enrolledHere = ui.templates.count { (workerId, _) ->
            val w = ui.workers.firstOrNull { it.id == workerId }
            w != null && w.active && (w.siteIds.isEmpty() || site?.id in w.siteIds)
        }

        when {
            site == null -> EmptyState(
                icon = Icons.Rounded.Flag,
                title = "No active site yet",
                body = "Add a site before staff can clock in. An owner or admin can do this in Settings → Sites.",
                modifier = Modifier.fillMaxSize(),
                actionText = if (ui.role?.canManageSettings == true) "Open sites" else null,
                onAction = if (ui.role?.canManageSettings == true) onGoToSettings else null
            )
            matcher.isEmpty -> EmptyState(
                icon = Icons.Rounded.Face,
                title = "No faces enrolled here",
                body = if (enrolledHere == 0) "Enroll a person's face in People before opening this gate. At least one active person is needed for ${site.name}."
                else "There are enrolled people, but none are assigned to ${site.name}. Edit their sites in People, or pick another site above.",
                modifier = Modifier.fillMaxSize()
            )
            else -> ScannerBody(repo, ui, site, matcher)
        }
    }
}

@Composable
private fun ScannerBody(repo: AppRepository, ui: AppUi, site: Site, matcher: FaceMatcher) {
    val context = LocalContext.current
    var hasPermission by remember {
        mutableStateOf(ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED)
    }
    var askedOnce by rememberSaveable { mutableStateOf(false) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        hasPermission = granted
    }
    LaunchedEffect(Unit) {
        if (!hasPermission && !askedOnce) {
            askedOnce = true
            launcher.launch(Manifest.permission.CAMERA)
        }
    }

    if (!hasPermission) {
        PermissionCard(onAllow = { launcher.launch(Manifest.permission.CAMERA) })
        return
    }
    ScannerCamera(repo, ui, site, matcher)
}

@Composable
private fun PermissionCard(onAllow: () -> Unit) {
    Column(
        modifier = Modifier.fillMaxSize().padding(horizontal = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Box(Modifier.size(72.dp).clip(CircleShape).background(Kp.Ink), contentAlignment = Alignment.Center) {
            Icon(Icons.Rounded.Face, contentDescription = null, tint = Kp.HiVis, modifier = Modifier.size(34.dp))
        }
        Spacer(Modifier.height(16.dp))
        Text("Camera access is needed", style = MaterialTheme.typography.headlineSmall, color = Kp.Ink, textAlign = TextAlign.Center)
        Spacer(Modifier.height(8.dp))
        Text(
            "The gate camera checks faces on this phone. No photos are saved or uploaded — only a match result and a small numeric face signature for enrolled people.",
            style = MaterialTheme.typography.bodyMedium,
            color = Kp.Muted,
            textAlign = TextAlign.Center
        )
        Spacer(Modifier.height(18.dp))
        KpPrimaryButton(text = "Allow camera", onClick = onAllow, modifier = Modifier.fillMaxWidth())
    }
}

@Composable
private fun ScannerCamera(repo: AppRepository, ui: AppUi, site: Site, matcher: FaceMatcher) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val haptics = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()

    val engine = remember { FaceEngine(context) }
    var engineReady by remember { mutableStateOf(false) }
    var engineError by remember { mutableStateOf<String?>(null) }
    var lensFacing by rememberSaveable {
        mutableStateOf(if (ui.workspaceSettings.defaultCamera == "front") CameraSelector.LENS_FACING_FRONT else CameraSelector.LENS_FACING_BACK)
    }
    var cameraError by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(engine) {
        val result = withContext(Dispatchers.IO) { runCatching { engine.awaitReady() } }
        if (result.isSuccess) engineReady = true else {
            engineReady = false
            engineError = "The face scanner could not start on this phone. Close other camera apps and try again."
        }
    }

    val previewView = remember {
        PreviewView(context).apply {
            scaleType = PreviewView.ScaleType.FILL_CENTER
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
        }
    }
    val preview = remember { Preview.Builder().build() }

    val overlayFlow = remember { MutableStateFlow<GateOverlay?>(null) }
    val hintFlow = remember { MutableStateFlow("Starting camera…") }
    val overlay by overlayFlow.collectAsState()
    val hint by hintFlow.collectAsState()
    val pausedRef = remember { AtomicBoolean(true) }
    val readyRef = remember { AtomicBoolean(false) }
    val sessionRef = remember { AtomicReference<MatchSession?>(null) }
    val namesRef = remember { AtomicReference<Map<String, String>>(emptyMap()) }
    val siteRef = remember { AtomicReference(site) }

    val session = remember(matcher, ui.workspaceSettings.recognitionThreshold) {
        MatchSession(matcher, ui.workspaceSettings.recognitionThreshold)
    }
    SideEffect {
        sessionRef.set(session)
        namesRef.set(ui.workers.associate { it.id to it.name })
        siteRef.set(site)
    }

    fun dismissOverlay() {
        pausedRef.set(true)
        overlayFlow.value = null
        sessionRef.get()?.reset()
        hintFlow.value = "Line up your face inside the frame"
    }

    fun showOverlay(o: GateOverlay) {
        pausedRef.set(true)
        overlayFlow.value = o
    }

    val analysis = remember(engine) {
        val a = ImageAnalysis.Builder()
            .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
            .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
            .setResolutionSelector(
                ResolutionSelector.Builder()
                    .setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY)
                    .setResolutionStrategy(
                        ResolutionStrategy(
                            android.util.Size(640, 480),
                            ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER
                        )
                    )
                    .build()
            )
            .build()
        var noMatchStreak = 0
        fun setHint(text: String) {
            if (hintFlow.value != text) hintFlow.value = text
        }
        a.setAnalyzer(engine.executor) { image: ImageProxy ->
            try {
                if (pausedRef.get() || !readyRef.get()) return@setAnalyzer
                val activeSession = sessionRef.get() ?: return@setAnalyzer
                val activeSite = siteRef.get() ?: return@setAnalyzer
                val bitmap = CameraFrames.toUprightBitmap(image)
                if (bitmap == null) {
                    activeSession.onUnusableFrame()
                    return@setAnalyzer
                }
                try {
                    when (val frame = engine.analyze(bitmap)) {
                        is ScanFrame.Ready -> {
                            when (val decision = activeSession.onEmbedding(frame.embedding)) {
                                is ScanDecision.Log -> {
                                    noMatchStreak = 0
                                    when (val outcome = repo.logAttendance(decision.workerId, activeSite.id)) {
                                        is LogOutcome.Logged -> showOverlay(
                                            GateOverlay.Success(
                                                eventId = outcome.event.id,
                                                workerName = outcome.workerName,
                                                type = outcome.event.type,
                                                at = outcome.event.at,
                                                siteName = outcome.event.siteName
                                            )
                                        )
                                        is LogOutcome.Blocked -> showOverlay(
                                            GateOverlay.Blocked(outcome.workerName, outcome.openSiteName, activeSite.name)
                                        )
                                        is LogOutcome.Cooldown -> showOverlay(
                                            GateOverlay.Cooldown(outcome.workerName, outcome.secondsLeft)
                                        )
                                        null -> showOverlay(GateOverlay.Failure("That entry could not be recorded. Try again or tell a supervisor."))
                                    }
                                }
                                is ScanDecision.Confirm -> {
                                    noMatchStreak = 0
                                    val name = namesRef.get()?.get(decision.workerId).orEmpty()
                                    setHint(if (name.isBlank()) "Hold still — confirming…" else "Hold still, $name — confirming…")
                                }
                                ScanDecision.Ambiguous -> {
                                    noMatchStreak = 0
                                    setHint("Two enrolled people look similar. Ask a supervisor to check.")
                                }
                                ScanDecision.NoMatch -> {
                                    noMatchStreak++
                                    setHint(if (noMatchStreak < 4) "Hold still…" else "Not recognised yet. Hold steady or ask a supervisor to enroll you.")
                                }
                                ScanDecision.NoTemplates -> setHint("No faces are enrolled for this site yet.")
                            }
                        }
                        is ScanFrame.Rejected -> {
                            noMatchStreak = 0
                            activeSession.onUnusableFrame()
                            setHint(frame.hint)
                        }
                        is ScanFrame.NoFace -> {
                            noMatchStreak = 0
                            activeSession.onUnusableFrame()
                            setHint("Line up your face inside the frame")
                        }
                        is ScanFrame.Error -> {
                            noMatchStreak = 0
                            activeSession.onUnusableFrame()
                            setHint(frame.message)
                        }
                    }
                } finally {
                    bitmap.recycle()
                }
            } catch (e: Throwable) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                setHint("Scanner hiccup. Keep your face in the frame.")
            } finally {
                image.close()
            }
        }
        a
    }

    // Bind the camera whenever permission state / lens / engine changes.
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
                val selector = CameraSelector.Builder().requireLensFacing(lensFacing).build()
                preview.setSurfaceProvider(previewView.surfaceProvider)
                try {
                    p.bindToLifecycle(lifecycleOwner, selector, preview, analysis)
                    cameraError = null
                } catch (e: IllegalArgumentException) {
                    // Requested lens is not on this phone: fall back to the other one.
                    val other = if (lensFacing == CameraSelector.LENS_FACING_FRONT) CameraSelector.LENS_FACING_BACK else CameraSelector.LENS_FACING_FRONT
                    val fallback = CameraSelector.Builder().requireLensFacing(other).build()
                    p.bindToLifecycle(lifecycleOwner, fallback, preview, analysis)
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

    // Auto-dismiss overlays. Success stays a little longer so Undo is easy to tap.
    LaunchedEffect(overlay) {
        val current = overlay ?: return@LaunchedEffect
        if (ui.workspaceSettings.haptics) {
            when (current) {
                is GateOverlay.Success -> haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                is GateOverlay.Blocked -> haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                is GateOverlay.Cooldown -> haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                is GateOverlay.Failure -> haptics.performHapticFeedback(HapticFeedbackType.LongPress)
            }
        }
        val wait = when (current) {
            is GateOverlay.Success -> 3000L
            is GateOverlay.Blocked -> 3800L
            is GateOverlay.Cooldown -> 2600L
            is GateOverlay.Failure -> 3000L
        }
        delay(wait)
        if (overlayFlow.value === current) dismissOverlay()
    }

    // Scanning runs only when the engine and camera are ready and no overlay is showing.
    SideEffect {
        readyRef.set(engineReady && engineError == null)
        pausedRef.set(overlay != null || !(engineReady && engineError == null) || cameraError != null)
    }

    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .clip(RoundedCornerShape(28.dp))
                .background(Kp.Ink)
        ) {
            AndroidView(factory = { previewView }, modifier = Modifier.fillMaxSize())

            // Framing brackets
            Canvas(Modifier.fillMaxSize()) {
                val w = size.width
                val h = size.height
                val cw = w * 0.66f
                val ch = cw * 1.22f
                val left = (w - cw) / 2f
                val top = (h - ch) / 2f - h * 0.02f
                val len = cw * 0.16f
                val stroke = 5.dp.toPx()
                val color = if (overlay != null) Color.Transparent else Kp.HiVis
                fun corner(x: Float, y: Float, dx: Float, dy: Float) {
                    drawLine(color, Offset(x, y), Offset(x + dx, y), strokeWidth = stroke, cap = StrokeCap.Round)
                    drawLine(color, Offset(x, y), Offset(x, y + dy), strokeWidth = stroke, cap = StrokeCap.Round)
                }
                corner(left, top, len, len)
                corner(left + cw, top, -len, len)
                corner(left, top + ch, len, -len)
                corner(left + cw, top + ch, -len, -len)
            }

            // Top status
            Row(
                modifier = Modifier.align(Alignment.TopStart).padding(14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    modifier = Modifier.clip(RoundedCornerShape(50)).background(Color(0xCC15201C)).padding(horizontal = 12.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        Modifier.size(8.dp).clip(CircleShape).background(
                            when {
                                engineError != null || cameraError != null -> Kp.Flare
                                !engineReady -> Kp.MutedLight
                                else -> Kp.HiVis
                            }
                        )
                    )
                    Spacer(Modifier.width(7.dp))
                    Text(
                        site.name.uppercase(),
                        style = MaterialTheme.typography.labelMedium.copy(letterSpacing = 1.sp),
                        color = Kp.White,
                        maxLines = 1
                    )
                }
            }

            // Live hint
            if (overlay == null) {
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
                            !engineReady -> "Starting face scanner…"
                            else -> hint
                        },
                        style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                        color = Kp.White,
                        textAlign = TextAlign.Center,
                        maxLines = 2
                    )
                }
            }

            // Overlays
            val current = overlay
            if (current != null) {
                GateOverlayView(
                    overlay = current,
                    haptics = ui.workspaceSettings.haptics,
                    onUndo = { eventId ->
                        scope.launch {
                            repo.undoOrVoid(eventId)
                            dismissOverlay()
                        }
                    },
                    onDismiss = { dismissOverlay() }
                )
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth().padding(vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(14.dp))
                    .background(Kp.Card)
                    .border(1.dp, Kp.Border, RoundedCornerShape(14.dp))
                    .clickable {
                        lensFacing = if (lensFacing == CameraSelector.LENS_FACING_FRONT) CameraSelector.LENS_FACING_BACK else CameraSelector.LENS_FACING_FRONT
                    }
                    .padding(horizontal = 12.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(Icons.Rounded.Cameraswitch, contentDescription = null, tint = Kp.Ink, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(
                    if (lensFacing == CameraSelector.LENS_FACING_FRONT) "Front camera" else "Back camera",
                    style = MaterialTheme.typography.labelMedium,
                    color = Kp.Ink
                )
            }
            Spacer(Modifier.width(10.dp))
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                Icon(Icons.Rounded.Lock, contentDescription = null, tint = Kp.Muted, modifier = Modifier.size(13.dp))
                Spacer(Modifier.width(5.dp))
                Text(
                    "Faces are checked on this phone. No photos are saved.",
                    style = MaterialTheme.typography.bodySmall,
                    color = Kp.Muted,
                    maxLines = 2
                )
            }
        }
    }
}

@Composable
private fun GateOverlayView(
    overlay: GateOverlay,
    haptics: Boolean,
    onUndo: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val isSuccess = overlay is GateOverlay.Success
    val bg = if (isSuccess) Kp.Ink else Kp.Ink
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(bg.copy(alpha = 0.94f))
            .clickable(enabled = !isSuccess) { onDismiss() },
        contentAlignment = Alignment.Center
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            when (overlay) {
                is GateOverlay.Success -> {
                    Box(
                        Modifier.size(78.dp).clip(CircleShape).background(Kp.HiVis),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(Icons.Rounded.CheckCircle, contentDescription = null, tint = Kp.Ink, modifier = Modifier.size(46.dp))
                    }
                    Spacer(Modifier.height(18.dp))
                    Text(
                        if (overlay.type == "IN") "CLOCKED IN" else "CLOCKED OUT",
                        style = MaterialTheme.typography.displaySmall.copy(
                            fontFamily = BarlowCondensed,
                            fontWeight = FontWeight.ExtraBold,
                            color = Kp.HiVis,
                            letterSpacing = 0.8.sp
                        ),
                        textAlign = TextAlign.Center
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        overlay.workerName,
                        style = MaterialTheme.typography.headlineMedium,
                        color = Kp.White,
                        textAlign = TextAlign.Center
                    )
                    Spacer(Modifier.height(10.dp))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center
                    ) {
                        Text(
                            TimeFmt.time(overlay.at),
                            style = MaterialTheme.typography.titleMedium.copy(fontFamily = BarlowCondensed, fontWeight = FontWeight.Bold, fontSize = 22.sp),
                            color = Kp.HiVis
                        )
                        Spacer(Modifier.width(8.dp))
                        Text("·", color = Kp.MutedLight)
                        Spacer(Modifier.width(8.dp))
                        Text(overlay.siteName, style = MaterialTheme.typography.bodyLarge, color = Kp.White, maxLines = 1)
                    }
                    Spacer(Modifier.height(26.dp))
                    KpSecondaryButton(
                        text = "Undo",
                        onClick = { onUndo(overlay.eventId) },
                        icon = Icons.Rounded.Undo,
                        contentColor = Kp.White,
                        borderColor = Kp.White,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(Modifier.height(10.dp))
                    Text(
                        "Continues automatically · tap to scan the next person",
                        style = MaterialTheme.typography.bodySmall,
                        color = Kp.MutedLight,
                        textAlign = TextAlign.Center
                    )
                }
                is GateOverlay.Blocked -> {
                    OverlayBadge(icon = Icons.Rounded.WarningAmber, tint = Kp.Flare)
                    Spacer(Modifier.height(16.dp))
                    Text(
                        "STILL CLOCKED IN",
                        style = MaterialTheme.typography.displaySmall.copy(fontFamily = BarlowCondensed, fontWeight = FontWeight.ExtraBold, color = Kp.Flare, letterSpacing = 0.8.sp),
                        textAlign = TextAlign.Center
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(overlay.workerName, style = MaterialTheme.typography.headlineMedium, color = Kp.White, textAlign = TextAlign.Center)
                    Spacer(Modifier.height(10.dp))
                    Text(
                        "${overlay.workerName.split(" ").firstOrNull().orEmpty()} is clocked in at ${overlay.openSiteName}. Clock out there before starting at ${overlay.here}.",
                        style = MaterialTheme.typography.bodyLarge,
                        color = Kp.MutedLight,
                        textAlign = TextAlign.Center
                    )
                }
                is GateOverlay.Cooldown -> {
                    OverlayBadge(icon = Icons.Rounded.HourglassTop, tint = Kp.HiVis)
                    Spacer(Modifier.height(16.dp))
                    Text(overlay.workerName, style = MaterialTheme.typography.headlineMedium, color = Kp.White, textAlign = TextAlign.Center)
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "Just logged. Step aside for ${overlay.seconds}s before scanning again.",
                        style = MaterialTheme.typography.bodyLarge,
                        color = Kp.MutedLight,
                        textAlign = TextAlign.Center
                    )
                }
                is GateOverlay.Failure -> {
                    OverlayBadge(icon = Icons.Rounded.Close, tint = Kp.Flare)
                    Spacer(Modifier.height(16.dp))
                    Text("NOT LOGGED", style = MaterialTheme.typography.displaySmall.copy(fontFamily = BarlowCondensed, fontWeight = FontWeight.ExtraBold, color = Kp.Flare), textAlign = TextAlign.Center)
                    Spacer(Modifier.height(8.dp))
                    Text(overlay.message, style = MaterialTheme.typography.bodyLarge, color = Kp.White, textAlign = TextAlign.Center)
                }
            }
        }
    }
}

@Composable
private fun OverlayBadge(icon: androidx.compose.ui.graphics.vector.ImageVector, tint: Color) {
    Box(Modifier.size(72.dp).clip(CircleShape).background(tint.copy(alpha = 0.16f)), contentAlignment = Alignment.Center) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(38.dp))
    }
}
