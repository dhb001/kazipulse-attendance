package com.kazipulse.attendance.face

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

class FaceMathTest {

    // ---------------------------------------------------------------- similarity transform

    @Test
    fun estimateSimilarity_recoversKnownTransformAndMapsLandmarksOntoTemplate() {
        // Build five source points such that w = a*z + t lands exactly on the ArcFace template.
        val theta = 0.3
        val a = 2.0
        val arTrue = a * cos(theta)
        val aiTrue = a * sin(theta)
        val txTrue = 10.0
        val tyTrue = -5.0
        val srcX = FloatArray(5)
        val srcY = FloatArray(5)
        val a2 = arTrue * arTrue + aiTrue * aiTrue
        for (i in 0 until 5) {
            val wx = FaceMath.ARCFACE_TEMPLATE[2 * i] - txTrue
            val wy = FaceMath.ARCFACE_TEMPLATE[2 * i + 1] - tyTrue
            // z = conj(a) * w / |a|^2
            srcX[i] = ((wx * arTrue + wy * aiTrue) / a2).toFloat()
            srcY[i] = ((wy * arTrue - wx * aiTrue) / a2).toFloat()
        }
        val sim = FaceMath.estimateSimilarity(srcX, srcY)
        assertNotNull(sim)
        assertEquals(arTrue, sim!!.ar, 1e-3)
        assertEquals(aiTrue, sim.ai, 1e-3)
        assertEquals(txTrue, sim.tx, 1e-2)
        assertEquals(tyTrue, sim.ty, 1e-2)
        assertEquals(2.0, sim.scale, 1e-3)
        for (i in 0 until 5) {
            val (dx, dy) = sim.apply(srcX[i].toDouble(), srcY[i].toDouble())
            assertEquals(FaceMath.ARCFACE_TEMPLATE[2 * i].toDouble(), dx, 1e-2)
            assertEquals(FaceMath.ARCFACE_TEMPLATE[2 * i + 1].toDouble(), dy, 1e-2)
        }
    }

    @Test
    fun estimateSimilarity_identityWhenSourceIsTemplate() {
        val xs = FloatArray(5) { FaceMath.ARCFACE_TEMPLATE[2 * it] }
        val ys = FloatArray(5) { FaceMath.ARCFACE_TEMPLATE[2 * it + 1] }
        val sim = FaceMath.estimateSimilarity(xs, ys)!!
        assertEquals(1.0, sim.ar, 1e-4)
        assertEquals(0.0, sim.ai, 1e-4)
        assertEquals(0.0, sim.tx, 1e-3)
        assertEquals(0.0, sim.ty, 1e-3)
    }

    @Test
    fun estimateSimilarity_rejectsDegenerateAndMalformedInput() {
        assertNull(FaceMath.estimateSimilarity(FloatArray(5) { 10f }, FloatArray(5) { 10f }))
        assertNull(FaceMath.estimateSimilarity(FloatArray(4), FloatArray(4)))
        assertNull(FaceMath.estimateSimilarity(FloatArray(5), FloatArray(5), FloatArray(8)))
        val xs = FloatArray(5) { Float.NaN }
        assertNull(FaceMath.estimateSimilarity(xs, FloatArray(5) { 1f }))
    }

    // ---------------------------------------------------------------- alignment

