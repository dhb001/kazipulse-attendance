package com.kazipulse.attendance.ui

import android.app.Activity
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Face
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Payments
import androidx.compose.material.icons.rounded.People
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import androidx.core.view.WindowCompat
import com.kazipulse.attendance.core.AppUi
import com.kazipulse.attendance.core.TimeFmt
import com.kazipulse.attendance.data.AppRepository
import com.kazipulse.attendance.ui.theme.KaziPulseTheme
import com.kazipulse.attendance.ui.theme.Kp
import kotlinx.coroutines.delay
import java.time.LocalDate

@Composable
fun AppRoot(repo: AppRepository) {
    val ui by repo.ui.collectAsState()
    val view = LocalView.current
    val onMain = ui.initialized && !ui.locked && ui.currentUser != null && !(ui.accounts.isEmpty() && ui.currentUser == null)

    // Dark screens (splash, welcome, lock) use light system-bar icons; the light workspace uses dark icons.
    SideEffect {
        val activity = view.context as? Activity ?: return@SideEffect
        val controller = WindowCompat.getInsetsController(activity.window, view)
        controller.isAppearanceLightStatusBars = onMain
        controller.isAppearanceLightNavigationBars = onMain
    }

    KaziPulseTheme {
        Surface(modifier = Modifier.fillMaxSize(), color = Kp.Concrete) {
            when {
                !ui.initialized -> SplashScreen()
                ui.accounts.isEmpty() && ui.currentUser == null -> AuthFlow(repo, ui)
                ui.locked -> LockScreen(repo, ui)
                else -> MainShell(repo, ui)
            }
        }
    }
}

private data class Tab(val label: String, val icon: ImageVector)

private val TABS = listOf(
    Tab("Gate", Icons.Rounded.Face),
    Tab("People", Icons.Rounded.People),
    Tab("Payroll", Icons.Rounded.Payments),
    Tab("Activity", Icons.Rounded.History),
    Tab("Settings", Icons.Rounded.Settings)
)

@Composable
fun MainShell(repo: AppRepository, ui: AppUi) {
    var tab by rememberSaveable { mutableStateOf(0) }
    var settingsRequest by rememberSaveable { mutableStateOf<String?>(null) }

    BackHandler(enabled = tab != 0) { tab = 0 }

    Box(Modifier.fillMaxSize().background(Kp.Concrete)) {
        Scaffold(
            containerColor = Kp.Concrete,
            contentWindowInsets = WindowInsets(0, 0, 0, 0),
            bottomBar = { KpBottomBar(tab) { tab = it } }
        ) { inner ->
            Column(Modifier.fillMaxSize().padding(bottom = inner.calculateBottomPadding())) {
                TabHeader(repo, ui, tab, onAvatarClick = { tab = 4 })
                Box(Modifier.fillMaxWidth().weight(1f)) {
                    when (tab) {
                        0 -> GateScreen(repo, ui, onGoToSettings = { tab = 4 })
                        1 -> PeopleScreen(repo, ui)
                        2 -> PayrollScreen(repo, ui, onGoToSettings = {
                            settingsRequest = "payroll"
                            tab = 4
                        })
                        3 -> ActivityScreen(repo, ui)
                        else -> SettingsScreen(
                            repo = repo,
                            ui = ui,
                            initialSub = settingsRequest,
                            onSubConsumed = { settingsRequest = null }
                        )
                    }
                }
            }
        }

        // Toast-style messages floating at the top.
        val message = ui.message
        LaunchedEffect(message?.id) {
            val m = message ?: return@LaunchedEffect
            delay(4500)
            repo.dismissMessage(m.id)
        }
        AnimatedVisibility(
            visible = message != null,
            enter = fadeIn() + slideInVertically { -it / 2 },
            exit = fadeOut() + slideOutVertically { -it / 2 },
            modifier = Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(horizontal = 14.dp, vertical = 8.dp).zIndex(5f)
        ) {
            val m = message
            if (m != null) {
                MessageBar(message = m, onDismiss = { repo.dismissMessage(m.id) })
            }
        }
    }
}

@Composable
private fun TabHeader(repo: AppRepository, ui: AppUi, tab: Int, onAvatarClick: () -> Unit) {
    val user = ui.currentUser
    Row(
        modifier = Modifier.fillMaxWidth().statusBarsPadding().padding(start = 16.dp, end = 12.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                (ui.org?.name ?: ui.workspaceSettings.companyName).uppercase(),
                style = MaterialTheme.typography.labelSmall.copy(letterSpacing = 1.3.sp),
                color = Kp.Muted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                TABS.getOrNull(tab)?.label ?: "Gate",
                style = MaterialTheme.typography.headlineLarge,
                color = Kp.Ink,
                maxLines = 1
            )
        }
        SyncPill(ui.syncState, onClick = { repo.requestSyncNow() })
        Spacer(Modifier.width(8.dp))
        if (user != null) {
            Avatar(
                name = user.name,
                size = 38.dp,
                background = Kp.Ink,
                foreground = Kp.HiVis,
                modifier = Modifier.clip(RoundedCornerShape(50)).clickable(onClick = onAvatarClick)
            )
        }
    }
}

@Composable
private fun KpBottomBar(selected: Int, onSelect: (Int) -> Unit) {
    Surface(color = Kp.Card, shadowElevation = 0.dp) {
        Column(Modifier.fillMaxWidth().imePadding()) {
            Box(Modifier.fillMaxWidth().height(1.dp).background(Kp.Border))
            Row(
                modifier = Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 6.dp, vertical = 7.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                TABS.forEachIndexed { index, item ->
                    val active = index == selected
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(16.dp))
                            .clickable { onSelect(index) }
                            .padding(vertical = 3.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(12.dp))
                                .background(if (active) Kp.HiVis else Color.Transparent)
                                .padding(horizontal = 16.dp, vertical = 5.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                item.icon,
                                contentDescription = item.label,
                                tint = if (active) Kp.Ink else Kp.Muted,
                                modifier = Modifier.size(22.dp)
                            )
                        }
                        Spacer(Modifier.height(2.dp))
                        Text(
                            item.label,
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontWeight = if (active) FontWeight.Bold else FontWeight.SemiBold,
                                fontSize = 11.sp
                            ),
                            color = if (active) Kp.Ink else Kp.Muted,
                            maxLines = 1
                        )
                    }
                }
            }
        }
    }
}

// Kept for callers that want a formatted "today" label in headers.
@Suppress("unused")
private fun todayLabel(): String = TimeFmt.fullDayLabel(LocalDate.now())
