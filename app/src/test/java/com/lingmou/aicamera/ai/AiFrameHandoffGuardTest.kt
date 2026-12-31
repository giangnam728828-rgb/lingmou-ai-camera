package com.lingmou.aicamera.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.Executor
import java.util.concurrent.atomic.AtomicInteger

/** OBS-04: explicit ownership handoff and exactly-once cleanup before/after frame handoff. */
class AiFrameHandoffGuardTest {
    private class FakeResource : AutoCloseable {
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

    @Test
    fun beginReaderLeaseFailureClosesOnlyImageOnce() {
        var imageClosed = 0
        var readerReleased = 0
        var permitReleased = 0
        val guard = AiFrameHandoffGuard(
            closeImage = { imageClosed++ },
            releaseReaderLease = { readerReleased++ },
            releasePermit = { permitReleased++ },
        )
        var nonFatal: Throwable? = null
        AiFrameHandoffPolicy.guarded(
            guard = guard,
            onNonFatal = { nonFatal = it },
        ) {
            assertFalse(guard.acquireReaderLease { false })
        }
        assertNull(nonFatal)
        assertEquals(1, imageClosed)
        assertEquals(0, readerReleased)
        assertEquals(0, permitReleased)
        assertTrue(guard.isCleaned)
        assertFalse(guard.isHandedOff)
    }

    @Test
    fun exceptionBeforeHandoffReleasesReaderLeasePermitAndImageExactlyOnce() {
        val gate = AiFrameGate(minIntervalNanos = Long.MAX_VALUE)
        val generation = gate.newGeneration()
        var imageClosed = 0
        var readerReleased = 0
        var permitReleased = 0
        val guard = AiFrameHandoffGuard(
            closeImage = { imageClosed++ },
            releaseReaderLease = { readerReleased++ },
            releasePermit = {
                permitReleased++
                gate.complete(it)
            },
        )
        var nonFatal: Throwable? = null
        AiFrameHandoffPolicy.guarded(
            guard = guard,
            onNonFatal = { nonFatal = it },
        ) {
            assertTrue(guard.acquireReaderLease { true })
            assertNotNull(guard.acquirePermit { gate.tryAcquire(generation) })
            assertTrue(gate.busy())
            throw IllegalStateException("simulated failure before handoff")
        }
        assertTrue(nonFatal is IllegalStateException)
        assertEquals(1, imageClosed)
        assertEquals(1, readerReleased)
        assertEquals(1, permitReleased)
        assertFalse(gate.busy())
        assertTrue(guard.isCleaned)

        // Further aborts are idempotent and never release again.
        guard.abort()
        guard.abort()
        assertEquals(1, imageClosed)
        assertEquals(1, readerReleased)
        assertEquals(1, permitReleased)
    }

    @Test
    fun handoffTransfersOwnershipAndCallerNeverCleansUpAgain() {
        val registry = AiReaderRegistry<FakeReader>()
        val reader = FakeReader()
        registry.register(reader)
        val gate = AiFrameGate(minIntervalNanos = Long.MAX_VALUE)
        val generation = gate.newGeneration()
        var imageClosed = 0
        var guardReaderReleased = 0
        var guardPermitReleased = 0
        val guard = AiFrameHandoffGuard(
            closeImage = { imageClosed++ },
            releaseReaderLease = {
                guardReaderReleased++
                registry.finishFrame(reader)
            },
            releasePermit = {
                guardPermitReleased++
                gate.complete(it)
            },
        )
        val resource = FakeResource()
        lateinit var job: AiFrameJob
        AiFrameHandoffPolicy.guarded(guard) {
            assertTrue(guard.acquireReaderLease { registry.beginFrame(reader) })
            val permit = guard.acquirePermit { gate.tryAcquire(generation) }
            assertNotNull(permit)
            job = AiFrameJob(resource, permit!!, gate) { registry.finishFrame(reader) }
            guard.markHandedOff()
        }
        assertTrue(guard.isHandedOff)
        assertTrue(gate.busy())
        assertEquals(AiReaderState.ACTIVE, registry.state(reader))
        assertEquals(1, registry.size())

        // Guard abort after handoff must not release anything.
        guard.abort()
        guard.abort()
        assertEquals(0, imageClosed)
        assertEquals(0, guardReaderReleased)
        assertEquals(0, guardPermitReleased)
        assertEquals(0, resource.closeCount.get())
        assertTrue(gate.busy())

        // Session rebuild defers the reader; only the real Task terminal closes it and releases permit.
        assertEquals(AiReaderState.DEFERRED, registry.deactivate(reader))
        assertEquals(0, reader.closeCount.get())
        assertTrue(job.finish(success = true, error = null, expired = false))
        assertFalse(job.finish(success = true, error = null, expired = false))
        assertEquals(1, resource.closeCount.get())
        assertEquals(1, reader.closeCount.get())
        assertEquals(0, registry.size())
        assertEquals(AiReaderState.CLOSED, registry.state(reader))
        assertFalse(gate.busy())
        assertEquals(0, imageClosed)
        assertEquals(0, guardReaderReleased)
        assertEquals(0, guardPermitReleased)
    }

