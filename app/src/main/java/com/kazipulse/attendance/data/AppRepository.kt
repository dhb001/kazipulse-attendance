package com.kazipulse.attendance.data

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import com.kazipulse.attendance.core.AttendanceEvent
import com.kazipulse.attendance.data.Dto.boolOr
import com.kazipulse.attendance.data.Dto.longOr
import com.kazipulse.attendance.data.Dto.str
import com.kazipulse.attendance.core.CachedAccount
import com.kazipulse.attendance.core.FaceTemplate
import com.kazipulse.attendance.core.Ids
import com.kazipulse.attendance.core.LogOutcome
import com.kazipulse.attendance.core.MessageKind
import com.kazipulse.attendance.core.Org
import com.kazipulse.attendance.core.PayrollSettings
import com.kazipulse.attendance.core.PersonRules
import com.kazipulse.attendance.core.PinHasher
import com.kazipulse.attendance.core.Role
import com.kazipulse.attendance.core.Site
import com.kazipulse.attendance.core.SyncState
import com.kazipulse.attendance.core.TimeFmt
import com.kazipulse.attendance.core.UiMessage
import com.kazipulse.attendance.core.VectorCodec
import com.kazipulse.attendance.core.Worker
import com.kazipulse.attendance.core.WorkspaceSettings
import com.kazipulse.attendance.core.AppUi
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.util.concurrent.atomic.AtomicLong

/**
 * Single source of truth for auth, offline data, sync and payroll.
 * UI observes [ui]; all writes go through this class.
 */
class AppRepository(private val context: Context) {
    private val store = LocalStore(context)
    private val secure = SecureStore(context)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _ui = MutableStateFlow(AppUi())
    val ui: StateFlow<AppUi> = _ui.asStateFlow()

    private val authLock = Any()
    private var auth = PersistedAuth()

    private val syncMutex = Mutex()
    private val inFlightLock = Any()
    private val inFlightEvents = mutableSetOf<String>()
    private val inFlightVoids = mutableSetOf<String>()
    private var debounceJob: Job? = null
    private val scanLock = Any()
    private val recentScans = mutableMapOf<String, Long>()
    private val msgCounter = AtomicLong(0)

    /**
     * Bumped whenever the unlocked session changes (lock, profile switch, sign-out, workspace
     * reset, auth failure). In-flight network responses carry the epoch they started with and are
     * discarded if it no longer matches, so a late sync can never write into another session.
     */
    private val sessionEpoch = AtomicLong(0)

    private fun isCurrentSession(epoch: Long, userId: String, workspaceUrl: String): Boolean =
        sessionEpoch.get() == epoch &&
            !_ui.value.locked &&
            _ui.value.currentUser?.userId == userId &&
            synchronized(authLock) { auth.workspaceUrl } == workspaceUrl

    // ---------------------------------------------------------------- lifecycle / auth

    fun init() {
        scope.launch {
            val loaded = secure.loadAuth()
            synchronized(authLock) { auth = loaded }
            val current = loaded.accounts.firstOrNull { it.userId == loaded.currentUserId }
            _ui.update {
                it.copy(
                    initialized = true,
                    accounts = loaded.accounts,
                    workspaceUrl = loaded.workspaceUrl,
                    currentUser = current,
                    locked = true
                )
            }
        }
    }

    private fun ensureDeviceId(): String = synchronized(authLock) {
        if (auth.deviceId.isBlank()) {
            auth = auth.copy(deviceId = Ids.newDeviceId())
            secure.saveAuth(auth)
        }
        auth.deviceId
    }

    private fun deviceName(): String = "Android ${Build.MANUFACTURER} ${Build.MODEL}".trim().take(60)

    /** True when the phone currently has validated internet access. */
    private fun hasValidatedInternet(): Boolean = try {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        val network = cm?.activeNetwork
        val caps = if (network != null) cm.getNetworkCapabilities(network) else null
        caps != null &&
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    } catch (e: Exception) {
        false
    }

    private fun friendly(failure: ApiResult.Failure): String = when (failure.code) {
        "NETWORK" -> "Can't reach the server. Check the internet connection and that the web app URL is deployed to \"Anyone\"."
        "HTTP_404" -> "That web app URL was not found (404). Check the URL ends with /exec."
        "HTTP_401", "HTTP_403" -> "The web app refused the request. Redeploy it with access set to \"Anyone\"."
        else -> failure.message
    }

    private fun startSession(acc: CachedAccount, syncState: SyncState, syncMessage: String) {
        sessionEpoch.incrementAndGet()
        _ui.update { st ->
            loadLocal(
                st.copy(
                    accounts = synchronized(authLock) { auth.accounts },
                    workspaceUrl = synchronized(authLock) { auth.workspaceUrl },
                    currentUser = acc,
                    locked = false,
                    sessionExpired = false,
                    message = null,
                    payroll = null,
                    payrollError = null,
                    payrollLoading = false,
                    syncState = syncState,
                    syncMessage = syncMessage
                )
            )
        }
        launchSync()
    }

    private fun launchSync() {
        scope.launch { syncNow(manual = false) }
    }

    suspend fun bootstrap(rawUrl: String, setupCode: String, company: String, name: String, username: String, pin: String): String? = withContext(Dispatchers.IO) {
        val url = ApiClient.normalizeBaseUrl(rawUrl)
            ?: return@withContext "Enter a valid https:// Apps Script web app URL (it ends with /exec)."
        val uname = username.trim().lowercase()
        if (name.trim().length < 2) return@withContext "Enter your name."
        if (!USERNAME_REGEX.matches(uname)) return@withContext USERNAME_HINT
        if (!PIN_REGEX.matches(pin)) return@withContext PIN_HINT
        if (setupCode.isBlank()) return@withContext "Enter the setup code printed when you ran setup()."
        val body = JSONObject().apply {
            put("action", "bootstrap")
            put("setupCode", setupCode.trim())
            put("companyName", company.trim())
            put("name", name.trim())
            put("username", uname)
            put("pin", pin)
            put("deviceId", ensureDeviceId())
            put("deviceName", deviceName())
        }
        when (val res = ApiClient.post(url, body)) {
            is ApiResult.Failure -> friendly(res)
            is ApiResult.Success -> {
                val json = res.data
                val user = Dto.parseUser(json.getJSONObject("user"))
                val token = json.str("token")
                val orgName = json.optJSONObject("org")?.str("name") ?: company.trim()
                val salt = PinHasher.newSalt()
                val acc = CachedAccount(
                    userId = user.id,
                    name = user.name,
                    username = user.username,
                    role = user.role,
                    pinSalt = salt,
                    pinHash = PinHasher.hash(pin, salt, PinHasher.ITERATIONS),
                    iterations = PinHasher.ITERATIONS,
                    orgName = orgName,
                    workspaceUrl = url
                )
                val sameWorkspace = synchronized(authLock) { auth.workspaceUrl == url }
                if (!sameWorkspace) store.clearWorkspaceData()
                synchronized(authLock) {
                    auth = PersistedAuth(
                        workspaceUrl = url,
                        accounts = listOf(acc),
                        tokens = mapOf(acc.userId to token),
                        currentUserId = acc.userId,
                        deviceId = auth.deviceId
                    )
                    secure.saveAuth(auth)
                }
                startSession(acc, SyncState.SYNCING, "Setting up your workspace…")
                null
            }
        }
    }

