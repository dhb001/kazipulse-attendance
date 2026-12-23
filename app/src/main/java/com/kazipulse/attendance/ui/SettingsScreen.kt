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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Logout
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Face
import androidx.compose.material.icons.rounded.Flag
import androidx.compose.material.icons.rounded.Group
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Payments
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kazipulse.attendance.BuildConfig
import com.kazipulse.attendance.core.AppUi
import com.kazipulse.attendance.core.Role
import com.kazipulse.attendance.core.Sensitivity
import com.kazipulse.attendance.core.Site
import com.kazipulse.attendance.core.SyncState
import com.kazipulse.attendance.core.WorkspaceSettings
import com.kazipulse.attendance.data.AppRepository
import com.kazipulse.attendance.ui.theme.BarlowCondensed
import com.kazipulse.attendance.ui.theme.Kp

@Composable
fun SettingsScreen(repo: AppRepository, ui: AppUi, initialSub: String? = null, onSubConsumed: (() -> Unit)? = null) {
    var sub by rememberSaveable { mutableStateOf("main") }
    // One-shot navigation request from another tab (e.g. "Open payroll settings").
    androidx.compose.runtime.LaunchedEffect(initialSub) {
        if (initialSub != null) {
            sub = initialSub
            onSubConsumed?.invoke()
        }
    }
    when (sub) {
        "sites" -> SitesScreen(repo, ui, onBack = { sub = "main" })
        "scanner" -> ScannerSettingsScreen(repo, ui, onBack = { sub = "main" })
        "payroll" -> PayrollSettingsScreen(repo, ui, onBack = { sub = "main" })
        "team" -> TeamScreen(repo, ui, onBack = { sub = "main" })
        else -> SettingsMain(repo, ui, onOpen = { sub = it })
    }
}

