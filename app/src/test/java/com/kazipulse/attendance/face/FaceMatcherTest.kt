package com.kazipulse.attendance.face

import com.kazipulse.attendance.core.FaceTemplate
import com.kazipulse.attendance.core.VectorCodec
import com.kazipulse.attendance.core.Worker
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.sqrt

class FaceMatcherTest {

    private fun basis(i: Int, scale: Float = 1f): FloatArray {
        val v = FloatArray(VectorCodec.DIM)
        v[i] = scale
        return v
    }

    private fun mix(vararg parts: Pair<Int, Double>): FloatArray {
        val v = FloatArray(VectorCodec.DIM)
        for ((i, w) in parts) v[i] = w.toFloat()
        return FaceMath.l2Normalize(v)
    }

    private fun worker(id: String, active: Boolean = true, siteIds: List<String> = emptyList()) = Worker(
        id = id,
        name = id.replaceFirstChar { it.uppercase() },
        trade = "Plumber",
        active = active,
        siteIds = siteIds
    )

    private fun template(workerId: String, vararg vectors: FloatArray) = FaceTemplate(
        workerId = workerId,
        vectors = vectors.map { VectorCodec.encode(it) },
        updatedAt = ""
    )

    // ---------------------------------------------------------------- FaceMatcher.evaluate

    @Test
    fun matcher_emptyHasNoMatch() {
        val m = FaceMatcher(emptyMap())
        assertTrue(m.isEmpty)
        val o = m.evaluate(basis(0), 0.5)
        assertNull(o.topWorkerId)
        assertTrue(o.belowThreshold)
        assertFalse(o.strong)
        assertFalse(o.borderline)
        assertFalse(o.ambiguous)
    }

    @Test
    fun matcher_strongMatchOnFirstFrame() {
        val m = FaceMatcher(mapOf("a" to listOf(basis(0)), "b" to listOf(basis(1))))
        val o = m.evaluate(basis(0), 0.50)
        assertEquals("a", o.topWorkerId)
        assertEquals(1.0, o.topScore, 1e-6)
        assertEquals(0.0, o.secondScore, 1e-6)
        assertEquals(1.0, o.margin, 1e-6)
        assertTrue(o.strong)
        assertFalse(o.borderline)
        assertFalse(o.ambiguous)
        assertFalse(o.belowThreshold)
    }

    @Test
    fun matcher_borderlineWhenAboveThresholdButBelowStrongScore() {
        // Score 0.52 to worker a (threshold 0.50 -> above, but < 0.54 strong margin), runner-up score 0.
        val m = FaceMatcher(mapOf("a" to listOf(basis(0)), "b" to listOf(basis(1))))
        val emb = mix(0 to 0.52, 5 to sqrt(1.0 - 0.52 * 0.52))
        val o = m.evaluate(emb, 0.50)
        assertEquals("a", o.topWorkerId)
        assertEquals(0.52, o.topScore, 1e-5)
        assertTrue(o.borderline)
        assertFalse(o.strong)
        assertFalse(o.ambiguous)
        assertFalse(o.belowThreshold)
    }

    @Test
    fun matcher_borderlineWhenStrongScoreButSmallMargin() {
        // Score 0.60 to a, 0.50 to b => margin 0.10? Use closer: 0.58 vs 0.54 => margin 0.04 (>= MIN_MARGIN, < STRONG_MARGIN).
        // Instead build: emb = 0.56*a + 0.52*b + rest to normalise. Compute via explicit mix.
        val rest = Math.sqrt((1.0 - 0.56 * 0.56 - 0.52 * 0.52).coerceAtLeast(0.0))
        val emb = mix(0 to 0.56, 1 to 0.52, 7 to rest)
        val m = FaceMatcher(mapOf("a" to listOf(basis(0)), "b" to listOf(basis(1))))
        val o = m.evaluate(emb, 0.50)
        assertEquals("a", o.topWorkerId)
        assertEquals(0.56, o.topScore, 1e-5)
        assertEquals(0.52, o.secondScore, 1e-5)
        assertEquals(0.04, o.margin, 1e-5) // right at MIN_MARGIN: not ambiguous
        assertFalse(o.ambiguous)
        assertTrue(o.borderline)
        assertFalse(o.strong)
    }

