package com.lingmou.aicamera.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

/** OBS-03: closed readers must leave the registry without breaking deferred/identity semantics. */
class AiReaderRegistryCleanupTest {
    private class FakeReader : AutoCloseable {
        val closeCount = AtomicInteger(0)
        override fun close() {
            closeCount.incrementAndGet()
        }
    }

    @Test
    fun idleActiveReaderClosesAndIsRemovedFromRegistry() {
        val registry = AiReaderRegistry<FakeReader>()
        val reader = FakeReader()
        registry.register(reader) { }
        assertEquals(1, registry.size())
        assertEquals(AiReaderState.ACTIVE, registry.state(reader))

        assertEquals(AiReaderState.CLOSED, registry.deactivate(reader))
        assertEquals(1, reader.closeCount.get())
        assertEquals(0, registry.size())
        assertEquals(AiReaderState.CLOSED, registry.state(reader))
        assertFalse(registry.beginFrame(reader))
        assertTrue(registry.deferredReaders().isEmpty())
        // Repeated close is idempotent.
        assertEquals(AiReaderState.CLOSED, registry.deactivate(reader))
        assertEquals(1, reader.closeCount.get())
        assertEquals(0, registry.size())
    }

    @Test
    fun deferredReaderStaysRegisteredUntilTaskFinishesThenClosesAndIsRemoved() {
        val registry = AiReaderRegistry<FakeReader>()
        val reader = FakeReader()
        registry.register(reader)
        assertTrue(registry.beginFrame(reader))
        assertEquals(AiReaderState.DEFERRED, registry.deactivate(reader))
        assertEquals("deferred reader must stay in registry", 1, registry.size())
        assertEquals(AiReaderState.DEFERRED, registry.state(reader))
        assertEquals(listOf(reader), registry.deferredReaders())
        assertEquals(0, reader.closeCount.get())

        assertEquals(AiFrameReaderOutcome.CLOSED, registry.finishFrame(reader))
        assertEquals(1, reader.closeCount.get())
        assertEquals(0, registry.size())
        assertEquals(AiReaderState.CLOSED, registry.state(reader))
        assertTrue(registry.deferredReaders().isEmpty())
        // Duplicate terminal callback returns ALREADY_CLOSED via weak tombstone, no second close.
        assertEquals(AiFrameReaderOutcome.ALREADY_CLOSED, registry.finishFrame(reader))
        assertEquals(1, reader.closeCount.get())
        assertEquals(0, registry.size())
    }

    @Test
    fun multipleReadersAreRemovedByIdentityWithoutTouchingOthers() {
        val registry = AiReaderRegistry<FakeReader>()
        val r1 = FakeReader()
        val r2 = FakeReader()
        val r3 = FakeReader()
        val detach1 = AtomicInteger(0)
        val detach2 = AtomicInteger(0)
        val detach3 = AtomicInteger(0)
        registry.register(r1) { detach1.incrementAndGet() }
        registry.register(r2) { detach2.incrementAndGet() }
        registry.register(r3) { detach3.incrementAndGet() }
        assertEquals(3, registry.size())

        assertTrue(registry.beginFrame(r1))
        assertTrue(registry.beginFrame(r2))
        assertEquals(AiReaderState.DEFERRED, registry.deactivate(r1))
        assertEquals(AiReaderState.DEFERRED, registry.deactivate(r2))
        assertEquals(3, registry.size())

        // Closing r1 removes only r1 by identity; r2 (deferred) and r3 (active) stay registered.
        assertEquals(AiFrameReaderOutcome.CLOSED, registry.finishFrame(r1))
        assertEquals(1, r1.closeCount.get())
        assertEquals(1, detach1.get())
        assertEquals(0, r2.closeCount.get())
        assertEquals(0, r3.closeCount.get())
        assertEquals(2, registry.size())
        assertEquals(AiReaderState.CLOSED, registry.state(r1))
        assertEquals(AiReaderState.DEFERRED, registry.state(r2))
        assertEquals(AiReaderState.ACTIVE, registry.state(r3))

        // Idle deactivate of r3 closes/removes r3 without affecting r2.
        assertEquals(AiReaderState.CLOSED, registry.deactivate(r3))
        assertEquals(1, r3.closeCount.get())
        assertEquals(1, detach3.get())
        assertEquals(1, registry.size())
        assertEquals(listOf(r2), registry.deferredReaders())
        assertEquals(0, r2.closeCount.get())

        assertEquals(AiFrameReaderOutcome.CLOSED, registry.finishFrame(r2))
        assertEquals(1, r2.closeCount.get())
        assertEquals(1, detach2.get())
        assertEquals(0, registry.size())
        assertEquals(1, detach1.get())
    }

