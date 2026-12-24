package com.kazipulse.attendance.data

import com.kazipulse.attendance.core.AttendanceEvent
import com.kazipulse.attendance.core.FaceTemplate
import com.kazipulse.attendance.core.Org
import com.kazipulse.attendance.core.PayrollReport
import com.kazipulse.attendance.core.PayrollRow
import com.kazipulse.attendance.core.PayrollSettings
import com.kazipulse.attendance.core.PayrollTotals
import com.kazipulse.attendance.core.Role
import com.kazipulse.attendance.core.Site
import com.kazipulse.attendance.core.TeamUser
import com.kazipulse.attendance.core.Worker
import com.kazipulse.attendance.core.WorkspaceSettings
import org.json.JSONArray
import org.json.JSONObject

data class Rejection(val entity: String, val id: String, val code: String, val message: String)

data class TemplateWire(val workerId: String, val updatedAt: String, val vectors: List<String>)

/** JSON boundary for the Apps Script API. Kept free of Android classes so it can be unit tested on the JVM. */
object Dto {
    fun JSONObject.str(key: String, fallback: String = ""): String {
        val v = opt(key)
        return if (v == null || v === JSONObject.NULL) fallback else v.toString()
    }

    fun JSONObject.longOr(key: String, fallback: Long): Long {
        val v = opt(key)
        return when (v) {
            is Number -> v.toLong()
            is String -> v.toLongOrNull() ?: fallback
            else -> fallback
        }
    }

    fun JSONObject.intOr(key: String, fallback: Int): Int = longOr(key, fallback.toLong()).toInt()

    fun JSONObject.dblOr(key: String, fallback: Double): Double {
        val v = opt(key)
        return when (v) {
            is Number -> v.toDouble()
            is String -> v.toDoubleOrNull() ?: fallback
            else -> fallback
        }
    }

    fun JSONObject.nullableDbl(key: String): Double? {
        val v = opt(key)
        return when (v) {
            is Number -> v.toDouble()
            is String -> v.toDoubleOrNull()
            else -> null
        }
    }

    fun JSONObject.boolOr(key: String, fallback: Boolean): Boolean {
        val v = opt(key)
        return when (v) {
            is Boolean -> v
            is String -> v.equals("true", true)
            is Number -> v.toInt() != 0
            else -> fallback
        }
    }

    // ---------------------------------------------------------------- workspace

    fun parseOrg(o: JSONObject?): Org? {
        if (o == null) return null
        return Org(
            name = o.str("name", "My Company"),
            currency = o.str("currency", "KES"),
            timezone = o.str("timezone", "Africa/Nairobi"),
            publicSheetUrl = o.str("publicSheetUrl"),
            payrollSheetUrl = o.str("payrollSheetUrl")
        )
    }

    fun parseWorkspaceSettings(o: JSONObject?) = WorkspaceSettings(
        companyName = o?.str("companyName", "My Company") ?: "My Company",
        currency = o?.str("currency", "KES") ?: "KES",
        recognitionThreshold = (o?.dblOr("recognitionThreshold", 0.50) ?: 0.50).coerceIn(0.40, 0.85),
        defaultCamera = if (o?.str("defaultCamera", "back") == "front") "front" else "back",
        haptics = o?.boolOr("haptics", true) ?: true,
        autoSync = o?.boolOr("autoSync", true) ?: true
    )

    fun workspaceSettingsJson(s: WorkspaceSettings): JSONObject = JSONObject().apply {
        put("companyName", s.companyName)
        put("currency", s.currency)
        put("recognitionThreshold", s.recognitionThreshold)
        put("defaultCamera", s.defaultCamera)
        put("haptics", s.haptics)
        put("autoSync", s.autoSync)
    }

    fun parsePayrollSettings(o: JSONObject?) = PayrollSettings(
        payrollEnabled = o?.boolOr("payrollEnabled", true) ?: true,
        standardDailyMinutes = (o?.intOr("standardDailyMinutes", 480) ?: 480).coerceIn(60, 720),
        overtimeMultiplier = (o?.dblOr("overtimeMultiplier", 1.5) ?: 1.5).coerceIn(1.0, 3.0),
        weekStart = "monday"
    )

    fun payrollSettingsJson(s: PayrollSettings): JSONObject = JSONObject().apply {
        put("payrollEnabled", s.payrollEnabled)
        put("standardDailyMinutes", s.standardDailyMinutes)
        put("overtimeMultiplier", s.overtimeMultiplier)
    }

