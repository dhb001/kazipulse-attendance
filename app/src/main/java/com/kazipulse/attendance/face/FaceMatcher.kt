package com.kazipulse.attendance.face

import com.kazipulse.attendance.core.FaceTemplate
import com.kazipulse.attendance.core.VectorCodec
import com.kazipulse.attendance.core.Worker

/**
 * Scores an embedding against enrolled people. Each person's score is the maximum cosine similarity
 * across their enrolled samples. Thresholds are calibrated against the bundled MobileFaceNet model
 * with 5-point alignment (see docs/benchmarks and docs/AI_ACCURACY.md).
 */
class FaceMatcher(entries: Map<String, List<FloatArray>>) {
    private val entries: Map<String, List<FloatArray>> = entries

    val isEmpty: Boolean get() = entries.isEmpty()
    val workerCount: Int get() = entries.size

    data class Outcome(
        val topWorkerId: String?,
        val topScore: Double,
        val secondScore: Double,
        val margin: Double,
        /** High confidence: safe to log on this frame. */
        val strong: Boolean,
        /** Above threshold with enough margin, but wants a second confirming frame. */
        val borderline: Boolean,
        /** Two enrolled people look similarly close. */
        val ambiguous: Boolean,
        val belowThreshold: Boolean
    )

    fun evaluate(embedding: FloatArray, threshold: Double): Outcome {
        if (entries.isEmpty()) {
            return Outcome(null, 0.0, 0.0, 0.0, strong = false, borderline = false, ambiguous = false, belowThreshold = true)
        }
        var bestId: String? = null
        var best = -2.0
        var second = -2.0
        for ((workerId, samples) in entries) {
            var score = -2.0
            for (s in samples) {
                val c = FaceMath.cosine(embedding, s)
                if (c > score) score = c
            }
            if (score > best) {
                second = best
                best = score
                bestId = workerId
            } else if (score > second) {
                second = score
            }
        }
        // Only one enrolled person: no runner-up to compare against, so the margin is the whole score.
        val runnerUp = if (entries.size < 2) 0.0 else second
        val margin = best - runnerUp
        if (best < threshold) {
            return Outcome(bestId, best, runnerUp, margin, strong = false, borderline = false, ambiguous = false, belowThreshold = true)
        }
        if (margin < MIN_MARGIN) {
            return Outcome(bestId, best, runnerUp, margin, strong = false, borderline = false, ambiguous = true, belowThreshold = false)
        }
        val strong = best >= threshold + STRONG_SCORE_MARGIN && margin >= STRONG_MARGIN
        return Outcome(
            topWorkerId = bestId,
            topScore = best,
            secondScore = runnerUp,
            margin = margin,
            strong = strong,
            borderline = !strong,
            ambiguous = false,
            belowThreshold = false
        )
    }

    companion object {
        /** Minimum gap between the best and second-best person to accept an identification. */
        const val MIN_MARGIN = 0.04
        /** A match this far above the threshold... */
        const val STRONG_SCORE_MARGIN = 0.04
        /** ...and with this much margin over the runner-up logs on the first frame. */
        const val STRONG_MARGIN = 0.06
    }
}

sealed class ScanDecision {
    data class Log(val workerId: String, val score: Double, val confirmed: Boolean) : ScanDecision()
    data class Confirm(val workerId: String) : ScanDecision()
    object NoMatch : ScanDecision()
    object Ambiguous : ScanDecision()
    object NoTemplates : ScanDecision()
}

/**
 * Turns per-frame embeddings into scan decisions. Strong matches log immediately; borderline
 * matches need a second quality frame of the same person within [confirmWindowMs].
 */
class MatchSession(
    private val matcher: FaceMatcher,
    private val threshold: Double,
    private val confirmWindowMs: Long = 1200,
    private val clock: () -> Long = { System.currentTimeMillis() }
) {
    private var pendingWorker: String? = null
    private var pendingAt: Long = 0L

    val pendingWorkerId: String? get() = pendingWorker

    fun onEmbedding(embedding: FloatArray): ScanDecision {
        if (matcher.isEmpty) return ScanDecision.NoTemplates
        val now = clock()
        val outcome = matcher.evaluate(embedding, threshold)
        if (outcome.strong && outcome.topWorkerId != null) {
            pendingWorker = null
            pendingAt = 0L
            return ScanDecision.Log(outcome.topWorkerId, outcome.topScore, confirmed = false)
        }
        if (outcome.borderline && outcome.topWorkerId != null) {
            val worker = outcome.topWorkerId
            val fresh = pendingWorker == worker && now - pendingAt <= confirmWindowMs
            if (fresh) {
                pendingWorker = null
                pendingAt = 0L
                return ScanDecision.Log(worker, outcome.topScore, confirmed = true)
            }
            pendingWorker = worker
            pendingAt = now
            return ScanDecision.Confirm(worker)
        }
        pendingWorker = null
        pendingAt = 0L
        return if (outcome.ambiguous) ScanDecision.Ambiguous else ScanDecision.NoMatch
    }

    /** A frame that had no usable face or failed quality checks: keep a pending candidate briefly. */
    fun onUnusableFrame() {
        val worker = pendingWorker ?: return
        if (clock() - pendingAt > confirmWindowMs) {
            pendingWorker = null
            pendingAt = 0L
        }
    }

    fun reset() {
        pendingWorker = null
        pendingAt = 0L
    }

    companion object {
        /**
         * Builds a matcher from local templates, restricted to active people eligible for [siteId].
         * A worker with no site assignments can clock at any site.
         */
        fun buildMatcher(templates: Map<String, FaceTemplate>, workers: List<Worker>, siteId: String): FaceMatcher {
            val byId = workers.associateBy { it.id }
            val entries = linkedMapOf<String, List<FloatArray>>()
            for ((workerId, template) in templates) {
                val worker = byId[workerId] ?: continue
                if (!worker.active) continue
                if (worker.siteIds.isNotEmpty() && siteId !in worker.siteIds) continue
                val vectors = template.vectors.mapNotNull { VectorCodec.decode(it) }.filter { v ->
                    var norm = 0.0
                    for (x in v) norm += x.toDouble() * x
                    norm.isFinite() && norm > 1e-6
                }
                if (vectors.isNotEmpty()) entries[workerId] = vectors
            }
            return FaceMatcher(entries)
        }
    }
}

/** Collects 3 consistent enrollment samples. Pairwise similarity guards against mixing two people. */
class EnrollmentSession(
    val requiredSamples: Int = 3,
    private val minPairwiseCosine: Double = 0.45
) {
    private val samples = mutableListOf<FloatArray>()

    val count: Int get() = samples.size
    val isComplete: Boolean get() = samples.size >= requiredSamples
    val remaining: Int get() = (requiredSamples - samples.size).coerceAtLeast(0)

    sealed class AddResult {
        data class Added(val count: Int, val similarity: Double) : AddResult()
        data class Inconsistent(val similarity: Double) : AddResult()
        object Complete : AddResult()
    }

    fun add(embedding: FloatArray): AddResult {
        if (isComplete) return AddResult.Complete
        val unit = FaceMath.l2Normalize(embedding)
        var minSim = 1.0
        for (existing in samples) {
            val sim = FaceMath.cosine(unit, existing)
            if (sim < minSim) minSim = sim
            if (sim < minPairwiseCosine) return AddResult.Inconsistent(sim)
        }
        samples.add(unit)
        return AddResult.Added(samples.size, minSim)
    }

    fun vectors(): List<FloatArray> = samples.toList()

    fun reset() {
        samples.clear()
    }
}
