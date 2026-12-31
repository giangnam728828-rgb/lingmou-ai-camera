package com.lingmou.aicamera.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

/** Pure state-machine tests for AI ImageReader lifetime across normal frames and session rebuilds. */
class AiReaderRegistryTest {
    private class FakeReader : AutoCloseable {
        val closeCount = AtomicInteger(0)
        val detachCount = AtomicInteger(0)
        override fun close() {
            closeCount.incrementAndGet()
        }
    }

    private fun registryWith(reader: FakeReader, detach: AtomicInteger): AiReaderRegistry<FakeReader> {
        val registry = AiReaderRegistry<FakeReader>()
        registry.register(reader) { detach.incrementAndGet() }
        return registry
    }

    @Test
    fun normalSuccessfulFrameKeepsCurrentReaderOpen() {
        val reader = FakeReader()
        val detach = AtomicInteger(0)
        val registry = registryWith(reader, detach)
        assertTrue(registry.beginFrame(reader))
        assertEquals(AiFrameReaderOutcome.KEEP_OPEN, registry.finishFrame(reader))
        assertEquals(AiReaderState.ACTIVE, registry.state(reader))
        assertEquals(0, reader.closeCount.get())
        assertEquals(0, detach.get())
    }

    @Test
    fun inferenceFailureStillKeepsCurrentReaderOpen() {
        val reader = FakeReader()
        val detach = AtomicInteger(0)
        val registry = registryWith(reader, detach)
        assertTrue(registry.beginFrame(reader))
        // The lifecycle only knows frame terminal state; model inference failure does not imply
        // session/reader teardown.
        assertEquals(AiFrameReaderOutcome.KEEP_OPEN, registry.finishFrame(reader))
        assertEquals(AiReaderState.ACTIVE, registry.state(reader))
        assertEquals(0, reader.closeCount.get())
    }

    @Test
    fun frameInputFailureStillKeepsCurrentReaderOpen() {
        val reader = FakeReader()
        val registry = AiReaderRegistry<FakeReader>().also { it.register(reader) }
        assertTrue(registry.beginFrame(reader))
        assertEquals(AiFrameReaderOutcome.KEEP_OPEN, registry.finishFrame(reader))
        assertEquals(AiReaderState.ACTIVE, registry.state(reader))
        assertEquals(0, reader.closeCount.get())
    }

    @Test
    fun deferredReaderClosesExactlyOnceAfterAssociatedFrameFinishes() {
        val reader = FakeReader()
        val detach = AtomicInteger(0)
        val registry = registryWith(reader, detach)
        assertTrue(registry.beginFrame(reader))
        assertEquals(AiReaderState.DEFERRED, registry.deactivate(reader))
        assertEquals(AiFrameReaderOutcome.CLOSED, registry.finishFrame(reader))
        assertEquals(1, reader.closeCount.get())
        assertEquals(1, detach.get())
        assertEquals(AiReaderState.CLOSED, registry.state(reader))
        // Duplicate terminal callback must not close again.
        assertEquals(AiFrameReaderOutcome.ALREADY_CLOSED, registry.finishFrame(reader))
        assertEquals(1, reader.closeCount.get())
        assertEquals(1, detach.get())
    }

    @Test
    fun unmarkedActiveReaderIsUnaffectedByFrameRelease() {
        val reader = FakeReader()
        val registry = AiReaderRegistry<FakeReader>().also { it.register(reader) }
        // releaseAction exists for every frame, but without beginFrame/deferred state it cannot
        // close a current reader.
        assertEquals(AiFrameReaderOutcome.KEEP_OPEN, registry.finishFrame(reader))
        assertTrue(registry.beginFrame(reader))
        assertEquals(AiFrameReaderOutcome.KEEP_OPEN, registry.finishFrame(reader))
        assertEquals(AiReaderState.ACTIVE, registry.state(reader))
        assertEquals(0, reader.closeCount.get())
    }

    @Test
    fun deferredR1ThenNewSessionR2KeepsR2Working() {
        val r1 = FakeReader()
        val r2 = FakeReader()
        val registry = AiReaderRegistry<FakeReader>().also {
            it.register(r1)
            it.register(r2)
        }
        assertTrue(registry.beginFrame(r1))
        assertEquals(AiReaderState.DEFERRED, registry.deactivate(r1))
        // New session's current reader remains ACTIVE and usable.
        assertTrue(registry.beginFrame(r2))
        assertEquals(AiReaderState.ACTIVE, registry.state(r2))
        // Old frame terminal closes only R1.
        assertEquals(AiFrameReaderOutcome.CLOSED, registry.finishFrame(r1))
        assertEquals(1, r1.closeCount.get())
        assertEquals(0, r2.closeCount.get())
        assertEquals(AiFrameReaderOutcome.KEEP_OPEN, registry.finishFrame(r2))
        assertEquals(0, r2.closeCount.get())
    }