    suspend fun signIn(rawUrl: String, username: String, pin: String): String? = withContext(Dispatchers.IO) {
        val url = ApiClient.normalizeBaseUrl(rawUrl)
            ?: return@withContext "Enter a valid https:// Apps Script web app URL (it ends with /exec)."
        val uname = username.trim().lowercase()
        if (uname.isEmpty()) return@withContext "Enter your username."
        if (!PIN_REGEX.matches(pin)) return@withContext PIN_HINT
        val body = JSONObject().apply {
            put("action", "login")
            put("username", uname)
            put("pin", pin)
            put("deviceId", ensureDeviceId())
            put("deviceName", deviceName())
        }
        when (val res = ApiClient.post(url, body)) {
            is ApiResult.Failure -> friendly(res)
            is ApiResult.Success -> {
                val json = res.data
                val user = Dto.parseUser(json.getJSONObject("user"))
                val token = json.str("token")
                val orgName = json.optJSONObject("org")?.str("name") ?: ""
                val salt = PinHasher.newSalt()
                val acc = CachedAccount(
                    userId = user.id,
                    name = user.name,
                    username = user.username,
                    role = user.role,
                    pinSalt = salt,
                    pinHash = PinHasher.hash(pin, salt, PinHasher.ITERATIONS),
                    iterations = PinHasher.ITERATIONS,
                    orgName = orgName,
                    workspaceUrl = url
                )
                val sameWorkspace = synchronized(authLock) { auth.workspaceUrl == url }
                if (!sameWorkspace) store.clearWorkspaceData()
                synchronized(authLock) {
                    val accounts = if (sameWorkspace) auth.accounts.filter { it.userId != acc.userId } + acc else listOf(acc)
                    val tokens = if (sameWorkspace) auth.tokens + (acc.userId to token) else mapOf(acc.userId to token)
                    auth = PersistedAuth(
                        workspaceUrl = url,
                        accounts = accounts,
                        tokens = tokens,
                        currentUserId = acc.userId,
                        deviceId = auth.deviceId
                    )
                    secure.saveAuth(auth)
                }
                startSession(acc, SyncState.SYNCING, "Syncing…")
                null
            }
        }
    }

    /**
     * Unlocks a cached profile after checking its PIN against the locally stored salted hash.
     * If this device has no session token for the profile, the PIN is verified online first.
     */
    suspend fun unlockWithPin(userId: String, pin: String): String? = withContext(Dispatchers.IO) {
        val acc = synchronized(authLock) { auth.accounts.firstOrNull { it.userId == userId } }
            ?: return@withContext "That profile is no longer saved. Sign in again."
        if (pin.length != 6) return@withContext "Enter your 6-digit PIN."
        val candidate = PinHasher.hash(pin, acc.pinSalt, acc.iterations)
        if (!PinHasher.constantTimeEquals(candidate, acc.pinHash)) return@withContext "Wrong PIN. Try again."
        val tok = synchronized(authLock) { auth.tokens[acc.userId] }
        if (tok.isNullOrBlank()) return@withContext onlineSignIn(acc, pin)
        synchronized(authLock) {
            auth = auth.copy(currentUserId = acc.userId)
            secure.saveAuth(auth)
        }
        sessionEpoch.incrementAndGet()
        _ui.update { st ->
            loadLocal(
                st.copy(
                    currentUser = acc,
                    locked = false,
                    sessionExpired = false,
                    message = null,
                    payroll = null,
                    payrollError = null,
                    payrollLoading = false,
                    syncState = SyncState.SYNCING,
                    syncMessage = "Syncing…"
                )
            )
        }
        launchSync()
        null
    }

    private suspend fun onlineSignIn(acc: CachedAccount, pin: String): String? {
        val url = synchronized(authLock) { auth.workspaceUrl }
        if (url.isBlank()) return "Workspace URL missing. Sign in again."
        val body = JSONObject().apply {
            put("action", "login")
            put("username", acc.username)
            put("pin", pin)
            put("deviceId", ensureDeviceId())
            put("deviceName", deviceName())
        }
        return when (val res = ApiClient.post(url, body)) {
            is ApiResult.Failure -> if (res.code == "NETWORK") {
                "You're offline. Connect once to sign in again, then offline unlock works."
            } else friendly(res)
            is ApiResult.Success -> {
                val json = res.data
                val user = Dto.parseUser(json.getJSONObject("user"))
                val token = json.str("token")
                val orgName = json.optJSONObject("org")?.str("name") ?: acc.orgName
                val fresh = acc.copy(
                    userId = user.id,
                    name = user.name,
                    username = user.username,
                    role = user.role,
                    orgName = orgName,
                    workspaceUrl = url
                )
                synchronized(authLock) {
                    val accounts = auth.accounts.map { if (it.userId == acc.userId || it.userId == fresh.userId) fresh else it }
                        .ifEmpty { listOf(fresh) }
                        .distinctBy { it.userId }
                    auth = auth.copy(
                        accounts = accounts,
                        tokens = auth.tokens - acc.userId + (fresh.userId to token),
                        currentUserId = fresh.userId
                    )
                    secure.saveAuth(auth)
                }
                startSession(fresh, SyncState.SYNCING, "Syncing…")
                null
            }
        }
    }

