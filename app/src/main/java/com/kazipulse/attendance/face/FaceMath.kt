package com.kazipulse.attendance.face

import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.sqrt

/**
 * Pure math behind face recognition. Kept free of Android classes so it is unit-testable on the JVM.
 *
 * Pipeline (matches tools/face_benchmark.py, which was validated on an LFW subset):
 *  1. Five landmarks (eyes, nose base, mouth corners) are mapped onto the ArcFace 112x112 template
 *     with a least-squares 2D similarity transform (rotation + uniform scale + translation).
 *  2. The aligned crop is sampled with bilinear interpolation, in RGB, normalised (x - 127.5) / 128.
 *  3. A second, horizontally mirrored copy is produced so the model runs on both in one batch of 2.
 *  4. The two 192-d embeddings are L2-normalised, averaged and re-normalised.
 */
object FaceMath {
    const val SIZE = 112
    const val CHANNELS = 3
    const val DIM = 192
    const val PLANE = SIZE * SIZE * CHANNELS
    const val BATCH_INPUT = PLANE * 2
    const val BATCH_OUTPUT = DIM * 2

    /** ArcFace 5-point template for 112x112, row-major x,y pairs: eye L, eye R, nose, mouth L, mouth R. */
    val ARCFACE_TEMPLATE = floatArrayOf(
        38.2946f, 51.6963f,
        73.5318f, 51.5014f,
        56.0252f, 71.7366f,
        41.5493f, 92.3655f,
        70.7299f, 92.2041f
    )

    data class Similarity(val ar: Double, val ai: Double, val tx: Double, val ty: Double) {
        val scale: Double get() = hypot(ar, ai)
        /** Forward transform: destination = (ar + i*ai) * source + (tx + i*ty). */
        fun apply(x: Double, y: Double): Pair<Double, Double> =
            (ar * x - ai * y + tx) to (ai * x + ar * y + ty)
    }

    /**
     * Least-squares 2D similarity mapping the five source points to [dst] (complex least squares).
     * Returns null when source points are degenerate.
     */
    fun estimateSimilarity(srcX: FloatArray, srcY: FloatArray, dst: FloatArray = ARCFACE_TEMPLATE): Similarity? {
        if (srcX.size != 5 || srcY.size != 5 || dst.size != 10) return null
        var mx = 0.0
        var my = 0.0
        for (i in 0 until 5) {
            mx += srcX[i]
            my += srcY[i]
        }
        mx /= 5.0
        my /= 5.0
        var mdx = 0.0
        var mdy = 0.0
        for (i in 0 until 5) {
            mdx += dst[2 * i]
            mdy += dst[2 * i + 1]
        }
        mdx /= 5.0
        mdy /= 5.0
        var denom = 0.0
        var numR = 0.0
        var numI = 0.0
        for (i in 0 until 5) {
            val zx = srcX[i] - mx
            val zy = srcY[i] - my
            val wx = dst[2 * i] - mdx
            val wy = dst[2 * i + 1] - mdy
            denom += zx * zx + zy * zy
            numR += wx * zx + wy * zy
            numI += wy * zx - wx * zy
        }
        if (denom < 1e-6) return null
        val ar = numR / denom
        val ai = numI / denom
        val scale = hypot(ar, ai)
        if (!scale.isFinite() || scale < 1e-4 || scale > 1e3) return null
        val tx = mdx - (ar * mx - ai * my)
        val ty = mdy - (ai * mx + ar * my)
        return Similarity(ar, ai, tx, ty)
    }

    /**
     * Samples the aligned (and mirrored) 112x112 RGB crops into [out] for a batch-2 model input.
     * [pixels] are ARGB ints from [android.graphics.Bitmap.getPixels] or an equivalent test array.
     */
    fun alignBatch(
        pixels: IntArray,
        width: Int,
        height: Int,
        srcX: FloatArray,
        srcY: FloatArray,
        out: FloatArray = FloatArray(BATCH_INPUT)
    ): FloatArray? {
        require(out.size == BATCH_INPUT) { "out must hold $BATCH_INPUT floats" }
        require(width > 0 && height > 0 && pixels.size >= width * height) { "invalid pixel buffer" }
        val sim = estimateSimilarity(srcX, srcY) ?: return null
        val ar = sim.ar
        val ai = sim.ai
        val tx = sim.tx
        val ty = sim.ty
        val a2 = ar * ar + ai * ai
        if (!a2.isFinite() || a2 < 1e-12) return null

        for (mirror in 0..1) {
            val base = mirror * PLANE
            for (y in 0 until SIZE) {
                for (x in 0 until SIZE) {
                    val u = (if (mirror == 1) SIZE - 1 - x else x).toDouble()
                    val wx = u - tx
                    val wy = y.toDouble() - ty
                    // inverse of w = a*z + t: z = (w - t) * conj(a) / |a|^2
                    val fx = (wx * ar + wy * ai) / a2
                    val fy = (wy * ar - wx * ai) / a2
                    val x0 = floor(fx).toInt()
                    val y0 = floor(fy).toInt()
                    val fxr = (fx - x0).toFloat()
                    val fyr = (fy - y0).toFloat()
                    val cx0 = x0.coerceIn(0, width - 1)
                    val cx1 = (x0 + 1).coerceIn(0, width - 1)
                    val cy0 = y0.coerceIn(0, height - 1)
                    val cy1 = (y0 + 1).coerceIn(0, height - 1)
                    val p00 = pixels[cy0 * width + cx0]
                    val p01 = pixels[cy0 * width + cx1]
                    val p10 = pixels[cy1 * width + cx0]
                    val p11 = pixels[cy1 * width + cx1]
                    val w00 = (1f - fxr) * (1f - fyr)
                    val w01 = fxr * (1f - fyr)
                    val w10 = (1f - fxr) * fyr
                    val w11 = fxr * fyr
                    val r = ((p00 shr 16) and 0xFF) * w00 + ((p01 shr 16) and 0xFF) * w01 + ((p10 shr 16) and 0xFF) * w10 + ((p11 shr 16) and 0xFF) * w11
                    val g = ((p00 shr 8) and 0xFF) * w00 + ((p01 shr 8) and 0xFF) * w01 + ((p10 shr 8) and 0xFF) * w10 + ((p11 shr 8) and 0xFF) * w11
                    val b = (p00 and 0xFF) * w00 + (p01 and 0xFF) * w01 + (p10 and 0xFF) * w10 + (p11 and 0xFF) * w11
                    val o = base + (y * SIZE + x) * CHANNELS
                    out[o] = (r - 127.5f) / 128f
                    out[o + 1] = (g - 127.5f) / 128f
                    out[o + 2] = (b - 127.5f) / 128f
                }
            }
        }
        return out
    }

