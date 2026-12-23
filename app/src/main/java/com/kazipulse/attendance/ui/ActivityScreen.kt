package com.kazipulse.attendance.ui

import android.app.DatePickerDialog
import android.app.TimePickerDialog
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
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
import androidx.compose.material.icons.rounded.CalendarToday
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Flag
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kazipulse.attendance.core.AppUi
import com.kazipulse.attendance.core.AttendanceEvent
import com.kazipulse.attendance.core.Role
import com.kazipulse.attendance.core.TimeFmt
import com.kazipulse.attendance.data.AppRepository
import com.kazipulse.attendance.ui.theme.BarlowCondensed
import com.kazipulse.attendance.ui.theme.Kp
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Calendar

private val NAIROBI: ZoneId = ZoneId.of("Africa/Nairobi")
private val TIME_24: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")

@Composable
fun ActivityScreen(repo: AppRepository, ui: AppUi) {
    var filter by rememberSaveable { mutableStateOf("ALL") }
    var detailId by rememberSaveable { mutableStateOf<String?>(null) }
    var adding by rememberSaveable { mutableStateOf(false) }
    val role = ui.role ?: Role.OPERATOR

    if (adding && role.canManualEvent) {
        ManualEntryScreen(repo, ui, onBack = { adding = false })
        return
    }

    val todayKey = TimeFmt.dayKey(System.currentTimeMillis())
    val todayEvents = ui.events.filter { TimeFmt.dayKey(it.at) == todayKey && !it.voided }
    val inCount = todayEvents.count { it.type == "IN" }
    val outCount = todayEvents.count { it.type == "OUT" }
    val issues = ui.events.count { it.isRejected || it.isPending || it.voidPending }

    val filtered = remember(ui.events, filter) {
        when (filter) {
            "IN" -> ui.events.filter { it.type == "IN" && !it.voided }
            "OUT" -> ui.events.filter { it.type == "OUT" && !it.voided }
            "MANUAL" -> ui.events.filter { it.method == "MANUAL" }
            "ISSUES" -> ui.events.filter { it.isRejected || it.isPending || it.voidPending }
            "VOIDED" -> ui.events.filter { it.voided && !it.voidPending }
            else -> ui.events
        }
    }
    val grouped = remember(filtered) {
        val map = LinkedHashMap<String, MutableList<AttendanceEvent>>()
        for (e in filtered) {
            val key = TimeFmt.dayKey(e.at)
            map.getOrPut(key) { mutableListOf() }.add(e)
        }
        map.toList()
    }

    Column(Modifier.fillMaxSize()) {
        // Today strip
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            KpCard(modifier = Modifier.weight(1f), contentPadding = PaddingValues(horizontal = 14.dp, vertical = 11.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        SectionLabel("TODAY AT THE GATES")
                        Spacer(Modifier.height(3.dp))
                        Row(verticalAlignment = Alignment.Bottom) {
                            Text(
                                inCount.toString(),
                                style = MaterialTheme.typography.headlineMedium.copy(fontFamily = BarlowCondensed, fontWeight = FontWeight.ExtraBold, fontSize = 28.sp),
                                color = Kp.Ink
                            )
                            Spacer(Modifier.width(4.dp))
                            Text("in", style = MaterialTheme.typography.bodySmall, color = Kp.Muted, modifier = Modifier.padding(bottom = 4.dp))
                            Spacer(Modifier.width(10.dp))
                            Text(
                                outCount.toString(),
                                style = MaterialTheme.typography.headlineMedium.copy(fontFamily = BarlowCondensed, fontWeight = FontWeight.ExtraBold, fontSize = 28.sp),
                                color = Kp.Ink
                            )
                            Spacer(Modifier.width(4.dp))
                            Text("out", style = MaterialTheme.typography.bodySmall, color = Kp.Muted, modifier = Modifier.padding(bottom = 4.dp))
                            if (issues > 0) {
                                Spacer(Modifier.width(10.dp))
                                Tag("$issues to check", Kp.FlareSoft, Kp.FlareDeep, Modifier.padding(bottom = 4.dp))
                            }
                        }
                    }
                }
            }
            if (role.canManualEvent) {
                Spacer(Modifier.width(10.dp))
                KpSmallButton(
                    text = "Add manual",
                    onClick = { adding = true },
                    icon = Icons.Rounded.Add,
                    container = Kp.Ink,
                    contentColor = Kp.White
                )
            }
        }
        Spacer(Modifier.height(10.dp))

        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            val chips = listOf(
                "ALL" to "All",
                "IN" to "Clock-ins",
                "OUT" to "Clock-outs",
                "MANUAL" to "Manual",
                "ISSUES" to if (issues > 0) "Needs sync ($issues)" else "Needs sync",
                "VOIDED" to "Voided"
            )
            chips.forEach { (key, label) ->
                val selected = filter == key
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .background(if (selected) Kp.Ink else Kp.Card)
                        .border(1.dp, if (selected) Kp.Ink else Kp.Border, RoundedCornerShape(50))
                        .clickable { filter = key }
                        .padding(horizontal = 13.dp, vertical = 8.dp)
                ) {
                    Text(label, style = MaterialTheme.typography.labelMedium, color = if (selected) Kp.White else Kp.Ink)
                }
            }
        }
        Spacer(Modifier.height(6.dp))

        if (filtered.isEmpty()) {
            EmptyState(
                icon = Icons.Rounded.History,
                title = if (ui.events.isEmpty()) "No attendance yet" else "Nothing in this view",
                body = if (ui.events.isEmpty()) "Use the Gate tab to clock people in with their face. Every entry shows up here, newest first."
                else "Try another filter above.",
                modifier = Modifier.fillMaxSize()
            )
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                grouped.forEach { (dayKey, events) ->
                    item(key = "h_$dayKey") {
                        val date = runCatching { LocalDate.parse(dayKey) }.getOrNull()
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 2.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                TimeFmt.dayLabel(events.first().at).uppercase(),
                                style = MaterialTheme.typography.labelSmall.copy(letterSpacing = 1.2.sp),
                                color = Kp.Ink
                            )
                            if (date != null) {
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    TimeFmt.shortDate(date),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = Kp.Muted
                                )
                            }
                            Spacer(Modifier.weight(1f))
                            Text(
                                "${events.size} ${if (events.size == 1) "entry" else "entries"}",
                                style = MaterialTheme.typography.bodySmall,
                                color = Kp.Muted
                            )
                        }
                    }
                    items(events, key = { it.id }) { event ->
                        EventRow(event) { detailId = event.id }
                    }
                }
            }
        }
    }

    val detailEvent = detailId?.let { id -> ui.events.firstOrNull { it.id == id } }
    if (detailEvent != null) {
        EventDetailDialog(repo, ui, detailEvent, onDismiss = { detailId = null })
    } else if (detailId != null) {
        LaunchedEffect(detailId) { detailId = null }
    }
}

