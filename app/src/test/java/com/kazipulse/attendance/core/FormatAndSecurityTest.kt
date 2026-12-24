package com.kazipulse.attendance.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.util.Base64

class FormatAndSecurityTest {

    // ---------------------------------------------------------------- PIN hashing

    @Test
    fun pinHash_matchesNodeCrossCheck_oneIteration() {
        val salt = "00112233445566778899aabbccddeeff"
        assertEquals(
            "4f9ac7ae71cf56cee74feae26deb5b857d11d4039f0e05a7f43aeca882741017",
            PinHasher.hash("123456", salt, 1)
        )
    }

    @Test
    fun pinHash_matchesNodeCrossCheck_twoIterations() {
        val salt = "00112233445566778899aabbccddeeff"
        assertEquals(
            "fdefe448742c6737a3531050448ffb1695c8ce6d0ad1872efc248e6649872d25",
            PinHasher.hash("123456", salt, 2)
        )
    }

    @Test
    fun pinHash_matchesNodeCrossCheck_defaultIterations() {
        // Expected value computed with the exact backend algorithm in Node crypto:
        // bytes = utf8(salt + ":" + pin); repeat 4000x sha256(bytes); hex.
        val salt = "00112233445566778899aabbccddeeff"
        assertEquals(
            "c8131cf09a516941efb1f31ea258d66f2fae8812512e05696e036f4654ac2546",
            PinHasher.hash("123456", salt)
        )
        assertEquals(
            "ed0d383c6ffbb0b5c626b07508a19903ee3b9d2f2efd2e920bf42f22d0777efb",
            PinHasher.hash("654321", salt)
        )
        assertEquals(
            "25a72cb085fc7c6331abcc5708a4083de2462435f5301741efea376fe9333891",
            PinHasher.hash("000000", "")
        )
        assertEquals(4000, PinHasher.ITERATIONS)
    }

    @Test
    fun pinHash_isCaseSensitiveAndFormatStable() {
        val salt = "abcd"
        val a = PinHasher.hash("123456", salt, 3)
        val b = PinHasher.hash("123456", salt, 3)
        val c = PinHasher.hash("123457", salt, 3)
        assertEquals(64, a.length)
        assertEquals(a, b)
        assertFalse(a == c)
        assertTrue(a.all { it in "0123456789abcdef" })
    }

    @Test
    fun newSalt_isRandomAnd32Hex() {
        val a = PinHasher.newSalt()
        val b = PinHasher.newSalt()
        assertEquals(32, a.length)
        assertTrue(a.matches(Regex("[0-9a-f]{32}")))
        assertFalse(a == b)
    }

    @Test
    fun constantTimeEquals_behavesLikeEquality() {
        assertTrue(PinHasher.constantTimeEquals("abc", "abc"))
        assertFalse(PinHasher.constantTimeEquals("abc", "abd"))
        assertFalse(PinHasher.constantTimeEquals("abc", "ab"))
        assertFalse(PinHasher.constantTimeEquals("", "a"))
        assertTrue(PinHasher.constantTimeEquals("", ""))
    }

    @Test
    fun hashTokens_isSingleSha256Hex() {
        assertEquals(
            "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
            PinHasher.hashTokens("abc")
        )
    }

    // ---------------------------------------------------------------- ids

    @Test
    fun ids_haveExpectedPrefixesAndUniqueness() {
        val a = Ids.newId("w")
        val b = Ids.newId("w")
        assertEquals(18, a.length) // "w_" + 16 hex chars
        assertTrue(a.matches(Regex("w_[0-9a-f]{16}")))
        assertFalse(a == b)
        assertTrue(Ids.newDeviceId().matches(Regex("dev_[0-9a-f]{16}")))
        val uuid = Ids.newEventId()
        assertTrue(uuid.matches(Regex("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}")))
        assertFalse(uuid == Ids.newEventId())
    }

    // ---------------------------------------------------------------- vector codec

    @Test
    fun vectorCodec_matchesKnownBase64() {
        val v = FloatArray(VectorCodec.DIM)
        v[0] = 1.0f
        v[1] = -2.0f
        v[191] = 0.5f
        val decoded = Base64.getDecoder().decode(VectorCodec.encode(v))
        assertEquals(768, decoded.size)
        // Little-endian IEEE-754: 1.0f = 00 00 80 3F, -2.0f = 00 00 00 C0, 0.5f = 00 00 00 3F at the tail.
        assertEquals(0x00.toByte(), decoded[0])
        assertEquals(0x00.toByte(), decoded[1])
        assertEquals(0x80.toByte(), decoded[2])
        assertEquals(0x3f.toByte(), decoded[3])
        assertEquals(0xc0.toByte(), decoded[7])
        assertEquals(0x3f.toByte(), decoded[767])
        val text = VectorCodec.encode(v)
        assertEquals(1024, text.length)
        assertTrue(text.startsWith("AACAPwAAAMAA"))
        assertTrue(text.endsWith("AAAAA/"))
    }

    @Test
    fun vectorCodec_roundTripsFloatsWithinFloatPrecision() {
        val rng = java.util.Random(42)
        val v = FloatArray(VectorCodec.DIM) { (rng.nextGaussian()).toFloat() }
        val back = VectorCodec.decode(VectorCodec.encode(v))
        assertNotNull(back)
        for (i in v.indices) assertEquals(v[i], back!![i], 0f)
    }

    @Test
    fun vectorCodec_rejectsMalformedInput() {
        assertNull(VectorCodec.decode(""))
        assertNull(VectorCodec.decode("not base64 !!!"))
        assertNull(VectorCodec.decode(Base64.getEncoder().encodeToString(ByteArray(767))))
        assertNull(VectorCodec.decode(Base64.getEncoder().encodeToString(ByteArray(772))))
    }