@Composable
private fun SettingsMain(repo: AppRepository, ui: AppUi, onOpen: (String) -> Unit) {
    val user = ui.currentUser ?: return
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    var confirmSignOut by remember { mutableStateOf(false) }
    var confirmForget by remember { mutableStateOf(false) }
    var showPrivacy by remember { mutableStateOf(false) }

    val currency = ui.workspaceSettings.currency
    val publicUrl = ui.org?.publicSheetUrl.orEmpty()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp)
            .padding(bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Account card
        Column(
            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(Kp.Ink)
        ) {
            HazardStrip(height = 7.dp)
            Column(Modifier.padding(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Avatar(user.name, size = 50.dp, background = Kp.HiVis, foreground = Kp.Ink)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(user.name, style = MaterialTheme.typography.titleLarge, color = Kp.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            "@${user.username} · ${ui.org?.name ?: user.orgName.ifBlank { "Workspace" }}",
                            style = MaterialTheme.typography.bodySmall,
                            color = Kp.MutedLight,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    RoleChip(user.role, onDark = true)
                }
                Spacer(Modifier.height(14.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AccountAction("Lock", Icons.Rounded.Lock, Modifier.weight(1f)) { repo.lock() }
                    AccountAction("Switch", Icons.Rounded.Group, Modifier.weight(1f)) { repo.switchProfile() }
                    AccountAction("Sign out", Icons.AutoMirrored.Rounded.Logout, Modifier.weight(1f)) { confirmSignOut = true }
                }
            }
        }

        // Sync status
        KpCard(contentPadding = PaddingValues(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    SectionLabel("SYNC")
                    Spacer(Modifier.height(4.dp))
                    Text(
                        when (ui.syncState) {
                            SyncState.SYNCED -> "Everything is synced"
                            SyncState.SYNCING -> "Syncing with your Google Sheet…"
                            SyncState.OFFLINE -> "Offline — entries are saved on this phone"
                            SyncState.ERROR -> ui.syncMessage ?: "Sync needs attention"
                            SyncState.IDLE -> "Not synced yet"
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = Kp.Ink
                    )
                    if (ui.syncState == SyncState.ERROR && !ui.syncMessage.isNullOrBlank()) {
                        Spacer(Modifier.height(2.dp))
                        Text(ui.syncMessage ?: "", style = MaterialTheme.typography.bodySmall, color = Kp.FlareDeep)
                    }
                }
                Spacer(Modifier.width(8.dp))
                KpSmallButton(
                    text = if (ui.syncState == SyncState.SYNCING) "Syncing…" else "Sync now",
                    onClick = { repo.requestSyncNow() },
                    icon = Icons.Rounded.Sync,
                    enabled = ui.syncState != SyncState.SYNCING,
                    outlined = true
                )
            }
        }

        // Workspace
        KpCard(contentPadding = PaddingValues(0.dp)) {
            Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 4.dp)) {
                SectionLabel("WORKSPACE")
                Spacer(Modifier.height(8.dp))
            }
            if (publicUrl.isNotBlank()) {
                Column(
                    modifier = Modifier.fillMaxWidth().clickable { openLink(context, publicUrl) }.padding(horizontal = 16.dp, vertical = 10.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        SettingIcon(Icons.Rounded.OpenInNew, Kp.Blueprint, Kp.BlueprintSoft)
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text("Public attendance sheet", style = MaterialTheme.typography.titleMedium, color = Kp.Ink)
                            Text("View-only link for anyone in the company. No faces or pay.", style = MaterialTheme.typography.bodySmall, color = Kp.Muted)
                        }
                        Icon(Icons.Rounded.ChevronRight, contentDescription = null, tint = Kp.MutedLight, modifier = Modifier.size(20.dp))
                    }
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        KpSmallButton(
                            text = "Copy link",
                            onClick = {
                                clipboard.setText(AnnotatedString(publicUrl))
                                repo.postMessage("Public sheet link copied.", com.kazipulse.attendance.core.MessageKind.SUCCESS)
                            },
                            icon = Icons.Rounded.ContentCopy,
                            outlined = true,
                            modifier = Modifier.weight(1f)
                        )
                        KpSmallButton(
                            text = "Open sheet",
                            onClick = { openLink(context, publicUrl) },
                            icon = Icons.Rounded.OpenInNew,
                            container = Kp.Ink,
                            contentColor = Kp.White,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
                DividerLine()
            }
            SettingsRow(
                icon = Icons.Rounded.Flag,
                tint = Kp.Blueprint,
                tintBg = Kp.BlueprintSoft,
                title = "Sites",
                subtitle = "${ui.sites.count { it.active }} active · ${ui.sites.size} total",
                onClick = { onOpen("sites") }
            )
            DividerLine()
            SettingsRow(
                icon = Icons.Rounded.Tune,
                tint = Kp.Ink,
                tintBg = Kp.ConcreteDeep,
                title = "Scanner",
                subtitle = "${ui.workspaceSettings.sensitivity.label} · ${if (ui.workspaceSettings.defaultCamera == "front") "front" else "back"} camera",
                onClick = { onOpen("scanner") }
            )
            if (user.role == Role.OWNER) {
                DividerLine()
                SettingsRow(
                    icon = Icons.Rounded.Payments,
                    tint = Kp.FlareDeep,
                    tintBg = Kp.FlareSoft,
                    title = "Payroll settings",
                    subtitle = if (ui.payrollSettings?.payrollEnabled == false) "Turned off" else "Weekly pay rules · owner only",
                    onClick = { onOpen("payroll") }
                )
                DividerLine()
                SettingsRow(
                    icon = Icons.Rounded.Group,
                    tint = Kp.Blueprint,
                    tintBg = Kp.BlueprintSoft,
                    title = "Team accounts",
                    subtitle = "${ui.users.count { it.active }} active · owners, admins, operators",
                    onClick = { onOpen("team") }
                )
            }
            DividerLine()
            SettingsRow(
                icon = Icons.Rounded.Security,
                tint = Kp.Ink,
                tintBg = Kp.ConcreteDeep,
                title = "Privacy & face data",
                subtitle = "What stays on this phone, what syncs",
                onClick = { showPrivacy = true }
            )
        }

        // About / danger zone
        KpCard {
            SectionLabel("THIS PHONE")
            Spacer(Modifier.height(8.dp))
            Text(
                "KaziPulse ${BuildConfig.VERSION_NAME} · Built for plumbing, electrical and construction sites in Kenya. Currency $currency · time zone Africa/Nairobi.",
                style = MaterialTheme.typography.bodySmall,
                color = Kp.Muted
            )
            Spacer(Modifier.height(10.dp))
            Text(
                "If this phone is lost, ask the owner to deactivate your account. The app blocks cloud backup and encrypts saved profiles.",
                style = MaterialTheme.typography.bodySmall,
                color = Kp.Muted
            )
            Spacer(Modifier.height(10.dp))
            TextButton(
                onClick = { confirmForget = true },
                contentPadding = PaddingValues(horizontal = 0.dp, vertical = 4.dp)
            ) {
                Icon(Icons.Rounded.DeleteOutline, contentDescription = null, tint = Kp.FlareDeep, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Forget this workspace on this phone", style = MaterialTheme.typography.labelMedium, color = Kp.FlareDeep)
            }
        }
    }

    if (confirmSignOut) {
        KpDialog(
            onDismiss = { confirmSignOut = false },
            title = "Sign out of @${user.username}?",
            confirmText = "Sign out",
            destructive = true,
            onConfirm = {
                confirmSignOut = false
                repo.signOut()
            }
        ) {
            Text(
                "Your saved profile stays on the lock screen and unsynced entries stay on this phone. You will need your PIN (and internet if your session ended) to get back in.",
                style = MaterialTheme.typography.bodyMedium,
                color = Kp.Muted
            )
        }
    }

    if (confirmForget) {
        KpDialog(
            onDismiss = { confirmForget = false },
            title = "Forget this workspace?",
            confirmText = "Remove everything",
            destructive = true,
            onConfirm = {
                confirmForget = false
                repo.forgetWorkspace()
            }
        ) {
            Text(
                "This deletes every saved profile, queued attendance entry and face template on this phone. Entries that haven't synced yet will be lost. Your Google Sheets and payroll are not changed.",
                style = MaterialTheme.typography.bodyMedium,
                color = Kp.Muted
            )
        }
    }

    if (showPrivacy) {
        KpDialog(
            onDismiss = { showPrivacy = false },
            title = "Privacy & face data",
            dismissText = "Close"
        ) {
            PrivacyLine("Camera frames", "Used only while the scanner or enrollment is open. Converted to an embedding in memory, then discarded. No photo is saved, shared or uploaded.")
            PrivacyLine("Face templates", "Each enrolled person has up to 3 numeric signatures (192 numbers each). They live on this phone and in your private Master Google Sheet so other phones can verify the gate. They are never written to the public attendance sheet.")
            PrivacyLine("Public sheet", "Anyone with the link can view names, trade, site, IN/OUT, time and whether the entry was a face scan or manual. No phone numbers, rates, face data or payroll.")
            PrivacyLine("Payroll", "Daily rates, overtime and weekly pay are stored only in the owner's private Master and Payroll sheets and are sent only to the owner's signed-in phone.")
            PrivacyLine("On this phone", "Profiles, session tokens and face templates are encrypted at rest with Android Keystore. Android cloud backup and device transfer are disabled for KaziPulse. The app locks after 2 minutes in the background.")
            PrivacyLine("Consent & removal", "Only enroll a person with their consent. To remove someone's face data, delete their template in the Master sheet (or archive them here and clear templates), and remove their profile from the lock screen.")
        }
    }
}

@Composable
private fun PrivacyLine(title: String, body: String) {
    Column {
        Text(title, style = MaterialTheme.typography.titleSmall, color = Kp.Ink)
        Text(body, style = MaterialTheme.typography.bodySmall, color = Kp.Muted)
    }
}

@Composable
private fun AccountAction(label: String, icon: ImageVector, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .background(Kp.InkSoft)
            .border(1.dp, Kp.InkLine, RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 11.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(icon, contentDescription = null, tint = Kp.HiVis, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(6.dp))
        Text(label, style = MaterialTheme.typography.labelMedium, color = Kp.White)
    }
}

@Composable
private fun SettingIcon(icon: ImageVector, tint: Color, bg: Color) {
    Box(Modifier.size(38.dp).clip(CircleShape).background(bg), contentAlignment = Alignment.Center) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(19.dp))
    }
}

