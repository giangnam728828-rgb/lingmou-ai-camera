package com.lingmou.aicamera.probe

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

class TimeoutRaceGuardTest {
    private class FakeResource {
        val closeCount = AtomicInteger(0)
        fun close() {
            closeCount.incrementAndGet()
        }
    }

    @Test
    fun deliverBeforeTimeoutThenClaimReturnsResource() {
        val guard = TimeoutRaceGuard<FakeResource>()
        val resource = FakeResource()
        var notified = false
        val closeNow = guard.deliver(resource) { notified = true }
        assertFalse(closeNow)
        assertTrue(notified)
        assertSame(resource, guard.claim())
        // Claiming twice yields nothing; ownership stays with the waiter.
        assertNull(guard.claim())
        resource.close()
        assertEquals(1, resource.closeCount.get())
    }

    @Test
    fun abandonAfterDeliveryReturnsResourceForWaiterToClose() {
        val guard = TimeoutRaceGuard<FakeResource>()
        val resource = FakeResource()
        var notified = false
        assertFalse(guard.deliver(resource) { notified = true })
        val late = guard.abandon()
        assertSame(resource, late)
        assertTrue(notified)
        late?.close()
        assertEquals(1, resource.closeCount.get())
    }

    @Test
    fun lateDeliveryAfterAbandonMustBeClosedByCallback() {
        val guard = TimeoutRaceGuard<FakeResource>()
        assertNull(guard.abandon())
        val late = FakeResource()
        var notified = false
        val closeNow = guard.deliver(late) { notified = true }
        assertTrue("callback must be told to close the late resource", closeNow)
        assertFalse("first-delivery callback must not run after abandonment", notified)
        if (closeNow) late.close()
        assertEquals(1, late.closeCount.get())
    }

    @Test
    fun duplicateDeliveryIsRejectedAndLeftToCallbackToClose() {
        val guard = TimeoutRaceGuard<FakeResource>()
        val first = FakeResource()
        val second = FakeResource()
        assertFalse(guard.deliver(first) {})
        var notified = false
        val closeNow = guard.deliver(second) { notified = true }
        assertTrue(closeNow)
        assertFalse(notified)
        if (closeNow) second.close()
        assertSame(first, guard.claim())
        assertEquals(1, second.closeCount.get())
        assertEquals(0, first.closeCount.get())
    }

    @Test
    fun raceBetweenTimeoutAndCallbackClosesExactlyOnce() {
        repeat(500) {
            val guard = TimeoutRaceGuard<FakeResource>()
            val resource = FakeResource()
            val start = CountDownLatch(1)
            val pool = Executors.newFixedThreadPool(2)
            try {
                val callback = pool.submit {
                    start.await(2, TimeUnit.SECONDS)
                    val closeNow = guard.deliver(resource) {}
                    if (closeNow) resource.close()
                }
                val waiter = pool.submit {
                    start.await(2, TimeUnit.SECONDS)
                    val late = guard.abandon()
                    if (late != null) late.close()
                }
                start.countDown()
                callback.get(2, TimeUnit.SECONDS)
                waiter.get(2, TimeUnit.SECONDS)
            } finally {
                pool.shutdownNow()
            }
            assertEquals("resource must be closed exactly once", 1, resource.closeCount.get())
        }
    }
}
