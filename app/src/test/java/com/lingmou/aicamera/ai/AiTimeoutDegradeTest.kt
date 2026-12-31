package com.lingmou.aicamera.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

/**
 * F-P4-07: a permanently hung ML Kit Task must reach an explicit degraded state through repeated
 * independent timeout checks even though its FramePermit is never released early. Timeouts never
 * close the Image / Model Client / Reader; only the real Task terminal releases resources.
 */
class AiTimeoutDegradeTest {
    private class FakeResource : AutoCloseable {
        val closeCount = AtomicInteger(0)
        override fun close() {
            closeCount.incrementAndGet()
        }
    }

    private class FakeClient : AutoCloseable {
        val closeCount = AtomicInteger(0)
        override fun close() {
            closeCount.incrementAndGet()
        }
    }

    private class FakeReader : AutoCloseable {
        val closeCount = AtomicInteger(0)
        override fun close() {
            closeCount.incrementAndGet()
        }
    }

    private class ManualScheduler : WatchdogScheduler {
        private class Entry(val action: () -> Unit) {
            var canceled = false
            var consumed = false
        }

        private val entries = mutableListOf<Entry>()

        override fun schedule(delayMs: Long, action: () -> Unit): WatchdogHandle {
            val entry = Entry(action)
            entries.add(entry)
            return object : WatchdogHandle {
                override fun cancel() {
                    entry.canceled = true
                }
            }
        }

        fun fireNext(): Boolean {
            val entry = entries.firstOrNull { !it.canceled && !it.consumed } ?: return false
            entry.consumed = true
            entry.action()
            return true
        }

        fun liveCount(): Int = entries.count { !it.canceled && !it.consumed }
    }

    private fun newGatePermit(): Pair<AiFrameGate, FramePermit> {
        val gate = AiFrameGate(minIntervalNanos = Long.MAX_VALUE)
        val generation = gate.newGeneration()
        val permit = gate.tryAcquire(generation)
        assertTrue(permit != null)
        return gate to permit!!
    }

    @Test
    fun permanentlyHungTaskReachesDegradeThroughRepeatedIndependentTimeouts() {
        val (gate, permit) = newGatePermit()
        val generation = permit.generation
        val resource = FakeResource()
        val job = AiFrameJob(resource, permit, gate)
        val labelTask = FakeTask(listOf("Sky"))
        val failures = mutableListOf<Throwable>()
        AiTaskChainRunner(gate, watchdogTimeoutMs = 0L).run(
            job = job,
            stages = listOf({ labelTask }),
            onStageResult = { _, _ -> },
            onCompleted = { },
            onStageFailed = { _, error, _ -> failures.add(error) },
        )
        val scheduler = ManualScheduler()
        val degradedCount = AtomicInteger(0)
        val supervisor = AiTimeoutSupervisor(
            timeoutMs = 4_000L,
            degradeThreshold = 3,
            scheduler = scheduler,
            onDegraded = { degradedCount.incrementAndGet() },
        )
        val token = supervisor.startWatch(generation) { job.isFinished() }
        assertTrue(token > 0L)
        assertTrue(gate.busy())

        assertTrue(scheduler.fireNext())
        assertEquals(1, supervisor.strikesFor(token))
        assertFalse(supervisor.isDegraded)
        assertEquals(0, degradedCount.get())
        assertEquals("timeout must never close the Image early", 0, resource.closeCount.get())
        assertTrue(gate.busy())

        assertTrue(scheduler.fireNext())
        assertEquals(2, supervisor.strikesFor(token))
        assertFalse(supervisor.isDegraded)

        assertTrue(scheduler.fireNext())
        assertEquals(3, supervisor.strikesFor(token))
        assertTrue(supervisor.isDegraded)
        assertEquals(1, degradedCount.get())
        assertEquals(0, resource.closeCount.get())
        assertTrue("hung Task still owns the FramePermit", gate.busy())
        assertEquals(1, supervisor.activeWatchCount())
        assertFalse("degraded watch should not schedule further checks", scheduler.fireNext())
        assertTrue(failures.isEmpty())
        assertFalse(labelTask.isComplete())

        labelTask.complete(listOf("Sky"))
        supervisor.onFrameFinished(token)
        assertEquals("only the real Task terminal releases the Image", 1, resource.closeCount.get())
        assertFalse(gate.busy())
        assertEquals(0, supervisor.activeWatchCount())
        assertTrue(supervisor.isDegraded)
    }

