package com.kazipulse.attendance.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Group
import androidx.compose.material.icons.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Payments
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kazipulse.attendance.core.AppUi
import com.kazipulse.attendance.core.MessageKind
import com.kazipulse.attendance.core.PayrollSettings
import com.kazipulse.attendance.core.Role
import com.kazipulse.attendance.core.TeamUser
import com.kazipulse.attendance.core.formatDuration
import com.kazipulse.attendance.data.AppRepository
import com.kazipulse.attendance.ui.theme.BarlowCondensed
import com.kazipulse.attendance.ui.theme.Kp
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

// ----------------------------------------------------------------------- Payroll settings

@Composable
fun PayrollSettingsScreen(repo: AppRepository, ui: AppUi, onBack: () -> Unit) {
    if (ui.role != Role.OWNER) {
        EmptyState(
            icon = Icons.Rounded.Payments,
            title = "Owner only",
            body = "Payroll rules can only be changed by the owner.",
            modifier = Modifier.fillMaxSize(),
            actionText = "Go back",
            onAction = onBack
        )
        return
    }
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val settings = ui.payrollSettings ?: PayrollSettings()
    var enabled by rememberSaveable { mutableStateOf(settings.payrollEnabled) }
    var minutes by rememberSaveable { mutableStateOf(settings.standardDailyMinutes) }
    var multiplier by rememberSaveable { mutableStateOf(settings.overtimeMultiplier) }
    val currency = ui.workspaceSettings.currency
    val sheet = ui.org?.payrollSheetUrl.orEmpty()

    BackHandler(onBack = onBack)

    Column(Modifier.fillMaxSize().background(Kp.Concrete)) {
        KpTopBar(title = "Payroll settings", subtitle = "Owner only · saved to the workspace", onBack = onBack)
        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            KpCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Calculate weekly pay", style = MaterialTheme.typography.titleMedium, color = Kp.Ink)
                        Text(
                            "When off, payroll endpoints return nothing and the Payroll tab shows a notice. Attendance and the public sheet keep working.",
                            style = MaterialTheme.typography.bodySmall,
                            color = Kp.Muted
                        )
                    }
                    Spacer(Modifier.width(10.dp))
                    KpSwitch(checked = enabled, onCheckedChange = { enabled = it })
                }
            }

            KpCard {
                SectionLabel("STANDARD DAY")
                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    StepperButton("−", enabled = minutes > 60) { minutes = (minutes - 30).coerceAtLeast(60) }
                    Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            formatDuration(minutes),
                            style = MaterialTheme.typography.displaySmall.copy(fontFamily = BarlowCondensed, fontWeight = FontWeight.ExtraBold, fontSize = 38.sp),
                            color = Kp.Ink
                        )
                        Text("paid at the daily rate", style = MaterialTheme.typography.bodySmall, color = Kp.Muted)
                    }
                    StepperButton("+", enabled = minutes < 720) { minutes = (minutes + 30).coerceAtMost(720) }
                }
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(480 to "8h", 540 to "9h", 600 to "10h").forEach { (preset, label) ->
                        val selected = minutes == preset
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(12.dp))
                                .background(if (selected) Kp.HiVis else Kp.Concrete)
                                .border(1.dp, if (selected) Kp.Ink else Kp.Border, RoundedCornerShape(12.dp))
                                .clickable { minutes = preset }
                                .padding(vertical = 9.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(label, style = MaterialTheme.typography.labelLarge, color = if (selected) Kp.Ink else Kp.Muted)
                        }
                    }
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    "Time worked beyond this in a single shift is counted as overtime. Shifts that cross midnight are still counted on the day they started (Nairobi time).",
                    style = MaterialTheme.typography.bodySmall,
                    color = Kp.Muted
                )
            }

            KpCard {
                SectionLabel("OVERTIME MULTIPLIER")
                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    StepperButton("−", enabled = multiplier > 1.0) { multiplier = ((multiplier - 0.25) * 100).roundToInt() / 100.0 }
                    Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            String.format("%.2f×", multiplier),
                            style = MaterialTheme.typography.displaySmall.copy(fontFamily = BarlowCondensed, fontWeight = FontWeight.ExtraBold, fontSize = 38.sp),
                            color = Kp.Ink
                        )
                        Text("hourly rate for overtime", style = MaterialTheme.typography.bodySmall, color = Kp.Muted)
                    }
                    StepperButton("+", enabled = multiplier < 3.0) { multiplier = ((multiplier + 0.25) * 100).roundToInt() / 100.0 }
                }
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(1.25, 1.5, 2.0).forEach { preset ->
                        val selected = kotlin.math.abs(multiplier - preset) < 0.001
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(12.dp))
                                .background(if (selected) Kp.HiVis else Kp.Concrete)
                                .border(1.dp, if (selected) Kp.Ink else Kp.Border, RoundedCornerShape(12.dp))
                                .clickable { multiplier = preset }
                                .padding(vertical = 9.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text("${preset}×", style = MaterialTheme.typography.labelLarge, color = if (selected) Kp.Ink else Kp.Muted)
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
                Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Kp.Concrete).padding(10.dp)) {
                    Text(
                        "Example: ${formatDuration(minutes)} day at ${currency} 1,200 → hourly ${currency} ${"%.2f".format(1200.0 / (minutes / 60.0))}. One extra hour pays ${currency} ${"%.2f".format(1200.0 / (minutes / 60.0) * multiplier)}. A worker with a custom overtime rate uses their own rate instead.",
                        style = MaterialTheme.typography.bodySmall,
                        color = Kp.Muted
                    )
                }
            }

            if (sheet.isNotBlank()) {
                KpCard(contentPadding = PaddingValues(14.dp)) {
                    SectionLabel("PRIVATE PAYROLL SHEET")
                    Spacer(Modifier.height(6.dp))
                    Text("Owner only · stores rates and weekly pay. Never share this link with operators or admins.", style = MaterialTheme.typography.bodySmall, color = Kp.Muted)
                    Spacer(Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        KpSmallButton(
                            text = "Copy link",
                            onClick = {
                                clipboard.setText(AnnotatedString(sheet))
                                repo.postMessage("Payroll sheet link copied.", MessageKind.SUCCESS)
                            },
                            icon = Icons.Rounded.ContentCopy,
                            outlined = true,
                            modifier = Modifier.weight(1f)
                        )
                        KpSmallButton(
                            text = "Open sheet",
                            onClick = { openLink(context, sheet) },
                            icon = Icons.Rounded.OpenInNew,
                            container = Kp.Ink,
                            contentColor = Kp.White,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }

            KpPrimaryButton(
                text = "Save payroll settings",
                onClick = {
                    repo.updatePayrollSettings(PayrollSettings(enabled, minutes, multiplier, "monday"))
                    repo.postMessage("Payroll settings saved. They apply from the next calculation.", MessageKind.SUCCESS)
                },
                modifier = Modifier.fillMaxWidth(),
                icon = Icons.Rounded.Payments
            )
            Text(
                "Weeks run Monday to Sunday. Payroll is always calculated on the server from synced attendance, so edits here reach every owner device on the next sync.",
                style = MaterialTheme.typography.bodySmall,
                color = Kp.Muted,
                modifier = Modifier.padding(horizontal = 4.dp)
            )
        }
    }
}

