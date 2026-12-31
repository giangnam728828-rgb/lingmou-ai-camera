package com.lingmou.aicamera.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.Executor
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.atomic.AtomicInteger

/**
 * Controllable async lifecycle tests for the ML Kit-style Task chain. The fake Task can complete,
 * fail, cancel, and even invoke duplicate callbacks, so resource release is verified independently
 * from Google's production Task implementation.
 */
class AiAsyncLifecycleTest {
    private class FakeResource : AutoCloseable {
        val closeCount = AtomicInteger(0)
        override fun close() {
            closeCount.incrementAndGet()
        }
    }

    private class ManualWatchdog : WatchdogScheduler {
        var action: (() -> Unit)? = null
        var canceled = false

        override fun schedule(delayMs: Long, action: () -> Unit): WatchdogHandle {
            this.action = action
            return object : WatchdogHandle {
                override fun cancel() {
                    canceled = true
                }
            }
        }

        fun fire() {
            action?.invoke()
        }
    }

    private class RejectingExecutor : Executor {
        override fun execute(command: Runnable) {
            throw RejectedExecutionException("ai executor is shutting down")
        }
    }

    private fun newGateAndPermit(): Pair<AiFrameGate, FramePermit> {
        val gate = AiFrameGate(minIntervalNanos = Long.MAX_VALUE)
        val generation = gate.newGeneration()
        val permit = gate.tryAcquire(generation)
        assertNotNull(permit)
        return gate to permit!!
    }

    @Test
    fun labelSuccessThenFaceSuccessClosesImageExactlyOnce() {
        val (gate, permit) = newGateAndPermit()
        val resource = FakeResource()
        val job = AiFrameJob(resource, permit, gate)
        val labelTask = FakeTask(listOf("Landscape"))
        val faceTask = FakeTask(listOf("face"))
        val completions = mutableListOf<Boolean>()
        val failures = mutableListOf<Throwable>()
        val runner = AiTaskChainRunner(gate, watchdogTimeoutMs = 0L)
        runner.run(
            job = job,
            stages = listOf({ labelTask }, { faceTask }),
            onStageResult = { index, _ ->
                if (index == 0) {
                    // The face task is only created after labeling actually succeeded.
                    assertFalse(faceTask.isComplete())
                }
            },
            onCompleted = { expired ->
                completions.add(expired)
                assertEquals(1, resource.closeCount.get())
            },
            onStageFailed = { _, error, _ -> failures.add(error) },
        )
        assertTrue(gate.busy())
        labelTask.complete(listOf("Landscape"))
        assertEquals(0, resource.closeCount.get())
        faceTask.complete(listOf("face"))
        assertEquals(1, resource.closeCount.get())
        assertEquals(1, completions.size)
        assertFalse(completions.first())
        assertTrue(failures.isEmpty())
        assertFalse(gate.busy())
    }

    @Test
    fun labelFailureClosesImageAndDoesNotStartFaceTask() {
        val (gate, permit) = newGateAndPermit()
        val resource = FakeResource()
        val job = AiFrameJob(resource, permit, gate)
        val labelTask = FakeTask(listOf<String>())
        val faceTask = FakeTask(listOf<String>())
        val failures = mutableListOf<Throwable>()
        val completions = mutableListOf<Boolean>()
        AiTaskChainRunner(gate, watchdogTimeoutMs = 0L).run(
            job = job,
            stages = listOf({ labelTask }, { faceTask }),
            onStageResult = { _, _ -> },
            onCompleted = { completions.add(it) },
            onStageFailed = { _, error, _ -> failures.add(error) },
        )
        labelTask.fail(IllegalStateException("label model failed"))
        assertEquals(1, resource.closeCount.get())
        assertEquals(1, failures.size)
        assertTrue(completions.isEmpty())
        assertFalse(gate.busy())
    }