    @Test
    fun degradedSupervisorRejectsNewTaskWatchesAndDegradedUiIsExplicit() {
        val scheduler = ManualScheduler()
        val supervisor = AiTimeoutSupervisor(
            timeoutMs = 1_000L,
            degradeThreshold = 2,
            scheduler = scheduler,
            onDegraded = { },
        )
        val token = supervisor.startWatch(1L) { false }
        assertTrue(token > 0L)
        assertTrue(scheduler.fireNext())
        assertTrue(scheduler.fireNext())
        assertTrue(supervisor.isDegraded)
        assertEquals(-1L, supervisor.startWatch(2L) { false })
        assertEquals("no new timeout watch accepted after degrade", 1, supervisor.activeWatchCount())

        val plan = AiSessionFallbackPolicy.onWatchdogTimeout(
            AiSessionFallbackPolicy.initial(aiEnabled = true, analysisSupported = true),
        )
        assertFalse(plan.includeAnalysis)
        assertFalse(plan.aiAvailable)
        assertEquals(AiSessionFallbackPolicy.REASON_WATCHDOG_TIMEOUT, plan.fallbackReason)

        val ui = AiUiReducer.onWatchdogTimeoutDegraded(AiUiReducer.initial(true))
        assertEquals(AiStatus.DEGRADED, ui.status)
        assertFalse(ui.available)
        assertEquals(AiUiReducer.DEGRADED_TEXT, ui.unavailableMessage)
        assertTrue(ui.unavailableMessage!!.contains("传统相机继续可用"))
    }

    @Test
    fun degradePlanOnlyDropsAiAnalysisAndKeepsTraditionalPreviewJpegBaseline() {
        val initial = AiSessionFallbackPolicy.initial(aiEnabled = true, analysisSupported = true)
        assertTrue(initial.includeAnalysis)
        assertTrue(initial.aiAvailable)
        val degraded = AiSessionFallbackPolicy.onWatchdogTimeout(initial)
        assertFalse(degraded.includeAnalysis)
        assertFalse(degraded.aiAvailable)
        assertEquals(AiSessionFallbackPolicy.REASON_WATCHDOG_TIMEOUT, degraded.fallbackReason)
        // Idempotent degradation and user-disable do not re-enable analysis.
        assertFalse(AiSessionFallbackPolicy.onWatchdogTimeout(degraded).includeAnalysis)
        assertFalse(AiSessionFallbackPolicy.onUserDisable(degraded).includeAnalysis)
        // Preview + JPEG are unconditional baseline Camera2 session outputs (not controlled by
        // SessionOutputPlan); the degrade path only removes the optional AI YUV output and leaves
        // the camera/JPEG capture path untouched (see Camera2Engine capture()).
    }

    @Test
    fun watchdogTimeoutNeverClosesImageBeforeUnderlyingTaskTerminal() {
        val (gate, permit) = newGatePermit()
        val resource = FakeResource()
        val job = AiFrameJob(resource, permit, gate)
        val labelTask = FakeTask(listOf("Food"))
        AiTaskChainRunner(gate, watchdogTimeoutMs = 0L).run(
            job = job,
            stages = listOf({ labelTask }),
            onStageResult = { _, _ -> },
            onCompleted = { },
            onStageFailed = { _, _, _ -> },
        )
        val scheduler = ManualScheduler()
        val supervisor = AiTimeoutSupervisor(timeoutMs = 500L, degradeThreshold = 2, scheduler = scheduler)
        val token = supervisor.startWatch(permit.generation) { job.isFinished() }
        assertTrue(scheduler.fireNext())
        assertTrue(scheduler.fireNext())
        assertTrue(supervisor.isDegraded)
        assertEquals(0, resource.closeCount.get())
        assertTrue(gate.busy())
        labelTask.complete(listOf("Food"))
        assertEquals(1, resource.closeCount.get())
        supervisor.onFrameFinished(token)
        assertFalse(gate.busy())
    }

