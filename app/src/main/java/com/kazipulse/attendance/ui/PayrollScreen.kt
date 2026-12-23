package com.kazipulse.attendance.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ChevronLeft
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Payments
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kazipulse.attendance.core.AppUi
import com.kazipulse.attendance.core.Money
import com.kazipulse.attendance.core.PayrollReport
import com.kazipulse.attendance.core.PayrollRow
import com.kazipulse.attendance.core.Role
import com.kazipulse.attendance.core.TimeFmt
import com.kazipulse.attendance.core.formatDuration
import com.kazipulse.attendance.data.AppRepository
import com.kazipulse.attendance.ui.theme.BarlowCondensed
import com.kazipulse.attendance.ui.theme.Kp
import kotlinx.coroutines.launch
import java.time.LocalDate

fun flagLabel(flag: String): String = when (flag) {
    "running" -> "Still clocked in today"
    "missing_out" -> "Missing clock-out"
    "long_shift" -> "Shift over 16h"
    "duplicate_in" -> "Extra clock-in"
    "unmatched_out" -> "Clock-out without clock-in"
    else -> flag.replace('_', ' ')
}

fun openLink(context: android.content.Context, url: String) {
    if (url.isBlank()) return
    runCatching {
        val intent = if (url.startsWith("http://") || url.startsWith("https://")) {
            Intent(Intent.ACTION_VIEW, Uri.parse(url))
        } else {
            Intent(Intent.ACTION_VIEW, Uri.parse("https://$url"))
        }
        context.startActivity(intent)
    }
}

@Composable
fun PayrollScreen(repo: AppRepository, ui: AppUi, onGoToSettings: () -> Unit) {
    if (ui.role != Role.OWNER) {
        EmptyState(
            icon = Icons.Rounded.Payments,
            title = "Owner only",
            body = "Weekly pay, daily rates and overtime are private to the owner. Talk to the owner if you need a payroll question answered.",
            modifier = Modifier.fillMaxSize()
        )
        return
    }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val thisWeek = TimeFmt.currentWeekStart()
    var weekStartIso by rememberSaveable { mutableStateOf(thisWeek.toString()) }
    val weekStart = runCatching { LocalDate.parse(weekStartIso) }.getOrDefault(thisWeek)
    val existing = ui.payroll

    LaunchedEffect(weekStartIso) {
        repo.refreshPayroll(weekStartIso)
    }
    val refresh = { scope.launch { repo.refreshPayroll(weekStartIso) }; Unit }

    Column(Modifier.fillMaxSize()) {
        // Week navigator
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .clip(RoundedCornerShape(18.dp))
                .background(Kp.Card)
                .padding(horizontal = 4.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = { weekStartIso = weekStart.minusWeeks(1).toString() }) {
                Icon(Icons.Rounded.ChevronLeft, contentDescription = "Previous week", tint = Kp.Ink)
            }
            Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    "WEEK OF ${TimeFmt.weekRangeLabel(weekStart).uppercase()}",
                    style = MaterialTheme.typography.titleSmall.copy(
                        fontFamily = BarlowCondensed,
                        fontWeight = FontWeight.Bold,
                        fontSize = 18.sp,
                        letterSpacing = 0.8.sp
                    ),
                    color = Kp.Ink
                )
                Text(
                    if (weekStart == thisWeek) "This week · Monday to Sunday" else "Monday to Sunday · Nairobi time",
                    style = MaterialTheme.typography.bodySmall,
                    color = Kp.Muted
                )
            }
            IconButton(
                onClick = {
                    if (weekStart < thisWeek) weekStartIso = weekStart.plusWeeks(1).toString()
                },
                enabled = weekStart < thisWeek
            ) {
                Icon(
                    Icons.Rounded.ChevronRight,
                    contentDescription = "Next week",
                    tint = if (weekStart < thisWeek) Kp.Ink else Kp.Border
                )
            }
        }
        Spacer(Modifier.height(10.dp))

        val report = existing?.takeIf { it.weekStart == weekStartIso }
        val enabled = ui.payrollSettings?.payrollEnabled ?: true

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            if (!enabled) {
                item {
                    InfoCard(
                        tint = Kp.FlareSoft,
                        iconTint = Kp.FlareDeep,
                        text = "Payroll is turned off in workspace settings, so pay is not calculated. Your attendance is still recorded.",
                        actionText = "Open payroll settings",
                        onAction = onGoToSettings
                    )
                }
            }
            if (report != null) {
                item { PayrollTotalsCard(report, ui.payrollLoading, onRefresh = refresh) }
                if (ui.payrollError != null && !ui.payrollLoading) {
                    item {
                        InfoCard(
                            tint = Kp.FlareSoft,
                            iconTint = Kp.FlareDeep,
                            text = "Couldn't refresh: ${ui.payrollError}",
                            actionText = "Try again",
                            onAction = refresh
                        )
                    }
                }
                if (report.rows.isEmpty()) {
                    item {
                        EmptyState(
                            icon = Icons.Rounded.Payments,
                            title = "No paid days this week",
                            body = if (report.excludedUnsalaried > 0) "Nobody with a daily rate has clocked in this week yet. ${report.excludedUnsalaried} active ${if (report.excludedUnsalaried == 1) "person has" else "people have"} no daily rate set."
                            else "No one has clocked in this week yet. Pay appears as soon as a shift is recorded."
                        )
                    }
                } else {
                    items(report.rows, key = { it.workerId }) { row -> PayrollRowCard(row, report) }
                }
                if (report.excludedUnsalaried > 0 && report.rows.isNotEmpty()) {
                    item {
                        Text(
                            "${report.excludedUnsalaried} active ${if (report.excludedUnsalaried == 1) "person is" else "people are"} not shown because no daily rate is set. Add their rate in People (owner only).",
                            style = MaterialTheme.typography.bodySmall,
                            color = Kp.Muted,
                            modifier = Modifier.padding(horizontal = 4.dp, vertical = 6.dp)
                        )
                    }
                }
                val sheet = ui.payrollSheetUrl()
                if (sheet.isNotBlank()) {
                    item {
                        KpCard(onClick = { openLink(context, sheet) }) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Box(Modifier.size(38.dp).clip(CircleShape).background(Kp.BlueprintSoft), contentAlignment = Alignment.Center) {
                                    Icon(Icons.Rounded.OpenInNew, contentDescription = null, tint = Kp.Blueprint, modifier = Modifier.size(19.dp))
                                }
                                Spacer(Modifier.width(11.dp))
                                Column(Modifier.weight(1f)) {
                                    Text("Private payroll sheet", style = MaterialTheme.typography.titleMedium, color = Kp.Ink)
                                    Text("Open the owner-only Google Sheet with rates and weekly pay", style = MaterialTheme.typography.bodySmall, color = Kp.Muted)
                                }
                            }
                        }
                    }
                }
                item {
                    PayrollNotes(report)
                }
            } else if (ui.payrollError != null && !ui.payrollLoading) {
                item {
                    InfoCard(
                        tint = Kp.FlareSoft,
                        iconTint = Kp.FlareDeep,
                        text = ui.payrollError ?: "Couldn't load payroll.",
                        actionText = "Try again",
                        onAction = refresh
                    )
                }
            } else {
                item {
                    KpCard(modifier = Modifier.fillMaxWidth()) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            KpLoader()
                            Spacer(Modifier.width(12.dp))
                            Text("Calculating this week's pay…", style = MaterialTheme.typography.bodyLarge, color = Kp.Ink)
                        }
                    }
                }
            }
        }
    }
}