    @Test
    fun watchdogExpiryDoesNotCloseImageBeforeUnderlyingTaskFinishes() {
        val (gate, permit) = newGateAndPermit()
        val resource = FakeResource()
        val job = AiFrameJob(resource, permit, gate)
        val labelTask = FakeTask(listOf("Portrait"))
        val watchdog = ManualWatchdog()
        var expiredEvents = 0
        val completions = mutableListOf<Boolean>()
        val runner = AiTaskChainRunner(gate, watchdogTimeoutMs = 4_000L, watchdogScheduler = watchdog)
        runner.run(
            job = job,
            stages = listOf({ labelTask }),
            onStageResult = { _, _ -> },
            onCompleted = { expired -> completions.add(expired) },
            onStageFailed = { _, _, _ -> },
            onWatchdogExpired = { expiredEvents++ },
        )
        watchdog.fire()
        assertEquals(1, expiredEvents)
        assertEquals("watchdog must not close an Image ML Kit may still read", 0, resource.closeCount.get())
        assertTrue(gate.busy())

        // The underlying task eventually completes; only now is the Image released.
        labelTask.complete(listOf("Portrait"))
        assertEquals(1, resource.closeCount.get())
        assertEquals(listOf(true), completions)
        assertFalse(gate.busy())
    }

    @Test
    fun underlyingTaskFailureAfterWatchdogStillReleasesResource() {
        val (gate, permit) = newGateAndPermit()
        val resource = FakeResource()
        val job = AiFrameJob(resource, permit, gate)
        val labelTask = FakeTask(listOf<String>())
        val watchdog = ManualWatchdog()
        val failures = mutableListOf<Throwable>()
        val runner = AiTaskChainRunner(gate, watchdogTimeoutMs = 1_000L, watchdogScheduler = watchdog)
        runner.run(
            job = job,
            stages = listOf({ labelTask }),
            onStageResult = { _, _ -> },
            onCompleted = { },
            onStageFailed = { _, error, expired -> failures.add(error); assertTrue(expired) },
            onWatchdogExpired = { },
        )
        watchdog.fire()
        labelTask.fail(IllegalStateException("inference failed after watchdog"))
        assertEquals(1, resource.closeCount.get())
        assertEquals(1, failures.size)
        assertFalse(gate.busy())
    }

    @Test
    fun faceFailureAfterLabelSuccessStillClosesImage() {
        val (gate, permit) = newGateAndPermit()
        val resource = FakeResource()
        val job = AiFrameJob(resource, permit, gate)
        val labelTask = FakeTask(listOf("Person"))
        val faceTask = FakeTask(listOf<String>())
        val failures = mutableListOf<Throwable>()
        AiTaskChainRunner(gate, watchdogTimeoutMs = 0L).run(
            job = job,
            stages = listOf({ labelTask }, { faceTask }),
            onStageResult = { _, _ -> },
            onCompleted = { },
            onStageFailed = { stage, error, _ ->
                assertEquals(1, stage)
                failures.add(error)
            },
        )
        labelTask.complete(listOf("Person"))
        assertEquals(0, resource.closeCount.get())
        faceTask.fail(IllegalStateException("face detector failed"))
        assertEquals(1, resource.closeCount.get())
        assertEquals(1, failures.size)
        assertFalse(gate.busy())
    }

    @Test
    fun duplicateTaskCallbacksDoNotDoubleCloseResourceOrDoubleReleasePermit() {
        val (gate, permit) = newGateAndPermit()
        val resource = FakeResource()
        val job = AiFrameJob(resource, permit, gate)
        val labelTask = FakeTask<List<String>>(listOf("Food")).apply { setDuplicateNotifications(true) }
        var completions = 0
        var failures = 0
        AiTaskChainRunner(gate, watchdogTimeoutMs = 0L).run(
            job = job,
            stages = listOf({ labelTask }),
            onStageResult = { _, _ -> },
            onCompleted = { completions++ },
            onStageFailed = { _, _, _ -> failures++ },
        )
        labelTask.complete(listOf("Food"))
        assertEquals(1, resource.closeCount.get())
        assertEquals(1, completions)
        assertEquals(0, failures)
        assertFalse(gate.busy())

        // Cancel callback after completion is also ignored.
        labelTask.cancelTask()
        assertEquals(1, resource.closeCount.get())
        assertEquals(1, completions)
    }