    @Test
    fun matcher_ambiguousWhenMarginTooSmall() {
        val emb = mix(0 to 0.70, 1 to 0.70)
        val m = FaceMatcher(mapOf("a" to listOf(basis(0)), "b" to listOf(basis(1))))
        val o = m.evaluate(emb, 0.50)
        assertTrue(o.ambiguous)
        assertFalse(o.strong)
        assertFalse(o.borderline)
        assertFalse(o.belowThreshold)
        assertEquals(0.0, o.margin, 1e-5)
    }

    @Test
    fun matcher_belowThreshold() {
        val m = FaceMatcher(mapOf("a" to listOf(basis(0)), "b" to listOf(basis(1))))
        val o = m.evaluate(basis(9), 0.50)
        assertTrue(o.belowThreshold)
        assertEquals(0.0, o.topScore, 1e-6)
        assertFalse(o.strong)
        assertFalse(o.borderline)
        assertFalse(o.ambiguous)
    }

    @Test
    fun matcher_belowThresholdTakesPrecedenceOverAmbiguity() {
        // 0.30 to each of two workers: below 0.50 and also margin 0 -> belowThreshold branch wins.
        val emb = mix(0 to 0.30, 1 to 0.30, 2 to sqrt(1.0 - 0.18))
        val m = FaceMatcher(mapOf("a" to listOf(basis(0)), "b" to listOf(basis(1))))
        val o = m.evaluate(emb, 0.50)
        assertTrue(o.belowThreshold)
        assertFalse(o.ambiguous)
    }

    @Test
    fun matcher_scoresEachPersonByTheirBestSample() {
        // Worker a enrolled with e0 and e1; b with e2. Input e1 should score a = 1.0.
        val m = FaceMatcher(mapOf("a" to listOf(basis(0), basis(1)), "b" to listOf(basis(2))))
        val o = m.evaluate(basis(1), 0.50)
        assertEquals("a", o.topWorkerId)
        assertEquals(1.0, o.topScore, 1e-6)
        assertTrue(o.strong)
    }

    @Test
    fun matcher_singleEnrolledPersonUsesZeroRunnerUp() {
        // One worker, score 0.52 -> margin = 0.52 (no runner-up), strong because score >= 0.54? no, 0.52 < 0.54 -> borderline.
        val m = FaceMatcher(mapOf("a" to listOf(basis(0))))
        val emb = mix(0 to 0.52, 4 to sqrt(1.0 - 0.52 * 0.52))
        val o = m.evaluate(emb, 0.50)
        assertEquals("a", o.topWorkerId)
        assertEquals(0.0, o.secondScore, 1e-9)
        assertEquals(0.52, o.margin, 1e-5)
        assertTrue(o.borderline)
        // At 0.55 with one person -> strong on first frame.
        val emb2 = mix(0 to 0.55, 4 to sqrt(1.0 - 0.55 * 0.55))
        val o2 = m.evaluate(emb2, 0.50)
        assertTrue(o2.strong)
        assertFalse(o2.borderline)
    }

    @Test
    fun matcher_thresholdDirectlyChangesOutcome() {
        val emb = mix(0 to 0.52, 5 to sqrt(1.0 - 0.52 * 0.52))
        val m = FaceMatcher(mapOf("a" to listOf(basis(0)), "b" to listOf(basis(1))))
        assertTrue(m.evaluate(emb, 0.50).borderline)
        assertTrue(m.evaluate(emb, 0.55).belowThreshold)
        assertTrue(m.evaluate(emb, 0.45).strong)
    }

    // ---------------------------------------------------------------- MatchSession

    @Test
    fun session_emptyMatcherReturnsNoTemplates() {
        val s = MatchSession(FaceMatcher(emptyMap()), 0.50)
        assertEquals(ScanDecision.NoTemplates, s.onEmbedding(basis(0)))
    }

