package com.lingmou.aicamera.camera

import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class ResourceRaceGuardTest {
    private class FakeResource {
        val closeCount = AtomicInteger(0)
        fun close() {
            closeCount.incrementAndGet()
        }
    }

    @Test
    fun timeoutThenLateCallbackClosesResourceExactlyOnce() {
        val guard = ResourceRaceGuard<FakeResource>()
        // Timeout happens before the callback arrives.
        assertNull(guard.abandon())
        val late = FakeResource()
        val closeNow = guard.deliver(late)
        assertTrue(closeNow)
        late.close()
        assertEquals(1, late.closeCount.get())
        assertTrue(guard.isAbandoned())
        assertNull(guard.claim())
    }

    @Test
    fun callbackThenTimeoutTransfersOwnershipToWaiter() {
        val guard = ResourceRaceGuard<FakeResource>()
        val resource = FakeResource()
        val accepted = AtomicInteger(0)
        assertFalse(guard.deliver(resource) { accepted.incrementAndGet() })
        assertEquals(1, accepted.get())
        val handedOver = guard.abandon()
        assertSame(resource, handedOver)
        handedOver?.close()
        assertEquals(1, resource.closeCount.get())
    }

    @Test
    fun duplicateCallbackDeliveryIsRejected() {
        val guard = ResourceRaceGuard<FakeResource>()
        val first = FakeResource()
        val second = FakeResource()
        assertFalse(guard.deliver(first))
        assertTrue(guard.deliver(second))
        second.close()
        assertSame(first, guard.claim())
        assertEquals(1, second.closeCount.get())
        assertEquals(0, first.closeCount.get())
    }

    @Test
    fun concurrentTimeoutAndCallbackCloseExactlyOnce() {
        repeat(300) {
            val guard = ResourceRaceGuard<FakeResource>()
            val resource = FakeResource()
            val start = CountDownLatch(1)
            val pool = Executors.newFixedThreadPool(2)
            try {
                val callbackThread = pool.submit {
                    start.await(2, TimeUnit.SECONDS)
                    if (guard.deliver(resource)) resource.close()
                }
                val timeoutThread = pool.submit {
                    start.await(2, TimeUnit.SECONDS)
                    guard.abandon()?.close()
                }
                start.countDown()
                callbackThread.get(3, TimeUnit.SECONDS)
                timeoutThread.get(3, TimeUnit.SECONDS)
            } finally {
                pool.shutdownNow()
            }
            assertEquals("resource must be released exactly once", 1, resource.closeCount.get())
        }
    }
}