    @Test
    fun watchdogTimeoutNeverClosesModelClientBeforeTaskTerminalOrCloseRequest() {
        val client = FakeClient()
        val coordinator = AiModelClientCoordinator { client.close() }
        val (gate, permit) = newGatePermit()
        val resource = FakeResource()
        val job = AiFrameJob(resource, permit, gate)
        val labelTask = FakeTask(listOf("Person"))
        val faceTask = FakeTask(listOf("face"))
        assertTrue(coordinator.tryBeginUse())
        AiTaskChainRunner(gate, watchdogTimeoutMs = 0L).run(
            job = job,
            stages = listOf({ labelTask }, { faceTask }),
            onStageResult = { _, _ -> },
            onCompleted = { coordinator.endUse() },
            onStageFailed = { _, _, _ -> coordinator.endUse() },
        )
        val scheduler = ManualScheduler()
        val supervisor = AiTimeoutSupervisor(timeoutMs = 1_000L, degradeThreshold = 2, scheduler = scheduler)
        val token = supervisor.startWatch(permit.generation) { job.isFinished() }
        assertTrue(scheduler.fireNext())
        assertTrue(scheduler.fireNext())
        assertTrue(supervisor.isDegraded)
        assertEquals("timeout must not close the model client", 0, client.closeCount.get())
        assertEquals(0, resource.closeCount.get())

        // Even an engine close request must wait for the real Task terminal / lease release.
        assertTrue(coordinator.requestClose())
        assertEquals(0, client.closeCount.get())
        assertEquals(1, coordinator.activeUses())

        labelTask.complete(listOf("Person"))
        assertEquals("face stage still holds the model use lease", 0, client.closeCount.get())
        faceTask.complete(listOf("face"))
        assertEquals(1, resource.closeCount.get())
        assertEquals(1, client.closeCount.get())
        assertFalse(gate.busy())
        supervisor.onFrameFinished(token)
        assertEquals(0, supervisor.activeWatchCount())
    }

    @Test
    fun lateTaskCompletionReleasesDeferredReaderAndPermitExactlyOnce() {
        val registry = AiReaderRegistry<FakeReader>()
        val reader = FakeReader()
        registry.register(reader)
        assertTrue(registry.beginFrame(reader))
        assertEquals(AiReaderState.DEFERRED, registry.deactivate(reader))
        val (gate, permit) = newGatePermit()
        val resource = FakeResource()
        val scheduler = ManualScheduler()
        val supervisor = AiTimeoutSupervisor(timeoutMs = 1_000L, degradeThreshold = 2, scheduler = scheduler)
        var token = -1L
        val job = AiFrameJob(resource, permit, gate) {
            registry.finishFrame(reader)
            if (token >= 0L) supervisor.onFrameFinished(token)
        }
        val labelTask = FakeTask(listOf("Building"))
        AiTaskChainRunner(gate, watchdogTimeoutMs = 0L).run(
            job = job,
            stages = listOf({ labelTask }),
            onStageResult = { _, _ -> },
            onCompleted = { },
            onStageFailed = { _, _, _ -> },
        )
        token = supervisor.startWatch(permit.generation) { job.isFinished() }
        assertTrue(scheduler.fireNext())
        assertTrue(scheduler.fireNext())
        assertTrue(supervisor.isDegraded)
        assertEquals("deferred reader must stay open while Task is hung", 0, reader.closeCount.get())
        assertEquals(0, resource.closeCount.get())
        assertTrue(gate.busy())
        assertEquals(1, registry.size())
        assertEquals(AiReaderState.DEFERRED, registry.state(reader))

        labelTask.complete(listOf("Building"))
        assertEquals(1, resource.closeCount.get())
        assertFalse(gate.busy())
        assertEquals("deferred reader closes only after real Task terminal", 1, reader.closeCount.get())
        assertEquals(AiReaderState.CLOSED, registry.state(reader))
        assertEquals(0, registry.size())
        assertEquals(0, supervisor.activeWatchCount())

        // Duplicate/late notifications must not release resources twice.
        labelTask.complete(listOf("Building"))
        labelTask.cancelTask()
        assertEquals(1, resource.closeCount.get())
        assertEquals(1, reader.closeCount.get())
        assertEquals(0, registry.size())
    }