@Composable
private fun DividerLine() {
    Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp).height(1.dp).background(Kp.Border))
}

@Composable
private fun SettingsRow(
    icon: ImageVector,
    tint: Color,
    tintBg: Color,
    title: String,
    subtitle: String,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        SettingIcon(icon, tint, tintBg)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleMedium, color = Kp.Ink)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = Kp.Muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Icon(Icons.Rounded.ChevronRight, contentDescription = null, tint = Kp.MutedLight, modifier = Modifier.size(20.dp))
    }
}

// ----------------------------------------------------------------------------------------- Sites

@Composable
private fun SitesScreen(repo: AppRepository, ui: AppUi, onBack: () -> Unit) {
    val canManage = ui.role?.canManageSettings == true
    var editSite by remember { mutableStateOf<Site?>(null) }
    var adding by remember { mutableStateOf(false) }
    val sorted = remember(ui.sites) { ui.sites.sortedWith(compareByDescending<Site> { it.active }.thenBy { it.name.lowercase() }) }

    BackHandler(enabled = !adding && editSite == null, onBack = onBack)

    Column(Modifier.fillMaxSize()) {
        KpTopBar(
            title = "Sites",
            subtitle = "${ui.sites.count { it.active }} active · ${ui.sites.size} total",
            onBack = onBack,
            actions = {
                if (canManage) {
                    KpSmallButton(text = "Add site", onClick = { adding = true }, icon = Icons.Rounded.Add, container = Kp.Ink, contentColor = Kp.White)
                    Spacer(Modifier.width(6.dp))
                }
            }
        )
        if (sorted.isEmpty()) {
            EmptyState(
                icon = Icons.Rounded.Flag,
                title = "No sites yet",
                body = "Create each place people work — for example \"Westlands Apartments\" or \"Thika Road Warehouse\". People clock in against a site.",
                modifier = Modifier.fillMaxSize(),
                actionText = if (canManage) "Add first site" else null,
                onAction = if (canManage) ({ adding = true }) else null
            )
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                items(sorted, key = { it.id }) { site ->
                    KpCard(
                        onClick = if (canManage) ({ editSite = site }) else null,
                        contentPadding = PaddingValues(14.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            SettingIcon(
                                Icons.Rounded.Flag,
                                if (site.active) Kp.Ink else Kp.Muted,
                                if (site.active) Kp.HiVis else Kp.ConcreteDeep
                            )
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(site.name, style = MaterialTheme.typography.titleMedium, color = if (site.active) Kp.Ink else Kp.Muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    if (!site.active) {
                                        Spacer(Modifier.width(8.dp))
                                        Tag("CLOSED", Kp.ConcreteDeep, Kp.Muted)
                                    }
                                }
                                if (site.address.isNotBlank()) {
                                    Text(site.address, style = MaterialTheme.typography.bodySmall, color = Kp.Muted, maxLines = 2)
                                }
                            }
                            if (canManage) {
                                Icon(Icons.Rounded.ChevronRight, contentDescription = null, tint = Kp.MutedLight, modifier = Modifier.size(20.dp))
                            }
                        }
                    }
                }
                item {
                    Text(
                        "Closing a site stops new clock-ins there. Past attendance and payroll stay untouched. Only an owner or admin can change sites.",
                        style = MaterialTheme.typography.bodySmall,
                        color = Kp.Muted,
                        modifier = Modifier.padding(horizontal = 4.dp, vertical = 6.dp)
                    )
                }
            }
        }
    }

    if (adding || editSite != null) {
        SiteEditDialog(
            site = editSite,
            onDismiss = { adding = false; editSite = null },
            onSave = { name, address, active ->
                val err = repo.saveSite(editSite?.id, name, address, active)
                if (err == null) {
                    adding = false
                    editSite = null
                }
                err
            }
        )
    }
}