    @Test
    fun alignBatch_identityTemplateSamplesExactPixelsAndMirrors() {
        // Image whose red channel encodes the x coordinate and green encodes the y coordinate.
        val w = FaceMath.SIZE
        val h = FaceMath.SIZE
        val pixels = IntArray(w * h)
        for (y in 0 until h) for (x in 0 until w) {
            pixels[y * w + x] = (0xFF shl 24) or (x shl 16) or (y shl 8) or 30
        }
        val xs = FloatArray(5) { FaceMath.ARCFACE_TEMPLATE[2 * it] }
        val ys = FloatArray(5) { FaceMath.ARCFACE_TEMPLATE[2 * it + 1] }
        val out = FaceMath.alignBatch(pixels, w, h, xs, ys)!!
        assertEquals(FaceMath.BATCH_INPUT, out.size)

        fun expected(channel: Int) = (channel - 127.5f) / 128f
        // Original copy, pixel (0,0): r=0, g=0, b=30.
        assertEquals(expected(0), out[0], 1e-5f)
        assertEquals(expected(0), out[1], 1e-5f)
        assertEquals(expected(30), out[2], 1e-5f)
        // Original copy, pixel (17, 40).
        val o = (40 * w + 17) * 3
        assertEquals(expected(17), out[o], 1e-5f)
        assertEquals(expected(40), out[o + 1], 1e-5f)
        assertEquals(expected(30), out[o + 2], 1e-5f)
        // Mirrored copy starts at PLANE; its pixel (0,0) corresponds to source (111, 0).
        val m = FaceMath.PLANE
        assertEquals(expected(111), out[m], 1e-5f)
        assertEquals(expected(0), out[m + 1], 1e-5f)
        // Mirrored pixel (17, 40) corresponds to source (94, 40).
        val mo = m + (40 * w + 17) * 3
        assertEquals(expected(94), out[mo], 1e-5f)
        assertEquals(expected(40), out[mo + 1], 1e-5f)
    }

    @Test
    fun alignBatch_bilinearInterpolatesBetweenPixels() {
        // 4x4 image; landmarks scaled down so the inverse transform lands on half-pixel positions.
        // Use a constant image except the left/right halves to confirm interpolation averaging.
        val w = 8
        val h = 8
        val pixels = IntArray(w * h) { i ->
            val x = i % w
            val value = if (x < 4) 0 else 200
            (0xFF shl 24) or (value shl 16)
        }
        val xs = FloatArray(5) { FaceMath.ARCFACE_TEMPLATE[2 * it] / 8f }
        val ys = FloatArray(5) { FaceMath.ARCFACE_TEMPLATE[2 * it + 1] / 8f }
        val out = FaceMath.alignBatch(pixels, w, h, xs, ys)!!
        var sawLeftOnly = false
        var sawRightOnly = false
        var sawBlend = false
        var min = Float.MAX_VALUE
        var max = -Float.MAX_VALUE
        for (y in 0 until FaceMath.SIZE) for (x in 0 until FaceMath.SIZE) {
            val r = out[(y * FaceMath.SIZE + x) * 3] * 128f + 127.5f
            if (r < 5f) sawLeftOnly = true
            if (r > 195f) sawRightOnly = true
            if (r > 5f && r < 195f) sawBlend = true
            if (r < min) min = r
            if (r > max) max = r
            assertTrue(r.isFinite())
        }
        assertTrue("expected dark pixels from left half", sawLeftOnly)
        assertTrue("expected bright pixels from right half", sawRightOnly)
        assertTrue("expected blended edge pixels", sawBlend)
    }

    @Test
    fun alignBatch_clampsOutOfBoundsWithoutCrashing() {
        val pixels = IntArray(16 * 16) { 0xFF336699.toInt() }
        // Landmarks far outside the tiny image force heavy upscaling and border clamping.
        val xs = floatArrayOf(100f, 130f, 115f, 105f, 125f)
        val ys = floatArrayOf(100f, 100f, 115f, 130f, 130f)
        val out = FaceMath.alignBatch(pixels, 16, 16, xs, ys)
        assertNotNull(out)
        assertTrue(out!!.all { it.isFinite() })
        val expectedR = (0x33 - 127.5f) / 128f
        val expectedB = (0x99 - 127.5f) / 128f
        assertEquals(expectedR, out[0], 1e-4f)
        assertEquals(expectedB, out[2], 1e-4f)
    }

    @Test
    fun alignBatch_degenerateSourceReturnsNull() {
        val pixels = IntArray(16 * 16)
        val same = FloatArray(5) { 5f }
        assertNull(FaceMath.alignBatch(pixels, 16, 16, same, same))
    }