    @Test
    fun session_strongMatchLogsImmediatelyWithoutConfirmation() {
        val m = FaceMatcher(mapOf("a" to listOf(basis(0)), "b" to listOf(basis(1))))
        val s = MatchSession(m, 0.50)
        val d = s.onEmbedding(basis(0))
        assertEquals(ScanDecision.Log("a", 1.0, confirmed = false), d)
        assertNull(s.pendingWorkerId)
    }

    @Test
    fun session_borderlineNeedsSecondFrameWithinWindow() {
        val m = FaceMatcher(mapOf("a" to listOf(basis(0)), "b" to listOf(basis(1))))
        var now = 10_000L
        val s = MatchSession(m, 0.50, confirmWindowMs = 1200, clock = { now })
        val emb = mix(0 to 0.52, 5 to sqrt(1.0 - 0.52 * 0.52))

        assertEquals(ScanDecision.Confirm("a"), s.onEmbedding(emb))
        assertEquals("a", s.pendingWorkerId)
        now += 600
        val log = s.onEmbedding(emb)
        assertTrue(log is ScanDecision.Log)
        log as ScanDecision.Log
        assertEquals("a", log.workerId)
        assertEquals(0.52, log.score, 1e-5)
        assertTrue(log.confirmed)
        assertNull(s.pendingWorkerId)
    }

    @Test
    fun session_borderlineAtExactWindowEdgeStillConfirms() {
        val m = FaceMatcher(mapOf("a" to listOf(basis(0)), "b" to listOf(basis(1))))
        var now = 0L
        val s = MatchSession(m, 0.50, confirmWindowMs = 1200, clock = { now })
        val emb = mix(0 to 0.52, 5 to sqrt(1.0 - 0.52 * 0.52))
        assertEquals(ScanDecision.Confirm("a"), s.onEmbedding(emb))
        now = 1200
        assertTrue(s.onEmbedding(emb) is ScanDecision.Log)
    }

    @Test
    fun session_borderlineAfterWindowRestartsConfirmation() {
        val m = FaceMatcher(mapOf("a" to listOf(basis(0)), "b" to listOf(basis(1))))
        var now = 0L
        val s = MatchSession(m, 0.50, confirmWindowMs = 1200, clock = { now })
        val emb = mix(0 to 0.52, 5 to sqrt(1.0 - 0.52 * 0.52))
        assertEquals(ScanDecision.Confirm("a"), s.onEmbedding(emb))
        now = 1300
        assertEquals(ScanDecision.Confirm("a"), s.onEmbedding(emb))
        assertEquals("a", s.pendingWorkerId)
        now = 2000
        assertTrue(s.onEmbedding(emb) is ScanDecision.Log)
    }

    @Test
    fun session_borderlineForDifferentWorkerReplacesCandidate() {
        // a at 0.52, b at 0.52 -> candidate changes from a to b.
        val m = FaceMatcher(mapOf("a" to listOf(basis(0)), "b" to listOf(basis(1))))
        var now = 0L
        val s = MatchSession(m, 0.50, 1200) { now }
        val rest = sqrt(1.0 - 0.52 * 0.52)
        val embA = mix(0 to 0.52, 5 to rest)
        val embB = mix(1 to 0.52, 5 to rest)
        assertEquals(ScanDecision.Confirm("a"), s.onEmbedding(embA))
        now = 300
        assertEquals(ScanDecision.Confirm("b"), s.onEmbedding(embB))
        assertEquals("b", s.pendingWorkerId)
        now = 600
        val d = s.onEmbedding(embB)
        assertTrue(d is ScanDecision.Log && (d as ScanDecision.Log).workerId == "b" && d.confirmed)
    }