@Composable
private fun SiteEditDialog(site: Site?, onDismiss: () -> Unit, onSave: (String, String, Boolean) -> String?) {
    var name by remember(site?.id) { mutableStateOf(site?.name.orEmpty()) }
    var address by remember(site?.id) { mutableStateOf(site?.address.orEmpty()) }
    var active by remember(site?.id) { mutableStateOf(site?.active ?: true) }
    var error by remember { mutableStateOf<String?>(null) }

    KpDialog(
        onDismiss = onDismiss,
        title = if (site == null) "Add site" else "Edit site",
        confirmText = if (site == null) "Add site" else "Save changes",
        onConfirm = {
            val err = onSave(name, address, active)
            if (err != null) error = err
        },
        content = {
            KpTextField(
                value = name,
                onValueChange = { name = it; error = null },
                label = "Site name",
                placeholder = "e.g. Westlands Apartments"
            )
            KpTextField(
                value = address,
                onValueChange = { address = it; error = null },
                label = "Address / landmark (optional)",
                placeholder = "e.g. Off Waiyaki Way, gate B"
            )
            if (site != null) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Open for clock-ins", style = MaterialTheme.typography.titleMedium, color = Kp.Ink)
                        Text(
                            if (active) "People can clock in here." else "Closed: hidden from the gate and new assignments.",
                            style = MaterialTheme.typography.bodySmall,
                            color = Kp.Muted
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    KpSwitch(checked = active, onCheckedChange = { active = it })
                }
            }
            if (error != null) {
                Text(error!!, style = MaterialTheme.typography.bodyMedium, color = Kp.FlareDeep)
            }
        }
    )
}