    /** Locks the app but keeps the current profile, session token and cached data on disk. */
    fun lock() {
        sessionEpoch.incrementAndGet()
        debounceJob?.cancel()
        _ui.update { st ->
            clearSensitive(st, keepCurrentUser = true).copy(
                locked = true,
                sessionExpired = false,
                syncState = SyncState.IDLE,
                syncMessage = null,
                message = null
            )
        }
    }

    /** Locks and clears the selected profile. Other saved profiles stay available on the lock screen. */
    fun switchProfile() {
        sessionEpoch.incrementAndGet()
        debounceJob?.cancel()
        synchronized(authLock) {
            auth = auth.copy(currentUserId = "")
            secure.saveAuth(auth)
        }
        _ui.update { st ->
            clearSensitive(st, keepCurrentUser = false).copy(
                locked = true,
                currentUser = null,
                sessionExpired = false,
                syncState = SyncState.IDLE,
                syncMessage = null,
                message = null
            )
        }
    }

    /** Signs out the current profile, revokes its server session when online and forgets its token. */
    fun signOut() {
        sessionEpoch.incrementAndGet()
        debounceJob?.cancel()
        val token: String?
        val url: String
        synchronized(authLock) {
            token = auth.tokens[auth.currentUserId]
            url = auth.workspaceUrl
            auth = auth.copy(tokens = auth.tokens - auth.currentUserId, currentUserId = "")
            secure.saveAuth(auth)
        }
        clearSensitiveInMemory()
        _ui.update { st ->
            clearSensitive(st, keepCurrentUser = false).copy(
                locked = true,
                currentUser = null,
                accounts = synchronized(authLock) { auth.accounts },
                sessionExpired = false,
                syncState = SyncState.IDLE,
                syncMessage = null,
                message = null
            )
        }
        if (!token.isNullOrBlank() && url.isNotBlank()) {
            scope.launch {
                runCatching {
                    ApiClient.post(url, JSONObject().apply {
                        put("action", "logout")
                        put("token", token)
                    })
                }
            }
        }
    }

    /** Removes every trace of the workspace from this phone. */
    fun forgetWorkspace() {
        sessionEpoch.incrementAndGet()
        debounceJob?.cancel()
        scope.launch {
            store.clearWorkspaceData()
            synchronized(authLock) {
                auth = PersistedAuth(deviceId = auth.deviceId)
                secure.saveAuth(auth)
            }
            _ui.value = AppUi(initialized = true)
        }
    }

    private fun clearSensitiveInMemory() {
        _ui.update { clearSensitive(it, keepCurrentUser = false) }
    }

    private fun clearSensitive(base: AppUi, keepCurrentUser: Boolean): AppUi = base.copy(
        org = null,
        workspaceSettings = WorkspaceSettings(),
        payrollSettings = null,
        sites = emptyList(),
        workers = emptyList(),
        templates = emptyMap(),
        events = emptyList(),
        users = emptyList(),
        payroll = null,
        payrollLoading = false,
        payrollError = null,
        lastSyncAt = null,
        syncState = SyncState.IDLE,
        syncMessage = null,
        currentUser = if (keepCurrentUser) base.currentUser else null
    )

    fun postMessage(text: String, kind: MessageKind = MessageKind.INFO) {
        _ui.update { it.copy(message = UiMessage(msgCounter.incrementAndGet(), text, kind)) }
    }

    fun dismissMessage(id: Long) {
        _ui.update { if (it.message?.id == id) it.copy(message = null) else it }
    }

    private fun handleAuthFailure(userId: String, code: String, message: String? = null) {
        val acc: CachedAccount?
        synchronized(authLock) {
            auth = auth.copy(tokens = auth.tokens - userId)
            secure.saveAuth(auth)
            acc = auth.accounts.firstOrNull { it.userId == userId }
        }
        if (_ui.value.currentUser?.userId != userId) return
        sessionEpoch.incrementAndGet()
        val text = message?.takeIf { it.isNotBlank() } ?: when (code) {
            "ACCOUNT_DISABLED" -> "This account was deactivated. Ask the owner for access."
            else -> "Your session ended. Enter your PIN to sign in again."
        }
        _ui.update { st ->
            clearSensitive(st, keepCurrentUser = true).copy(
                locked = true,
                sessionExpired = true,
                currentUser = acc ?: st.currentUser,
                accounts = synchronized(authLock) { auth.accounts },
                syncState = SyncState.ERROR,
                syncMessage = text
            )
        }
    }

    private fun isAuthCode(code: String): Boolean =
        code == "AUTH_REQUIRED" || code == "SESSION_EXPIRED" || code == "SESSION_REVOKED" || code == "ACCOUNT_DISABLED"

    // ---------------------------------------------------------------- local settings

    private fun readWsSettings(): WorkspaceSettings =
        store.meta("workspace_settings")?.let { runCatching { Dto.parseWorkspaceSettings(JSONObject(it)) }.getOrNull() } ?: WorkspaceSettings()

    private fun readPaySettings(): PayrollSettings =
        store.meta("payroll_settings")?.let { runCatching { Dto.parsePayrollSettings(JSONObject(it)) }.getOrNull() } ?: PayrollSettings()

    private fun loadLocal(base: AppUi): AppUi {
        val org = store.meta("org")?.let { runCatching { Dto.parseOrg(JSONObject(it)) }.getOrNull() }
        val ws = store.meta("workspace_settings")?.let { runCatching { Dto.parseWorkspaceSettings(JSONObject(it)) }.getOrNull() } ?: WorkspaceSettings()
        val pay = store.meta("payroll_settings")?.let { runCatching { Dto.parsePayrollSettings(JSONObject(it)) }.getOrNull() }
        return base.copy(
            org = org,
            workspaceSettings = ws,
            payrollSettings = pay,
            sites = store.getSites(),
            workers = store.getWorkers(),
            templates = store.getTemplates(),
            events = store.getEvents(),
            users = store.getUsers()
        )
    }

    private fun refreshUi() {
        _ui.update { loadLocal(it) }
    }

    fun updateWorkspaceSettings(settings: WorkspaceSettings) {
        val user = _ui.value.currentUser ?: return
        if (!user.role.canManageSettings) {
            postMessage("Only an owner or admin can change workspace settings.", MessageKind.ERROR)
            return
        }
        val currency = settings.currency.trim().uppercase()
        val clean = settings.copy(
            companyName = settings.companyName.trim().take(80).ifBlank { "My Company" },
            currency = if (Regex("^[A-Z]{3}$").matches(currency)) currency else "KES",
            recognitionThreshold = Math.round(settings.recognitionThreshold.coerceIn(0.40, 0.85) * 100) / 100.0,
            defaultCamera = if (settings.defaultCamera == "front") "front" else "back"
        )
        store.putMeta("workspace_settings", Dto.workspaceSettingsJson(clean).toString())
        store.putMeta("ws_rev", ((store.meta("ws_rev")?.toLongOrNull() ?: 0L) + 1).toString())
        store.putMeta("ws_dirty", "1")
        refreshUi()
        scheduleSync()
    }