    @Test
    fun alignBatch_validatesBufferSizes() {
        val pixels = IntArray(16 * 16)
        val xs = floatArrayOf(1f, 2f, 3f, 4f, 5f)
        val ys = floatArrayOf(1f, 2f, 3f, 4f, 5f)
        var threw = false
        try {
            FaceMath.alignBatch(pixels, 16, 16, xs, ys, FloatArray(10))
        } catch (e: IllegalArgumentException) {
            threw = true
        }
        assertTrue(threw)
    }

    // ---------------------------------------------------------------- normalization & cosine

    @Test
    fun l2Normalize_producesUnitVectorAndHandlesZero() {
        val n = FaceMath.l2Normalize(floatArrayOf(3f, 4f))
        assertEquals(0.6f, n[0], 1e-6f)
        assertEquals(0.8f, n[1], 1e-6f)
        val zero = FaceMath.l2Normalize(floatArrayOf(0f, 0f, 0f))
        assertTrue(zero.all { it == 0f })
        val bad = FaceMath.l2Normalize(floatArrayOf(Float.NaN, 1f))
        assertTrue(bad.all { it == 0f })
        val inf = FaceMath.l2Normalize(floatArrayOf(Float.POSITIVE_INFINITY, 1f))
        assertTrue(inf.all { it == 0f })
        assertEquals(1.0, FaceMath.cosine(n, n), 1e-6)
    }

    @Test
    fun cosine_matchesHandComputedValues() {
        val a = floatArrayOf(1f, 0f, 0f)
        val b = floatArrayOf(0f, 1f, 0f)
        val c = floatArrayOf(1f, 1f, 0f).let { FaceMath.l2Normalize(it) }
        assertEquals(1.0, FaceMath.cosine(a, a), 1e-6)
        assertEquals(0.0, FaceMath.cosine(a, b), 1e-6)
        assertEquals(sqrt(0.5), FaceMath.cosine(a, c), 1e-6)
        assertEquals(-1.0, FaceMath.cosine(a, floatArrayOf(-1f, 0f, 0f)), 1e-6)
        assertEquals(0.0, FaceMath.cosine(a, floatArrayOf(1f, 0f)), 1e-9) // mismatched sizes
    }

    @Test
    fun combineFlipAverage_averagesL2NormalisedHalvesAndRenormalises() {
        val raw = FloatArray(FaceMath.BATCH_OUTPUT)
        raw[0] = 5f // first half -> e0 after normalisation (even with unnormalised input)
        raw[FaceMath.DIM + 1] = 3f // second half -> e1 after normalisation
        val combined = FaceMath.combineFlipAverage(raw)
        assertEquals(192, combined.size)
        val inv = 1.0 / sqrt(2.0)
        assertEquals(inv, combined[0].toDouble(), 1e-6)
        assertEquals(inv, combined[1].toDouble(), 1e-6)
        assertEquals(0.0, combined[2].toDouble(), 1e-6)
        val norm = sqrt(combined.sumOf { it.toDouble() * it })
        assertEquals(1.0, norm, 1e-6)
    }

    @Test
    fun combineFlipAverage_identicalHalvesStayUnit() {
        val raw = FloatArray(FaceMath.BATCH_OUTPUT)
        for (i in 0 until 192) {
            raw[i] = (i + 1) / 192f
            raw[FaceMath.DIM + i] = (i + 1) / 192f
        }
        val combined = FaceMath.combineFlipAverage(raw)
        // Both halves are the same direction, so the flip-average is that direction L2-normalised.
        val norm = sqrt(raw.take(192).sumOf { it.toDouble() * it })
        for (i in 0 until 192) assertEquals(raw[i] / norm, combined[i].toDouble(), 1e-6)
        val unit = FloatArray(FaceMath.BATCH_OUTPUT)
        for (i in 0 until 192) {
            unit[i] = (raw[i] / norm).toFloat()
            unit[FaceMath.DIM + i] = (raw[i] / norm).toFloat()
        }
        val stable = FaceMath.combineFlipAverage(unit)
        for (i in 0 until 192) assertEquals(unit[i], stable[i], 1e-5f)
    }