// -------------------------------------------------------------------------- Scanner settings

@Composable
private fun ScannerSettingsScreen(repo: AppRepository, ui: AppUi, onBack: () -> Unit) {
    val canEdit = ui.role?.canManageSettings == true
    val settings = ui.workspaceSettings
    BackHandler(onBack = onBack)

    Column(Modifier.fillMaxSize().background(Kp.Concrete)) {
        KpTopBar(title = "Scanner", subtitle = if (canEdit) "Saved to the whole workspace" else "Read only for operators", onBack = onBack)
        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (!canEdit) {
                Row(
                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Kp.BlueprintSoft).padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Rounded.Lock, contentDescription = null, tint = Kp.Blueprint, modifier = Modifier.size(17.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Only an owner or admin can change scanner settings.", style = MaterialTheme.typography.bodySmall, color = Color(0xFF12316B))
                }
            }

            KpCard {
                SectionLabel("FACE MATCH SENSITIVITY")
                Spacer(Modifier.height(4.dp))
                Text(
                    "Controls how sure the gate must be before it clocks someone in. Strong matches log on the first frame; borderline matches wait for a second agreeing frame.",
                    style = MaterialTheme.typography.bodySmall,
                    color = Kp.Muted
                )
                Spacer(Modifier.height(12.dp))
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Sensitivity.entries.forEach { option ->
                        val selected = settings.sensitivity == option
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(16.dp))
                                .background(if (selected) Kp.Ink else Kp.Concrete)
                                .border(1.5.dp, if (selected) Kp.Ink else Kp.Border, RoundedCornerShape(16.dp))
                                .clickable(enabled = canEdit) {
                                    repo.updateWorkspaceSettings(settings.copy(recognitionThreshold = option.threshold))
                                }
                                .padding(13.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                Modifier
                                    .size(20.dp)
                                    .clip(CircleShape)
                                    .border(2.dp, if (selected) Kp.HiVis else Kp.Muted, CircleShape),
                                contentAlignment = Alignment.Center
                            ) {
                                if (selected) {
                                    Box(Modifier.size(10.dp).clip(CircleShape).background(Kp.HiVis))
                                }
                            }
                            Spacer(Modifier.width(11.dp))
                            Column(Modifier.weight(1f)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        option.label,
                                        style = MaterialTheme.typography.titleMedium,
                                        color = if (selected) Kp.White else Kp.Ink
                                    )
                                    Spacer(Modifier.width(8.dp))
                                    Text(
                                        "match ≥ ${String.format("%.2f", option.threshold)}",
                                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = BarlowCondensed, fontSize = 13.sp, letterSpacing = 0.4.sp),
                                        color = if (selected) Kp.HiVis else Kp.Muted
                                    )
                                }
                                Text(
                                    option.hint,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (selected) Kp.MutedLight else Kp.Muted
                                )
                            }
                        }
                    }
                }
                Spacer(Modifier.height(12.dp))
                Text(
                    "Benchmark note: with the bundled MobileFaceNet model and 5-point alignment on an LFW test subset (80 people, 860 images), threshold 0.45 accepted 99.2% of genuine attempts with 0.11% wrong-person accepts; threshold 0.50 accepted 98.5% with 0.034% wrong-person accepts. Lab results are not a promise of field accuracy — light, distance and enrollment quality matter. There is no liveness (photo spoof) check, so keep the phone with a supervisor.",
                    style = MaterialTheme.typography.bodySmall,
                    color = Kp.Muted
                )
            }

            KpCard {
                SectionLabel("DEFAULT CAMERA")
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    listOf("back" to "Back camera", "front" to "Front camera").forEach { (value, label) ->
                        val selected = settings.defaultCamera == value
                        Row(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(14.dp))
                                .background(if (selected) Kp.HiVis else Kp.Concrete)
                                .border(1.5.dp, if (selected) Kp.Ink else Kp.Border, RoundedCornerShape(14.dp))
                                .clickable(enabled = canEdit) {
                                    repo.updateWorkspaceSettings(settings.copy(defaultCamera = value))
                                }
                                .padding(vertical = 12.dp),
                            horizontalArrangement = Arrangement.Center
                        ) {
                            Text(label, style = MaterialTheme.typography.labelLarge, color = if (selected) Kp.Ink else Kp.Muted)
                        }
                    }
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    "Back camera is best when a supervisor holds the phone. Front camera helps people clock themselves. Staff can still flip the camera at the gate.",
                    style = MaterialTheme.typography.bodySmall,
                    color = Kp.Muted
                )
            }

            KpCard {
                SectionLabel("FEEDBACK & SYNC")
                Spacer(Modifier.height(4.dp))
                ToggleRow(
                    title = "Haptic feedback",
                    subtitle = "Short vibration when a scan is logged or needs attention.",
                    checked = settings.haptics,
                    enabled = canEdit,
                    onChange = { repo.updateWorkspaceSettings(settings.copy(haptics = it)) }
                )
                Spacer(Modifier.height(8.dp))
                Box(Modifier.fillMaxWidth().height(1.dp).background(Kp.Border))
                Spacer(Modifier.height(8.dp))
                ToggleRow(
                    title = "Auto-sync",
                    subtitle = "Send entries and pull updates in the background as soon as there is internet. Turn off to sync only when you tap Sync now (saves mobile data).",
                    checked = settings.autoSync,
                    enabled = canEdit,
                    onChange = { repo.updateWorkspaceSettings(settings.copy(autoSync = it)) }
                )
            }
        }
    }
}

@Composable
private fun ToggleRow(title: String, subtitle: String, checked: Boolean, enabled: Boolean, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleMedium, color = Kp.Ink)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = Kp.Muted)
        }
        Spacer(Modifier.width(10.dp))
        KpSwitch(checked = checked, onCheckedChange = if (enabled) onChange else null, enabled = enabled)
    }
}