@Composable
private fun StepperButton(label: String, enabled: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .size(48.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(if (enabled) Kp.Ink else Kp.ConcreteDeep)
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Text(
            label,
            style = MaterialTheme.typography.headlineMedium.copy(fontFamily = BarlowCondensed, fontWeight = FontWeight.Bold, fontSize = 26.sp),
            color = if (enabled) Kp.HiVis else Kp.Muted
        )
    }
}

// -------------------------------------------------------------------------------- Team

@Composable
fun TeamScreen(repo: AppRepository, ui: AppUi, onBack: () -> Unit) {
    if (ui.role != Role.OWNER) {
        EmptyState(
            icon = Icons.Rounded.Group,
            title = "Owner only",
            body = "Team accounts can only be managed by the owner.",
            modifier = Modifier.fillMaxSize(),
            actionText = "Go back",
            onAction = onBack
        )
        return
    }
    var adding by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<TeamUser?>(null) }
    val sorted = remember(ui.users) {
        ui.users.sortedWith(
            compareBy<TeamUser> { it.role != Role.OWNER }.thenBy { it.role != Role.ADMIN }.thenByDescending { it.active }.thenBy { it.name.lowercase() }
        )
    }

    BackHandler(enabled = !adding && editing == null, onBack = onBack)

    Column(Modifier.fillMaxSize()) {
        KpTopBar(
            title = "Team",
            subtitle = "${ui.users.count { it.active }} active account${if (ui.users.count { it.active } == 1) "" else "s"} · owner only",
            onBack = onBack,
            actions = {
                KpSmallButton(text = "Add account", onClick = { adding = true }, icon = Icons.Rounded.Add, container = Kp.Ink, contentColor = Kp.White)
                Spacer(Modifier.width(6.dp))
            }
        )
        if (sorted.isEmpty()) {
            EmptyState(
                icon = Icons.Rounded.Group,
                title = "Team list not loaded yet",
                body = "Team accounts come from the server. Connect to the internet and sync to see and manage logins for admins and the shared operator phone.",
                modifier = Modifier.fillMaxSize(),
                actionText = "Sync now",
                onAction = { repo.requestSyncNow() }
            )
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                item {
                    Text(
                        "Everyone can clock people in. Admins add people, sites, settings, manual entries and voids. Operators can scan and edit people but cannot archive them or void synced entries. Only the owner sees pay, payroll and team accounts.",
                        style = MaterialTheme.typography.bodySmall,
                        color = Kp.Muted,
                        modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp)
                    )
                }
                items(sorted, key = { it.id }) { member ->
                    val isSelf = member.id == ui.currentUser?.userId
                    KpCard(
                        onClick = { editing = member },
                        contentPadding = PaddingValues(13.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Avatar(
                                name = member.name,
                                size = 44.dp,
                                background = if (member.active) Kp.Ink else Kp.ConcreteDeep,
                                foreground = if (member.active) Kp.HiVis else Kp.Muted
                            )
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        member.name,
                                        style = MaterialTheme.typography.titleMedium,
                                        color = if (member.active) Kp.Ink else Kp.Muted,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f, fill = false)
                                    )
                                    if (isSelf) {
                                        Spacer(Modifier.width(6.dp))
                                        Tag("YOU", Kp.ConcreteDeep, Kp.Ink)
                                    }
                                }
                                Text("@${member.username}", style = MaterialTheme.typography.bodySmall, color = Kp.Muted)
                                Spacer(Modifier.height(6.dp))
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    RoleChip(member.role)
                                    if (!member.active) Tag("DISABLED", Kp.FlareSoft, Kp.FlareDeep)
                                }
                            }
                            Icon(Icons.Rounded.ChevronRight, contentDescription = null, tint = Kp.MutedLight, modifier = Modifier.size(20.dp))
                        }
                    }
                }
            }
        }
    }

    if (adding || editing != null) {
        TeamUserDialog(
            repo = repo,
            ui = ui,
            user = editing,
            onDismiss = { adding = false; editing = null }
        )
    }
}