@Composable
private fun EventRow(event: AttendanceEvent, onClick: () -> Unit) {
    val dim = event.voided
    KpCard(onClick = onClick, contentPadding = PaddingValues(horizontal = 12.dp, vertical = 11.dp), modifier = Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.width(52.dp)) {
                Text(
                    TimeFmt.time(event.at),
                    style = MaterialTheme.typography.titleMedium.copy(
                        fontFamily = BarlowCondensed,
                        fontWeight = FontWeight.Bold,
                        fontSize = 21.sp
                    ),
                    color = if (dim) Kp.MutedLight else Kp.Ink
                )
                Text(
                    event.method,
                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.sp, letterSpacing = 0.8.sp),
                    color = Kp.Muted
                )
            }
            Box(Modifier.width(1.dp).height(38.dp).background(Kp.Border))
            Spacer(Modifier.width(11.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    ActionChip(event.type, modifier = if (dim) Modifier.clip(RoundedCornerShape(10.dp)) else Modifier)
                    Spacer(Modifier.width(8.dp))
                    Text(
                        event.workerName,
                        style = MaterialTheme.typography.titleMedium,
                        color = if (dim) Kp.Muted else Kp.Ink,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        textDecoration = if (dim) TextDecoration.LineThrough else null,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                }
                Spacer(Modifier.height(3.dp))
                Text(
                    buildString {
                        append(event.siteName.ifBlank { "Unknown site" })
                        if (event.operatorName.isNotBlank()) append(" · by ${event.operatorName}")
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = Kp.Muted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (event.voided || event.isRejected || event.isPending || event.voidPending) {
                    Spacer(Modifier.height(6.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        when {
                            event.isRejected -> Tag("NOT SAVED", Kp.FlareSoft, Kp.FlareDeep)
                            event.voidPending -> Tag("VOIDING…", Kp.ConcreteDeep, Kp.Ink)
                            event.voided -> Tag("VOIDED", Kp.ConcreteDeep, Kp.Muted)
                            event.isPending -> Tag("WAITING TO SYNC", Kp.BlueprintSoft, Kp.Blueprint)
                        }
                    }
                }
            }
            Icon(Icons.Rounded.ChevronRight, contentDescription = null, tint = Kp.MutedLight, modifier = Modifier.size(20.dp))
        }
    }
}

@Composable
private fun EventDetailDialog(repo: AppRepository, ui: AppUi, event: AttendanceEvent, onDismiss: () -> Unit) {
    val scope = rememberCoroutineScope()
    val role = ui.role ?: Role.OPERATOR
    var voidMode by remember(event.id) { mutableStateOf(false) }
    var reason by remember(event.id) { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }

    KpDialog(
        onDismiss = onDismiss,
        title = if (voidMode) "Void this entry?" else "${event.workerName} · ${event.type}",
        confirmText = when {
            busy -> "Working…"
            voidMode -> "Void entry"
            event.isRejected -> "Remove entry"
            !event.synced && !event.voided -> "Remove entry"
            else -> null
        },
        onConfirm = {
            if (busy) return@KpDialog
            busy = true
            when {
                voidMode -> scope.launch {
                    repo.undoOrVoid(event.id, reason.ifBlank { null })
                    busy = false
                    onDismiss()
                }
                event.isRejected -> {
                    repo.removeRejectedEvent(event.id)
                    onDismiss()
                }
                !event.synced && !event.voided -> scope.launch {
                    repo.undoOrVoid(event.id)
                    busy = false
                    onDismiss()
                }
            }
        },
        confirmEnabled = !busy && (!voidMode || true),
        destructive = true,
        dismissText = if (voidMode) "Keep entry" else "Close",
        content = {
            if (voidMode) {
                Text(
                    "Voiding keeps the entry on record but removes it from attendance and payroll. The public sheet shows it as voided.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = Kp.Muted
                )
                KpTextField(
                    value = reason,
                    onValueChange = { reason = it.take(140) },
                    label = "Reason (optional)",
                    placeholder = "e.g. Wrong person scanned, test scan"
                )
            } else {
                DetailLine("Time", "${TimeFmt.fullDayLabel(TimeFmt.localDate(event.at))} · ${TimeFmt.time(event.at)}")
                DetailLine("Site", event.siteName.ifBlank { "Unknown site" })
                DetailLine("Method", if (event.method == "FACE") "Face scan" else "Manual entry")
                DetailLine("Recorded by", event.operatorName.ifBlank { "—" })
                if (event.trade.isNotBlank()) DetailLine("Trade", event.trade)
                if (event.note.isNotBlank()) DetailLine("Note", event.note)
                DetailLine(
                    "Status",
                    when {
                        event.isRejected -> "Not saved: ${event.syncError}"
                        event.voided && event.voidPending -> "Void waiting to sync"
                        event.voided -> "Voided by ${event.voidedBy.ifBlank { "—" }}${if (event.voidReason.isNotBlank()) " · ${event.voidReason}" else ""}"
                        !event.synced -> "Waiting to sync"
                        else -> "Synced"
                    }
                )
                if (event.voided && event.voidedAt.isNotBlank()) {
                    DetailLine("Voided at", event.voidedAt.take(16).replace("T", " "))
                }

                if (!event.voided) {
                    when {
                        event.isRejected -> {
                            Text(
                                "This entry was not accepted by the server. You can try again or remove it from this phone.",
                                style = MaterialTheme.typography.bodySmall,
                                color = Kp.Muted
                            )
                            KpSecondaryButton(
                                text = "Try syncing again",
                                onClick = {
                                    repo.retryRejectedEvent(event.id)
                                    onDismiss()
                                },
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                        !event.synced -> {
                            Text(
                                "This entry hasn't been sent to the sheet yet. Removing it here deletes it for good.",
                                style = MaterialTheme.typography.bodySmall,
                                color = Kp.Muted
                            )
                        }
                        event.synced && role.canVoid -> {
                            KpSecondaryButton(
                                text = "Void entry…",
                                onClick = { voidMode = true },
                                modifier = Modifier.fillMaxWidth(),
                                contentColor = Kp.FlareDeep,
                                borderColor = Kp.FlareDeep
                            )
                        }
                        event.synced && !role.canVoid -> {
                            Text(
                                "Only an owner or admin can void a synced entry. Ask your supervisor if this is a mistake.",
                                style = MaterialTheme.typography.bodySmall,
                                color = Kp.Muted
                            )
                        }
                    }
                }
            }
        }
    )
}

@Composable
private fun DetailLine(label: String, value: String) {
    Column {
        Text(label.uppercase(), style = MaterialTheme.typography.labelSmall.copy(letterSpacing = 1.sp), color = Kp.Muted)
        Text(value, style = MaterialTheme.typography.bodyLarge, color = Kp.Ink)
    }
}

@Composable
private fun ManualEntryScreen(repo: AppRepository, ui: AppUi, onBack: () -> Unit) {
    val context = LocalContext.current
    val defaultTime = remember {
        Instant.now().atZone(NAIROBI)
    }
    var workerId by rememberSaveable { mutableStateOf("") }
    var siteId by rememberSaveable { mutableStateOf(ui.activeSites.firstOrNull()?.id.orEmpty()) }
    var type by rememberSaveable { mutableStateOf("IN") }
    var dateIso by rememberSaveable { mutableStateOf(defaultTime.toLocalDate().toString()) }
    var timeIso by rememberSaveable { mutableStateOf(defaultTime.toLocalTime().withSecond(0).withNano(0).toString()) }
    var note by rememberSaveable { mutableStateOf("") }
    var pickWorker by remember { mutableStateOf(false) }
    var pickSite by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    BackHandler(onBack = onBack)

    val worker = ui.workers.firstOrNull { it.id == workerId }
    val site = ui.sites.firstOrNull { it.id == siteId }
    val date = runCatching { LocalDate.parse(dateIso) }.getOrDefault(defaultTime.toLocalDate())
    val time = runCatching { LocalTime.parse(timeIso) }.getOrDefault(defaultTime.toLocalTime())
    val activeWorkers = ui.workers.filter { it.active }.sortedBy { it.name.lowercase() }

    Column(Modifier.fillMaxSize().background(Kp.Concrete).imePadding()) {
        KpTopBar(
            title = "Add manual entry",
            subtitle = "For missed scans or phone problems",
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
                SectionLabel("WHO AND WHERE")
                Spacer(Modifier.height(10.dp))
                PickerField(
                    label = "Person",
                    value = worker?.name.orEmpty(),
                    placeholder = "Choose a person",
                    icon = Icons.Rounded.Person,
                    onClick = { pickWorker = true }
                )
                Spacer(Modifier.height(10.dp))
                PickerField(
                    label = "Site",
                    value = site?.name.orEmpty(),
                    placeholder = "Choose a site",
                    icon = Icons.Rounded.Flag,
                    onClick = { pickSite = true }
                )
            }
            KpCard {
                SectionLabel("WHEN")
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    PickerField(
                        label = "Date",
                        value = TimeFmt.fullDayLabel(date),
                        placeholder = "Pick date",
                        icon = Icons.Rounded.CalendarToday,
                        onClick = {
                            DatePickerDialog(
                                context,
                                { _, y, m, d ->
                                    dateIso = LocalDate.of(y, m + 1, d).toString()
                                    error = null
                                },
                                date.year,
                                date.monthValue - 1,
                                date.dayOfMonth
                            ).show()
                        },
                        modifier = Modifier.weight(1.25f)
                    )
                    PickerField(
                        label = "Time",
                        value = time.format(TIME_24),
                        placeholder = "Pick time",
                        icon = Icons.Rounded.Schedule,
                        onClick = {
                            TimePickerDialog(
                                context,
                                { _, h, min ->
                                    timeIso = LocalTime.of(h, min).toString()
                                    error = null
                                },
                                time.hour,
                                time.minute,
                                true
                            ).show()
                        },
                        modifier = Modifier.weight(0.75f)
                    )
                }
            }
            KpCard {
                SectionLabel("CLOCK IN OR OUT")
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    listOf("IN" to "Clock in", "OUT" to "Clock out").forEach { (value, label) ->
                        val selected = type == value
                        Row(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(14.dp))
                                .background(if (selected) Kp.HiVis else Kp.Concrete)
                                .border(1.5.dp, if (selected) Kp.Ink else Kp.Border, RoundedCornerShape(14.dp))
                                .clickable { type = value }
                                .padding(vertical = 13.dp),
                            horizontalArrangement = Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                Icons.Rounded.Schedule,
                                contentDescription = null,
                                tint = if (selected) Kp.Ink else Kp.Muted,
                                modifier = Modifier.size(17.dp)
                            )
                            Spacer(Modifier.width(7.dp))
                            Text(
                                label,
                                style = MaterialTheme.typography.labelLarge,
                                color = if (selected) Kp.Ink else Kp.Muted
                            )
                        }
                    }
                }
                Spacer(Modifier.height(12.dp))
                KpTextField(
                    value = note,
                    onValueChange = { note = it.take(140) },
                    label = "Reason / note",
                    placeholder = "e.g. Phone camera failed at gate",
                    keyboardOptions = KeyboardOptions(capitalization = androidx.compose.ui.text.input.KeyboardCapitalization.Sentences),
                    singleLine = false,
                    minLines = 2
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Kp.BlueprintSoft).padding(12.dp),
                verticalAlignment = Alignment.Top
            ) {
                Icon(Icons.Rounded.WarningAmber, contentDescription = null, tint = Kp.Blueprint, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(
                    "Manual entries are marked MANUAL on the public sheet and include your name as the recorder. Use them only when a face scan was not possible.",
                    style = MaterialTheme.typography.bodySmall,
                    color = Color(0xFF12316B)
                )
            }
            if (error != null) {
                Row(
                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Kp.FlareSoft).padding(12.dp),
                    verticalAlignment = Alignment.Top
                ) {
                    Icon(Icons.Rounded.WarningAmber, contentDescription = null, tint = Kp.FlareDeep, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(error!!, style = MaterialTheme.typography.bodyMedium, color = Color(0xFF6B1E07))
                }
            }
            KpPrimaryButton(
                text = "Save entry",
                onClick = {
                    val at = date.atTime(time).atZone(NAIROBI).toInstant().toEpochMilli()
                    val msg = repo.addManualEvent(workerId, siteId, type, at, note)
                    if (msg != null) error = msg else onBack()
                },
                modifier = Modifier.fillMaxWidth()
            )
        }
    }

    if (pickWorker) {
        SelectionDialog(
            title = "Choose a person",
            items = activeWorkers.map { it.id to (it.name + if (it.trade.isNotBlank()) " · ${it.trade}" else "") },
            selectedId = workerId,
            emptyText = "No active people yet. Add someone in the People tab first.",
            onPick = { workerId = it; pickWorker = false; error = null },
            onDismiss = { pickWorker = false }
        )
    }
    if (pickSite) {
        SelectionDialog(
            title = "Choose a site",
            items = ui.activeSites.map { it.id to it.name },
            selectedId = siteId,
            emptyText = "No active sites yet. Add one in Settings → Sites.",
            onPick = { siteId = it; pickSite = false; error = null },
            onDismiss = { pickSite = false }
        )
    }
}