private fun AppUi.payrollSheetUrl(): String {
    // The owner sync response carries the private payroll sheet URL on the org object.
    val direct = org?.payrollSheetUrl.orEmpty()
    return direct
}

@Composable
private fun PayrollTotalsCard(report: PayrollReport, loading: Boolean, onRefresh: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(24.dp))
            .background(Kp.Ink)
    ) {
        HazardStrip(height = 9.dp)
        Column(Modifier.padding(18.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "WEEK TOTAL",
                    style = MaterialTheme.typography.labelSmall.copy(letterSpacing = 1.3.sp),
                    color = Kp.HiVis,
                    modifier = Modifier.weight(1f)
                )
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .background(Kp.InkSoft)
                        .clickable(enabled = !loading) { onRefresh() }
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (loading) {
                        KpLoader(modifier = Modifier.size(14.dp), color = Kp.HiVis)
                    } else {
                        Icon(Icons.Rounded.Refresh, contentDescription = null, tint = Kp.HiVis, modifier = Modifier.size(15.dp))
                    }
                    Spacer(Modifier.width(5.dp))
                    Text(if (loading) "Calculating…" else "Refresh", style = MaterialTheme.typography.labelMedium, color = Kp.White)
                }
            }
            Spacer(Modifier.height(8.dp))
            Text(
                Money.format(report.totals.totalPay, report.currency),
                style = MaterialTheme.typography.displayMedium.copy(
                    fontFamily = BarlowCondensed,
                    fontWeight = FontWeight.ExtraBold,
                    fontSize = 46.sp
                ),
                color = Kp.White
            )
            Spacer(Modifier.height(4.dp))
            Text(
                "Base ${Money.format(report.totals.basePay, report.currency)}  ·  Overtime ${Money.format(report.totals.overtimePay, report.currency)}",
                style = MaterialTheme.typography.bodySmall,
                color = Kp.MutedLight
            )
            Spacer(Modifier.height(14.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TotalsStat("PEOPLE", report.totals.workers.toString(), Modifier.weight(1f))
                TotalsStat("DAYS", report.totals.daysWorked.toString(), Modifier.weight(1f))
                TotalsStat("HOURS", formatDuration(report.totals.minutes), Modifier.weight(1.3f))
                TotalsStat("OVERTIME", formatDuration(report.totals.overtimeMinutes), Modifier.weight(1.3f))
            }
        }
    }
}