    @Test
    fun failedFrameHandoffDoesNotBreakSubsequentFrame() {
        val registry = AiReaderRegistry<FakeReader>()
        val reader = FakeReader()
        registry.register(reader)
        val gate = AiFrameGate(minIntervalNanos = Long.MAX_VALUE)
        val generation = gate.newGeneration()
        var imageClosed = 0
        var guardReaderReleased = 0
        val guard1 = AiFrameHandoffGuard(
            closeImage = { imageClosed++ },
            releaseReaderLease = {
                guardReaderReleased++
                registry.finishFrame(reader)
            },
            releasePermit = { gate.complete(it) },
        )
        var nonFatal: Throwable? = null
        AiFrameHandoffPolicy.guarded(guard1, onNonFatal = { nonFatal = it }) {
            assertTrue(guard1.acquireReaderLease { registry.beginFrame(reader) })
            guard1.acquirePermit { gate.tryAcquire(generation) }
            throw IllegalStateException("simulated pre-handoff failure")
        }
        assertTrue(nonFatal is IllegalStateException)
        assertEquals(1, imageClosed)
        assertEquals(1, guardReaderReleased)
        assertFalse(gate.busy())
        assertEquals(AiReaderState.ACTIVE, registry.state(reader))
        assertEquals(1, registry.size())

        // The next frame (new generation, as after a session rebuild) acquires the same reader and
        // completes normally.
        val generation2 = gate.newGeneration()
        var handedOffJob: AiFrameJob? = null
        val resource2 = FakeResource()
        val guard2 = AiFrameHandoffGuard(
            closeImage = { imageClosed++ },
            releaseReaderLease = { registry.finishFrame(reader) },
            releasePermit = { gate.complete(it) },
        )
        AiFrameHandoffPolicy.guarded(guard2) {
            assertTrue(guard2.acquireReaderLease { registry.beginFrame(reader) })
            val permit = guard2.acquirePermit { gate.tryAcquire(generation2) }
            assertNotNull(permit)
            handedOffJob = AiFrameJob(resource2, permit!!, gate) { registry.finishFrame(reader) }
            guard2.markHandedOff()
        }
        assertNotNull(handedOffJob)
        assertTrue(gate.busy())
        assertTrue(handedOffJob!!.finish(success = true, error = null, expired = false))
        assertFalse(gate.busy())
        assertEquals(1, resource2.closeCount.get())
        assertEquals(0, reader.closeCount.get())
        assertEquals(AiReaderState.ACTIVE, registry.state(reader))

        // Cleanup the active reader at the end.
        assertEquals(AiReaderState.CLOSED, registry.deactivate(reader))
        assertEquals(1, reader.closeCount.get())
        assertEquals(0, registry.size())
        assertEquals(1, imageClosed)
    }

    @Test
    fun outOfMemoryErrorIsRethrownAfterPreHandoffCleanup() {
        var imageClosed = 0
        var readerReleased = 0
        var permitReleased = 0
        val guard = AiFrameHandoffGuard(
            closeImage = { imageClosed++ },
            releaseReaderLease = { readerReleased++ },
            releasePermit = { permitReleased++ },
        )
        var nonFatal: Throwable? = null
        var caught: OutOfMemoryError? = null
        try {
            AiFrameHandoffPolicy.guarded(guard, onNonFatal = { nonFatal = it }) {
                assertTrue(guard.acquireReaderLease { true })
                assertNotNull(guard.acquirePermit { FramePermit(id = 7L, generation = 1L) })
                throw OutOfMemoryError("simulated OOM before handoff")
            }
        } catch (error: OutOfMemoryError) {
            caught = error
        }
        assertNotNull(caught)
        assertNull("OOM must not be converted into a non-fatal callback", nonFatal)
        assertEquals(1, imageClosed)
        assertEquals(1, readerReleased)
        assertEquals(1, permitReleased)
        assertTrue(guard.isCleaned)
        assertFalse(guard.isHandedOff)
    }

    @Test
    fun executorErrorCleansJobResourcesAndRethrows() {
        val gate = AiFrameGate(minIntervalNanos = Long.MAX_VALUE)
        val generation = gate.newGeneration()
        val permit = gate.tryAcquire(generation)!!
        val resource = FakeResource()
        val job = AiFrameJob(resource, permit, gate)
        val oom = OutOfMemoryError("executor rejected with error")
        val failingExecutor = Executor { throw oom }
        var caught: Throwable? = null
        try {
            AiFrameHandoff.trySubmit(failingExecutor, job) {
                throw AssertionError("task body must not run")
            }
        } catch (t: Throwable) {
            caught = t
        }
        assertTrue(caught is OutOfMemoryError)
        assertTrue(job.isFinished())
        assertEquals(1, resource.closeCount.get())
        assertFalse(gate.busy())
    }
}