    fun updatePayrollSettings(settings: PayrollSettings) {
        val user = _ui.value.currentUser ?: return
        if (user.role != Role.OWNER) {
            postMessage("Only the owner can change payroll settings.", MessageKind.ERROR)
            return
        }
        val clean = settings.copy(
            standardDailyMinutes = settings.standardDailyMinutes.coerceIn(60, 720),
            overtimeMultiplier = Math.round(settings.overtimeMultiplier.coerceIn(1.0, 3.0) * 100) / 100.0,
            weekStart = "monday"
        )
        store.putMeta("payroll_settings", Dto.payrollSettingsJson(clean).toString())
        store.putMeta("pay_rev", ((store.meta("pay_rev")?.toLongOrNull() ?: 0L) + 1).toString())
        store.putMeta("pay_dirty", "1")
        refreshUi()
        scheduleSync()
    }

    // ---------------------------------------------------------------- local mutations

    fun saveSite(id: String?, name: String, address: String, active: Boolean): String? {
        val user = _ui.value.currentUser ?: return "Not signed in."
        if (!user.role.canManageSettings) return "Only an owner or admin can manage sites."
        val cleanName = name.trim()
        if (cleanName.length < 2) return "Enter a site name (at least 2 characters)."
        val siteId = id?.takeIf { it.isNotBlank() } ?: Ids.newId("site")
        store.upsertSiteLocal(
            Site(
                id = siteId,
                name = cleanName.take(80),
                address = address.trim().take(160),
                active = active,
                updatedAt = Instant.now().toString(),
                dirty = true
            )
        )
        refreshUi()
        scheduleSync()
        return null
    }

    fun saveWorker(input: Worker): String? {
        val user = _ui.value.currentUser ?: return "Not signed in."
        val cleanName = input.name.trim()
        if (cleanName.length < 2) return "Enter the person's name (at least 2 characters)."
        val cleanEmployeeId = input.employeeId.trim()
        if (!PersonRules.validEmployeeId(cleanEmployeeId)) {
            return "Enter the employee ID (up to ${PersonRules.EMPLOYEE_ID_MAX} characters)."
        }
        val cleanPhone = input.phone.trim()
        if (!PersonRules.validMobile(cleanPhone)) {
            return "Enter a mobile number (${PersonRules.PHONE_MIN_DIGITS} to ${PersonRules.PHONE_MAX_DIGITS} digits)."
        }
        val existing = input.id.takeIf { it.isNotBlank() }?.let { store.getWorker(it) }
        val isNew = existing == null
        val duplicateId = store.getWorkers().any {
            it.id != input.id && it.employeeId.trim().equals(cleanEmployeeId, ignoreCase = true)
        }
        if (duplicateId) return "That employee ID is already used by another employee."
        if (!isNew && !input.active && !user.role.canArchiveWorkers) return "Only an owner or admin can archive people."
        val canSetPay = user.role == Role.OWNER
        val daily = if (canSetPay) input.dailyRate else existing?.dailyRate
        val overtime = if (canSetPay) input.overtimeRate else existing?.overtimeRate
        if (daily != null && (daily.isNaN() || daily < 0 || daily > 100_000_000)) return "Daily rate must be zero or more."
        if (overtime != null && (overtime.isNaN() || overtime < 0 || overtime > 100_000_000)) return "Overtime rate must be zero or more."
        val active = when {
            isNew -> true
            user.role.canArchiveWorkers -> input.active
            else -> existing!!.active
        }
        val validSites = input.siteIds.distinct().filter { store.getSite(it) != null }
        val consentAt = existing?.consentAt?.takeIf { it.isNotBlank() } ?: input.consentAt
        val worker = Worker(
            id = input.id.ifBlank { Ids.newId("wrk") },
            employeeId = cleanEmployeeId,
            name = cleanName.take(80),
            phone = cleanPhone,
            trade = input.trade.trim().take(60),
            dailyRate = daily?.let { round2(it) },
            overtimeRate = overtime?.let { round2(it) },
            active = active,
            siteIds = validSites,
            consentAt = consentAt,
            notes = input.notes.trim().take(500),
            updatedAt = Instant.now().toString(),
            dirty = true
        )
        store.upsertWorkerLocal(worker)
        refreshUi()
        scheduleSync()
        return null
    }

    private fun normalizeVecText(text: String): String? {
        val v = VectorCodec.decode(text) ?: return null
        var norm = 0.0
        for (x in v) {
            if (!x.isFinite()) return null
            norm += x * x
        }
        if (norm < 0.25 || norm > 4.0) return null
        return text.trim()
    }

    fun saveTemplate(workerId: String, vectors: List<String>, consentGiven: Boolean): String? {
        _ui.value.currentUser ?: return "Not signed in."
        val worker = store.getWorker(workerId) ?: return "Save this person before enrolling their face."
        if (!PersonRules.validEmployeeId(worker.employeeId) || worker.name.trim().length < 2 ||
            !PersonRules.validMobile(worker.phone)
        ) {
            return "Add a valid employee ID, full name and mobile number before enrolling their face."
        }
        if (vectors.isEmpty() || vectors.size > 5) return "Face enrollment needs 1 to 5 samples."
        val clean = vectors.map { normalizeVecText(it) ?: return "A face sample was not valid. Please enroll again." }
        val now = Instant.now().toString()
        if (worker.consentAt.isBlank()) {
            if (!consentGiven) return "Record the person's consent before saving face data."
            store.upsertWorkerLocal(worker.copy(consentAt = now, updatedAt = now, dirty = true))
        }
        store.upsertTemplateLocal(FaceTemplate(workerId, clean, now, dirty = true))
        refreshUi()
        scheduleSync()
        return null
    }