    @Test
    fun combineFlipAverage_oppositeHalvesCancelToZero() {
        val raw = FloatArray(FaceMath.BATCH_OUTPUT)
        for (i in 0 until 192) {
            raw[i] = 1f
            raw[FaceMath.DIM + i] = -1f
        }
        val combined = FaceMath.combineFlipAverage(raw)
        assertTrue(combined.all { abs(it) < 1e-5f })
    }

    // ---------------------------------------------------------------- landmarks & quality gate

    @Test
    fun fallbackLandmarks_areOrderedAndInsideBox() {
        val (xs, ys) = FaceMath.fallbackLandmarks(10f, 20f, 100f, 120f)
        assertEquals(5, xs.size)
        assertEquals(5, ys.size)
        // Eyes left-to-right, nose centered, mouth corners left-to-right.
        assertTrue(xs[0] < xs[1])
        assertTrue(xs[3] < xs[4])
        assertEquals(60f, xs[2], 1e-4f)
        assertTrue(ys[0] == ys[1] && ys[1] < ys[2] && ys[2] < ys[3])
        for (i in 0 until 5) {
            assertTrue(xs[i] in 10f..110f)
            assertTrue(ys[i] in 20f..140f)
        }
    }

    private fun obs(
        boxWidth: Float = 300f,
        yaw: Float = 0f,
        roll: Float = 0f,
        pitch: Float = 0f,
        leftEye: Float? = 0.9f,
        rightEye: Float? = 0.9f
    ) = FaceObservation(100f, 100f, boxWidth, boxWidth, yaw, roll, pitch, leftEye, rightEye)

    @Test
    fun faceGate_acceptsFrontalOpenEyedCloseEnoughFace() {
        assertTrue(FaceGate.evaluate(obs(), 640, 480) is GateVerdict.Pass)
        // Boundary values are inclusive.
        assertTrue(FaceGate.evaluate(obs(boxWidth = 142f, yaw = 22f, roll = -22f, pitch = 20f, leftEye = 0.35f), 640, 480) is GateVerdict.Pass)
        // 140.8px is exactly 22% of 640px and still passes.
        assertTrue(FaceGate.evaluate(obs(boxWidth = 640 * 0.22f), 640, 480) is GateVerdict.Pass)
        // Missing eye-open probability (null) is not treated as closed.
        assertTrue(FaceGate.evaluate(obs(leftEye = null, rightEye = null), 640, 480) is GateVerdict.Pass)
    }

    @Test
    fun faceGate_rejectsSmallFaces() {
        val v = FaceGate.evaluate(obs(boxWidth = 640 * 0.21f), 640, 480)
        assertTrue(v is GateVerdict.Reject)
        assertEquals("too_small", (v as GateVerdict.Reject).reason)
    }

    @Test
    fun faceGate_rejectsHeadPoseOutsideLimits() {
        assertEquals("yaw", (FaceGate.evaluate(obs(yaw = 23f), 640, 480) as GateVerdict.Reject).reason)
        assertEquals("yaw", (FaceGate.evaluate(obs(yaw = -30f), 640, 480) as GateVerdict.Reject).reason)
        assertEquals("roll", (FaceGate.evaluate(obs(roll = 23f), 640, 480) as GateVerdict.Reject).reason)
        assertEquals("pitch", (FaceGate.evaluate(obs(pitch = -21f), 640, 480) as GateVerdict.Reject).reason)
    }

    @Test
    fun faceGate_rejectsClosedEyesAndBadFrame() {
        assertEquals("eyes_closed", (FaceGate.evaluate(obs(leftEye = 0.2f), 640, 480) as GateVerdict.Reject).reason)
        assertEquals("eyes_closed", (FaceGate.evaluate(obs(rightEye = 0.1f, leftEye = null), 640, 480) as GateVerdict.Reject).reason)
        assertEquals("bad_frame", (FaceGate.evaluate(obs(), 0, 480) as GateVerdict.Reject).reason)
        // Hints are human readable for the UI.
        val hint = (FaceGate.evaluate(obs(yaw = 40f), 640, 480) as GateVerdict.Reject).hint
        assertFalse(hint.isBlank())
    }
}