    @Test
    fun vectorCodec_requiresExactDimensionOnEncode() {
        var threw = false
        try {
            VectorCodec.encode(FloatArray(10))
        } catch (e: IllegalArgumentException) {
            threw = true
        }
        assertTrue(threw)
    }

    // ---------------------------------------------------------------- time formatting

    @Test
    fun timeFmt_usesNairobiTimezone() {
        // 2026-12-23T22:30Z is already 2026-12-24 01:30 in Nairobi (UTC+3, no DST).
        val at = 1798065000000L
        assertEquals("2026-12-24", TimeFmt.dayKey(at))
        assertEquals("01:30", TimeFmt.time(at))
        assertEquals(LocalDate.of(2026, 12, 24), TimeFmt.localDate(at))
        assertEquals("03:00", TimeFmt.time(0L))
        assertEquals("1970-01-01", TimeFmt.dayKey(0L))
    }

    @Test
    fun timeFmt_weekStartsMondayInNairobi() {
        // Sunday 2026-12-27 23:30 Nairobi -> week start Monday 2026-12-21.
        val sundayNight = 1798403400000L
        assertEquals(LocalDate.of(2026, 12, 21), TimeFmt.currentWeekStart(sundayNight))
        // Monday 2026-12-21 00:00 Nairobi -> same day.
        assertEquals(LocalDate.of(2026, 12, 21), TimeFmt.currentWeekStart(1797800400000L))
        assertTrue(TimeFmt.isMonday("2026-12-21"))
        assertFalse(TimeFmt.isMonday("2026-12-22"))
        assertFalse(TimeFmt.isMonday("not-a-date"))
    }

    @Test
    fun timeFmt_weekRangeLabelHandlesSameMonthAndCrossMonth() {
        assertEquals("21–27 December 2026", TimeFmt.weekRangeLabel(LocalDate.of(2026, 12, 21)))
        // Week Monday 2026-12-28 .. Sunday 2027-01-03 crosses year and month.
        assertEquals("28 Dec – 3 Jan 2027", TimeFmt.weekRangeLabel(LocalDate.of(2026, 12, 28)))
        // Week Monday 2026-11-30 .. Sunday 2026-12-06 crosses month only.
        assertEquals("30 Nov – 6 Dec 2026", TimeFmt.weekRangeLabel(LocalDate.of(2026, 11, 30)))
    }

    @Test
    fun timeFmt_dayLabelsAreRelativeToNow() {
        val now = 1798403400000L // 2026-12-27 23:30 Nairobi
        assertEquals("Today", TimeFmt.dayLabel(now, now))
        assertEquals("Yesterday", TimeFmt.dayLabel(now - 24 * 3600_000L, now))
        assertEquals("Fri 25 Dec", TimeFmt.dayLabel(now - 48 * 3600_000L, now))
        assertEquals("Sun 27 Dec", TimeFmt.shortDate(LocalDate.of(2026, 12, 27)))
        assertEquals("Monday 21 December", TimeFmt.fullDayLabel(LocalDate.of(2026, 12, 21)))
    }

    // ---------------------------------------------------------------- money & durations

    @Test
    fun money_formatsWholeAndFractionalAmounts() {
        assertEquals("KES 12,000", Money.format(12000.0, "KES"))
        assertEquals("KES 1,234.5", Money.format(1234.5, "KES"))
        assertEquals("KES 1,234.56", Money.format(1234.56, "KES"))
        assertEquals("KES 0", Money.format(-0.0, "KES"))
        assertEquals("USD 10.25", Money.format(10.25, "USD"))
        assertEquals("1,200", Money.plain(1200.0))
        assertEquals("233.33", Money.plain(233.333333))
        assertEquals("0", Money.plain(0.0))
    }

    @Test
    fun formatDuration_handlesHoursAndMinutes() {
        assertEquals("0m", formatDuration(0))
        assertEquals("45m", formatDuration(45))
        assertEquals("1h 00m", formatDuration(60))
        assertEquals("1h 05m", formatDuration(65))
        assertEquals("8h 30m", formatDuration(510))
        assertEquals("0m", formatDuration(-10))
    }

    @Test
    fun personRules_requireEmployeeIdAndValidMobileNumber() {
        assertTrue(PersonRules.validEmployeeId("EMP-001"))
        assertTrue(PersonRules.validEmployeeId(" 12345678 "))
        assertFalse(PersonRules.validEmployeeId(""))
        assertFalse(PersonRules.validEmployeeId("   "))
        assertFalse(PersonRules.validEmployeeId("x".repeat(PersonRules.EMPLOYEE_ID_MAX + 1)))

        assertTrue(PersonRules.validMobile("0712345678"))
        assertTrue(PersonRules.validMobile("+254 712 345 678"))
        assertEquals(12, PersonRules.mobileDigits("+254 712 345 678"))
        assertEquals(0, PersonRules.mobileDigits("٠١٢٣٤٥٦٧"))
        assertFalse(PersonRules.validMobile("٠١٢٣٤٥٦٧"))
        assertFalse(PersonRules.validMobile("１２３４５６７"))
        assertFalse(PersonRules.validMobile(""))
        assertFalse(PersonRules.validMobile("123456")) // too few digits
        assertFalse(PersonRules.validMobile("1234567890123456")) // more than 15 digits
        assertFalse(PersonRules.validMobile("0712345" + " ".repeat(35) + "678")) // over 40 chars
    }
}
