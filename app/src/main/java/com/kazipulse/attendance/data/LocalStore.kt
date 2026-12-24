package com.kazipulse.attendance.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import com.kazipulse.attendance.core.AttendanceEvent
import com.kazipulse.attendance.core.FaceTemplate
import com.kazipulse.attendance.core.Site
import com.kazipulse.attendance.core.TeamUser
import com.kazipulse.attendance.core.Role
import com.kazipulse.attendance.core.Worker

/**
 * Offline-first SQLite store. Every row that still needs to reach the server carries a `dirty`
 * flag (or `synced = 0` for events), so the sync loop can be interrupted at any time.
 */
class LocalStore(context: Context) : SQLiteOpenHelper(context.applicationContext, "kazipulse.db", null, 3) {

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE meta(key TEXT PRIMARY KEY NOT NULL, value TEXT NOT NULL)")
        db.execSQL(
            """CREATE TABLE sites(
                id TEXT PRIMARY KEY NOT NULL, name TEXT NOT NULL, address TEXT NOT NULL DEFAULT '',
                active INTEGER NOT NULL DEFAULT 1, updated_at TEXT NOT NULL DEFAULT '', dirty INTEGER NOT NULL DEFAULT 0)"""
        )
        db.execSQL(
            """CREATE TABLE workers(
                id TEXT PRIMARY KEY NOT NULL, employee_id TEXT NOT NULL DEFAULT '',
                name TEXT NOT NULL, phone TEXT NOT NULL DEFAULT '',
                trade TEXT NOT NULL DEFAULT '', daily_rate REAL, overtime_rate REAL,
                active INTEGER NOT NULL DEFAULT 1, consent_at TEXT NOT NULL DEFAULT '',
                notes TEXT NOT NULL DEFAULT '', updated_at TEXT NOT NULL DEFAULT '', dirty INTEGER NOT NULL DEFAULT 0)"""
        )
        db.execSQL("CREATE TABLE worker_sites(worker_id TEXT NOT NULL, site_id TEXT NOT NULL, PRIMARY KEY(worker_id, site_id))")
        db.execSQL(
            """CREATE TABLE templates(
                worker_id TEXT PRIMARY KEY NOT NULL, vectors TEXT NOT NULL,
                updated_at TEXT NOT NULL DEFAULT '', dirty INTEGER NOT NULL DEFAULT 0)"""
        )
        db.execSQL(
            """CREATE TABLE events(
                id TEXT PRIMARY KEY NOT NULL, seq INTEGER NOT NULL DEFAULT 0, worker_id TEXT NOT NULL,
                worker_name TEXT NOT NULL, trade TEXT NOT NULL DEFAULT '', site_id TEXT NOT NULL,
                site_name TEXT NOT NULL, type TEXT NOT NULL, at INTEGER NOT NULL,
                time_source TEXT NOT NULL DEFAULT 'DEVICE', method TEXT NOT NULL DEFAULT 'FACE', operator_id TEXT NOT NULL DEFAULT '',
                operator_name TEXT NOT NULL DEFAULT '', device_id TEXT NOT NULL DEFAULT '',
                note TEXT NOT NULL DEFAULT '', voided INTEGER NOT NULL DEFAULT 0,
                voided_by TEXT NOT NULL DEFAULT '', voided_at TEXT NOT NULL DEFAULT '',
                void_reason TEXT NOT NULL DEFAULT '', created_at TEXT NOT NULL DEFAULT '',
                synced INTEGER NOT NULL DEFAULT 1, void_pending INTEGER NOT NULL DEFAULT 0, sync_error TEXT)"""
        )
        db.execSQL("CREATE INDEX idx_events_at ON events(at DESC)")
        db.execSQL("CREATE INDEX idx_events_worker ON events(worker_id, at DESC)")
        db.execSQL(
            """CREATE TABLE users(
                id TEXT PRIMARY KEY NOT NULL, name TEXT NOT NULL, username TEXT NOT NULL,
                role TEXT NOT NULL, active INTEGER NOT NULL DEFAULT 1, updated_at TEXT NOT NULL DEFAULT '')"""
        )
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) {
            db.execSQL("ALTER TABLE workers ADD COLUMN employee_id TEXT NOT NULL DEFAULT ''")
        }
        if (oldVersion < 3) {
            db.execSQL("ALTER TABLE events ADD COLUMN time_source TEXT NOT NULL DEFAULT 'DEVICE'")
        }
    }

    @Synchronized
    fun <T> transaction(block: () -> T): T {
        val db = writableDatabase
        db.beginTransaction()
        try {
            val result = block()
            db.setTransactionSuccessful()
            return result
        } finally {
            db.endTransaction()
        }
    }

    // ---------------------------------------------------------------- meta

    @Synchronized
    fun meta(key: String): String? {
        readableDatabase.rawQuery("SELECT value FROM meta WHERE key = ?", arrayOf(key)).use { c ->
            return if (c.moveToFirst()) c.getString(0) else null
        }
    }

    @Synchronized
    fun putMeta(key: String, value: String) {
        writableDatabase.insertWithOnConflict("meta", null, ContentValues().apply {
            put("key", key)
            put("value", value)
        }, SQLiteDatabase.CONFLICT_REPLACE)
    }

    @Synchronized
    fun removeMeta(key: String) {
        writableDatabase.delete("meta", "key = ?", arrayOf(key))
    }

    @Synchronized
    fun clearWorkspaceData() {
        val db = writableDatabase
        db.beginTransaction()
        try {
            for (table in listOf("sites", "workers", "worker_sites", "templates", "events", "users", "meta")) {
                db.delete(table, null, null)
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    // ---------------------------------------------------------------- sites

    private fun readSite(c: android.database.Cursor): Site = Site(
        id = c.getString(0),
        name = c.getString(1),
        address = c.getString(2),
        active = c.getInt(3) != 0,
        updatedAt = c.getString(4),
        dirty = c.getInt(5) != 0
    )

    @Synchronized
    fun getSites(): List<Site> {
        val out = mutableListOf<Site>()
        readableDatabase.rawQuery("SELECT id, name, address, active, updated_at, dirty FROM sites ORDER BY name COLLATE NOCASE", null).use { c ->
            while (c.moveToNext()) out.add(readSite(c))
        }
        return out
    }

    @Synchronized
    fun getSite(id: String): Site? {
        readableDatabase.rawQuery("SELECT id, name, address, active, updated_at, dirty FROM sites WHERE id = ?", arrayOf(id)).use { c ->
            return if (c.moveToFirst()) readSite(c) else null
        }
    }

    @Synchronized
    fun dirtySites(): List<Site> = getSites().filter { it.dirty }

    private fun siteValues(s: Site, dirty: Boolean) = ContentValues().apply {
        put("id", s.id)
        put("name", s.name)
        put("address", s.address)
        put("active", if (s.active) 1 else 0)
        put("updated_at", s.updatedAt)
        put("dirty", if (dirty) 1 else 0)
    }

    @Synchronized
    fun upsertSiteLocal(site: Site) {
        writableDatabase.insertWithOnConflict("sites", null, siteValues(site, site.dirty), SQLiteDatabase.CONFLICT_REPLACE)
    }

    /**
     * Applies the canonical server sites, preserving local dirty rows that are new or were edited
     * while a sync was in flight. [sentFingerprints] maps each site id sent in the request to its
     * snapshot fingerprint; a local row whose fingerprint changed since then keeps its dirty state.
     */
    @Synchronized
    fun applySitesSnapshot(snapshot: List<Site>, sentFingerprints: Map<String, String>) {
        val db = writableDatabase
        val snapshotIds = snapshot.map { it.id }.toSet()
        val existing = getSites()
        for (local in existing) {
            val editedDuringSync = local.dirty && sentFingerprints[local.id] != siteSyncFingerprint(local)
            if (editedDuringSync) continue
            if (local.id !in snapshotIds) db.delete("sites", "id = ?", arrayOf(local.id))
        }
        for (s in snapshot) {
            val local = getSite(s.id)
            if (local != null && local.dirty && sentFingerprints[local.id] != siteSyncFingerprint(local)) continue
            db.insertWithOnConflict("sites", null, siteValues(s, false), SQLiteDatabase.CONFLICT_REPLACE)
        }
    }

    // ---------------------------------------------------------------- workers

    private fun readWorkersInternal(): List<Worker> {
        val sitesByWorker = mutableMapOf<String, MutableList<String>>()
        readableDatabase.rawQuery("SELECT worker_id, site_id FROM worker_sites", null).use { c ->
            while (c.moveToNext()) {
                sitesByWorker.getOrPut(c.getString(0)) { mutableListOf() }.add(c.getString(1))
            }
        }
        val out = mutableListOf<Worker>()
        readableDatabase.rawQuery(
            "SELECT id, employee_id, name, phone, trade, daily_rate, overtime_rate, active, consent_at, notes, updated_at, dirty FROM workers ORDER BY name COLLATE NOCASE",
            null
        ).use { c ->
            while (c.moveToNext()) {
                out.add(
                    Worker(
                        id = c.getString(0),
                        employeeId = c.getString(1),
                        name = c.getString(2),
                        phone = c.getString(3),
                        trade = c.getString(4),
                        dailyRate = if (c.isNull(5)) null else c.getDouble(5),
                        overtimeRate = if (c.isNull(6)) null else c.getDouble(6),
                        active = c.getInt(7) != 0,
                        siteIds = sitesByWorker[c.getString(0)] ?: emptyList(),
                        consentAt = c.getString(8),
                        notes = c.getString(9),
                        updatedAt = c.getString(10),
                        dirty = c.getInt(11) != 0
                    )
                )
            }
        }
        return out
    }

    @Synchronized
    fun getWorkers(): List<Worker> = readWorkersInternal()

    @Synchronized
    fun getWorker(id: String): Worker? = readWorkersInternal().firstOrNull { it.id == id }

    @Synchronized
    fun dirtyWorkers(): List<Worker> = readWorkersInternal().filter { it.dirty }

    private fun workerValues(w: Worker, dirty: Boolean) = ContentValues().apply {
        put("id", w.id)
        put("employee_id", w.employeeId)
        put("name", w.name)
        put("phone", w.phone)
        put("trade", w.trade)
        if (w.dailyRate == null) putNull("daily_rate") else put("daily_rate", w.dailyRate)
        if (w.overtimeRate == null) putNull("overtime_rate") else put("overtime_rate", w.overtimeRate)
        put("active", if (w.active) 1 else 0)
        put("consent_at", w.consentAt)
        put("notes", w.notes)
        put("updated_at", w.updatedAt)
        put("dirty", if (dirty) 1 else 0)
    }

    private fun writeWorkerSites(db: SQLiteDatabase, workerId: String, siteIds: List<String>) {
        db.delete("worker_sites", "worker_id = ?", arrayOf(workerId))
        for (sid in siteIds.distinct()) {
            db.insertWithOnConflict("worker_sites", null, ContentValues().apply {
                put("worker_id", workerId)
                put("site_id", sid)
            }, SQLiteDatabase.CONFLICT_REPLACE)
        }
    }

    @Synchronized
    fun upsertWorkerLocal(worker: Worker) {
        transaction {
            val db = writableDatabase
            db.insertWithOnConflict("workers", null, workerValues(worker, true), SQLiteDatabase.CONFLICT_REPLACE)
            writeWorkerSites(db, worker.id, worker.siteIds)
        }
    }

    @Synchronized
    fun applyWorkersSnapshot(snapshot: List<Worker>, sentFingerprints: Map<String, String>) {
        transaction {
            val db = writableDatabase
            val snapshotIds = snapshot.map { it.id }.toSet()
            for (local in readWorkersInternal()) {
                val editedDuringSync = local.dirty && sentFingerprints[local.id] != workerSyncFingerprint(local)
                if (editedDuringSync) continue
                if (local.id !in snapshotIds) {
                    db.delete("workers", "id = ?", arrayOf(local.id))
                    db.delete("worker_sites", "worker_id = ?", arrayOf(local.id))
                }
            }
            for (w in snapshot) {
                val local = getWorker(w.id)
                if (local != null && local.dirty && sentFingerprints[local.id] != workerSyncFingerprint(local)) continue
                db.insertWithOnConflict("workers", null, workerValues(w, false), SQLiteDatabase.CONFLICT_REPLACE)
                writeWorkerSites(db, w.id, w.siteIds)
            }
        }
    }

    // ---------------------------------------------------------------- templates

    private fun readTemplate(c: android.database.Cursor): FaceTemplate = FaceTemplate(
        workerId = c.getString(0),
        vectors = c.getString(1).split('\n').filter { it.isNotBlank() },
        updatedAt = c.getString(2),
        dirty = c.getInt(3) != 0
    )

    @Synchronized
    fun getTemplates(): Map<String, FaceTemplate> {
        val out = linkedMapOf<String, FaceTemplate>()
        readableDatabase.rawQuery("SELECT worker_id, vectors, updated_at, dirty FROM templates", null).use { c ->
            while (c.moveToNext()) {
                val t = readTemplate(c)
                out[t.workerId] = t
            }
        }
        return out
    }

    @Synchronized
    fun getTemplate(workerId: String): FaceTemplate? {
        readableDatabase.rawQuery("SELECT worker_id, vectors, updated_at, dirty FROM templates WHERE worker_id = ?", arrayOf(workerId)).use { c ->
            return if (c.moveToFirst()) readTemplate(c) else null
        }
    }

    @Synchronized
    fun dirtyTemplates(): List<FaceTemplate> = getTemplates().values.filter { it.dirty }

    private fun templateValues(t: FaceTemplate, dirty: Boolean) = ContentValues().apply {
        put("worker_id", t.workerId)
        put("vectors", t.vectors.joinToString("\n"))
        put("updated_at", t.updatedAt)
        put("dirty", if (dirty) 1 else 0)
    }

    @Synchronized
    fun upsertTemplateLocal(template: FaceTemplate) {
        writableDatabase.insertWithOnConflict("templates", null, templateValues(template, true), SQLiteDatabase.CONFLICT_REPLACE)
    }

    /**
     * Templates that were sent and not re-edited during the round trip are dropped first (the
     * server echoes the accepted canonical row), then server templates are inserted unless a
     * newer local edit exists. A template re-enrolled while a sync was in flight stays dirty.
     */
    @Synchronized
    fun applyTemplatesSnapshot(serverTemplates: List<FaceTemplate>, sentFingerprints: Map<String, String>) {
        transaction {
            val db = writableDatabase
            for ((id, fingerprint) in sentFingerprints) {
                val local = getTemplate(id) ?: continue
                val editedDuringSync = local.dirty && templateSyncFingerprint(local) != fingerprint
                if (!editedDuringSync) db.delete("templates", "worker_id = ?", arrayOf(id))
            }
            for (t in serverTemplates) {
                val local = getTemplate(t.workerId)
                if (local != null && local.dirty) continue
                db.insertWithOnConflict("templates", null, templateValues(t, false), SQLiteDatabase.CONFLICT_REPLACE)
            }
            // Drop templates of workers unknown locally? Workers arrive in the same snapshot, so keep
            // only templates whose worker exists to avoid orphans from a previous workspace state.
            val workerIds = readWorkersInternal().map { it.id }.toSet()
            for (t in getTemplates().values) {
                if (t.workerId !in workerIds && t.dirty) continue
                if (t.workerId !in workerIds) db.delete("templates", "worker_id = ?", arrayOf(t.workerId))
            }
        }
    }

    /** Map of clean local templates' server timestamps; sent to the server as `templatesKnown`. */
    @Synchronized
    fun templatesKnown(): Map<String, String> =
        getTemplates().values.filter { !it.dirty && it.updatedAt.isNotBlank() }.associate { it.workerId to it.updatedAt }

    // ---------------------------------------------------------------- events

    private fun readEvent(c: android.database.Cursor): AttendanceEvent = AttendanceEvent(
        id = c.getString(0),
        seq = c.getLong(1),
        workerId = c.getString(2),
        workerName = c.getString(3),
        trade = c.getString(4),
        siteId = c.getString(5),
        siteName = c.getString(6),
        type = c.getString(7),
        at = c.getLong(8),
        method = c.getString(9),
        operatorId = c.getString(10),
        operatorName = c.getString(11),
        deviceId = c.getString(12),
        note = c.getString(13),
        voided = c.getInt(14) != 0,
        voidedBy = c.getString(15),
        voidedAt = c.getString(16),
        voidReason = c.getString(17),
        createdAt = c.getString(18),
        synced = c.getInt(19) != 0,
        voidPending = c.getInt(20) != 0,
        syncError = if (c.isNull(21)) null else c.getString(21),
        timeSource = c.getString(22)
    )

    private val eventColumns =
        "id, seq, worker_id, worker_name, trade, site_id, site_name, type, at, method, operator_id, operator_name, device_id, note, voided, voided_by, voided_at, void_reason, created_at, synced, void_pending, sync_error, time_source"

    private fun eventValues(e: AttendanceEvent) = ContentValues().apply {
        put("id", e.id)
        put("seq", e.seq)
        put("worker_id", e.workerId)
        put("worker_name", e.workerName)
        put("trade", e.trade)
        put("site_id", e.siteId)
        put("site_name", e.siteName)
        put("type", e.type)
        put("at", e.at)
        put("method", e.method)
        put("operator_id", e.operatorId)
        put("operator_name", e.operatorName)
        put("device_id", e.deviceId)
        put("note", e.note)
        put("voided", if (e.voided) 1 else 0)
        put("voided_by", e.voidedBy)
        put("voided_at", e.voidedAt)
        put("void_reason", e.voidReason)
        put("created_at", e.createdAt)
        put("synced", if (e.synced) 1 else 0)
        put("void_pending", if (e.voidPending) 1 else 0)
        if (e.syncError == null) putNull("sync_error") else put("sync_error", e.syncError)
        put("time_source", e.timeSource)
    }

    @Synchronized
    fun getEvents(): List<AttendanceEvent> {
        val out = mutableListOf<AttendanceEvent>()
        readableDatabase.rawQuery("SELECT $eventColumns FROM events ORDER BY at DESC, seq DESC", null).use { c ->
            while (c.moveToNext()) out.add(readEvent(c))
        }
        return out
    }

    @Synchronized
    fun getEvent(id: String): AttendanceEvent? {
        readableDatabase.rawQuery("SELECT $eventColumns FROM events WHERE id = ?", arrayOf(id)).use { c ->
            return if (c.moveToFirst()) readEvent(c) else null
        }
    }

    @Synchronized
    fun insertEvent(event: AttendanceEvent) {
        writableDatabase.insertWithOnConflict("events", null, eventValues(event), SQLiteDatabase.CONFLICT_REPLACE)
    }

    @Synchronized
    fun deleteEvent(id: String) {
        writableDatabase.delete("events", "id = ?", arrayOf(id))
    }

    /** After a failed network sync, online-stamped events fall back to their device time. */
    @Synchronized
    fun downgradeServerTimedEvents(ids: Set<String>) {
        if (ids.isEmpty()) return
        transaction {
            for (id in ids) {
                writableDatabase.execSQL(
                    "UPDATE events SET time_source = 'DEVICE' WHERE id = ? AND synced = 0 AND time_source = 'SERVER'",
                    arrayOf(id)
                )
            }
        }
    }

    /** Events created on this device that the server has not accepted yet and has not rejected. */
    @Synchronized
    fun unsyncedEvents(): List<AttendanceEvent> =
        getEvents().filter { !it.synced && it.syncError == null }.sortedBy { it.at }

    @Synchronized
    fun pendingVoids(): List<AttendanceEvent> =
        getEvents().filter { it.voidPending && it.synced && it.syncError == null }.sortedBy { it.at }

    @Synchronized
    fun hasPendingChanges(): Boolean {
        if (getSites().any { it.dirty } || getWorkers().any { it.dirty } || getTemplates().values.any { it.dirty }) return true
        if (meta("ws_dirty") == "1" || meta("pay_dirty") == "1") return true
        return getEvents().any { (!it.synced && it.syncError == null) || (it.voidPending && it.synced && it.syncError == null) }
    }

    /**
     * Merges a sync response into the local event log.
     * - sent events listed in [rejectedEvents] are flagged with the rejection message
     * - other sent events are marked synced (idempotent acceptance)
     * - rejected voids roll the optimistic void back
     * - accepted voids just lose their pending flag
     * - server events overwrite local rows and are marked synced
     * - when [reset] is true, synced local events absent from the snapshot are dropped
     */
    @Synchronized
    fun applyEventSync(
        serverEvents: List<AttendanceEvent>,
        reset: Boolean,
        sentEventIds: Set<String>,
        rejectedEvents: Map<String, String>,
        sentVoidIds: Set<String>,
        rejectedVoids: Map<String, String>
    ) {
        transaction {
            val db = writableDatabase
            for ((id, message) in rejectedEvents) {
                db.execSQL(
                    "UPDATE events SET sync_error = ?, synced = 0, void_pending = 0, voided = 0, voided_by = '', voided_at = '', void_reason = '' WHERE id = ?",
                    arrayOf(message, id)
                )
            }
            val acceptedSent = sentEventIds - rejectedEvents.keys
            for (id in acceptedSent) {
                db.execSQL("UPDATE events SET synced = 1, sync_error = NULL WHERE id = ?", arrayOf<Any>(id))
            }
            for (id in sentVoidIds) {
                if (rejectedVoids.containsKey(id)) {
                    db.execSQL(
                        "UPDATE events SET voided = 0, void_pending = 0, voided_by = '', voided_at = '', void_reason = '' WHERE id = ?",
                        arrayOf<Any>(id)
                    )
                } else {
                    db.execSQL("UPDATE events SET voided = 1, void_pending = 0 WHERE id = ?", arrayOf<Any>(id))
                }
            }
            val snapshotIds = serverEvents.map { it.id }.toSet()
            if (reset) {
                for (ev in getEvents()) {
                    if (ev.synced && ev.id !in snapshotIds && ev.id !in acceptedSent) {
                        db.delete("events", "id = ?", arrayOf(ev.id))
                    }
                }
            }
            for (ev in serverEvents) {
                val existing = getEvent(ev.id)
                // Never overwrite a fresh local void that has not been sent yet.
                if (existing != null && existing.voidPending && existing.id !in sentVoidIds) continue
                db.insertWithOnConflict("events", null, eventValues(ev.copy(synced = true, voidPending = false, syncError = null)), SQLiteDatabase.CONFLICT_REPLACE)
            }
        }
    }

    // ---------------------------------------------------------------- users

    @Synchronized
    fun getUsers(): List<TeamUser> {
        val out = mutableListOf<TeamUser>()
        readableDatabase.rawQuery("SELECT id, name, username, role, active, updated_at FROM users ORDER BY name COLLATE NOCASE", null).use { c ->
            while (c.moveToNext()) {
                out.add(TeamUser(c.getString(0), c.getString(1), c.getString(2), Role.fromApi(c.getString(3)), c.getInt(4) != 0, c.getString(5)))
            }
        }
        return out
    }

    @Synchronized
    fun replaceUsers(users: List<TeamUser>) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            db.delete("users", null, null)
            for (u in users) {
                db.insertWithOnConflict("users", null, ContentValues().apply {
                    put("id", u.id)
                    put("name", u.name)
                    put("username", u.username)
                    put("role", u.role.api)
                    put("active", if (u.active) 1 else 0)
                    put("updated_at", u.updatedAt)
                }, SQLiteDatabase.CONFLICT_REPLACE)
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }
}

/**
 * Content fingerprints for rows sent to the server. If a local row's fingerprint differs after the
 * response arrives, the row was edited (or re-enrolled) while the request was in flight.
 */
internal fun siteSyncFingerprint(s: Site): String =
    listOf(s.name, s.address, s.active.toString(), s.updatedAt).joinToString("\u001f")

internal fun workerSyncFingerprint(w: Worker): String = listOf(
    w.employeeId, w.name, w.phone, w.trade,
    w.dailyRate?.toString() ?: "",
    w.overtimeRate?.toString() ?: "",
    w.active.toString(),
    w.siteIds.sorted().joinToString(","),
    w.consentAt, w.notes, w.updatedAt
).joinToString("\u001f")

internal fun templateSyncFingerprint(t: FaceTemplate): String =
    t.updatedAt + "\u001f" + t.vectors.joinToString("\n")
