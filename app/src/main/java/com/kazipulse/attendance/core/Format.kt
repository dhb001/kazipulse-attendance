package com.kazipulse.attendance.core

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.security.SecureRandom
import java.text.NumberFormat
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.TemporalAdjusters
import java.util.Base64
import java.util.Locale
import java.util.UUID

/** Iterated SHA-256 PIN hashing. Must stay identical to hashPin_() in backend/Utils.gs. */
object PinHasher {
    const val ITERATIONS = 4000

    fun sha256(bytes: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(bytes)

    fun hash(pin: String, salt: String, iterations: Int = ITERATIONS): String {
        var bytes = "$salt:$pin".toByteArray(Charsets.UTF_8)
        repeat(iterations) { bytes = sha256(bytes) }
        return bytes.toHex()
    }

    fun newSalt(): String {
        val bytes = ByteArray(16)
        SecureRandom().nextBytes(bytes)
        return bytes.toHex()
    }

    fun constantTimeEquals(a: String, b: String): Boolean {
        val x = a.toByteArray(Charsets.UTF_8)
        val y = b.toByteArray(Charsets.UTF_8)
        if (x.size != y.size) return false
        var diff = 0
        for (i in x.indices) diff = diff or (x[i].toInt() xor y[i].toInt())
        return diff == 0
    }

    @Suppress("unused")
    fun hashTokens(token: String): String = sha256(token.toByteArray(Charsets.UTF_8)).toHex()
}

fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it.toInt() and 0xff) }

object Ids {
    private val random = SecureRandom()

    fun newId(prefix: String): String {
        val bytes = ByteArray(8)
        random.nextBytes(bytes)
        return "${prefix}_${bytes.toHex()}"
    }

    fun newEventId(): String = UUID.randomUUID().toString()

    fun newDeviceId(): String {
        val bytes = ByteArray(8)
        random.nextBytes(bytes)
        return "dev_${bytes.toHex()}"
    }
}

/** Embeddings travel as base64 of 192 little-endian float32 values (1024 characters). */
object VectorCodec {
    const val DIM = 192

    fun encode(vector: FloatArray): String {
        require(vector.size == DIM) { "Expected $DIM values" }
        val buffer = ByteBuffer.allocate(DIM * 4).order(ByteOrder.LITTLE_ENDIAN)
        for (v in vector) buffer.putFloat(v)
        return Base64.getEncoder().encodeToString(buffer.array())
    }

    fun decode(text: String): FloatArray? {
        return try {
            val bytes = Base64.getDecoder().decode(text.trim())
            if (bytes.size != DIM * 4) return null
            val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            FloatArray(DIM) { buffer.float }
        } catch (e: Exception) {
            null
        }
    }
}

object TimeFmt {
    private val zone: ZoneId = ZoneId.of("Africa/Nairobi")
    private val timeFmt = DateTimeFormatter.ofPattern("HH:mm", Locale.US)
    private val dayShortFmt = DateTimeFormatter.ofPattern("EEE d MMM", Locale.US)
    private val dayLongFmt = DateTimeFormatter.ofPattern("EEEE d MMMM", Locale.US)
    private val weekFmt = DateTimeFormatter.ofPattern("d MMM", Locale.US)
    private val monthFmt = DateTimeFormatter.ofPattern("MMMM yyyy", Locale.US)

    fun localDate(epochMs: Long): LocalDate = Instant.ofEpochMilli(epochMs).atZone(zone).toLocalDate()
    fun time(epochMs: Long): String = Instant.ofEpochMilli(epochMs).atZone(zone).format(timeFmt)
    fun dayKey(epochMs: Long): String = localDate(epochMs).toString()
    fun dayLabel(epochMs: Long, nowMs: Long = System.currentTimeMillis()): String {
        val date = localDate(epochMs)
        val today = localDate(nowMs)
        return when (date) {
            today -> "Today"
            today.minusDays(1) -> "Yesterday"
            else -> date.format(dayShortFmt)
        }
    }
    fun fullDayLabel(date: LocalDate): String = date.format(dayLongFmt)
    fun shortDate(date: LocalDate): String = date.format(dayShortFmt)
    fun currentWeekStart(nowMs: Long = System.currentTimeMillis()): LocalDate {
        val today = localDate(nowMs)
        return today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
    }
    fun weekRangeLabel(weekStart: LocalDate): String {
        val end = weekStart.plusDays(6)
        return if (weekStart.month == end.month) {
            "${weekStart.dayOfMonth}–${end.dayOfMonth} ${end.format(monthFmt)}"
        } else {
            "${weekStart.format(weekFmt)} – ${end.format(weekFmt)} ${end.year}"
        }
    }
    fun isMonday(isoDate: String): Boolean = try {
        LocalDate.parse(isoDate).dayOfWeek == DayOfWeek.MONDAY
    } catch (e: Exception) {
        false
    }
}

object Money {
    fun format(amount: Double, currency: String = "KES"): String {
        val nf = NumberFormat.getNumberInstance(Locale.US)
        val clean = if (amount == 0.0) 0.0 else amount // avoid "-0" for negative zero
        nf.minimumFractionDigits = 0
        nf.maximumFractionDigits = if (clean % 1.0 == 0.0) 0 else 2
        return "$currency ${nf.format(clean)}"
    }

    fun plain(amount: Double): String {
        val nf = NumberFormat.getNumberInstance(Locale.US)
        nf.minimumFractionDigits = 0
        nf.maximumFractionDigits = 2
        return nf.format(amount)
    }
}

fun formatDuration(totalMinutes: Int): String {
    val m = totalMinutes.coerceAtLeast(0)
    val h = m / 60
    val min = m % 60
    return if (h > 0) "${h}h ${min.toString().padStart(2, '0')}m" else "${min}m"
}

/** Required employee fields: employee ID, full name and mobile number. Keep in sync with backend Sync.gs. */
object PersonRules {
    const val EMPLOYEE_ID_MAX = 40
    const val PHONE_MAX = 40
    const val PHONE_MIN_DIGITS = 7
    const val PHONE_MAX_DIGITS = 15

    fun validEmployeeId(value: String): Boolean {
        val clean = value.trim()
        return clean.isNotEmpty() && clean.length <= EMPLOYEE_ID_MAX
    }

    fun mobileDigits(value: String): Int = value.count { it in '0'..'9' }

    fun validMobile(value: String): Boolean {
        val clean = value.trim()
        return clean.length <= PHONE_MAX &&
            mobileDigits(clean) in PHONE_MIN_DIGITS..PHONE_MAX_DIGITS
    }
}
