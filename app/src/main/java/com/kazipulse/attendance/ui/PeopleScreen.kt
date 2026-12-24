package com.kazipulse.attendance.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.material.icons.rounded.CameraAlt
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Face
import androidx.compose.material.icons.rounded.PersonAdd
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.kazipulse.attendance.core.AppUi
import com.kazipulse.attendance.core.Money
import com.kazipulse.attendance.core.PersonRules
import com.kazipulse.attendance.core.Role
import com.kazipulse.attendance.core.Site
import com.kazipulse.attendance.core.TimeFmt
import com.kazipulse.attendance.core.Worker
import com.kazipulse.attendance.data.AppRepository
import com.kazipulse.attendance.ui.theme.Kp
import java.time.LocalDate

fun isoDateLabel(iso: String): String {
    if (iso.length >= 10) {
        runCatching { return TimeFmt.shortDate(LocalDate.parse(iso.take(10))) }
    }
    return iso.take(10).ifBlank { "—" }
}

private fun siteSummary(worker: Worker, sites: List<Site>): String {
    if (worker.siteIds.isEmpty()) return "All sites"
    val names = worker.siteIds.mapNotNull { id -> sites.firstOrNull { it.id == id }?.name }
    return when {
        names.isEmpty() -> "No sites"
        names.size <= 2 -> names.joinToString(", ")
        else -> "${names.take(2).joinToString(", ")} +${names.size - 2}"
    }
}