    /**
     * Decides IN/OUT from the person's latest active event and records a FACE event on this device.
     * Runs synchronously on the scanner thread; all state changes are serialized by [scanLock].
     */
    fun logAttendance(workerId: String, siteId: String): LogOutcome? {
        synchronized(scanLock) {
            val state = _ui.value
            if (state.locked) return null
            val user = state.currentUser ?: return null
            val worker = store.getWorker(workerId) ?: return null
            val site = store.getSite(siteId) ?: return null
            if (!worker.active) return null
            if (!site.active) return null
            val now = System.currentTimeMillis()
            val useServerTime = state.workspaceSettings.autoSync && hasValidatedInternet()
            val last = recentScans[workerId]
            if (last != null && now - last < COOLDOWN_MS) {
                return LogOutcome.Cooldown(worker.name, ((COOLDOWN_MS - (now - last)) / 1000 + 1).toInt())
            }
            val latest = store.getEvents().firstOrNull { it.workerId == workerId && !it.voided }
            val type: String
            if (latest != null && latest.isIn) {
                if (latest.siteId != siteId) {
                    return LogOutcome.Blocked(worker.name, latest.siteName.ifBlank { "another site" })
                }
                type = "OUT"
            } else {
                type = "IN"
            }
            val ev = AttendanceEvent(
                id = Ids.newEventId(),
                seq = 0,
                workerId = worker.id,
                workerName = worker.name,
                trade = worker.trade,
                siteId = site.id,
                siteName = site.name,
                type = type,
                at = now,
                timeSource = if (useServerTime) "SERVER" else "DEVICE",
                method = "FACE",
                operatorId = user.userId,
                operatorName = user.name,
                deviceId = synchronized(authLock) { auth.deviceId },
                note = "",
                createdAt = Instant.now().toString(),
                synced = false
            )
            store.insertEvent(ev)
            recentScans[workerId] = now
            recentScans.entries.removeAll { now - it.value > COOLDOWN_MS * 4 }
            refreshUi()
            scheduleSync()
            return LogOutcome.Logged(ev, worker.name)
        }
    }

    /**
     * Undo from the scanner, or void from Activity.
     * Unsynced entries (not currently in flight) are deleted outright; otherwise a void is queued.
     */
    suspend fun undoOrVoid(eventId: String, reason: String? = null) = withContext(Dispatchers.IO) {
        val user = _ui.value.currentUser ?: return@withContext
        val ev = store.getEvent(eventId) ?: return@withContext
        val deletedUnsent = synchronized(inFlightLock) {
            val inFlight = eventId in inFlightEvents || eventId in inFlightVoids
            if (!ev.synced && ev.syncError == null && !inFlight) {
                store.deleteEvent(eventId)
                true
            } else false
        }
        if (deletedUnsent) {
            refreshUi()
            postMessage("Removed ${ev.workerName}'s ${ev.type.lowercase()} entry.", MessageKind.INFO)
            return@withContext
        }
        if (!user.role.canVoid) {
            postMessage("Already synced. Ask an owner or admin to void it.", MessageKind.ERROR)
            return@withContext
        }
        if (ev.voided) return@withContext
        val nowIso = Instant.now().toString()
        val cleanReason = reason?.trim()?.take(140).orEmpty()
        val updated = ev.copy(
            voided = true,
            voidPending = true,
            voidedBy = user.name,
            voidedAt = nowIso,
            voidReason = cleanReason.ifBlank { "Voided by ${user.name}" }
        )
        // If an event was sent but not yet accepted, it survives the sync and the queued void goes next.
        store.insertEvent(updated)
        refreshUi()
        scheduleSync()
        if (ev.synced) postMessage("Voiding ${ev.workerName}'s entry…", MessageKind.INFO)
    }

    fun removeRejectedEvent(eventId: String) {
        val ev = store.getEvent(eventId) ?: return
        if (!ev.synced && ev.syncError != null) {
            store.deleteEvent(eventId)
            refreshUi()
        }
    }

    fun retryRejectedEvent(eventId: String) {
        val ev = store.getEvent(eventId) ?: return
        if (!ev.synced && ev.syncError != null) {
            store.insertEvent(ev.copy(syncError = null, synced = false))
            refreshUi()
            scheduleSync()
        }
    }

    fun addManualEvent(workerId: String, siteId: String, type: String, at: Long, note: String): String? {
        val user = _ui.value.currentUser ?: return "Not signed in."
        if (!user.role.canManualEvent) return "Only an owner or admin can add manual attendance."
        val worker = store.getWorker(workerId) ?: return "Choose a person."
        val site = store.getSite(siteId) ?: return "Choose a site."
        if (!worker.active) return "That person is archived."
        if (!site.active) return "That site is closed."
        if (type != "IN" && type != "OUT") return "Choose IN or OUT."
        val now = System.currentTimeMillis()
        if (at <= 0 || at > now + 24 * 60 * 60 * 1000L) return "That time is not valid."
        val ev = AttendanceEvent(
            id = Ids.newEventId(),
            seq = 0,
            workerId = worker.id,
            workerName = worker.name,
            trade = worker.trade,
            siteId = site.id,
            siteName = site.name,
            type = type,
            at = at,
            method = "MANUAL",
            operatorId = user.userId,
            operatorName = user.name,
            deviceId = synchronized(authLock) { auth.deviceId },
            note = note.trim().take(140),
            createdAt = Instant.now().toString(),
            synced = false
        )
        store.insertEvent(ev)
        refreshUi()
        scheduleSync()
        return null
    }

    // ---------------------------------------------------------------- team (owner only, online)