@Composable
private fun TotalsStat(label: String, value: String, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .background(Kp.InkSoft)
            .padding(horizontal = 8.dp, vertical = 9.dp)
    ) {
        Text(label, style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.sp, letterSpacing = 1.sp), color = Kp.MutedLight)
        Spacer(Modifier.height(2.dp))
        Text(
            value,
            style = MaterialTheme.typography.titleMedium.copy(fontFamily = BarlowCondensed, fontWeight = FontWeight.Bold, fontSize = 19.sp),
            color = Kp.White,
            maxLines = 1
        )
    }
}

@Composable
private fun PayrollRowCard(row: PayrollRow, report: PayrollReport) {
    val currency = report.currency
    KpCard(modifier = Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Avatar(row.name, size = 42.dp)
            Spacer(Modifier.width(11.dp))
            Column(Modifier.weight(1f)) {
                Text(row.name, style = MaterialTheme.typography.titleMedium, color = Kp.Ink, maxLines = 1)
                Text(
                    buildString {
                        if (row.trade.isNotBlank()) append(row.trade)
                        if (row.trade.isNotBlank()) append(" · ")
                        append("${row.daysWorked} ${if (row.daysWorked == 1) "day" else "days"} · ${formatDuration(row.minutes)}")
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = Kp.Muted
                )
            }
            Column(horizontalAlignment = Alignment.End) {
                Text(
                    Money.format(row.totalPay, currency),
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                    color = Kp.Ink
                )
                if (row.overtimePay > 0) {
                    Text(
                        "+${Money.format(row.overtimePay, currency)} OT",
                        style = MaterialTheme.typography.bodySmall,
                        color = Kp.FlareDeep
                    )
                }
            }
        }
        Spacer(Modifier.height(10.dp))
        Box(Modifier.fillMaxWidth().height(1.dp).background(Kp.Border))
        Spacer(Modifier.height(10.dp))
        Row(modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.weight(1f)) {
                Text("BASE", style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.sp, letterSpacing = 0.9.sp), color = Kp.Muted)
                Spacer(Modifier.height(2.dp))
                Text(
                    "${row.daysWorked} × ${Money.plain(row.dailyRate)} = ${Money.plain(row.basePay)}",
                    style = MaterialTheme.typography.bodyMedium,
                    color = Kp.Ink
                )
            }
            if (row.overtimeMinutes > 0) {
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text("OVERTIME", style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.sp, letterSpacing = 0.9.sp), color = Kp.Muted)
                    Spacer(Modifier.height(2.dp))
                    Text(
                        "${formatDuration(row.overtimeMinutes)} × ${Money.plain(row.overtimeRate)}/h${if (row.overtimeRateDerived) " (auto)" else ""} = ${Money.plain(row.overtimePay)}",
                        style = MaterialTheme.typography.bodyMedium,
                        color = Kp.Ink
                    )
                }
            }
        }
        if (row.flags.isNotEmpty()) {
            Spacer(Modifier.height(10.dp))
            Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                row.flags.forEach { flag ->
                    Row(
                        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(Kp.FlareSoft).padding(horizontal = 9.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(Icons.Rounded.WarningAmber, contentDescription = null, tint = Kp.FlareDeep, modifier = Modifier.size(14.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(flagLabel(flag), style = MaterialTheme.typography.bodySmall, color = Color(0xFF6B1E07))
                    }
                }
            }
        }
    }
}

@Composable
private fun PayrollNotes(report: PayrollReport) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 4.dp)) {
        Text(
            "How this week is counted",
            style = MaterialTheme.typography.titleSmall,
            color = Kp.Ink
        )
        Spacer(Modifier.height(4.dp))
        Text(
            "• A day is paid once when a shift has a clock-in, counted on the day it started (Nairobi time).\n" +
                "• Standard day: ${formatDuration(report.standardDailyMinutes)}. Anything longer earns overtime at ${report.overtimeMultiplier}× the hourly rate, or the custom overtime rate if one is set.\n" +
                "• Still-open shifts on today's date are paid as running time; open shifts from earlier days need a fix (see flags).\n" +
                "• Pay only includes synced entries. Tap Refresh after a gate was offline.",
            style = MaterialTheme.typography.bodySmall,
            color = Kp.Muted
        )
        if (report.generatedAt.isNotBlank()) {
            Spacer(Modifier.height(6.dp))
            Text(
                "Calculated on the server at ${report.generatedAt.take(16).replace("T", " ")} UTC from synced attendance.",
                style = MaterialTheme.typography.bodySmall,
                color = Kp.MutedLight
            )
        }
    }
}

@Composable
private fun InfoCard(
    tint: Color,
    iconTint: Color,
    text: String,
    actionText: String? = null,
    onAction: (() -> Unit)? = null
) {
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(tint).padding(14.dp)) {
        Row(verticalAlignment = Alignment.Top) {
            Icon(Icons.Rounded.WarningAmber, contentDescription = null, tint = iconTint, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text(text, style = MaterialTheme.typography.bodyMedium, color = Kp.Ink, modifier = Modifier.weight(1f))
        }
        if (actionText != null && onAction != null) {
            Spacer(Modifier.height(8.dp))
            KpSmallButton(text = actionText, onClick = onAction, container = Kp.Ink, contentColor = Kp.White)
        }
    }
}
