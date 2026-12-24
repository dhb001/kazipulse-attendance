package com.kazipulse.attendance.core

enum class Role(val api: String, val label: String) {
    OWNER("owner", "Owner"),
    ADMIN("admin", "Admin"),
    OPERATOR("operator", "Operator");

    val canManageSettings: Boolean get() = this != OPERATOR
    val canManageTeam: Boolean get() = this == OWNER
    val canViewPayroll: Boolean get() = this == OWNER
    val canVoid: Boolean get() = this != OPERATOR
    val canManualEvent: Boolean get() = this != OPERATOR
    val canSeePayRates: Boolean get() = this == OWNER
    val canArchiveWorkers: Boolean get() = this != OPERATOR

    companion object {
        fun fromApi(value: String?): Role = entries.firstOrNull { it.api == value } ?: OPERATOR
    }
}

data class Org(
    val name: String = "My Company",
    val currency: String = "KES",
    val timezone: String = "Africa/Nairobi",
    val publicSheetUrl: String = "",
    val payrollSheetUrl: String = ""
)

data class WorkspaceSettings(
    val companyName: String = "My Company",
    val currency: String = "KES",
    val recognitionThreshold: Double = 0.50,
    val defaultCamera: String = "back",
    val haptics: Boolean = true,
    val autoSync: Boolean = true
) {
    /** Sensitivity presets mapped onto the calibrated cosine threshold. */
    val sensitivity: Sensitivity
        get() = when {
            recognitionThreshold <= 0.47 -> Sensitivity.EASY
            recognitionThreshold >= 0.56 -> Sensitivity.STRICT
            else -> Sensitivity.BALANCED
        }

    companion object {
        const val EASY_THRESHOLD = 0.45
        const val BALANCED_THRESHOLD = 0.50
        const val STRICT_THRESHOLD = 0.58
    }
}

enum class Sensitivity(val label: String, val threshold: Double, val hint: String) {
    EASY("Easy", WorkspaceSettings.EASY_THRESHOLD, "Recognises faster in poor light. Best for supervised gates."),
    BALANCED("Balanced", WorkspaceSettings.BALANCED_THRESHOLD, "Recommended. 99.2%+ identification in our LFW benchmark."),
    STRICT("Strict", WorkspaceSettings.STRICT_THRESHOLD, "Very few false accepts. Needs a steady, well-lit face.");
}

data class PayrollSettings(
    val payrollEnabled: Boolean = true,
    val standardDailyMinutes: Int = 480,
    val overtimeMultiplier: Double = 1.5,
    val weekStart: String = "monday"
)

data class Site(
    val id: String = "",
    val name: String = "",
    val address: String = "",
    val active: Boolean = true,
    val updatedAt: String = "",
    val dirty: Boolean = false
)

data class Worker(
    val id: String = "",
    val employeeId: String = "",
    val name: String = "",
    val phone: String = "",
    val trade: String = "",
    val dailyRate: Double? = null,
    val overtimeRate: Double? = null,
    val active: Boolean = true,
    val siteIds: List<String> = emptyList(),
    val consentAt: String = "",
    val notes: String = "",
    val updatedAt: String = "",
    val dirty: Boolean = false
)

data class TeamUser(
    val id: String,
    val name: String,
    val username: String,
    val role: Role,
    val active: Boolean,
    val updatedAt: String = ""
)

data class CachedAccount(
    val userId: String,
    val name: String,
    val username: String,
    val role: Role,
    val pinSalt: String,
    val pinHash: String,
    val iterations: Int = 4000,
    val orgName: String = "",
    val workspaceUrl: String = ""
)

data class FaceTemplate(
    val workerId: String,
    val vectors: List<String>,
    val updatedAt: String = "",
    val dirty: Boolean = false
)