    @Test
    fun staleGenerationCallbacksCannotPolluteNewGeneration() {
        val gate = AiFrameGate(minIntervalNanos = Long.MAX_VALUE)
        val generation1 = gate.newGeneration()
        val permit1 = gate.tryAcquire(generation1)!!
        val policy = AiFailurePolicy(AiFailurePolicyConfig(watchdogExpiredThreshold = 3))
        val ledger = AiFrameFailureLedger(policy) { gate.currentGeneration() }

        assertFalse(ledger.onWatchdogExpired(generation1))
        val generation2 = gate.newGeneration()
        assertFalse(gate.isCurrent(generation1))
        assertTrue(gate.isCurrent(generation2))

        // Old-generation watchdog/success/failure callbacks after the generation change are ignored.
        assertFalse(ledger.onWatchdogExpired(generation1))
        ledger.onFrameSuccess(generation1, expired = false)
        assertFalse(
            ledger.onFrameFailure(
                generation1,
                expired = false,
                kind = AiFrameFailureKind.FRAME_INFERENCE,
            ),
        )
        assertEquals(1, policy.consecutiveWatchdogExpirationCount())
        assertEquals(0, policy.consecutiveInferenceFailureCount())
        // New generation accounting is unaffected by the stale success reset attempt.
        assertFalse(ledger.onWatchdogExpired(generation2))
        assertTrue(ledger.onWatchdogExpired(generation2))

        // A duplicate old permit completion cannot release a permit owned by the new generation.
        gate.complete(permit1)
        val permit2 = gate.tryAcquire(generation2, nowNanos = 0L)
        assertTrue(permit2 != null)
        gate.complete(permit1)
        assertTrue(gate.busy())
        gate.complete(permit2!!)
        assertFalse(gate.busy())
    }

    @Test
    fun repeatedTimeoutTicksAreIdempotentAndNeverDoubleReleasePermit() {
        val scheduler = ManualScheduler()
        val degradedCount = AtomicInteger(0)
        val supervisor = AiTimeoutSupervisor(
            timeoutMs = 1_000L,
            degradeThreshold = 3,
            scheduler = scheduler,
            onDegraded = { degradedCount.incrementAndGet() },
        )
        val (gate, permit) = newGatePermit()
        val resource = FakeResource()
        val job = AiFrameJob(resource, permit, gate)
        val token = supervisor.startWatch(permit.generation) { job.isFinished() }
        var fired = 0
        while (scheduler.fireNext()) fired++
        assertEquals(3, fired)
        assertEquals(1, degradedCount.get())
        assertEquals(3, supervisor.strikesFor(token))
        assertTrue(gate.busy())
        assertEquals(0, resource.closeCount.get())
        // Extra manual ticks after degrade are no-ops (not scheduled, no double callback).
        assertEquals(0, scheduler.liveCount())
        assertTrue(supervisor.isDegraded)
        supervisor.onFrameFinished(token)
        supervisor.onFrameFinished(token)
        // Supervisor watch cleanup never touches the FramePermit: the hung Task still owns it.
        assertTrue(gate.busy())
        assertEquals(0, resource.closeCount.get())
        assertEquals(1, degradedCount.get())
    }