@Composable
fun PeopleScreen(repo: AppRepository, ui: AppUi) {
    var editingId by rememberSaveable { mutableStateOf<String?>(null) }
    var creating by rememberSaveable { mutableStateOf(false) }
    var enrollId by rememberSaveable { mutableStateOf<String?>(null) }

    if (enrollId != null) {
        FaceEnrollmentScreen(repo, ui, enrollId!!, onDone = { enrollId = null })
        return
    }

    val editing = editingId?.let { id -> ui.workers.firstOrNull { it.id == id } }

    if (creating || editing != null) {
        WorkerEditScreen(
            repo = repo,
            ui = ui,
            worker = editing,
            onBack = { creating = false; editingId = null },
            onEnroll = { id -> enrollId = id }
        )
        return
    }

    var search by rememberSaveable { mutableStateOf("") }
    var showArchived by rememberSaveable { mutableStateOf(false) }

    val query = search.trim().lowercase()
    fun matches(w: Worker): Boolean =
        query.isEmpty() || w.name.lowercase().contains(query) ||
            w.employeeId.lowercase().contains(query) || w.trade.lowercase().contains(query) ||
            w.phone.contains(query)

    val active = ui.workers.filter { it.active && matches(it) }.sortedBy { it.name.lowercase() }
    val archived = ui.workers.filter { !it.active && matches(it) }.sortedBy { it.name.lowercase() }
    val withFace = ui.workers.count { it.active && ui.templates.containsKey(it.id) }

    BackHandler(enabled = showArchived) { showArchived = false }

    Column(Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(Modifier.weight(1f)) {
                KpTextField(
                    value = search,
                    onValueChange = { search = it },
                    label = "Search people",
                    leadingIcon = Icons.Rounded.Search
                )
            }
        }
        Spacer(Modifier.height(10.dp))
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    "${ui.workers.count { it.active }} active · $withFace face ready",
                    style = MaterialTheme.typography.bodySmall,
                    color = Kp.Muted
                )
            }
            KpSmallButton(
                text = "Add person",
                onClick = { creating = true },
                icon = Icons.Rounded.PersonAdd,
                container = Kp.Ink,
                contentColor = Kp.White
            )
        }
        Spacer(Modifier.height(8.dp))

        if (active.isEmpty() && archived.isEmpty()) {
            EmptyState(
                icon = Icons.Rounded.Face,
                title = if (query.isNotEmpty()) "No one matches \"$search\"" else "No people yet",
                body = if (query.isNotEmpty()) "Try another name or trade."
                else "Add each worker, then enroll their face so they can clock in at the gate.",
                modifier = Modifier.fillMaxSize(),
                actionText = if (query.isEmpty()) "Add first person" else null,
                onAction = if (query.isEmpty()) ({ creating = true }) else null
            )
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (active.isEmpty() && query.isNotEmpty()) {
                    item {
                        Text("No active people match. Check archived below.", style = MaterialTheme.typography.bodyMedium, color = Kp.Muted, modifier = Modifier.padding(vertical = 16.dp))
                    }
                }
                items(active, key = { it.id }) { worker ->
                    WorkerRow(worker = worker, ui = ui, enrolled = ui.templates.containsKey(worker.id)) {
                        editingId = worker.id
                    }
                }
                if (archived.isNotEmpty()) {
                    item {
                        Column(Modifier.fillMaxWidth().padding(top = 8.dp)) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(14.dp))
                                    .clickable { showArchived = !showArchived }
                                    .padding(vertical = 10.dp, horizontal = 4.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    "ARCHIVED (${archived.size})",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = Kp.Muted,
                                    modifier = Modifier.weight(1f)
                                )
                                Text(
                                    if (showArchived) "Hide" else "Show",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = Kp.Ink
                                )
                            }
                            if (showArchived) {
                                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                    archived.forEach { worker ->
                                        WorkerRow(worker = worker, ui = ui, enrolled = ui.templates.containsKey(worker.id)) {
                                            editingId = worker.id
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun WorkerRow(worker: Worker, ui: AppUi, enrolled: Boolean, onClick: () -> Unit) {
    KpCard(onClick = onClick, contentPadding = PaddingValues(13.dp), modifier = Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Avatar(
                name = worker.name,
                size = 46.dp,
                background = if (worker.active) Kp.Ink else Kp.ConcreteDeep,
                foreground = if (worker.active) Kp.HiVis else Kp.Muted
            )
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        worker.name,
                        style = MaterialTheme.typography.titleMedium,
                        color = if (worker.active) Kp.Ink else Kp.Muted,
                        maxLines = 1,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                }
                Spacer(Modifier.height(2.dp))
                val sub = listOfNotNull(
                    worker.employeeId.takeIf { it.isNotBlank() }?.let { "ID $it" },
                    worker.trade.takeIf { it.isNotBlank() },
                    siteSummary(worker, ui.sites)
                ).joinToString(" · ")
                Text(sub, style = MaterialTheme.typography.bodySmall, color = Kp.Muted, maxLines = 1)
                Spacer(Modifier.height(7.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (enrolled) {
                        Tag("FACE READY", Kp.HiVis, Kp.Ink)
                    } else {
                        Tag("NO FACE YET", Kp.FlareSoft, Kp.FlareDeep)
                    }
                    if (ui.role == Role.OWNER && worker.dailyRate != null) {
                        Tag(Money.format(worker.dailyRate, ui.workspaceSettings.currency) + "/day", Kp.ConcreteDeep, Kp.Ink)
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun WorkerEditScreen(
    repo: AppRepository,
    ui: AppUi,
    worker: Worker?,
    onBack: () -> Unit,
    onEnroll: (String) -> Unit
) {
    val isNew = worker == null
    val workerId = worker?.id.orEmpty()
    val role = ui.role ?: Role.OPERATOR
    var employeeId by rememberSaveable(workerId) { mutableStateOf(worker?.employeeId.orEmpty()) }
    var name by rememberSaveable(workerId) { mutableStateOf(worker?.name.orEmpty()) }
    var trade by rememberSaveable(workerId) { mutableStateOf(worker?.trade.orEmpty()) }
    var phone by rememberSaveable(workerId) { mutableStateOf(worker?.phone.orEmpty()) }
    var notes by rememberSaveable(workerId) { mutableStateOf(worker?.notes.orEmpty()) }
    var dailyRate by rememberSaveable(workerId) { mutableStateOf(worker?.dailyRate?.let { Money.plain(it) }.orEmpty()) }
    var overtimeRate by rememberSaveable(workerId) { mutableStateOf(worker?.overtimeRate?.let { Money.plain(it) }.orEmpty()) }
    var active by rememberSaveable(workerId) { mutableStateOf(worker?.active ?: true) }
    var siteIds by rememberSaveable(workerId) { mutableStateOf(ArrayList(worker?.siteIds.orEmpty())) }
    var error by remember { mutableStateOf<String?>(null) }

    BackHandler(onBack = onBack)

    val template = ui.templates[workerId]
    val currency = ui.workspaceSettings.currency

    fun parseOptionalRate(text: String, label: String): Pair<Double?, String?> {
        val clean = text.trim().replace(",", "")
        if (clean.isEmpty()) return null to null
        val v = clean.toDoubleOrNull()
        if (v == null || v.isNaN() || v < 0) return null to "$label must be a number, 0 or more."
        return v to null
    }

    fun buildWorker(): Pair<Worker?, String?> {
        val cleanEmployeeId = employeeId.trim()
        if (!PersonRules.validEmployeeId(cleanEmployeeId)) {
            return null to "Enter the employee ID (up to ${PersonRules.EMPLOYEE_ID_MAX} characters)."
        }
        val duplicateId = ui.workers.any {
            it.id != workerId && it.employeeId.trim().equals(cleanEmployeeId, ignoreCase = true)
        }
        if (duplicateId) return null to "That employee ID is already used by another employee."
        val cleanName = name.trim()
        if (cleanName.length < 2) return null to "Enter the person's full name (at least 2 characters)."
        val cleanPhone = phone.trim()
        if (!PersonRules.validMobile(cleanPhone)) {
            return null to "Enter a mobile number (${PersonRules.PHONE_MIN_DIGITS} to ${PersonRules.PHONE_MAX_DIGITS} digits)."
        }
        val (daily, dailyErr) = parseOptionalRate(dailyRate, "Daily rate")
        if (dailyErr != null) return null to dailyErr
        val (ot, otErr) = parseOptionalRate(overtimeRate, "Overtime rate")
        if (otErr != null) return null to otErr
        val w = Worker(
            id = workerId,
            employeeId = cleanEmployeeId,
            name = cleanName,
            phone = cleanPhone,
            trade = trade,
            dailyRate = if (role.canSeePayRates) daily else worker?.dailyRate,
            overtimeRate = if (role.canSeePayRates) ot else worker?.overtimeRate,
            active = active,
            siteIds = siteIds.toList(),
            consentAt = worker?.consentAt.orEmpty(),
            notes = notes
        )
        return w to null
    }

    fun saveThen(enrollAfter: Boolean) {
        error = null
        val (w, err) = buildWorker()
        if (w == null) { error = err; return }
        val knownBefore = repo.ui.value.workers.map { it.id }.toSet()
        val msg = repo.saveWorker(w)
        if (msg != null) { error = msg; return }
        if (enrollAfter) {
            val id = if (!isNew) workerId else repo.ui.value.workers.firstOrNull { it.id !in knownBefore }?.id
            if (id != null) onEnroll(id) else error = "Could not open face enrollment. Try again."
        } else {
            onBack()
        }
    }

    Column(Modifier.fillMaxSize().background(Kp.Concrete).imePadding()) {
        KpTopBar(
            title = if (isNew) "Add person" else "Edit person",
            subtitle = if (isNew) "Saved on this phone, then synced" else null,
            onBack = onBack
        )
        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            KpCard {
                SectionLabel("DETAILS")
                Spacer(Modifier.height(6.dp))
                Text(
                    "Employee ID, full name and mobile number are required. Everything else is optional.",
                    style = MaterialTheme.typography.bodySmall,
                    color = Kp.Muted
                )
                Spacer(Modifier.height(10.dp))
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    KpTextField(
                        value = employeeId,
                        onValueChange = { employeeId = it; error = null },
                        label = "Employee ID",
                        placeholder = "e.g. EMP-001 or national ID"
                    )
                    KpTextField(
                        value = name,
                        onValueChange = { name = it; error = null },
                        label = "Full name",
                        placeholder = "e.g. Peter Otieno",
                        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words)
                    )
                    KpTextField(
                        value = phone,
                        onValueChange = { phone = it; error = null },
                        label = "Mobile number",
                        placeholder = "e.g. 0712 345 678",
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone)
                    )
                    KpTextField(
                        value = trade,
                        onValueChange = { trade = it; error = null },
                        label = "Trade (optional)",
                        placeholder = "e.g. Plumber, Electrician, Mason",
                        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words)
                    )
                    KpTextField(
                        value = notes,
                        onValueChange = { notes = it; error = null },
                        label = "Notes (optional)",
                        placeholder = "Certifications, tools, next of kin…",
                        singleLine = false,
                        minLines = 2,
                        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences)
                    )
                }
            }

            KpCard {
                SectionLabel("SITES THEY WORK AT (OPTIONAL)")
                Spacer(Modifier.height(6.dp))
                Text(
                    if (siteIds.isEmpty()) "No sites picked: they can clock in at any active site." else "They can only clock in at the sites picked here.",
                    style = MaterialTheme.typography.bodySmall,
                    color = Kp.Muted
                )
                Spacer(Modifier.height(10.dp))
                if (ui.sites.isEmpty()) {
                    Text(
                        "No sites have been created yet. You can still save this person and pick sites later.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = Kp.Muted
                    )
                } else {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        ui.sites.sortedBy { it.name.lowercase() }.forEach { site ->
                            val picked = site.id in siteIds
                            Row(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(50))
                                    .background(if (picked) Kp.Ink else Kp.Concrete)
                                    .border(1.dp, if (picked) Kp.Ink else Kp.Border, RoundedCornerShape(50))
                                    .clickable {
                                        siteIds = ArrayList(siteIds).apply { if (picked) remove(site.id) else add(site.id) }
                                    }
                                    .padding(horizontal = 13.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                if (picked) {
                                    Icon(Icons.Rounded.CheckCircle, contentDescription = null, tint = Kp.HiVis, modifier = Modifier.size(15.dp))
                                    Spacer(Modifier.width(5.dp))
                                }
                                Text(
                                    if (site.active) site.name else "${site.name} (closed)",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = if (picked) Kp.White else Kp.Ink
                                )
                            }
                        }
                    }
                    if (siteIds.isNotEmpty()) {
                        Spacer(Modifier.height(8.dp))
                        Text(
                            "Clear all",
                            style = MaterialTheme.typography.labelMedium,
                            color = Kp.Blueprint,
                            modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable { siteIds = ArrayList() }.padding(vertical = 4.dp, horizontal = 2.dp)
                        )
                    }
                }
            }

            if (role.canSeePayRates) {
                KpCard {
                    SectionLabel("PAY (OWNER ONLY, OPTIONAL)")
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "Only you can see these rates. They are stored in your private Master and Payroll sheets, never the public sheet or this phone for other roles.",
                        style = MaterialTheme.typography.bodySmall,
                        color = Kp.Muted
                    )
                    Spacer(Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        KpTextField(
                            value = dailyRate,
                            onValueChange = { dailyRate = it; error = null },
                            label = "Daily rate ($currency, optional)",
                            placeholder = "e.g. 1200",
                            modifier = Modifier.weight(1f),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal)
                        )
                        KpTextField(
                            value = overtimeRate,
                            onValueChange = { overtimeRate = it; error = null },
                            label = "OT rate / hour (optional)",
                            placeholder = "Auto if blank",
                            modifier = Modifier.weight(1f),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal)
                        )
                    }
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "Leave overtime blank to use the standard rule: daily rate ÷ hours per day × overtime multiplier.",
                        style = MaterialTheme.typography.bodySmall,
                        color = Kp.Muted
                    )
                }
            }

            KpCard {
                SectionLabel("FACE")
                Spacer(Modifier.height(10.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        Modifier.size(48.dp).clip(CircleShape).background(if (template != null) Kp.HiVis else Kp.ConcreteDeep),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            if (template != null) Icons.Rounded.CheckCircle else Icons.Rounded.Face,
                            contentDescription = null,
                            tint = Kp.Ink,
                            modifier = Modifier.size(26.dp)
                        )
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            when {
                                template != null -> "Face enrolled"
                                isNew -> "Not enrolled yet"
                                else -> "No face yet"
                            },
                            style = MaterialTheme.typography.titleMedium,
                            color = Kp.Ink
                        )
                        Text(
                            when {
                                template != null && worker?.consentAt?.isNotBlank() == true ->
                                    "Saved ${isoDateLabel(template.updatedAt)} · consent given ${isoDateLabel(worker.consentAt)}"
                                template != null -> "Saved ${isoDateLabel(template.updatedAt)}"
                                isNew -> "Save this person first, then enroll their face."
                                else -> "They can't clock in until their face is enrolled."
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = Kp.Muted
                        )
                    }
                }
                Spacer(Modifier.height(12.dp))
                KpSecondaryButton(
                    text = if (template != null) "Re-enroll face" else "Enroll face",
                    onClick = { saveThen(enrollAfter = true) },
                    icon = Icons.Rounded.CameraAlt,
                    modifier = Modifier.fillMaxWidth()
                )
                if (isNew) {
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "Enrolling saves this person's details first. You'll capture 3 quick looks at their face.",
                        style = MaterialTheme.typography.bodySmall,
                        color = Kp.Muted
                    )
                }
            }

            if (!isNew && role.canArchiveWorkers) {
                KpCard {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Active", style = MaterialTheme.typography.titleMedium, color = Kp.Ink)
                            Text(
                                if (active) "Shows at the gate and in payroll."
                                else "Archived: can't clock in, hidden from People and left out of payroll.",
                                style = MaterialTheme.typography.bodySmall,
                                color = Kp.Muted
                            )
                        }
                        Spacer(Modifier.width(10.dp))
                        KpSwitch(checked = active, onCheckedChange = { active = it })
                    }
                }
            }

            if (error != null) {
                Row(
                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Kp.FlareSoft).padding(12.dp),
                    verticalAlignment = Alignment.Top
                ) {
                    Icon(Icons.Rounded.Face, contentDescription = null, tint = Kp.FlareDeep, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(error!!, style = MaterialTheme.typography.bodyMedium, color = Color(0xFF6B1E07))
                }
            }

            KpPrimaryButton(
                text = if (isNew) "Save person" else "Save changes",
                onClick = { saveThen(enrollAfter = false) },
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}