    suspend fun upsertTeamUser(id: String?, name: String, username: String, role: Role, active: Boolean, pin: String?): String? = withContext(Dispatchers.IO) {
        val user = _ui.value.currentUser ?: return@withContext "Not signed in."
        if (user.role != Role.OWNER) return@withContext "Only the owner can manage team accounts."
        val cleanName = name.trim()
        val uname = username.trim().lowercase()
        if (cleanName.length < 2) return@withContext "Enter the person's name."
        if (!USERNAME_REGEX.matches(uname)) return@withContext USERNAME_HINT
        val cleanPin = pin?.trim().orEmpty()
        if (id == null && cleanPin.isEmpty()) return@withContext "Set a 6-digit PIN for the new account."
        if (cleanPin.isNotEmpty() && !PIN_REGEX.matches(cleanPin)) return@withContext PIN_HINT
        val url = synchronized(authLock) { auth.workspaceUrl }
        val token = synchronized(authLock) { auth.tokens[user.userId] } ?: return@withContext "Sign in again."
        val body = JSONObject().apply {
            put("action", "upsertUser")
            put("token", token)
            put("user", JSONObject().apply {
                if (id != null) put("id", id)
                put("name", cleanName)
                put("username", uname)
                put("role", role.api)
                put("active", active)
                if (cleanPin.isNotEmpty()) put("pin", cleanPin)
            })
        }
        when (val res = ApiClient.post(url, body)) {
            is ApiResult.Failure -> {
                if (isAuthCode(res.code)) handleAuthFailure(user.userId, res.code, res.message)
                res.message
            }
            is ApiResult.Success -> {
                val json = res.data
                val savedObj = json.optJSONObject("user")
                val saved = savedObj?.let { Dto.parseUser(it, Instant.now().toString()) }
                val users = Dto.parseUsers(json.optJSONArray("users"))
                if (users.isNotEmpty()) store.replaceUsers(users)
                if (saved != null) {
                    synchronized(authLock) {
                        val accounts = auth.accounts.map { acc ->
                            if (acc.userId != saved.id) acc
                            else {
                                var updated = acc.copy(name = saved.name, username = saved.username, role = saved.role)
                                if (cleanPin.isNotEmpty()) {
                                    val salt = PinHasher.newSalt()
                                    updated = updated.copy(
                                        pinSalt = salt,
                                        pinHash = PinHasher.hash(cleanPin, salt, PinHasher.ITERATIONS),
                                        iterations = PinHasher.ITERATIONS
                                    )
                                }
                                updated
                            }
                        }
                        auth = auth.copy(accounts = accounts)
                        secure.saveAuth(auth)
                    }
                    val self = saved.id == user.userId
                    if (self && !saved.active) {
                        handleAuthFailure(user.userId, "ACCOUNT_DISABLED", "You deactivated your own account.")
                        return@withContext null
                    }
                    _ui.update { st ->
                        val loaded = loadLocal(st)
                        loaded.copy(
                            accounts = synchronized(authLock) { auth.accounts },
                            currentUser = if (self) synchronized(authLock) { auth.accounts.firstOrNull { it.userId == user.userId } } ?: st.currentUser else st.currentUser,
                            payroll = if (self && saved.role != Role.OWNER) null else loaded.payroll,
                            payrollSettings = if (saved.role != Role.OWNER && self) null else loaded.payrollSettings
                        )
                    }
                }
                null
            }
        }
    }

    // ---------------------------------------------------------------- payroll (owner only, online)

    suspend fun refreshPayroll(weekStart: String?) {
        syncNow(manual = false)
        loadPayroll(weekStart)
    }

    suspend fun loadPayroll(weekStart: String? = null) = withContext(Dispatchers.IO) {
        val user = _ui.value.currentUser ?: return@withContext
        if (user.role != Role.OWNER) return@withContext
        val url = synchronized(authLock) { auth.workspaceUrl }
        val token = synchronized(authLock) { auth.tokens[user.userId] }
        if (token.isNullOrBlank()) {
            handleAuthFailure(user.userId, "AUTH_REQUIRED")
            return@withContext
        }
        val epoch = sessionEpoch.get()
        val requested = weekStart ?: TimeFmt.currentWeekStart().toString()
        _ui.update { st ->
            val sameWeek = st.payroll?.weekStart == requested
            st.copy(payroll = if (sameWeek) st.payroll else null, payrollLoading = true, payrollError = null)
        }
        val body = JSONObject().apply {
            put("action", "payroll")
            put("token", token)
            put("weekStart", requested)
        }
        when (val res = ApiClient.post(url, body)) {
            is ApiResult.Failure -> {
                if (!isCurrentSession(epoch, user.userId, url)) return@withContext
                if (isAuthCode(res.code)) handleAuthFailure(user.userId, res.code, res.message)
                else _ui.update { it.copy(payrollLoading = false, payrollError = res.message) }
            }
            is ApiResult.Success -> {
                if (!isCurrentSession(epoch, user.userId, url)) return@withContext
                val report = try {
                    Dto.parsePayroll(res.data)
                } catch (e: Exception) {
                    null
                }
                if (report == null) {
                    _ui.update { it.copy(payrollLoading = false, payrollError = "The server sent an unexpected payroll response.") }
                } else {
                    _ui.update { it.copy(payroll = report, payrollLoading = false, payrollError = null) }
                }
            }
        }
    }

    // ---------------------------------------------------------------- sync

    fun scheduleSync(delayMs: Long = 1400) {
        val st = _ui.value
        if (st.locked || st.currentUser == null || !st.workspaceSettings.autoSync) return
        debounceJob?.cancel()
        debounceJob = scope.launch {
            delay(delayMs)
            syncNow(manual = false)
        }
    }

    fun requestSyncNow() {
        scope.launch { syncNow(manual = true) }
    }