    @Test
    fun degradedStateBlocksRecoveryUntilHungTaskTerminalThenAllowsExplicitReset() {
        val scheduler = ManualScheduler()
        val supervisor = AiTimeoutSupervisor(timeoutMs = 1_000L, degradeThreshold = 2, scheduler = scheduler)
        val token = supervisor.startWatch(1L) { false }
        assertTrue(scheduler.fireNext())
        assertTrue(scheduler.fireNext())
        assertTrue(supervisor.isDegraded)
        assertFalse(supervisor.canReset())
        assertFalse(supervisor.reset())
        assertTrue(supervisor.isDegraded)
        assertEquals(-1L, supervisor.startWatch(1L) { false })

        // Even if the predicate later reports finished, recovery requires the real terminal
        // notification that releases the watch; no fake recovery is possible.
        supervisor.onFrameFinished(token)
        assertTrue(supervisor.canReset())
        assertTrue(supervisor.reset())
        assertFalse(supervisor.isDegraded)
        val next = supervisor.startWatch(2L) { false }
        assertTrue(next > 0L)
        supervisor.onFrameFinished(next)
    }

    @Test
    fun supervisorCloseCancelsTimersWithoutReleasingTaskResources() {
        val scheduler = ManualScheduler()
        val supervisor = AiTimeoutSupervisor(timeoutMs = 1_000L, degradeThreshold = 2, scheduler = scheduler)
        val (gate, permit) = newGatePermit()
        val resource = FakeResource()
        val job = AiFrameJob(resource, permit, gate)
        val token = supervisor.startWatch(permit.generation) { job.isFinished() }
        assertTrue(token > 0L)
        assertEquals(1, scheduler.liveCount())
        supervisor.close()
        assertTrue(supervisor.isClosed)
        assertEquals(0, scheduler.liveCount())
        assertEquals(0, resource.closeCount.get())
        assertTrue(gate.busy())
        assertEquals(-1L, supervisor.startWatch(permit.generation) { job.isFinished() })
        assertFalse(supervisor.reset())
        supervisor.onFrameFinished(token)
        assertTrue(gate.busy())
    }

    @Test
    fun timeoutDegradeDoesNotCloseImageOrReaderWhenTaskLaterFails() {
        val registry = AiReaderRegistry<FakeReader>()
        val reader = FakeReader()
        registry.register(reader)
        assertTrue(registry.beginFrame(reader))
        assertEquals(AiReaderState.DEFERRED, registry.deactivate(reader))
        val (gate, permit) = newGatePermit()
        val resource = FakeResource()
        val failures = mutableListOf<Throwable>()
        val scheduler = ManualScheduler()
        val supervisor = AiTimeoutSupervisor(timeoutMs = 1_000L, degradeThreshold = 2, scheduler = scheduler)
        var token = -1L
        val job = AiFrameJob(resource, permit, gate) {
            registry.finishFrame(reader)
            if (token >= 0L) supervisor.onFrameFinished(token)
        }
        val labelTask = FakeTask(listOf<String>())
        AiTaskChainRunner(gate, watchdogTimeoutMs = 0L).run(
            job = job,
            stages = listOf({ labelTask }),
            onStageResult = { _, _ -> },
            onCompleted = { },
            onStageFailed = { _, error, _ -> failures.add(error) },
        )
        token = supervisor.startWatch(permit.generation) { job.isFinished() }
        assertTrue(scheduler.fireNext())
        assertTrue(scheduler.fireNext())
        assertTrue(supervisor.isDegraded)
        assertEquals(0, reader.closeCount.get())
        assertEquals(0, resource.closeCount.get())

        labelTask.fail(IllegalStateException("inference failed after timeout"))
        assertEquals(1, resource.closeCount.get())
        assertEquals(1, reader.closeCount.get())
        assertEquals(1, failures.size)
        assertFalse(gate.busy())
        assertEquals(0, registry.size())
        assertFalse(registry.beginFrame(reader))
    }
}