    @Test
    fun session_noMatchAndAmbiguousResetPending() {
        val m = FaceMatcher(mapOf("a" to listOf(basis(0)), "b" to listOf(basis(1))))
        var now = 0L
        val s = MatchSession(m, 0.50, 1200) { now }
        val embA = mix(0 to 0.52, 5 to sqrt(1.0 - 0.52 * 0.52))
        assertEquals(ScanDecision.Confirm("a"), s.onEmbedding(embA))
        assertEquals(ScanDecision.NoMatch, s.onEmbedding(basis(9)))
        assertNull(s.pendingWorkerId)
        assertEquals(ScanDecision.Confirm("a"), s.onEmbedding(embA))
        assertEquals(ScanDecision.Ambiguous, s.onEmbedding(mix(0 to 0.70, 1 to 0.70)))
        assertNull(s.pendingWorkerId)
    }

    @Test
    fun session_strongMatchClearsPendingCandidate() {
        val m = FaceMatcher(mapOf("a" to listOf(basis(0)), "b" to listOf(basis(1))))
        var now = 0L
        val s = MatchSession(m, 0.50, 1200) { now }
        val embA = mix(0 to 0.52, 5 to sqrt(1.0 - 0.52 * 0.52))
        assertEquals(ScanDecision.Confirm("a"), s.onEmbedding(embA))
        now = 200
        assertEquals(ScanDecision.Log("a", 1.0, confirmed = false), s.onEmbedding(basis(0)))
        assertNull(s.pendingWorkerId)
    }

    @Test
    fun session_unusableFramesKeepCandidateOnlyInsideWindow() {
        val m = FaceMatcher(mapOf("a" to listOf(basis(0)), "b" to listOf(basis(1))))
        var now = 0L
        val s = MatchSession(m, 0.50, 1200) { now }
        val embA = mix(0 to 0.52, 5 to sqrt(1.0 - 0.52 * 0.52))
        assertEquals(ScanDecision.Confirm("a"), s.onEmbedding(embA))
        now = 500
        s.onUnusableFrame()
        assertEquals("a", s.pendingWorkerId)
        now = 600
        s.onUnusableFrame()
        assertEquals("a", s.pendingWorkerId)
        now = 1200
        assertTrue(s.onEmbedding(embA) is ScanDecision.Log) // still within 1200ms of the original frame
    }

    @Test
    fun session_unusableFrameClearsExpiredCandidate() {
        val m = FaceMatcher(mapOf("a" to listOf(basis(0)), "b" to listOf(basis(1))))
        var now = 0L
        val s = MatchSession(m, 0.50, 1200) { now }
        val embA = mix(0 to 0.52, 5 to sqrt(1.0 - 0.52 * 0.52))
        assertEquals(ScanDecision.Confirm("a"), s.onEmbedding(embA))
        now = 1300
        s.onUnusableFrame()
        assertNull(s.pendingWorkerId)
        assertEquals(ScanDecision.Confirm("a"), s.onEmbedding(embA))
        assertEquals("a", s.pendingWorkerId)
    }

    @Test
    fun session_resetClearsPending() {
        val m = FaceMatcher(mapOf("a" to listOf(basis(0)), "b" to listOf(basis(1))))
        val s = MatchSession(m, 0.50, 1200) { 0L }
        val embA = mix(0 to 0.52, 5 to sqrt(1.0 - 0.52 * 0.52))
        assertEquals(ScanDecision.Confirm("a"), s.onEmbedding(embA))
        s.reset()
        assertNull(s.pendingWorkerId)
        assertEquals(ScanDecision.Confirm("a"), s.onEmbedding(embA))
    }

    // ---------------------------------------------------------------- buildMatcher eligibility

