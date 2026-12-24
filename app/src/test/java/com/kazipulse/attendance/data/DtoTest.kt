package com.kazipulse.attendance.data

import com.kazipulse.attendance.core.FaceTemplate
import com.kazipulse.attendance.core.PayrollSettings
import com.kazipulse.attendance.core.Role
import com.kazipulse.attendance.core.Site
import com.kazipulse.attendance.core.Worker
import com.kazipulse.attendance.core.WorkspaceSettings
import com.kazipulse.attendance.data.Dto.boolOr
import com.kazipulse.attendance.data.Dto.dblOr
import com.kazipulse.attendance.data.Dto.intOr
import com.kazipulse.attendance.data.Dto.longOr
import com.kazipulse.attendance.data.Dto.nullableDbl
import com.kazipulse.attendance.data.Dto.str
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DtoTest {

    // ---------------------------------------------------------------- scalar helpers

    @Test
    fun helpers_handleNullsStringsAndNumbers() {
        val o = JSONObject("""{"s":"hello","n":42,"f":1.5,"ns":"17","fs":"2.25","b":true,"bs":"false","bn":1,"z":null}""")
        assertEquals("hello", o.str("s"))
        assertEquals("fallback", o.str("missing", "fallback"))
        assertEquals("fallback", o.str("z", "fallback"))
        assertEquals("42", o.str("n"))
        assertEquals(42L, o.longOr("n", 0))
        assertEquals(17L, o.longOr("ns", 0))
        assertEquals(99L, o.longOr("missing", 99))
        assertEquals(99L, o.longOr("z", 99))
        assertEquals(17, o.intOr("ns", 0))
        assertEquals(1.5, o.dblOr("f", 0.0), 0.0)
        assertEquals(2.25, o.dblOr("fs", 0.0), 0.0)
        assertEquals(1.5, o.nullableDbl("f")!!, 0.0)
        assertEquals(2.25, o.nullableDbl("fs")!!, 0.0)
        assertNull(o.nullableDbl("missing"))
        assertNull(o.nullableDbl("z"))
        assertTrue(o.boolOr("b", false))
        assertFalse(o.boolOr("bs", true))
        assertTrue(o.boolOr("bn", false))
        assertTrue(o.boolOr("missing", true))
        assertFalse(o.boolOr("z", false))
    }

    // ---------------------------------------------------------------- workspace & settings

    @Test
    fun parseWorkspaceSettings_defaults() {
        val s = Dto.parseWorkspaceSettings(null)
        assertEquals("My Company", s.companyName)
        assertEquals("KES", s.currency)
        assertEquals(0.50, s.recognitionThreshold, 0.0)
        assertEquals("back", s.defaultCamera)
        assertTrue(s.haptics)
        assertTrue(s.autoSync)
    }

    @Test
    fun parseWorkspaceSettings_clampsThresholdAndNormalisesCamera() {
        val low = Dto.parseWorkspaceSettings(JSONObject("""{"recognitionThreshold":0.1,"defaultCamera":"front","haptics":false,"autoSync":false,"companyName":"Acme","currency":"KES"}"""))
        assertEquals(0.40, low.recognitionThreshold, 0.0)
        assertEquals("front", low.defaultCamera)
        assertFalse(low.haptics)
        assertFalse(low.autoSync)
        assertEquals("Acme", low.companyName)

        val high = Dto.parseWorkspaceSettings(JSONObject("""{"recognitionThreshold":0.99,"defaultCamera":"sideways"}"""))
        assertEquals(0.85, high.recognitionThreshold, 0.0)
        assertEquals("back", high.defaultCamera)

        val mid = Dto.parseWorkspaceSettings(JSONObject("""{"recognitionThreshold":"0.58"}"""))
        assertEquals(0.58, mid.recognitionThreshold, 0.0)
    }

    @Test
    fun workspaceSettingsJson_roundTrips() {
        val original = WorkspaceSettings("Acme", "KES", 0.58, "front", haptics = false, autoSync = true)
        val json = Dto.workspaceSettingsJson(original)
        assertTrue(json.has("companyName"))
        assertTrue(json.has("recognitionThreshold"))
        val back = Dto.parseWorkspaceSettings(json)
        assertEquals(original, back)
    }

    @Test
    fun parsePayrollSettings_defaultsAndClamps() {
        val d = Dto.parsePayrollSettings(null)
        assertTrue(d.payrollEnabled)
        assertEquals(480, d.standardDailyMinutes)
        assertEquals(1.5, d.overtimeMultiplier, 0.0)
        assertEquals("monday", d.weekStart)

        val clamped = Dto.parsePayrollSettings(JSONObject("""{"payrollEnabled":false,"standardDailyMinutes":5,"overtimeMultiplier":9.0}"""))
        assertFalse(clamped.payrollEnabled)
        assertEquals(60, clamped.standardDailyMinutes)
        assertEquals(3.0, clamped.overtimeMultiplier, 0.0)

        val clampedHigh = Dto.parsePayrollSettings(JSONObject("""{"standardDailyMinutes":9999,"overtimeMultiplier":0.1}"""))
        assertEquals(720, clampedHigh.standardDailyMinutes)
        assertEquals(1.0, clampedHigh.overtimeMultiplier, 0.0)

        val json = Dto.payrollSettingsJson(PayrollSettings(true, 540, 1.75, "monday"))
        assertEquals(540, json.getInt("standardDailyMinutes"))
        assertEquals(1.75, json.getDouble("overtimeMultiplier"), 0.0)
        assertFalse(json.has("weekStart")) // server fixes weeks to Monday
        assertTrue(json.getBoolean("payrollEnabled"))
    }

    @Test
    fun parseOrg_handlesMissingAndPresentFields() {
        assertNull(Dto.parseOrg(null))
        val org = Dto.parseOrg(JSONObject("""{"name":"Kazi Co","currency":"KES","publicSheetUrl":"https://x","payrollSheetUrl":"https://y"}"""))
        assertNotNull(org)
        assertEquals("Kazi Co", org!!.name)
        assertEquals("KES", org.currency)
        assertEquals("Africa/Nairobi", org.timezone)
        assertEquals("https://x", org.publicSheetUrl)
        assertEquals("https://y", org.payrollSheetUrl)
        val minimal = Dto.parseOrg(JSONObject("{}"))!!
        assertEquals("My Company", minimal.name)
        assertEquals("", minimal.publicSheetUrl)
    }

    // ---------------------------------------------------------------- sites

    @Test
    fun siteJsonAndParse_roundTrip() {
        val site = Site("s_1", "Westlands Apartments", "Off Waiyaki Way", active = false, updatedAt = "2026-12-24T00:00:00Z")
        val json = Dto.siteJson(site)
        assertEquals("s_1", json.getString("id"))
        assertEquals(false, json.getBoolean("active"))
        val back = Dto.parseSite(json)
        assertEquals(site.copy(updatedAt = ""), back)
        assertTrue(Dto.parseSites(null).isEmpty())
        assertTrue(Dto.parseSites(JSONArray()).isEmpty())
        val many = Dto.parseSites(JSONArray("""[{"id":"a","name":"A"},{"id":"b","name":"B","active":false}]"""))
        assertEquals(2, many.size)
        assertTrue(many[0].active)
        assertFalse(many[1].active)
    }

    // ---------------------------------------------------------------- workers & pay privacy

    @Test
    fun parseWorker_readsPayOnlyWhenIncludePayIsTrue() {
        val raw = JSONObject(
            """{"id":"w_1","employeeId":"EMP-001","name":"Peter Mwangi","phone":"0712345678","trade":"Plumber","dailyRate":1500.5,"overtimeRate":null,"active":true,"siteIds":["s1","","s2"],"consentAt":"2026-12-01T10:00:00Z","notes":"Gate team","updatedAt":"2026-12-24T00:00:00Z"}"""
        )
        val ownerView = Dto.parseWorker(raw, includePay = true)
        assertEquals("w_1", ownerView.id)
        assertEquals("EMP-001", ownerView.employeeId)
        assertEquals("Peter Mwangi", ownerView.name)
        assertEquals("0712345678", ownerView.phone)
        assertEquals("Plumber", ownerView.trade)
        assertEquals(1500.5, ownerView.dailyRate!!, 0.0)
        assertNull(ownerView.overtimeRate)
        assertTrue(ownerView.active)
        assertEquals(listOf("s1", "s2"), ownerView.siteIds) // blank ids dropped
        assertEquals("2026-12-01T10:00:00Z", ownerView.consentAt)
        assertEquals("Gate team", ownerView.notes)
        assertEquals("2026-12-24T00:00:00Z", ownerView.updatedAt)

        val staffView = Dto.parseWorker(raw, includePay = false)
        assertNull(staffView.dailyRate)
        assertNull(staffView.overtimeRate)
        assertEquals(ownerView.employeeId, staffView.employeeId)
        assertEquals(ownerView.name, staffView.name)
        assertEquals(ownerView.siteIds, staffView.siteIds)
    }

    @Test
    fun workerJson_omitsPayForNonOwners() {
        val w = Worker(
            id = "w_1", employeeId = "EMP-001", name = "Peter", phone = "0700123456", trade = "Mason",
            dailyRate = 1200.0, overtimeRate = 300.0, active = true, siteIds = listOf("s1"), consentAt = "", notes = ""
        )
        val ownerJson = Dto.workerJson(w, includePay = true)
        assertEquals("EMP-001", ownerJson.getString("employeeId"))
        assertEquals(1200.0, ownerJson.getDouble("dailyRate"), 0.0)
        assertEquals(300.0, ownerJson.getDouble("overtimeRate"), 0.0)
        assertTrue(ownerJson.getJSONArray("siteIds").length() == 1)

        val staffJson = Dto.workerJson(w, includePay = false)
        assertFalse(staffJson.has("dailyRate"))
        assertFalse(staffJson.has("overtimeRate"))
        assertEquals("Peter", staffJson.getString("name"))
        assertEquals("EMP-001", staffJson.getString("employeeId"))
    }

    @Test
    fun workerJson_writesExplicitNullForMissingOwnerRates() {
        val w = Worker(id = "w_2", name = "Grace", dailyRate = null, overtimeRate = null)
        val json = Dto.workerJson(w, includePay = true)
        assertTrue(json.has("dailyRate"))
        assertTrue(json.isNull("dailyRate"))
        assertTrue(json.has("overtimeRate"))
        assertTrue(json.isNull("overtimeRate"))
        // Server distinguishes "key absent" (keep existing) from explicit null (clear rate).
    }

    @Test
    fun parseWorkers_skipsNonObjectsAndHandlesNull() {
        assertTrue(Dto.parseWorkers(null, true).isEmpty())
        val arr = JSONArray("""[{"id":"w1","name":"A"},null,{"id":"w2","name":"B"}]""")
        val list = Dto.parseWorkers(arr, false)
        assertEquals(2, list.size)
        assertTrue(list[0].active) // default true when field missing
        assertTrue(list[0].siteIds.isEmpty())
    }

    // ---------------------------------------------------------------- templates

    @Test
    fun templates_roundTripAndSkipBlankVectors() {
        val t = FaceTemplate("w_1", listOf("AAAA", "BBBB"), "2026-12-24T00:00:00Z")
        val json = Dto.templateJson(t)
        assertEquals("w_1", json.getString("workerId"))
        val wire = Dto.parseTemplates(JSONArray().put(json))
        assertEquals(1, wire.size)
        assertEquals("w_1", wire[0].workerId)
        assertEquals(listOf("AAAA", "BBBB"), wire[0].vectors)
        assertTrue(wire[0].updatedAt.isBlank()) // upload JSON must not claim a server timestamp

        val withBlanks = Dto.parseTemplates(JSONArray("""[{"workerId":"w2","updatedAt":"t","vectors":["AA","","  ",null,"BB"]}]"""))
        assertEquals(listOf("AA", "BB"), withBlanks[0].vectors)
        assertEquals("t", withBlanks[0].updatedAt)
        assertTrue(Dto.parseTemplates(null).isEmpty())
    }

    // ---------------------------------------------------------------- events

    @Test
    fun eventUploadJson_containsExactlyTheFieldsTheServerAccepts() {
        val e = com.kazipulse.attendance.core.AttendanceEvent(
            id = "11111111-2222-3333-4444-555555555555",
            workerId = "w_1", workerName = "Peter", trade = "Plumber",
            siteId = "s_1", siteName = "Westlands", type = "IN", at = 1798065000000L,
            timeSource = "SERVER", method = "FACE",
            operatorId = "u_1", operatorName = "Jane", deviceId = "dev_x",
            note = "", synced = false, voided = false, voidPending = false, voidReason = "", syncError = null
        )
        val json = Dto.eventUploadJson(e)
        val keys = json.keys().asSequence().toSet()
        assertEquals(setOf("id", "workerId", "siteId", "type", "at", "timeSource", "method", "note"), keys)
        assertEquals(1798065000000L, json.getLong("at"))
        assertEquals("SERVER", json.getString("timeSource"))
        assertEquals("IN", json.getString("type"))
        assertEquals("FACE", json.getString("method"))

        // Manual entries keep their chosen device timestamp, never server-stamped.
        val manual = Dto.eventUploadJson(e.copy(method = "MANUAL"))
        assertEquals("DEVICE", manual.getString("timeSource"))
    }

    @Test
    fun parseEvent_readsServerRowShapeAndDefaultsSyncFlags() {
        val raw = JSONObject(
            """{"id":"evt-1","seq":12,"workerId":"w_1","workerName":"Peter Mwangi","trade":"Plumber","siteId":"s_1","siteName":"Westlands","type":"OUT","at":1798065000000,"timeSource":"SERVER","method":"MANUAL","operatorId":"u_2","operatorName":"Jane Admin","deviceId":"dev_abc","note":"Phone failed","voided":true,"voidedBy":"Owner","voidedAt":"2026-12-24T02:00:00Z","voidReason":"Wrong person","createdAt":"2026-12-24T02:00:00Z"}"""
        )
        val e = Dto.parseEvent(raw)
        assertEquals("evt-1", e.id)
        assertEquals(12L, e.seq)
        assertEquals("Peter Mwangi", e.workerName)
        assertEquals("Plumber", e.trade)
        assertEquals("OUT", e.type)
        assertEquals(1798065000000L, e.at)
        assertEquals("SERVER", e.timeSource)
        assertEquals("MANUAL", e.method)
        assertEquals("Jane Admin", e.operatorName)
        assertEquals("Phone failed", e.note)
        assertTrue(e.voided)
        assertEquals("Owner", e.voidedBy)
        assertEquals("Wrong person", e.voidReason)
        assertTrue(e.synced) // rows coming from the server are synced by definition
        assertFalse(e.voidPending)
        assertNull(e.syncError)
    }

    @Test
    fun parseEvent_defaultsForMinimalObject() {
        val e = Dto.parseEvent(JSONObject("""{"id":"x","workerId":"w","siteId":"s","at":"123"}"""))
        assertEquals("IN", e.type)
        assertEquals(123L, e.at) // string numbers accepted
        assertEquals("DEVICE", e.timeSource)
        assertEquals("FACE", e.method)
        assertTrue(e.synced)
        assertFalse(e.voided)
        assertFalse(e.isPending)
        assertEquals(
            "DEVICE",
            Dto.parseEvent(JSONObject("""{"id":"x","workerId":"w","siteId":"s","at":1,"timeSource":"OTHER"}""")).timeSource
        )
        assertTrue(Dto.parseEvents(null).isEmpty())
    }

    @Test
    fun parseRejections_readsRollupEntriesWithFallbacks() {
        val arr = JSONArray("""[{"entity":"events","id":"e1","code":"DUPLICATE","message":"Already recorded"},{"entity":"templates","id":"t1"}]""")
        val r = Dto.parseRejections(arr)
        assertEquals(2, r.size)
        assertEquals(Rejection("events", "e1", "DUPLICATE", "Already recorded"), r[0])
        assertEquals("templates", r[1].entity)
        assertEquals("ERROR", r[1].code)
        assertEquals("Rejected", r[1].message)
        assertTrue(Dto.parseRejections(null).isEmpty())
    }

    // ---------------------------------------------------------------- users

    @Test
    fun parseUser_mapsRolesAndFallsBackToOperator() {
        fun roleOf(text: String) = Dto.parseUser(JSONObject(text)).role
        assertEquals(Role.OWNER, roleOf("""{"role":"owner"}"""))
        assertEquals(Role.ADMIN, roleOf("""{"role":"admin"}"""))
        assertEquals(Role.OPERATOR, roleOf("""{"role":"operator"}"""))
        assertEquals(Role.OPERATOR, roleOf("""{"role":"superadmin"}""")) // unknown roles never escalate
        assertEquals(Role.OPERATOR, roleOf("""{}"""))
        val u = Dto.parseUser(JSONObject("""{"id":"u1","name":"Jane","username":"jane","role":"admin","updatedAt":"t1"}"""), "fallback")
        assertEquals("t1", u.updatedAt)
        assertEquals("Jane", u.name)
        assertTrue(u.active)
        val fallback = Dto.parseUser(JSONObject("""{"id":"u2","name":"B","username":"b","role":"owner"}"""), "fb")
        assertEquals("fb", fallback.updatedAt)
        assertTrue(Dto.parseUsers(null).isEmpty())
    }

    // ---------------------------------------------------------------- payroll

    @Test
    fun parsePayroll_readsFullServerPayload() {
        val raw = JSONObject(
            """
            {
              "weekStart":"2026-12-21","weekEnd":"2026-12-27","currency":"KES",
              "generatedAt":"2026-12-24T09:00:00Z","excludedUnsalaried":2,
              "standardDailyMinutes":540,"overtimeMultiplier":1.75,
              "settings":{"standardDailyMinutes":480,"overtimeMultiplier":1.5},
              "rows":[
                {"workerId":"w_1","name":"Peter Mwangi","trade":"Plumber","daysWorked":3,"minutes":1620,"overtimeMinutes":180,"basePay":4500,"overtimePay":450,"totalPay":4950,"dailyRate":1500,"overtimeRate":300,"overtimeRateDerived":true,"flags":["missing_out",""]},
                {"workerId":"w_2","name":"Grace","trade":"","daysWorked":1,"minutes":480,"overtimeMinutes":0,"basePay":1000,"overtimePay":0,"totalPay":1000,"dailyRate":1000,"overtimeRate":187.5,"overtimeRateDerived":false,"flags":[]}
              ],
              "totals":{"workers":2,"daysWorked":4,"minutes":2100,"overtimeMinutes":180,"basePay":5500,"overtimePay":450,"totalPay":5950}
            }
            """.trimIndent()
        )
        val report = Dto.parsePayroll(raw)
        assertEquals("2026-12-21", report.weekStart)
        assertEquals("2026-12-27", report.weekEnd)
        assertEquals("KES", report.currency)
        assertEquals("2026-12-24T09:00:00Z", report.generatedAt)
        assertEquals(2, report.excludedUnsalaried)
        // Top-level values win over the nested settings snapshot.
        assertEquals(540, report.standardDailyMinutes)
        assertEquals(1.75, report.overtimeMultiplier, 0.0)

        assertEquals(2, report.rows.size)
        val r = report.rows[0]
        assertEquals("w_1", r.workerId)
        assertEquals("Peter Mwangi", r.name)
        assertEquals(3, r.daysWorked)
        assertEquals(1620, r.minutes)
        assertEquals(180, r.overtimeMinutes)
        assertEquals(4500.0, r.basePay, 0.0)
        assertEquals(450.0, r.overtimePay, 0.0)
        assertEquals(4950.0, r.totalPay, 0.0)
        assertEquals(listOf("missing_out"), r.flags) // blank flag dropped
        assertTrue(r.overtimeRateDerived)
        assertFalse(report.rows[1].overtimeRateDerived)

        assertEquals(2, report.totals.workers)
        assertEquals(4, report.totals.daysWorked)
        assertEquals(2100, report.totals.minutes)
        assertEquals(180, report.totals.overtimeMinutes)
        assertEquals(5500.0, report.totals.basePay, 0.0)
        assertEquals(450.0, report.totals.overtimePay, 0.0)
        assertEquals(5950.0, report.totals.totalPay, 0.0)
    }

    @Test
    fun parsePayroll_fallsBackToNestedSettingsAndDefaultsWhenTopLevelMissing() {
        val raw = JSONObject(
            """{"weekStart":"2026-12-21","weekEnd":"2026-12-27","settings":{"standardDailyMinutes":420,"overtimeMultiplier":2.0}}"""
        )
        val report = Dto.parsePayroll(raw)
        assertEquals(420, report.standardDailyMinutes)
        assertEquals(2.0, report.overtimeMultiplier, 0.0)
        assertTrue(report.rows.isEmpty())
        assertEquals(0.0, report.totals.totalPay, 0.0)
        assertEquals("KES", report.currency)

        val bare = Dto.parsePayroll(JSONObject("{}"))
        assertEquals(480, bare.standardDailyMinutes)
        assertEquals(1.5, bare.overtimeMultiplier, 0.0)
    }
}
