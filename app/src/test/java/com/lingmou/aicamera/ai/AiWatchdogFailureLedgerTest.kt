package com.lingmou.aicamera.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Watchdog failure accounting: expiry counts once; only a real non-expired success resets it. */
class AiWatchdogFailureLedgerTest {
    private fun newLedger(gate: AiFrameGate): AiFrameFailureLedger =
        AiFrameFailureLedger(AiFailurePolicy(AiFailurePolicyConfig(watchdogExpiredThreshold = 3))) {
            gate.currentGeneration()
        }

    @Test
    fun firstWatchdogExpirationKeepsCountForLaterExpiration() {
        val gate = AiFrameGate(minIntervalNanos = Long.MAX_VALUE)
        val generation = gate.newGeneration()
        val ledger = newLedger(gate)

        assertFalse(ledger.onWatchdogExpired(generation))
        // Final underlying completion was expired, so it must not reset the watchdog count.
        ledger.onFrameSuccess(generation, expired = true)
        assertFalse(ledger.onWatchdogExpired(generation))
        ledger.onFrameSuccess(generation, expired = true)
        assertTrue(ledger.onWatchdogExpired(generation))
    }

    @Test
    fun nonExpiredSuccessResetsWatchdogConsecutiveCount() {
        val gate = AiFrameGate(minIntervalNanos = Long.MAX_VALUE)
        val generation = gate.newGeneration()
        val ledger = newLedger(gate)
        assertFalse(ledger.onWatchdogExpired(generation))
        assertFalse(ledger.onWatchdogExpired(generation))
        ledger.onFrameSuccess(generation, expired = false)
        // A subsequent single expiration must start from zero and therefore not degrade.
        assertFalse(ledger.onWatchdogExpired(generation))
        assertFalse(ledger.onWatchdogExpired(generation))
        assertTrue(ledger.onWatchdogExpired(generation))
    }

    @Test
    fun staleGenerationCannotResetOrIncrementNewGenerationStats() {
        val gate = AiFrameGate(minIntervalNanos = Long.MAX_VALUE)
        val generation1 = gate.newGeneration()
        val ledger = newLedger(gate)
        assertFalse(ledger.onWatchdogExpired(generation1))
        val generation2 = gate.newGeneration()

        // Old-generation watchdog and success are ignored entirely.
        assertFalse(ledger.onWatchdogExpired(generation1))
        ledger.onFrameSuccess(generation1, expired = false)

        // New generation starts fresh: first expiration is not enough to degrade.
        assertFalse(ledger.onWatchdogExpired(generation2))
        // Old non-expired success cannot reset the new generation count either.
        ledger.onFrameSuccess(generation1, expired = false)
        assertTrue(ledger.onWatchdogExpired(generation2))
    }

    @Test
    fun expiredUnderlyingFailureIsNotDoubleCountedAsInferenceFailure() {
        val gate = AiFrameGate(minIntervalNanos = Long.MAX_VALUE)
        val generation = gate.newGeneration()
        val ledger = newLedger(gate)
        assertFalse(ledger.onWatchdogExpired(generation))
        assertFalse(
            ledger.onFrameFailure(
                generation,
                expired = true,
                kind = AiFrameFailureKind.FRAME_INFERENCE,
            ),
        )
        assertFalse(
            ledger.onFrameFailure(
                generation,
                expired = false,
                kind = AiFrameFailureKind.FRAME_INFERENCE,
            ),
        )
    }

    @Test
    fun thirdWatchdogExpirationIsTheExplicitDegradeSignal() {
        val gate = AiFrameGate(minIntervalNanos = Long.MAX_VALUE)
        val generation = gate.newGeneration()
        val ledger = newLedger(gate)
        val results = listOf(
            ledger.onWatchdogExpired(generation),
            ledger.onWatchdogExpired(generation),
            ledger.onWatchdogExpired(generation),
        )
        assertEquals(listOf(false, false, true), results)
    }
}