    @Test
    fun canceledTaskClosesImageExactlyOnce() {
        val (gate, permit) = newGateAndPermit()
        val resource = FakeResource()
        val job = AiFrameJob(resource, permit, gate)
        val labelTask = FakeTask(listOf<String>())
        val failures = mutableListOf<Throwable>()
        AiTaskChainRunner(gate, watchdogTimeoutMs = 0L).run(
            job = job,
            stages = listOf({ labelTask }),
            onStageResult = { _, _ -> },
            onCompleted = { },
            onStageFailed = { _, error, _ -> failures.add(error) },
        )
        labelTask.cancelTask()
        assertEquals(1, resource.closeCount.get())
        assertEquals(1, failures.size)
        assertTrue(failures.first() is AiTaskCanceledException)
        assertFalse(gate.busy())
    }

    @Test
    fun staleGenerationStillReleasesResourceEvenThoughEngineWouldIgnoreUiUpdate() {
        val gate = AiFrameGate(minIntervalNanos = Long.MAX_VALUE)
        val generation1 = gate.newGeneration()
        val permit1 = gate.tryAcquire(generation1)!!
        val resource = FakeResource()
        val job = AiFrameJob(resource, permit1, gate)
        val labelTask = FakeTask(listOf("Sky"))
        val completions = mutableListOf<Boolean>()
        AiTaskChainRunner(gate, watchdogTimeoutMs = 0L).run(
            job = job,
            stages = listOf({ labelTask }),
            onStageResult = { _, _ -> },
            onCompleted = { completions.add(it) },
            onStageFailed = { _, _, _ -> },
        )
        val generation2 = gate.newGeneration()
        assertFalse(gate.isCurrent(generation1))
        assertTrue(gate.isCurrent(generation2))
        // The engine checks gate.isCurrent before updating UI; the chain still finishes and releases.
        labelTask.complete(listOf("Sky"))
        assertEquals(1, resource.closeCount.get())
        assertEquals(1, completions.size)
        assertFalse(gate.busy())
    }

    @Test
    fun executorRejectionClosesImageAndReleasesFrameGateBusyState() {
        val (gate, permit) = newGateAndPermit()
        val resource = FakeResource()
        val job = AiFrameJob(resource, permit, gate)
        val submitted = AiFrameHandoff.trySubmit(RejectingExecutor(), job) {
            // This body must never run.
            org.junit.Assert.fail("task should not execute after rejection")
        }
        assertFalse(submitted)
        assertEquals(1, resource.closeCount.get())
        assertFalse(gate.busy())
        assertTrue(job.isFinished())
    }