    @Test
    fun buildMatcher_keepsOnlyActiveSiteEligibleWorkersWithUsableTemplates() {
        val templates = mapOf(
            "a" to template("a", basis(0)), // active, site s1
            "b" to template("b", basis(1)), // inactive
            "c" to template("c", basis(2)), // active, only site s2
            "d" to template("d", basis(3)), // active, any site (empty list)
            "e" to template("e", basis(4)), // active, s1, invalid template (zero + garbage)
            "f" to template("f", basis(5), basis(6)), // active, s1, two samples
            "ghost" to template("ghost", basis(7)) // no worker record
        )
        val workers = listOf(
            worker("a", active = true, siteIds = listOf("s1")),
            worker("b", active = false, siteIds = listOf("s1")),
            worker("c", active = true, siteIds = listOf("s2")),
            worker("d", active = true, siteIds = emptyList()),
            worker("e", active = true, siteIds = listOf("s1")),
            worker("f", active = true, siteIds = listOf("s1", "s2"))
        )
        val wrongLength = java.util.Base64.getEncoder().encodeToString(ByteArray(16))
        val invalidE = FaceTemplate("e", listOf(VectorCodec.encode(FloatArray(192)), "not-base64", wrongLength), "")

        val s1 = MatchSession.buildMatcher(templates + ("e" to invalidE), workers, "s1")
        assertEquals(3, s1.workerCount) // a, d, f
        assertEquals("a", s1.evaluate(basis(0), 0.5).topWorkerId)
        assertEquals("d", s1.evaluate(basis(3), 0.5).topWorkerId)
        assertEquals("f", s1.evaluate(basis(6), 0.5).topWorkerId)
        // b (inactive), c (other site), e (invalid template), ghost (no worker) are not present:
        // their basis vectors score exactly zero against every enrolled eligible worker.
        for (excludedIndex in intArrayOf(1, 2, 4, 7)) {
            val o = s1.evaluate(basis(excludedIndex), 0.5)
            assertEquals(0.0, o.topScore, 1e-6)
            assertTrue(o.belowThreshold)
        }

        val s2 = MatchSession.buildMatcher(templates + ("e" to invalidE), workers, "s2")
        assertEquals(3, s2.workerCount) // c (site s2), d (any site), f (sites s1 + s2)
        assertEquals("c", s2.evaluate(basis(2), 0.5).topWorkerId)
        assertEquals("f", s2.evaluate(basis(6), 0.5).topWorkerId)
        assertEquals("d", s2.evaluate(basis(3), 0.5).topWorkerId)
        assertTrue(s2.evaluate(basis(0), 0.5).belowThreshold) // a is only assigned to s1 -> score 0 against everyone else
        // A site nobody is assigned to still sees workers with no site restriction.
        val s3 = MatchSession.buildMatcher(templates, workers, "s3")
        assertEquals(1, s3.workerCount)
        assertEquals("d", s3.evaluate(basis(3), 0.5).topWorkerId)
    }

    @Test
    fun buildMatcher_workerWithEmptySiteListIsEligibleEverywhere() {
        val workers = listOf(worker("d", siteIds = emptyList()), worker("a", siteIds = listOf("s1")))
        val templates = mapOf("d" to template("d", basis(0)), "a" to template("a", basis(1)))
        assertEquals(1, MatchSession.buildMatcher(templates, workers, "any-site").workerCount) // only unrestricted d
        assertEquals(2, MatchSession.buildMatcher(templates, workers, "s1").workerCount)
        // A blank site id never matches a worker with specific site assignments; only unrestricted workers remain.
        assertEquals(1, MatchSession.buildMatcher(templates, workers, "").workerCount)
        assertEquals("d", MatchSession.buildMatcher(templates, workers, "").evaluate(basis(0), 0.5).topWorkerId)
    }

    @Test
    fun buildMatcher_templateForWorkerWithNoValidVectorIsExcluded() {
        val workers = listOf(worker("a", siteIds = listOf("s1")))
        val bad = FaceTemplate("a", listOf("garbage", VectorCodec.encode(FloatArray(192))), "")
        assertEquals(0, MatchSession.buildMatcher(mapOf("a" to bad), workers, "s1").workerCount)
    }

    // ---------------------------------------------------------------- EnrollmentSession