@Composable
private fun PickerField(
    label: String,
    value: String,
    placeholder: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(modifier = modifier) {
        Text(label.uppercase(), style = MaterialTheme.typography.labelSmall.copy(letterSpacing = 0.9.sp), color = Kp.Muted)
        Spacer(Modifier.height(4.dp))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(Kp.Concrete)
                .border(1.dp, Kp.Border, RoundedCornerShape(14.dp))
                .clickable(onClick = onClick)
                .padding(horizontal = 12.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(icon, contentDescription = null, tint = Kp.Muted, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text(
                value.ifBlank { placeholder },
                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = if (value.isBlank()) FontWeight.Normal else FontWeight.SemiBold),
                color = if (value.isBlank()) Kp.MutedLight else Kp.Ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
        }
    }
}

@Composable
private fun SelectionDialog(
    title: String,
    items: List<Pair<String, String>>,
    selectedId: String,
    emptyText: String,
    onPick: (String) -> Unit,
    onDismiss: () -> Unit
) {
    KpDialog(onDismiss = onDismiss, title = title, dismissText = "Close") {
        if (items.isEmpty()) {
            Text(emptyText, style = MaterialTheme.typography.bodyMedium, color = Kp.Muted)
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxWidth().heightIn(max = 360.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                items(items, key = { it.first }) { (id, label) ->
                    val selected = id == selectedId
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(if (selected) Kp.HiVis else Kp.Concrete)
                            .clickable { onPick(id) }
                            .padding(horizontal = 12.dp, vertical = 11.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            label,
                            style = MaterialTheme.typography.bodyLarge.copy(fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal),
                            color = Kp.Ink,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }
        }
    }
}