    // ---------------------------------------------------------------- sites

    fun parseSite(o: JSONObject): Site = Site(
        id = o.str("id"),
        name = o.str("name"),
        address = o.str("address"),
        active = o.boolOr("active", true),
        updatedAt = o.str("updatedAt")
    )

    fun parseSites(arr: JSONArray?): List<Site> {
        val out = mutableListOf<Site>()
        if (arr == null) return out
        for (i in 0 until arr.length()) arr.optJSONObject(i)?.let { out.add(parseSite(it)) }
        return out
    }

    fun siteJson(s: Site): JSONObject = JSONObject().apply {
        put("id", s.id)
        put("name", s.name)
        put("address", s.address)
        put("active", s.active)
    }

    // ---------------------------------------------------------------- workers

    fun parseWorker(o: JSONObject, includePay: Boolean): Worker {
        val sites = mutableListOf<String>()
        val arr = o.optJSONArray("siteIds")
        if (arr != null) for (i in 0 until arr.length()) arr.optString(i).takeIf { it.isNotBlank() }?.let { sites.add(it) }
        return Worker(
            id = o.str("id"),
            employeeId = o.str("employeeId"),
            name = o.str("name"),
            phone = o.str("phone"),
            trade = o.str("trade"),
            dailyRate = if (includePay) o.nullableDbl("dailyRate") else null,
            overtimeRate = if (includePay) o.nullableDbl("overtimeRate") else null,
            active = o.boolOr("active", true),
            siteIds = sites,
            consentAt = o.str("consentAt"),
            notes = o.str("notes"),
            updatedAt = o.str("updatedAt")
        )
    }

    fun parseWorkers(arr: JSONArray?, includePay: Boolean): List<Worker> {
        val out = mutableListOf<Worker>()
        if (arr == null) return out
        for (i in 0 until arr.length()) arr.optJSONObject(i)?.let { out.add(parseWorker(it, includePay)) }
        return out
    }

    fun workerJson(w: Worker, includePay: Boolean): JSONObject = JSONObject().apply {
        put("id", w.id)
        put("employeeId", w.employeeId)
        put("name", w.name)
        put("phone", w.phone)
        put("trade", w.trade)
        if (includePay) {
            if (w.dailyRate == null) put("dailyRate", JSONObject.NULL) else put("dailyRate", w.dailyRate)
            if (w.overtimeRate == null) put("overtimeRate", JSONObject.NULL) else put("overtimeRate", w.overtimeRate)
        }
        put("active", w.active)
        put("siteIds", JSONArray(w.siteIds))
        put("consentAt", w.consentAt)
        put("notes", w.notes)
    }

    // ---------------------------------------------------------------- templates