    fun l2Normalize(v: FloatArray): FloatArray {
        var sum = 0.0
        for (x in v) sum += x.toDouble() * x
        if (!sum.isFinite() || sum <= 1e-12) return FloatArray(v.size)
        val inv = (1.0 / sqrt(sum)).toFloat()
        // Non-finite components (NaN/Infinity in a corrupt embedding) become zero instead of poisoning the vector.
        return FloatArray(v.size) { val x = v[it] * inv; if (x.isFinite()) x else 0f }
    }

    /** Cosine similarity. Inputs are expected to be L2-normalised by this object. */
    fun cosine(a: FloatArray, b: FloatArray): Double {
        if (a.size != b.size) return 0.0
        var s = 0.0
        for (i in a.indices) s += a[i].toDouble() * b[i]
        return s
    }

    /** Combines the batch-2 output [original | mirrored] into one normalised 192-d embedding. */
    fun combineFlipAverage(features: FloatArray): FloatArray {
        require(features.size >= BATCH_OUTPUT) { "expected $BATCH_OUTPUT features" }
        val a = l2Normalize(features.copyOfRange(0, DIM))
        val b = l2Normalize(features.copyOfRange(DIM, BATCH_OUTPUT))
        val avg = FloatArray(DIM) { (a[it] + b[it]) * 0.5f }
        return l2Normalize(avg)
    }

    /**
     * Fallback landmark estimate from a detected face box, used only if ML Kit returns incomplete
     * landmarks. Order matches the ArcFace template.
     */
    fun fallbackLandmarks(boxLeft: Float, boxTop: Float, boxWidth: Float, boxHeight: Float): Pair<FloatArray, FloatArray> {
        val xs = floatArrayOf(
            boxLeft + 0.30f * boxWidth,
            boxLeft + 0.70f * boxWidth,
            boxLeft + 0.50f * boxWidth,
            boxLeft + 0.37f * boxWidth,
            boxLeft + 0.63f * boxWidth
        )
        val ys = floatArrayOf(
            boxTop + 0.36f * boxHeight,
            boxTop + 0.36f * boxHeight,
            boxTop + 0.60f * boxHeight,
            boxTop + 0.80f * boxHeight,
            boxTop + 0.80f * boxHeight
        )
        return xs to ys
    }
}

/** Small immutable view of what the detector saw, separated from ML Kit types for testability. */
data class FaceObservation(
    val boxLeft: Float,
    val boxTop: Float,
    val boxWidth: Float,
    val boxHeight: Float,
    val yaw: Float,
    val roll: Float,
    val pitch: Float,
    val leftEyeOpen: Float?,
    val rightEyeOpen: Float?
)

sealed class GateVerdict {
    object Pass : GateVerdict()
    data class Reject(val reason: String, val hint: String) : GateVerdict()
}

/** Quality gates applied before an embedding is computed: they protect accuracy and save battery/time. */
object FaceGate {
    const val MIN_FACE_WIDTH_RATIO = 0.22f
    const val MAX_ABS_YAW = 22f
    const val MAX_ABS_ROLL = 22f
    const val MAX_ABS_PITCH = 20f
    const val MIN_EYE_OPEN = 0.35f

    fun evaluate(obs: FaceObservation, frameWidth: Int, frameHeight: Int): GateVerdict {
        if (frameWidth <= 0 || frameHeight <= 0) return GateVerdict.Reject("bad_frame", "Camera not ready")
        val widthRatio = obs.boxWidth / frameWidth.toFloat()
        if (widthRatio < MIN_FACE_WIDTH_RATIO) return GateVerdict.Reject("too_small", "Move closer to the camera")
        if (kotlin.math.abs(obs.yaw) > MAX_ABS_YAW) return GateVerdict.Reject("yaw", "Face the camera straight on")
        if (kotlin.math.abs(obs.roll) > MAX_ABS_ROLL) return GateVerdict.Reject("roll", "Keep your head upright")
        if (kotlin.math.abs(obs.pitch) > MAX_ABS_PITCH) return GateVerdict.Reject("pitch", "Look straight at the camera")
        val left = obs.leftEyeOpen
        val right = obs.rightEyeOpen
        if ((left != null && left < MIN_EYE_OPEN) || (right != null && right < MIN_EYE_OPEN)) {
            return GateVerdict.Reject("eyes_closed", "Keep your eyes open")
        }
        return GateVerdict.Pass
    }
}