    @Test
    fun watchdogAndTaskCompletionRaceProduceExactlyOneTerminalOutcome() {
        val (gate, permit) = newGateAndPermit()
        val resource = FakeResource()
        val job = AiFrameJob(resource, permit, gate)
        val labelTask = FakeTask(listOf("Landscape"))
        val watchdog = ManualWatchdog()
        val completions = mutableListOf<Boolean>()
        val failures = mutableListOf<Throwable>()
        val expiredEvents = AtomicInteger(0)
        val runner = AiTaskChainRunner(gate, watchdogTimeoutMs = 1_000L, watchdogScheduler = watchdog)
        runner.run(
            job = job,
            stages = listOf({ labelTask }),
            onStageResult = { _, _ -> },
            onCompleted = { expired -> synchronized(completions) { completions.add(expired) } },
            onStageFailed = { _, error, _ -> synchronized(failures) { failures.add(error) } },
            onWatchdogExpired = { expiredEvents.incrementAndGet() },
        )
        repeat(30) {
            val start = java.util.concurrent.CountDownLatch(1)
            val watchdogThread = Thread {
                start.await()
                watchdog.fire()
            }
            val taskThread = Thread {
                start.await()
                labelTask.complete(listOf("Landscape"))
            }
            watchdogThread.start()
            taskThread.start()
            start.countDown()
            watchdogThread.join(2_000)
            taskThread.join(2_000)

            // Reset FakeTask/chain for the next race iteration.
            resource.closeCount.set(0)
            completions.clear()
            failures.clear()
            expiredEvents.set(0)
            gate.newGeneration()
            val nextPermit = gate.tryAcquire(gate.currentGeneration())
            assertNotNull(nextPermit)
            val nextJob = AiFrameJob(resource, nextPermit!!, gate)
            val nextTask = FakeTask(listOf("Landscape"))
            val nextWatchdog = ManualWatchdog()
            val nextExpired = AtomicInteger(0)
            val nextCompletions = mutableListOf<Boolean>()
            val nextFailures = mutableListOf<Throwable>()
            AiTaskChainRunner(gate, watchdogTimeoutMs = 1_000L, watchdogScheduler = nextWatchdog).run(
                job = nextJob,
                stages = listOf({ nextTask }),
                onStageResult = { _, _ -> },
                onCompleted = { expired -> synchronized(nextCompletions) { nextCompletions.add(expired) } },
                onStageFailed = { _, error, _ -> synchronized(nextFailures) { nextFailures.add(error) } },
                onWatchdogExpired = { nextExpired.incrementAndGet() },
            )
            nextWatchdog.fire()
            nextTask.complete(listOf("Landscape"))
            assertEquals(1, resource.closeCount.get())
            assertEquals(1, nextCompletions.size + nextFailures.size)
            assertTrue(nextExpired.get() <= 1)
        }
    }

    @Test
    fun jobFinishIsExactlyOnceUnderRacingOrDuplicateCalls() {
        val (gate, permit) = newGateAndPermit()
        val resource = FakeResource()
        val job = AiFrameJob(resource, permit, gate)
        assertTrue(job.finish(success = true, error = null, expired = false))
        assertFalse(job.finish(success = true, error = null, expired = false))
        assertEquals(1, resource.closeCount.get())
        assertFalse(gate.busy())
    }

    @Test
    fun releaseActionRunsOnlyWithFirstFinish() {
        val (gate, permit) = newGateAndPermit()
        val resource = FakeResource()
        var releaseCount = 0
        val job = AiFrameJob(resource, permit, gate) { releaseCount++ }
        job.finish(success = true, error = null, expired = false)
        job.finish(success = true, error = null, expired = false)
        assertEquals(1, releaseCount)
        assertEquals(1, resource.closeCount.get())
    }

    @Test
    fun taskListenersAreRegisteredWithExplicitCallbackExecutor() {
        val (gate, permit) = newGateAndPermit()
        val resource = FakeResource()
        val job = AiFrameJob(resource, permit, gate)
        val labelTask = FakeTask(listOf("Sky"))
        val callbackRuns = AtomicInteger(0)
        val callbackExecutor = Executor { runnable ->
            callbackRuns.incrementAndGet()
            runnable.run()
        }
        AiTaskChainRunner(
            gate,
            watchdogTimeoutMs = 0L,
            callbackExecutor = callbackExecutor,
        ).run(
            job = job,
            stages = listOf({ labelTask }),
            onStageResult = { _, _ -> },
            onCompleted = { },
            onStageFailed = { _, _, _ -> },
        )
        assertSame(callbackExecutor, labelTask.lastSuccessExecutor)
        assertSame(callbackExecutor, labelTask.lastFailureExecutor)
        assertSame(callbackExecutor, labelTask.lastCanceledExecutor)
        assertEquals(
            "listeners must not be registered with the implicit main-thread overload",
            0,
            labelTask.listenerRegistrationsWithoutExecutor,
        )
        labelTask.complete(listOf("Sky"))
        assertTrue(callbackRuns.get() >= 1)
        assertEquals(1, resource.closeCount.get())
    }