    @Test
    fun enrollment_requiresThreeConsistentSamples() {
        val s = EnrollmentSession()
        assertEquals(3, s.requiredSamples)
        assertEquals(0, s.count)
        assertEquals(3, s.remaining)
        assertFalse(s.isComplete)

        val r1 = s.add(basis(0, scale = 5f)) // unnormalised on purpose
        assertTrue(r1 is EnrollmentSession.AddResult.Added)
        assertEquals(1, (r1 as EnrollmentSession.AddResult.Added).count)
        assertEquals(1.0, r1.similarity, 1e-6)

        val r2 = s.add(basis(0))
        assertTrue(r2 is EnrollmentSession.AddResult.Added)
        assertEquals(2, (r2 as EnrollmentSession.AddResult.Added).count)
        assertEquals(1.0, r2.similarity, 1e-6)
        assertFalse(s.isComplete)

        val r3 = s.add(basis(0))
        assertTrue(r3 is EnrollmentSession.AddResult.Added)
        assertEquals(3, (r3 as EnrollmentSession.AddResult.Added).count)
        assertTrue(s.isComplete)
        assertEquals(0, s.remaining)

        // Extra samples are ignored once complete.
        assertEquals(EnrollmentSession.AddResult.Complete, s.add(basis(1)))
        assertEquals(3, s.vectors().size)
    }

    @Test
    fun enrollment_rejectsInconsistentSamples() {
        val s = EnrollmentSession(requiredSamples = 3, minPairwiseCosine = 0.45)
        s.add(basis(0))
        // Orthogonal to the first sample -> similarity 0 < 0.45.
        val r = s.add(basis(1))
        assertTrue(r is EnrollmentSession.AddResult.Inconsistent)
        assertEquals(0.0, (r as EnrollmentSession.AddResult.Inconsistent).similarity, 1e-6)
        assertEquals(1, s.count) // rejected sample is not stored

        // 0.60 cosine is accepted (>= 0.45), then a sample at 0.30 to the first is rejected.
        val sixty = mix(0 to 0.60, 1 to 0.80)
        assertTrue(s.add(sixty) is EnrollmentSession.AddResult.Added)
        assertEquals(2, s.count)
        val thirty = mix(0 to 0.30, 1 to sqrt(1.0 - 0.09))
        val bad = s.add(thirty)
        assertTrue(bad is EnrollmentSession.AddResult.Inconsistent)
        assertEquals(0.30, (bad as EnrollmentSession.AddResult.Inconsistent).similarity, 1e-5)
        assertEquals(2, s.count)
    }

    @Test
    fun enrollment_checksAgainstEveryExistingSample() {
        val s = EnrollmentSession(requiredSamples = 3, minPairwiseCosine = 0.45)
        // First two are similar to each other (cos 0.50) but point in different directions.
        val a = mix(0 to 1.0)
        val b = mix(0 to 0.5, 1 to sqrt(0.75))
        assertTrue(s.add(a) is EnrollmentSession.AddResult.Added)
        assertTrue(s.add(b) is EnrollmentSession.AddResult.Added)
        // Third is similar to a (0.60) and passes the threshold against a, but only scores 0.30
        // against b (0.60 * 0.50) -> rejected because every existing sample must agree.
        val c = mix(0 to 0.60, 2 to 0.80)
        val r = s.add(c)
        assertTrue(r is EnrollmentSession.AddResult.Inconsistent)
        assertEquals(0.30, (r as EnrollmentSession.AddResult.Inconsistent).similarity, 1e-5)
    }

    @Test
    fun enrollment_customThresholdsAndReset() {
        val s = EnrollmentSession(requiredSamples = 2, minPairwiseCosine = 0.90)
        assertTrue(s.add(basis(0)) is EnrollmentSession.AddResult.Added)
        val r = s.add(mix(0 to 0.85, 3 to sqrt(1.0 - 0.85 * 0.85)))
        assertTrue(r is EnrollmentSession.AddResult.Inconsistent)
        assertTrue(s.add(basis(0)) is EnrollmentSession.AddResult.Added)
        assertTrue(s.isComplete)
        assertEquals(2, s.vectors().size)
        s.reset()
        assertEquals(0, s.count)
        assertFalse(s.isComplete)
        // Returned list is a snapshot, not the live buffer.
        assertTrue(s.add(basis(0)) is EnrollmentSession.AddResult.Added)
        s.add(basis(0))
        assertEquals(2, s.vectors().size)
    }
}