@Composable
private fun TeamUserDialog(repo: AppRepository, ui: AppUi, user: TeamUser?, onDismiss: () -> Unit) {
    val scope = rememberCoroutineScope()
    val isNew = user == null
    val isSelf = user != null && user.id == ui.currentUser?.userId
    var name by remember(user?.id) { mutableStateOf(user?.name.orEmpty()) }
    var username by remember(user?.id) { mutableStateOf(user?.username.orEmpty()) }
    var role by remember(user?.id) { mutableStateOf(user?.role ?: Role.OPERATOR) }
    var active by remember(user?.id) { mutableStateOf(user?.active ?: true) }
    var pin by remember(user?.id) { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var saving by remember { mutableStateOf(false) }
    var confirmSave by remember { mutableStateOf(false) }

    val pinChanged = !isNew && pin.isNotEmpty()
    val deactivating = !isNew && user!!.active && !active

    fun submit() {
        if (saving) return
        saving = true
        error = null
        scope.launch {
            val err = repo.upsertTeamUser(
                id = user?.id,
                name = name,
                username = username,
                role = role,
                active = active,
                pin = pin.ifBlank { null }
            )
            saving = false
            if (err != null) {
                error = err
                confirmSave = false
            } else {
                repo.postMessage(
                    if (isNew) "Account @${username.trim().lowercase()} created." else "Account updated.",
                    MessageKind.SUCCESS
                )
                onDismiss()
            }
        }
    }

    val needsConfirm = (pinChanged || deactivating || (!isNew && user!!.role != role)) && !confirmSave

    KpDialog(
        onDismiss = { if (!saving) onDismiss() },
        title = if (isNew) "Add team account" else "Edit @${user!!.username}",
        confirmText = when {
            saving -> "Saving…"
            needsConfirm -> "Continue"
            else -> if (isNew) "Create account" else "Save changes"
        },
        onConfirm = {
            if (saving) return@KpDialog
            if (needsConfirm) {
                confirmSave = true
            } else {
                submit()
            }
        },
        dismissText = "Cancel",
        content = {
            if (confirmSave) {
                Row(
                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Kp.FlareSoft).padding(12.dp),
                    verticalAlignment = Alignment.Top
                ) {
                    Icon(Icons.Rounded.WarningAmber, contentDescription = null, tint = Kp.FlareDeep, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(
                        buildString {
                            append("Check this before saving: ")
                            val changes = mutableListOf<String>()
                            if (!isNew && user!!.role != role) changes.add("role changes from ${user.role.label} to ${role.label}")
                            if (pinChanged) changes.add("a new PIN signs this person out on other phones")
                            if (deactivating) changes.add("the account is disabled and signed out everywhere")
                            append(changes.joinToString("; ").replaceFirstChar { it.uppercase() } + ".")
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = Color(0xFF6B1E07)
                    )
                }
                Text(
                    "${name.trim()} (@${username.trim().lowercase()}) will be ${role.label.lowercase()}${if (active) "" else ", disabled"}.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = Kp.Muted
                )
                if (error != null) Text(error!!, style = MaterialTheme.typography.bodyMedium, color = Kp.FlareDeep)
            } else {
                KpTextField(
                    value = name,
                    onValueChange = { name = it; error = null },
                    label = "Full name",
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words)
                )
                KpTextField(
                    value = username,
                    onValueChange = { username = it.lowercase().filter { c -> c.isLetterOrDigit() || c == '.' || c == '_' || c == '-' }; error = null },
                    label = "Username",
                    placeholder = "3–24 chars: a–z, 0–9, . _ -",
                    keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Ascii)
                )
                Column {
                    Text("ROLE".uppercase(), style = MaterialTheme.typography.labelSmall.copy(letterSpacing = 1.sp), color = Kp.Muted)
                    Spacer(Modifier.height(6.dp))
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Role.entries.forEach { option ->
                            val selected = role == option
                            val desc = when (option) {
                                Role.OWNER -> "Everything, including pay, payroll and team."
                                Role.ADMIN -> "Clock, people, sites, settings, manual entries and voids. No pay."
                                Role.OPERATOR -> "Clock and edit people. No settings, voids or pay."
                            }
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(if (selected) Kp.HiVis else Kp.Concrete)
                                    .border(1.dp, if (selected) Kp.Ink else Kp.Border, RoundedCornerShape(12.dp))
                                    .clickable(enabled = !isSelf) { role = option; confirmSave = false }
                                    .padding(horizontal = 11.dp, vertical = 9.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Box(
                                    Modifier.size(16.dp).clip(CircleShape).border(2.dp, if (selected) Kp.Ink else Kp.Muted, CircleShape),
                                    contentAlignment = Alignment.Center
                                ) {
                                    if (selected) Box(Modifier.size(8.dp).clip(CircleShape).background(Kp.Ink))
                                }
                                Spacer(Modifier.width(9.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(option.label, style = MaterialTheme.typography.labelLarge, color = Kp.Ink)
                                    Text(desc, style = MaterialTheme.typography.bodySmall, color = if (selected) Color(0xFF33402F) else Kp.Muted)
                                }
                            }
                        }
                    }
                    if (isSelf) {
                        Text("You can't change your own role here. Ask another owner.", style = MaterialTheme.typography.bodySmall, color = Kp.Muted)
                    }
                }
                KpTextField(
                    value = pin,
                    onValueChange = { v -> pin = v.filter { it.isDigit() }.take(6); error = null },
                    label = if (isNew) "6-digit PIN" else "New 6-digit PIN (optional)",
                    placeholder = if (isNew) "They will use this to sign in" else "Leave blank to keep current PIN",
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                    visualTransformation = PasswordVisualTransformation()
                )
                if (pinChanged && pin.length != 6) {
                    Text("A new PIN must be exactly 6 digits.", style = MaterialTheme.typography.bodySmall, color = Kp.FlareDeep)
                }
                if (!isNew && !isSelf) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Account active", style = MaterialTheme.typography.titleMedium, color = Kp.Ink)
                            Text(
                                if (active) "Can sign in on a phone." else "Disabled: can't sign in and existing sessions are ended.",
                                style = MaterialTheme.typography.bodySmall,
                                color = Kp.Muted
                            )
                        }
                        Spacer(Modifier.width(8.dp))
                        KpSwitch(checked = active, onCheckedChange = { active = it; confirmSave = false })
                    }
                }
                if (isNew) {
                    Text(
                        "Only share the PIN in person. PINs are stored hashed on the server and on each phone that signs in — even we can't read them back.",
                        style = MaterialTheme.typography.bodySmall,
                        color = Kp.Muted
                    )
                }
                if (error != null) {
                    Text(error!!, style = MaterialTheme.typography.bodyMedium, color = Kp.FlareDeep)
                }
            }
        }
    )
}