    fun parseTemplates(arr: JSONArray?): List<TemplateWire> {
        val out = mutableListOf<TemplateWire>()
        if (arr == null) return out
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val vecs = mutableListOf<String>()
            val a = o.optJSONArray("vectors")
            if (a != null) for (j in 0 until a.length()) a.optString(j).takeIf { it.isNotBlank() }?.let { vecs.add(it) }
            out.add(TemplateWire(o.str("workerId"), o.str("updatedAt"), vecs))
        }
        return out
    }

    fun templateJson(t: FaceTemplate): JSONObject = JSONObject().apply {
        put("workerId", t.workerId)
        put("vectors", JSONArray(t.vectors))
    }

    // ---------------------------------------------------------------- events

    fun parseEvent(o: JSONObject): AttendanceEvent = AttendanceEvent(
        id = o.str("id"),
        seq = o.longOr("seq", 0),
        workerId = o.str("workerId"),
        workerName = o.str("workerName"),
        trade = o.str("trade"),
        siteId = o.str("siteId"),
        siteName = o.str("siteName"),
        type = o.str("type", "IN"),
        at = o.longOr("at", 0),
        timeSource = o.str("timeSource", "DEVICE").takeIf { it == "SERVER" } ?: "DEVICE",
        method = o.str("method", "FACE"),
        operatorId = o.str("operatorId"),
        operatorName = o.str("operatorName"),
        deviceId = o.str("deviceId"),
        note = o.str("note"),
        voided = o.boolOr("voided", false),
        voidedBy = o.str("voidedBy"),
        voidedAt = o.str("voidedAt"),
        voidReason = o.str("voidReason"),
        createdAt = o.str("createdAt"),
        synced = true,
        voidPending = false,
        syncError = null
    )

    fun parseEvents(arr: JSONArray?): List<AttendanceEvent> {
        val out = mutableListOf<AttendanceEvent>()
        if (arr == null) return out
        for (i in 0 until arr.length()) arr.optJSONObject(i)?.let { out.add(parseEvent(it)) }
        return out
    }

    fun eventUploadJson(e: AttendanceEvent): JSONObject = JSONObject().apply {
        put("id", e.id)
        put("workerId", e.workerId)
        put("siteId", e.siteId)
        put("type", e.type)
        put("at", e.at)
        put("timeSource", if (e.method == "MANUAL") "DEVICE" else e.timeSource)
        put("method", e.method)
        put("note", e.note)
    }

    fun parseRejections(arr: JSONArray?): List<Rejection> {
        val out = mutableListOf<Rejection>()
        if (arr == null) return out
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            out.add(Rejection(o.str("entity"), o.str("id"), o.str("code", "ERROR"), o.str("message", "Rejected")))
        }
        return out
    }

    // ---------------------------------------------------------------- users

    fun parseUser(o: JSONObject, fallbackUpdatedAt: String = ""): TeamUser = TeamUser(
        id = o.str("id"),
        name = o.str("name"),
        username = o.str("username"),
        role = Role.fromApi(o.str("role", "operator")),
        active = o.boolOr("active", true),
        updatedAt = o.str("updatedAt", fallbackUpdatedAt)
    )

    fun parseUsers(arr: JSONArray?): List<TeamUser> {
        val out = mutableListOf<TeamUser>()
        if (arr == null) return out
        for (i in 0 until arr.length()) arr.optJSONObject(i)?.let { out.add(parseUser(it)) }
        return out
    }

    // ---------------------------------------------------------------- payroll

    fun parsePayroll(o: JSONObject): PayrollReport {
        val rows = mutableListOf<PayrollRow>()
        val arr = o.optJSONArray("rows")
        if (arr != null) {
            for (i in 0 until arr.length()) {
                val r = arr.optJSONObject(i) ?: continue
                val flags = mutableListOf<String>()
                val fa = r.optJSONArray("flags")
                if (fa != null) for (j in 0 until fa.length()) fa.optString(j).takeIf { it.isNotBlank() }?.let { flags.add(it) }
                rows.add(
                    PayrollRow(
                        workerId = r.str("workerId"),
                        name = r.str("name"),
                        trade = r.str("trade"),
                        daysWorked = r.intOr("daysWorked", 0),
                        minutes = r.intOr("minutes", 0),
                        overtimeMinutes = r.intOr("overtimeMinutes", 0),
                        basePay = r.dblOr("basePay", 0.0),
                        overtimePay = r.dblOr("overtimePay", 0.0),
                        totalPay = r.dblOr("totalPay", 0.0),
                        dailyRate = r.dblOr("dailyRate", 0.0),
                        overtimeRate = r.dblOr("overtimeRate", 0.0),
                        overtimeRateDerived = r.boolOr("overtimeRateDerived", true),
                        flags = flags
                    )
                )
            }
        }
        val t = o.optJSONObject("totals")
        val totals = PayrollTotals(
            workers = t?.intOr("workers", 0) ?: 0,
            daysWorked = t?.intOr("daysWorked", 0) ?: 0,
            minutes = t?.intOr("minutes", 0) ?: 0,
            overtimeMinutes = t?.intOr("overtimeMinutes", 0) ?: 0,
            basePay = t?.dblOr("basePay", 0.0) ?: 0.0,
            overtimePay = t?.dblOr("overtimePay", 0.0) ?: 0.0,
            totalPay = t?.dblOr("totalPay", 0.0) ?: 0.0
        )
        val set = o.optJSONObject("settings")
        val std = set?.intOr("standardDailyMinutes", 480) ?: 480
        val mult = set?.dblOr("overtimeMultiplier", 1.5) ?: 1.5
        return PayrollReport(
            weekStart = o.str("weekStart"),
            weekEnd = o.str("weekEnd"),
            currency = o.str("currency", "KES"),
            rows = rows,
            totals = totals,
            excludedUnsalaried = o.intOr("excludedUnsalaried", 0),
            generatedAt = o.str("generatedAt"),
            standardDailyMinutes = o.intOr("standardDailyMinutes", std),
            overtimeMultiplier = o.dblOr("overtimeMultiplier", mult)
        )
    }
}