data class AttendanceEvent(
    val id: String,
    val seq: Long = 0,
    val workerId: String,
    val workerName: String,
    val trade: String = "",
    val siteId: String,
    val siteName: String,
    val type: String, // "IN" or "OUT"
    val at: Long,
    val timeSource: String = "DEVICE", // "SERVER" when stamped online, "DEVICE" when offline
    val method: String = "FACE", // "FACE" or "MANUAL"
    val operatorId: String = "",
    val operatorName: String = "",
    val deviceId: String = "",
    val note: String = "",
    val voided: Boolean = false,
    val voidedBy: String = "",
    val voidedAt: String = "",
    val voidReason: String = "",
    val createdAt: String = "",
    val synced: Boolean = true,
    val voidPending: Boolean = false,
    val syncError: String? = null
) {
    val isIn: Boolean get() = type == "IN"
    val isPending: Boolean get() = !synced && syncError == null
    val isRejected: Boolean get() = !synced && syncError != null
}

data class PayrollRow(
    val workerId: String,
    val name: String,
    val trade: String,
    val daysWorked: Int,
    val minutes: Int,
    val overtimeMinutes: Int,
    val basePay: Double,
    val overtimePay: Double,
    val totalPay: Double,
    val dailyRate: Double,
    val overtimeRate: Double,
    val overtimeRateDerived: Boolean,
    val flags: List<String>
)

data class PayrollTotals(
    val workers: Int = 0,
    val daysWorked: Int = 0,
    val minutes: Int = 0,
    val overtimeMinutes: Int = 0,
    val basePay: Double = 0.0,
    val overtimePay: Double = 0.0,
    val totalPay: Double = 0.0
)

data class PayrollReport(
    val weekStart: String,
    val weekEnd: String,
    val currency: String,
    val rows: List<PayrollRow>,
    val totals: PayrollTotals,
    val excludedUnsalaried: Int,
    val generatedAt: String,
    val standardDailyMinutes: Int = 480,
    val overtimeMultiplier: Double = 1.5
)

enum class SyncState(val label: String) {
    IDLE("Not synced yet"),
    SYNCING("Syncing"),
    SYNCED("Synced"),
    OFFLINE("Offline — saved on this phone"),
    ERROR("Needs attention")
}

enum class MessageKind { INFO, SUCCESS, ERROR }

data class UiMessage(val id: Long, val text: String, val kind: MessageKind = MessageKind.INFO)

data class AppUi(
    val initialized: Boolean = false,
    val accounts: List<CachedAccount> = emptyList(),
    val locked: Boolean = true,
    val currentUser: CachedAccount? = null,
    val workspaceUrl: String = "",
    val org: Org? = null,
    val workspaceSettings: WorkspaceSettings = WorkspaceSettings(),
    val payrollSettings: PayrollSettings? = null,
    val sites: List<Site> = emptyList(),
    val workers: List<Worker> = emptyList(),
    val templates: Map<String, FaceTemplate> = emptyMap(),
    val events: List<AttendanceEvent> = emptyList(),
    val users: List<TeamUser> = emptyList(),
    val syncState: SyncState = SyncState.IDLE,
    val syncMessage: String? = null,
    val lastSyncAt: Long? = null,
    val payroll: PayrollReport? = null,
    val payrollLoading: Boolean = false,
    val payrollError: String? = null,
    val sessionExpired: Boolean = false,
    val message: UiMessage? = null
) {
    val role: Role? get() = currentUser?.role
    val activeSites: List<Site> get() = sites.filter { it.active }
    val isOwner: Boolean get() = currentUser?.role == Role.OWNER
}

/** Outcome of a scan that was matched to a worker and evaluated against that worker's open session. */
sealed class LogOutcome {
    data class Logged(val event: AttendanceEvent, val workerName: String) : LogOutcome()
    data class Blocked(val workerName: String, val openSiteName: String) : LogOutcome()
    data class Cooldown(val workerName: String, val secondsLeft: Int) : LogOutcome()
}