    @Test
    fun closeAllDeferredRemovesOnlyIdleDeferredAndKeepsBusyDeferred() {
        val registry = AiReaderRegistry<FakeReader>()
        val idle = FakeReader()
        val busy = FakeReader()
        registry.register(idle)
        registry.register(busy)
        assertEquals(AiReaderState.CLOSED, registry.deactivate(idle))
        assertTrue(registry.beginFrame(busy))
        assertEquals(AiReaderState.DEFERRED, registry.deactivate(busy))
        assertEquals(1, registry.size())

        assertEquals(0, registry.closeAllDeferred())
        assertEquals(0, busy.closeCount.get())
        assertEquals(1, registry.size())

        // Release the busy frame's lease: reader closes and leaves the registry.
        assertEquals(AiFrameReaderOutcome.CLOSED, registry.finishFrame(busy))
        assertEquals(1, busy.closeCount.get())
        assertEquals(0, registry.size())
        assertEquals(0, registry.closeAllDeferred())
        assertEquals(1, busy.closeCount.get())
    }

    @Test
    fun repeatedCloseIsIdempotentAcrossAllClosePaths() {
        val registry = AiReaderRegistry<FakeReader>()
        val reader = FakeReader()
        registry.register(reader)
        assertTrue(registry.beginFrame(reader))
        assertEquals(AiReaderState.DEFERRED, registry.deactivate(reader))
        assertEquals(AiReaderState.DEFERRED, registry.deactivate(reader))
        assertEquals(0, registry.closeAllDeferred())
        assertEquals(1, registry.size())
        assertEquals(AiFrameReaderOutcome.CLOSED, registry.finishFrame(reader))
        assertEquals(1, reader.closeCount.get())
        assertEquals(AiFrameReaderOutcome.ALREADY_CLOSED, registry.finishFrame(reader))
        assertEquals(AiReaderState.CLOSED, registry.deactivate(reader))
        assertEquals(0, registry.closeAll())
        assertEquals(1, reader.closeCount.get())
        assertEquals(0, registry.size())
    }

    @Test
    fun manyConsecutiveSessionRebuildsDoNotAccumulateClosedReaderEntries() {
        val registry = AiReaderRegistry<FakeReader>()
        val readers = mutableListOf<FakeReader>()
        repeat(200) {
            val reader = FakeReader()
            readers.add(reader)
            registry.register(reader)
            assertTrue(registry.beginFrame(reader))
            assertEquals(AiReaderState.DEFERRED, registry.deactivate(reader))
            assertEquals(AiReaderState.DEFERRED, registry.state(reader))
            assertEquals(AiFrameReaderOutcome.CLOSED, registry.finishFrame(reader))
            assertEquals(1, reader.closeCount.get())
            assertEquals("live lease must not accumulate", 0, registry.size())
        }
        repeat(200) {
            val reader = FakeReader()
            readers.add(reader)
            registry.register(reader)
            assertEquals(AiReaderState.CLOSED, registry.deactivate(reader))
            assertEquals(1, reader.closeCount.get())
            assertEquals(0, registry.size())
        }
        assertEquals(0, registry.size())
        assertTrue(registry.deferredReaders().isEmpty())
        // Every reader was closed exactly once and no closed reader remains open.
        assertTrue(readers.all { it.closeCount.get() == 1 })
    }
}