    @Test
    fun consecutiveSessionRebuildsReleaseEveryDeferredReaderWithoutOverwrite() {
        val r1 = FakeReader()
        val r2 = FakeReader()
        val r3 = FakeReader()
        val registry = AiReaderRegistry<FakeReader>().also {
            it.register(r1)
            it.register(r2)
            it.register(r3)
        }
        assertTrue(registry.beginFrame(r1))
        assertEquals(AiReaderState.DEFERRED, registry.deactivate(r1))
        assertTrue(registry.beginFrame(r2))
        assertEquals(AiReaderState.DEFERRED, registry.deactivate(r2))
        // R3 is the new session reader.
        assertTrue(registry.beginFrame(r3))
        assertEquals(setOf(r1, r2), registry.deferredReaders().toSet())
        assertEquals(AiFrameReaderOutcome.CLOSED, registry.finishFrame(r2))
        assertEquals(AiFrameReaderOutcome.CLOSED, registry.finishFrame(r1))
        assertEquals(1, r1.closeCount.get())
        assertEquals(1, r2.closeCount.get())
        assertEquals(0, r3.closeCount.get())
        assertEquals(AiReaderState.ACTIVE, registry.state(r3))
    }

    @Test
    fun oldReaderReleaseCallbackCannotCloseNewSessionReader() {
        val oldReader = FakeReader()
        val newReader = FakeReader()
        val registry = AiReaderRegistry<FakeReader>().also {
            it.register(oldReader)
            it.register(newReader)
        }
        assertTrue(registry.beginFrame(oldReader))
        assertEquals(AiReaderState.DEFERRED, registry.deactivate(oldReader))
        // The old job captured oldReader only; even if R2 is now current, its callback targets R1.
        assertTrue(registry.beginFrame(newReader))
        assertEquals(AiFrameReaderOutcome.CLOSED, registry.finishFrame(oldReader))
        assertEquals(AiFrameReaderOutcome.KEEP_OPEN, registry.finishFrame(newReader))
        assertEquals(1, oldReader.closeCount.get())
        assertEquals(0, newReader.closeCount.get())
    }

    @Test
    fun engineShutdownWithInFlightFrameStillReleasesImageReader() {
        val reader = FakeReader()
        val detach = AtomicInteger(0)
        val registry = registryWith(reader, detach)
        assertTrue(registry.beginFrame(reader))
        assertEquals(AiReaderState.DEFERRED, registry.deactivate(reader))
        // Engine/camera thread is gone, so the AI-thread fallback calls finishFrame directly.
        assertEquals(AiFrameReaderOutcome.CLOSED, registry.finishFrame(reader))
        assertEquals(1, reader.closeCount.get())
        assertEquals(1, detach.get())
        assertFalse(registry.deferredReaders().contains(reader))
    }

    @Test
    fun unknownReaderReleaseCannotCloseAnyRegisteredReader() {
        val current = FakeReader()
        val old = FakeReader()
        val registry = AiReaderRegistry<FakeReader>().also {
            it.register(current)
            it.register(old)
        }
        val neverRegistered = FakeReader()
        assertEquals(AiFrameReaderOutcome.UNKNOWN_KEEP_OPEN, registry.finishFrame(neverRegistered))
        assertEquals(0, neverRegistered.closeCount.get())
        assertEquals(0, current.closeCount.get())
        assertEquals(0, old.closeCount.get())
    }

    @Test
    fun closeAllDeferredDoesNotCloseReadersWithInFlightFrames() {
        val deferredIdle = FakeReader()
        val deferredBusy = FakeReader()
        val registry = AiReaderRegistry<FakeReader>().also {
            it.register(deferredIdle)
            it.register(deferredBusy)
        }
        assertEquals(AiReaderState.CLOSED, registry.deactivate(deferredIdle))
        assertTrue(registry.beginFrame(deferredBusy))
        assertEquals(AiReaderState.DEFERRED, registry.deactivate(deferredBusy))
        assertEquals(0, registry.closeAllDeferred())
        assertEquals(0, deferredBusy.closeCount.get())
        assertEquals(AiFrameReaderOutcome.CLOSED, registry.finishFrame(deferredBusy))
        assertEquals(1, deferredBusy.closeCount.get())
    }
}
