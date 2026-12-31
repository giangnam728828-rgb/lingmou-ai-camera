package com.lingmou.aicamera.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Collections
import java.util.concurrent.AbstractExecutorService
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * F-P4-09: ML Kit Task callbacks must still execute after engine close (callback executor lease
 * kept alive until the real Task terminal), while new Task chains are rejected. Timeout is not a
 * terminal state; Image/Reader lease/FramePermit/Model Client are released exactly once.
 */
class AiCallbackLifecycleTest {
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
        val detachCount = AtomicInteger(0)
        override fun close() {
            closeCount.incrementAndGet()
        }
    }

    private class TrackingExecutorService(private val delegate: ExecutorService) : AbstractExecutorService() {
        val shutdownCalls = AtomicInteger(0)

        override fun execute(command: Runnable) = delegate.execute(command)

        override fun shutdown() {
            shutdownCalls.incrementAndGet()
            delegate.shutdown()
        }

        override fun shutdownNow(): MutableList<Runnable> {
            shutdownCalls.incrementAndGet()
            return delegate.shutdownNow()
        }

        override fun isShutdown(): Boolean = delegate.isShutdown

        override fun isTerminated(): Boolean = delegate.isTerminated

        override fun awaitTermination(timeout: Long, unit: TimeUnit): Boolean =
            delegate.awaitTermination(timeout, unit)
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
    }

    private class Fixture {
        val errors: MutableList<Throwable> = Collections.synchronizedList(mutableListOf())
        val tracking = TrackingExecutorService(
            Executors.newSingleThreadExecutor { runnable ->
                Thread(runnable, "test-ai-callback").apply { isDaemon = true }
            },
        )
        val coordinator = AiCallbackExecutorCoordinator(tracking) { errors.add(it) }
        val gate = AiFrameGate(minIntervalNanos = Long.MAX_VALUE)
        val generation: Long = gate.newGeneration()
        val permit: FramePermit = gate.tryAcquire(generation)!!
        val registry = AiReaderRegistry<FakeReader>()
        val reader = FakeReader()
        val resource = FakeResource()
        val modelClient = FakeClient()
        val modelCoordinator = AiModelClientCoordinator { modelClient.close() }
        val labelTask = FakeTask(listOf("Sky"))
        val faceTask = FakeTask(listOf("face"))
        val completions = AtomicInteger(0)
        val failures = AtomicInteger(0)
        val failureErrors: MutableList<Throwable> = Collections.synchronizedList(mutableListOf())
        val lease: AiCallbackExecutorCoordinator.TaskLease
        val job: AiFrameJob
        val runner: AiTaskChainRunner
        var onCompletedHook: (() -> Unit)? = null
        var onFailureHook: (() -> Unit)? = null

        init {
            registry.register(reader) { reader.detachCount.incrementAndGet() }
            assertTrue(registry.beginFrame(reader))
            assertEquals(AiReaderState.DEFERRED, registry.deactivate(reader))
            assertTrue(modelCoordinator.tryBeginUse())
            lease = coordinator.tryAcquireTaskLease()!!
            job = AiFrameJob(
                resource = resource,
                permit = permit,
                gate = gate,
                terminalCallbackAction = { lease.release() },
                releaseAction = { registry.finishFrame(reader) },
            )
            runner = AiTaskChainRunner(
                gate = gate,
                watchdogTimeoutMs = 0L,
                callbackExecutor = coordinator,
            )
            runner.run(
                job = job,
                stages = listOf({ labelTask }, { faceTask }),
                onStageResult = { _, _ -> },
                onCompleted = {
                    modelCoordinator.endUse()
                    onCompletedHook?.invoke()
                    completions.incrementAndGet()
                },
                onStageFailed = { _, error, _ ->
                    modelCoordinator.endUse()
                    failureErrors.add(error)
                    onFailureHook?.invoke()
                    failures.incrementAndGet()
                },
            )
        }

        /** Mirrors Camera2Engine.close(): queue model-close request, then stop admitting new chains. */
        fun simulateEngineClose() {
            coordinator.execute(Runnable { modelCoordinator.requestClose() })
            coordinator.requestShutdown()
        }

        /** Waits until all callbacks queued so far (and this barrier) have executed. */
        fun barrier() {
            val latch = CountDownLatch(1)
            coordinator.execute { latch.countDown() }
            assertTrue("callback barrier timed out", latch.await(2, TimeUnit.SECONDS))
        }

        fun assertAllResourcesReleasedExactlyOnce() {
            assertEquals(1, resource.closeCount.get())
            assertEquals(1, reader.closeCount.get())
            assertEquals(1, reader.detachCount.get())
            assertEquals(0, registry.size())
            assertEquals(AiReaderState.CLOSED, registry.state(reader))
            assertFalse(gate.busy())
            assertEquals(1, modelClient.closeCount.get())
            assertEquals(0, coordinator.activeTaskCount())
            assertEquals(1, tracking.shutdownCalls.get())
            assertTrue(coordinator.isTerminated())
        }
    }

    private fun awaitCondition(timeoutMs: Long = 3_000L, condition: () -> Boolean): Boolean {
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMs)
        while (System.nanoTime() < deadline) {
            if (condition()) return true
            Thread.sleep(5)
        }
        return condition()
    }

    @Test
    fun labelSuccessAfterEngineCloseRunsCallbackAndKeepsExecutorAliveForFaceStage() {
        val f = Fixture()
        f.simulateEngineClose()
        assertTrue(f.coordinator.isShutdownRequested())
        assertNull("new task chain must be rejected on engine close", f.coordinator.tryAcquireTaskLease())
        assertEquals(1, f.coordinator.activeTaskCount())
        assertFalse(f.coordinator.isTerminated())

        f.labelTask.complete(listOf("Sky"))
        f.barrier()

        // Label succeeded, face Task is still pending: lease keeps executor alive, nothing closed.
        assertEquals(0, f.resource.closeCount.get())
        assertEquals(0, f.reader.closeCount.get())
        assertEquals(0, f.modelClient.closeCount.get())
        assertTrue(f.gate.busy())
        assertFalse(f.job.isFinished())
        assertEquals(1, f.coordinator.activeTaskCount())
        assertFalse(f.coordinator.isTerminated())
        assertEquals(0, f.tracking.shutdownCalls.get())
        assertEquals(0, f.completions.get())

        f.faceTask.complete(listOf("face"))
        assertTrue(awaitCondition { f.coordinator.isTerminated() })
        f.assertAllResourcesReleasedExactlyOnce()
        assertEquals(1, f.completions.get())
        assertEquals(0, f.failures.get())
        assertTrue(f.errors.isEmpty())
    }

    @Test
    fun labelFailureAfterEngineCloseRunsCallbackAndReleasesResourcesOnce() {
        val f = Fixture()
        f.simulateEngineClose()
        assertNull(f.coordinator.tryAcquireTaskLease())

        f.labelTask.fail(IllegalStateException("label model failed"))
        assertTrue(awaitCondition { f.coordinator.isTerminated() })
        f.assertAllResourcesReleasedExactlyOnce()
        assertEquals(1, f.failures.get())
        assertEquals(0, f.completions.get())
        assertTrue(f.failureErrors.single() is IllegalStateException)
        assertTrue(f.errors.isEmpty())
    }

    @Test
    fun labelCancelAfterEngineCloseRunsCallbackAndReleasesResourcesOnce() {
        val f = Fixture()
        f.simulateEngineClose()

        f.labelTask.cancelTask()
        assertTrue(awaitCondition { f.coordinator.isTerminated() })
        f.assertAllResourcesReleasedExactlyOnce()
        assertEquals(1, f.failures.get())
        assertTrue(f.failureErrors.single() is AiTaskCanceledException)
        assertEquals(0, f.completions.get())
    }

    @Test
    fun watchdogTimeoutDoesNotReleaseCallbackLeaseOrShutdownExecutor() {
        val f = Fixture()
        val scheduler = ManualScheduler()
        val supervisor = AiTimeoutSupervisor(
            timeoutMs = 1_000L,
            degradeThreshold = 2,
            scheduler = scheduler,
            onDegraded = { },
        )
        val watchToken = supervisor.startWatch(f.generation) { f.job.isFinished() }
        assertTrue(scheduler.fireNext())
        assertTrue(scheduler.fireNext())
        assertTrue(supervisor.isDegraded)

        // Timeout != Task terminal: callback lease and all resources are still owned by the Task.
        assertEquals(1, f.coordinator.activeTaskCount())
        assertFalse(f.coordinator.isTerminated())
        assertEquals(0, f.resource.closeCount.get())
        assertEquals(0, f.reader.closeCount.get())
        assertEquals(0, f.modelClient.closeCount.get())
        assertTrue(f.gate.busy())

        f.simulateEngineClose()
        assertFalse("degraded timed-out Task still needs the callback executor", f.coordinator.isTerminated())
        assertEquals(0, f.tracking.shutdownCalls.get())

        f.labelTask.complete(listOf("Sky"))
        f.barrier()
        f.faceTask.complete(listOf("face"))
        assertTrue(awaitCondition { f.coordinator.isTerminated() })
        supervisor.onFrameFinished(watchToken)
        f.assertAllResourcesReleasedExactlyOnce()
        assertEquals(1, f.completions.get())
    }

    @Test
    fun oldGenerationCallbackCannotPolluteNewGenerationButStillReleasesOldResources() {
        val f = Fixture()
        val oldGeneration = f.generation
        val uiUpdates = AtomicInteger(0)
        f.onCompletedHook = {
            // Mirrors the engine generation guard: stale callback must not update the new session.
            if (f.gate.isCurrent(oldGeneration)) {
                uiUpdates.incrementAndGet()
            }
        }
        val newGeneration = f.gate.newGeneration()
        assertFalse(f.gate.isCurrent(oldGeneration))
        assertTrue(f.gate.isCurrent(newGeneration))

        f.labelTask.complete(listOf("Sky"))
        f.barrier()
        f.faceTask.complete(listOf("face"))

        assertTrue(awaitCondition { f.job.isFinished() && f.completions.get() == 1 })
        assertTrue(awaitCondition { f.coordinator.activeTaskCount() == 0 })
        assertEquals("stale generation callback must not update new UI state", 0, uiUpdates.get())
        assertEquals(1, f.resource.closeCount.get())
        assertEquals(1, f.reader.closeCount.get())
        // Model lease released, but model clients stay open until close is requested (unchanged).
        assertEquals(0, f.modelClient.closeCount.get())
        assertEquals(0, f.modelCoordinator.activeUses())
        assertEquals(1, f.completions.get())
        assertFalse(f.gate.busy())
        // No shutdown requested: old callback/release cannot kill the executor used by a new gen.
        assertFalse(f.coordinator.isTerminated())
        assertFalse(f.coordinator.isShutdownRequested())

        val newLease = f.coordinator.tryAcquireTaskLease()
        assertTrue("new generation must still be able to use the executor", newLease != null)
        val ran = CountDownLatch(1)
        f.coordinator.execute { ran.countDown() }
        assertTrue(ran.await(2, TimeUnit.SECONDS))
        newLease!!.release()
        f.coordinator.requestShutdown()
        assertTrue(awaitCondition { f.coordinator.isTerminated() })
        assertEquals(1, f.tracking.shutdownCalls.get())
        assertEquals(0, f.errors.size)
    }

    @Test
    fun duplicateTaskCallbacksReleaseImageReaderPermitAndModelClientExactlyOnce() {
        val f = Fixture()
        f.labelTask.setDuplicateNotifications(true)
        f.faceTask.setDuplicateNotifications(true)
        f.simulateEngineClose()

        f.labelTask.complete(listOf("Sky"))
        f.barrier()
        f.faceTask.complete(listOf("face"))
        assertTrue(awaitCondition { f.coordinator.isTerminated() })
        f.assertAllResourcesReleasedExactlyOnce()
        assertEquals(1, f.completions.get())
        assertEquals(0, f.failures.get())
        assertTrue(f.errors.isEmpty())
    }

    @Test
    fun successCallbackExceptionDoesNotBreakCleanupChainAndIsReported() {
        val f = Fixture()
        f.onCompletedHook = { throw IllegalStateException("onCompleted callback failed") }
        f.simulateEngineClose()

        f.labelTask.complete(listOf("Sky"))
        f.barrier()
        f.faceTask.complete(listOf("face"))
        assertTrue(awaitCondition { f.coordinator.isTerminated() })
        f.assertAllResourcesReleasedExactlyOnce()
        assertEquals(0, f.completions.get())
        assertEquals(1, f.errors.size)
        assertTrue(f.errors.single() is IllegalStateException)
        assertEquals("onCompleted callback failed", f.errors.single().message)
    }

    @Test
    fun failureCallbackExceptionDoesNotBreakCleanupChainAndIsReported() {
        val f = Fixture()
        f.onFailureHook = { throw IllegalStateException("onFailure callback failed") }
        f.simulateEngineClose()

        f.labelTask.fail(IllegalStateException("label failed"))
        assertTrue(awaitCondition { f.coordinator.isTerminated() })
        f.assertAllResourcesReleasedExactlyOnce()
        assertEquals(0, f.failures.get())
        assertEquals(1, f.errors.size)
        assertTrue(f.errors.single() is IllegalStateException)
        assertEquals("onFailure callback failed", f.errors.single().message)
    }

    @Test
    fun closeDoesNotWaitForTaskAndRejectsNewLeaseWhileOldTaskStillCompletes() {
        val f = Fixture()
        val start = System.nanoTime()
        f.simulateEngineClose()
        val elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start)
        assertTrue("engine close path must not wait for ML Kit Task (elapsed=${elapsedMs}ms)", elapsedMs < 500)
        assertNull(f.coordinator.tryAcquireTaskLease())
        assertFalse(f.coordinator.isTerminated())

        // The old Task completes long after close; its terminal callback still executes.
        f.labelTask.complete(listOf("Sky"))
        f.barrier()
        f.faceTask.complete(listOf("face"))
        assertTrue(awaitCondition { f.coordinator.isTerminated() })
        f.assertAllResourcesReleasedExactlyOnce()
        assertEquals(1, f.completions.get())
        assertNull("executor must stay closed after termination", f.coordinator.tryAcquireTaskLease())
    }
}