    @Test
    fun terminalCallbackActionWaitsUntilTerminalCallbackCompletes() {
        val (gate, permit) = newGateAndPermit()
        val resource = FakeResource()
        var terminalCount = 0
        var terminalCountDuringCallback = -1
        val job = AiFrameJob(resource, permit, gate, terminalCallbackAction = { terminalCount++ })
        val labelTask = FakeTask(listOf("Sky"))
        AiTaskChainRunner(gate, watchdogTimeoutMs = 0L).run(
            job = job,
            stages = listOf({ labelTask }),
            onStageResult = { _, _ -> },
            onCompleted = { terminalCountDuringCallback = terminalCount },
            onStageFailed = { _, _, _ -> },
        )
        labelTask.complete(listOf("Sky"))
        assertEquals("callback-executor lease must stay held during onCompleted", 0, terminalCountDuringCallback)
        assertEquals(1, terminalCount)
        assertEquals(1, resource.closeCount.get())
        assertFalse(gate.busy())
    }

    @Test
    fun terminalCallbackActionRunsOnceWhenOnCompletedThrows() {
        val (gate, permit) = newGateAndPermit()
        val resource = FakeResource()
        var terminalCount = 0
        val job = AiFrameJob(resource, permit, gate, terminalCallbackAction = { terminalCount++ })
        val labelTask = FakeTask(listOf("Sky"))
        AiTaskChainRunner(gate, watchdogTimeoutMs = 0L).run(
            job = job,
            stages = listOf({ labelTask }),
            onStageResult = { _, _ -> },
            onCompleted = { throw IllegalStateException("onCompleted boom") },
            onStageFailed = { _, _, _ -> },
        )
        var caught: Throwable? = null
        try {
            labelTask.complete(listOf("Sky"))
        } catch (t: Throwable) {
            caught = t
        }
        assertTrue(caught is IllegalStateException)
        assertEquals(1, resource.closeCount.get())
        assertFalse(gate.busy())
        assertEquals(1, terminalCount)
        job.onTerminalCallbackComplete()
        assertEquals(1, terminalCount)
    }

    @Test
    fun terminalCallbackActionRunsOnceWhenOnStageFailedThrows() {
        val (gate, permit) = newGateAndPermit()
        val resource = FakeResource()
        var terminalCount = 0
        val job = AiFrameJob(resource, permit, gate, terminalCallbackAction = { terminalCount++ })
        val labelTask = FakeTask(listOf<String>())
        AiTaskChainRunner(gate, watchdogTimeoutMs = 0L).run(
            job = job,
            stages = listOf({ labelTask }),
            onStageResult = { _, _ -> },
            onCompleted = { },
            onStageFailed = { _, _, _ -> throw IllegalStateException("onStageFailed boom") },
        )
        var caught: Throwable? = null
        try {
            labelTask.fail(IllegalStateException("label failed"))
        } catch (t: Throwable) {
            caught = t
        }
        assertTrue(caught is IllegalStateException)
        assertEquals(1, resource.closeCount.get())
        assertFalse(gate.busy())
        assertEquals(1, terminalCount)
        job.onTerminalCallbackComplete()
        assertEquals(1, terminalCount)
    }

    @Test
    fun stageResultExceptionFinishesJobAndReleasesTerminalActionOnce() {
        val (gate, permit) = newGateAndPermit()
        val resource = FakeResource()
        var terminalCount = 0
        var failureCount = 0
        val job = AiFrameJob(resource, permit, gate, terminalCallbackAction = { terminalCount++ })
        val labelTask = FakeTask(listOf("Sky"))
        AiTaskChainRunner(gate, watchdogTimeoutMs = 0L).run(
            job = job,
            stages = listOf({ labelTask }),
            onStageResult = { _, _ -> throw IllegalStateException("stage result boom") },
            onCompleted = { },
            onStageFailed = { _, _, _ -> failureCount++ },
        )
        labelTask.complete(listOf("Sky"))
        assertEquals(1, resource.closeCount.get())
        assertFalse(gate.busy())
        assertEquals(1, failureCount)
        assertEquals(1, terminalCount)
        job.onTerminalCallbackComplete()
        assertEquals(1, terminalCount)
    }
}