    /** One round trip: push local changes, pull the canonical workspace snapshot. */
    suspend fun syncNow(manual: Boolean = false) {
        withContext(Dispatchers.IO) {
            val state = _ui.value
            val user = state.currentUser
            if (user == null || state.locked) return@withContext
            var url = ""
            var token: String? = null
            synchronized(authLock) {
                url = auth.workspaceUrl
                token = auth.tokens[user.userId]
            }
            if (url.isBlank()) return@withContext
            if (token.isNullOrBlank()) {
                handleAuthFailure(user.userId, "AUTH_REQUIRED")
                return@withContext
            }
            if (!syncMutex.tryLock()) {
                if (manual) postMessage("A sync is already running.", MessageKind.INFO)
                return@withContext
            }
            val epoch = sessionEpoch.get()
            var sentEventIds: Set<String> = emptySet()
            var sentVoidIds: Set<String> = emptySet()
            try {
                if (manual) _ui.update { it.copy(syncState = SyncState.SYNCING, syncMessage = "Syncing…") }
                else _ui.update { if (it.syncState == SyncState.SYNCED || it.syncState == SyncState.IDLE) it.copy(syncState = SyncState.SYNCING, syncMessage = "Syncing…") else it }

                val dirtySites = store.dirtySites()
                val dirtyWorkers = store.dirtyWorkers()
                val dirtyTemplates = store.dirtyTemplates()
                // Snapshot unsynced work and mark it in flight under the same lock undoOrVoid uses,
                // so an undo can never delete an event that is already inside this request payload.
                val newEvents = synchronized(inFlightLock) {
                    val list = store.unsyncedEvents()
                    sentEventIds = list.map { it.id }.toSet()
                    inFlightEvents += sentEventIds
                    list
                }
                val pendingVoids = synchronized(inFlightLock) {
                    val list = store.pendingVoids()
                    sentVoidIds = list.map { it.id }.toSet()
                    inFlightVoids += sentVoidIds
                    list
                }
                val sentSiteFingerprints = dirtySites.associate { it.id to siteSyncFingerprint(it) }
                val sentWorkerFingerprints = dirtyWorkers.associate { it.id to workerSyncFingerprint(it) }
                val sentTemplateFingerprints = dirtyTemplates.associate { it.workerId to templateSyncFingerprint(it) }
                val wsDirty = store.meta("ws_dirty") == "1"
                val wsRev = store.meta("ws_rev")?.toLongOrNull() ?: 0L
                val payDirty = store.meta("pay_dirty") == "1" && user.role == Role.OWNER
                val payRev = store.meta("pay_rev")?.toLongOrNull() ?: 0L
                val isOwner = user.role == Role.OWNER

                val known = JSONObject()
                for ((k, v) in store.templatesKnown()) known.put(k, v)

                val changes = JSONObject()
                if (dirtySites.isNotEmpty()) changes.put("sites", JSONArray().apply { dirtySites.forEach { put(Dto.siteJson(it)) } })
                if (dirtyWorkers.isNotEmpty()) changes.put("workers", JSONArray().apply { dirtyWorkers.forEach { put(Dto.workerJson(it, isOwner)) } })
                if (dirtyTemplates.isNotEmpty()) changes.put("templates", JSONArray().apply { dirtyTemplates.forEach { put(Dto.templateJson(it)) } })
                if (newEvents.isNotEmpty()) changes.put("events", JSONArray().apply { newEvents.forEach { put(Dto.eventUploadJson(it)) } })
                if (pendingVoids.isNotEmpty()) changes.put("voids", JSONArray().apply {
                    pendingVoids.forEach { v ->
                        put(JSONObject().apply {
                            put("id", v.id)
                            put("reason", v.voidReason)
                        })
                    }
                })
                if (wsDirty && user.role.canManageSettings) changes.put("workspaceSettings", Dto.workspaceSettingsJson(readWsSettings()))
                if (payDirty) changes.put("payrollSettings", Dto.payrollSettingsJson(readPaySettings()))

                val payload = JSONObject().apply {
                    put("action", "sync")
                    put("token", token)
                    put("eventsAfter", store.meta("cursor")?.toLongOrNull() ?: 0L)
                    put("lastSyncAt", store.meta("last_sync_at") ?: "")
                    put("templatesKnown", known)
                    put("changes", changes)
                }
                if (!isCurrentSession(epoch, user.userId, url)) return@withContext
                when (val res = ApiClient.post(url, payload)) {
                    is ApiResult.Failure -> {
                        if (!isCurrentSession(epoch, user.userId, url)) return@withContext
                        if (res.code == "NETWORK") {
                            // The upload did not reach the server, so keep the scan's device time.
                            store.downgradeServerTimedEvents(sentEventIds)
                        }
                        if (isAuthCode(res.code)) {
                            handleAuthFailure(user.userId, res.code, res.message)
                        } else {
                            val offline = res.code == "NETWORK"
                            _ui.update {
                                it.copy(
                                    syncState = if (offline) SyncState.OFFLINE else SyncState.ERROR,
                                    syncMessage = res.message
                                )
                            }
                            if (manual) postMessage(res.message, MessageKind.ERROR)
                        }
                    }
                    is ApiResult.Success -> applySyncResponse(
                        json = res.data,
                        user = user,
                        sentSiteFingerprints = sentSiteFingerprints,
                        sentWorkerFingerprints = sentWorkerFingerprints,
                        sentTemplateFingerprints = sentTemplateFingerprints,
                        sentEventIds = sentEventIds,
                        sentVoidIds = sentVoidIds,
                        wsRev = wsRev,
                        payRev = payRev,
                        manual = manual,
                        epoch = epoch,
                        workspaceUrl = url
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (isCurrentSession(epoch, user.userId, url)) {
                    _ui.update {
                        it.copy(
                            syncState = SyncState.ERROR,
                            syncMessage = "Sync failed. Your data is still safe on this phone."
                        )
                    }
                    if (manual) postMessage("Sync failed. Your data is still safe on this phone.", MessageKind.ERROR)
                }
            } finally {
                synchronized(inFlightLock) {
                    inFlightEvents -= sentEventIds
                    inFlightVoids -= sentVoidIds
                }
                syncMutex.unlock()
            }
        }
    }

    private fun orgJson(org: Org): String = JSONObject().apply {
        put("name", org.name)
        put("currency", org.currency)
        put("timezone", org.timezone)
        put("publicSheetUrl", org.publicSheetUrl)
        put("payrollSheetUrl", org.payrollSheetUrl)
    }.toString()

    private suspend fun applySyncResponse(
        json: JSONObject,
        user: CachedAccount,
        sentSiteFingerprints: Map<String, String>,
        sentWorkerFingerprints: Map<String, String>,
        sentTemplateFingerprints: Map<String, String>,
        sentEventIds: Set<String>,
        sentVoidIds: Set<String>,
        wsRev: Long,
        payRev: Long,
        manual: Boolean,
        epoch: Long,
        workspaceUrl: String
    ) {
        val workspace = json.optJSONObject("workspace") ?: throw IllegalStateException("Missing workspace in sync response")
        // The server sends the caller's current account on every sync, so role/name changes made
        // by the owner on another device reach this device on its next sync (or fail the request
        // with ACCOUNT_DISABLED if it was deactivated).
        val serverUser = json.optJSONObject("user")?.let { Dto.parseUser(it) }
        if (serverUser != null && !serverUser.active) {
            if (isCurrentSession(epoch, user.userId, workspaceUrl)) {
                handleAuthFailure(user.userId, "ACCOUNT_DISABLED", "This account was deactivated. Ask the owner for access.")
            }
            return
        }
        val effectiveUser = if (serverUser != null) {
            user.copy(name = serverUser.name, username = serverUser.username, role = serverUser.role)
        } else user
        val isOwner = effectiveUser.role == Role.OWNER
        val serverTime = json.str("serverTime")
        val reset = json.boolOr("eventReset", false)
        val rejections = Dto.parseRejections(json.optJSONArray("rejected"))
        val rejectedEvents = rejections.filter { it.entity == "events" }.associate { it.id to it.message }
        val rejectedVoids = rejections.filter { it.entity == "voids" }.associate { it.id to it.message }

        val org = Dto.parseOrg(workspace.optJSONObject("org"))
        val wsSettings = Dto.parseWorkspaceSettings(workspace.optJSONObject("workspaceSettings"))
        val paySettings = if (isOwner) Dto.parsePayrollSettings(workspace.optJSONObject("payrollSettings")) else null
        val sites = Dto.parseSites(workspace.optJSONArray("sites"))
        val workers = Dto.parseWorkers(workspace.optJSONArray("workers"), includePay = isOwner)
        val events = Dto.parseEvents(workspace.optJSONArray("events"))
        val serverTemplates = Dto.parseTemplates(json.optJSONArray("templates")).map { FaceTemplate(it.workerId, it.vectors, it.updatedAt) }
        val users = workspace.optJSONArray("users")?.let { Dto.parseUsers(it) }
        val cursor = workspace.longOr("cursor", 0)

        var committed = false
        store.transaction {
            if (!isCurrentSession(epoch, user.userId, workspaceUrl)) return@transaction
            store.applySitesSnapshot(sites, sentSiteFingerprints)
            store.applyWorkersSnapshot(workers, sentWorkerFingerprints)
            store.applyTemplatesSnapshot(serverTemplates, sentTemplateFingerprints)
            store.applyEventSync(events, reset, sentEventIds, rejectedEvents, sentVoidIds, rejectedVoids)
            if (org != null) store.putMeta("org", orgJson(org))

            // Do not overwrite a newer local settings edit made while this sync was in flight.
            val curWsRev = store.meta("ws_rev")?.toLongOrNull() ?: 0L
            val newerLocalWs = store.meta("ws_dirty") == "1" && curWsRev != wsRev
            if (!newerLocalWs) {
                store.putMeta("workspace_settings", Dto.workspaceSettingsJson(wsSettings).toString())
                store.putMeta("ws_dirty", "0")
            }
            if (isOwner) {
                val curPayRev = store.meta("pay_rev")?.toLongOrNull() ?: 0L
                val newerLocalPay = store.meta("pay_dirty") == "1" && curPayRev != payRev
                if (!newerLocalPay && paySettings != null) {
                    store.putMeta("payroll_settings", Dto.payrollSettingsJson(paySettings).toString())
                    store.putMeta("pay_dirty", "0")
                }
            } else {
                store.removeMeta("payroll_settings")
                store.putMeta("pay_dirty", "0")
            }
            if (users != null) store.replaceUsers(users)
            store.putMeta("cursor", cursor.toString())
            if (serverTime.isNotBlank()) store.putMeta("last_sync_at", serverTime)
            store.putMeta("last_sync_local", System.currentTimeMillis().toString())
            committed = true
        }
        if (!committed) return

        val problems = mutableListOf<String>()
        for (r in rejections) {
            problems.add(
                when (r.entity) {
                    "sites" -> "Site not saved: ${r.message}"
                    "workers" -> "Person not saved: ${r.message}"
                    "templates" -> "Face not saved: ${r.message}"
                    "events" -> "Attendance not saved: ${r.message}"
                    "voids" -> "Void not applied: ${r.message}"
                    "workspaceSettings" -> "Settings not saved: ${r.message}"
                    "payrollSettings" -> "Payroll settings not saved: ${r.message}"
                    else -> r.message
                }
            )
        }
        val summary = summarizeProblems(problems)

        var accList: List<CachedAccount> = emptyList()
        synchronized(authLock) {
            if (!isCurrentSession(epoch, user.userId, workspaceUrl)) return
            var changed = false
            val updated = auth.accounts.map { acc ->
                if (acc.userId != user.userId) acc
                else {
                    val next = acc.copy(
                        name = effectiveUser.name,
                        username = effectiveUser.username,
                        role = effectiveUser.role,
                        orgName = org?.name?.takeIf { it.isNotBlank() } ?: acc.orgName
                    )
                    if (next != acc) changed = true
                    next
                }
            }
            if (changed) {
                auth = auth.copy(accounts = updated)
                secure.saveAuth(auth)
            }
            accList = updated
        }
        if (!isCurrentSession(epoch, user.userId, workspaceUrl)) return
        val refreshedUser = accList.firstOrNull { it.userId == user.userId } ?: effectiveUser
        val nowLocal = System.currentTimeMillis()
        _ui.update { st ->
            val loaded = loadLocal(st)
            loaded.copy(
                accounts = accList,
                currentUser = refreshedUser,
                syncState = if (problems.isEmpty()) SyncState.SYNCED else SyncState.ERROR,
                syncMessage = if (problems.isEmpty()) "Synced just now" else summary,
                lastSyncAt = nowLocal,
                payroll = if (refreshedUser.role == Role.OWNER) loaded.payroll else null,
                payrollSettings = if (refreshedUser.role == Role.OWNER) loaded.payrollSettings else null
            )
        }
        if (problems.isNotEmpty()) postMessage(summary, MessageKind.ERROR)
        if (manual && problems.isEmpty()) postMessage("Sync complete. Everything is up to date.", MessageKind.SUCCESS)
        if (store.hasPendingChanges()) scheduleSync(800)
    }

    private fun summarizeProblems(problems: List<String>): String {
        if (problems.isEmpty()) return ""
        val counts = linkedMapOf<String, Int>()
        for (p in problems) counts[p] = (counts[p] ?: 0) + 1
        val parts = counts.entries.take(2).map { (msg, n) -> if (n > 1) "$msg (x$n)" else msg }
        val remaining = counts.size - parts.size
        return if (remaining > 0) parts.joinToString(" · ") + " · +$remaining more" else parts.joinToString(" · ")
    }

    companion object {
        const val COOLDOWN_MS = 20_000L
        val USERNAME_REGEX = Regex("^[a-z0-9][a-z0-9._-]{2,23}$")
        val PIN_REGEX = Regex("^\\d{6}$")
        const val USERNAME_HINT = "Username must be 3–24 characters: a–z, 0–9, dots, dashes or underscores, starting with a letter or number."
        const val PIN_HINT = "PIN must be exactly 6 digits."
    }
}

private fun round2(v: Double): Double = Math.round(v * 100.0) / 100.0
