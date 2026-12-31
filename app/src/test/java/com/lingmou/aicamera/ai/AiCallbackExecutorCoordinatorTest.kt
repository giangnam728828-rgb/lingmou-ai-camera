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
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/** F-P4-09: callback-executor lease/shutdown lifecycle, independent of Android. */
class AiCallbackExecutorCoordinatorTest {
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

    private class Harness {
        val errors: MutableList<Throwable> = Collections.synchronizedList(mutableListOf())
        val tracking = TrackingExecutorService(
            Executors.newSingleThreadExecutor { runnable ->
                Thread(runnable, "test-ai-callback").apply { isDaemon = true }
            },
        )
        val coordinator = AiCallbackExecutorCoordinator(tracking) { errors.add(it) }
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
    fun idleShutdownClosesExecutorImmediatelyAndRepeatedCallsAreIdempotent() {
        val h = Harness()
        assertFalse(h.coordinator.isShutdownRequested())
        assertEquals(0, h.coordinator.activeTaskCount())
        assertFalse(h.coordinator.isTerminated())

        h.coordinator.requestShutdown()
        assertTrue(h.coordinator.isShutdownRequested())
        assertTrue("idle executor should terminate without waiting", awaitCondition { h.coordinator.isTerminated() })
        assertEquals(1, h.tracking.shutdownCalls.get())
        assertEquals(0, h.coordinator.activeTaskCount())

        h.coordinator.requestShutdown()
        h.coordinator.close()
        assertEquals(1, h.tracking.shutdownCalls.get())
        assertTrue(h.coordinator.isTerminated())
    }

    @Test
    fun activeLeaseKeepsExecutorAliveUntilReleased() {
        val h = Harness()
        val lease = h.coordinator.tryAcquireTaskLease()
        assertTrue(lease != null)
        assertEquals(1, h.coordinator.activeTaskCount())

        h.coordinator.requestShutdown()
        assertTrue(h.coordinator.isShutdownRequested())
        assertFalse("executor must stay alive while a lease is active", h.coordinator.isTerminated())
        assertEquals(0, h.tracking.shutdownCalls.get())

        // Callbacks for the leased task remain executable after shutdown request.
        val ran = CountDownLatch(1)
        h.coordinator.execute { ran.countDown() }
        assertTrue(ran.await(2, TimeUnit.SECONDS))
        assertFalse(h.coordinator.isTerminated())

        lease!!.release()
        assertTrue(awaitCondition { h.coordinator.isTerminated() })
        assertEquals(0, h.coordinator.activeTaskCount())
        assertEquals(1, h.tracking.shutdownCalls.get())
    }

    @Test
    fun multipleLeasesWaitForAllTasksBeforeShutdown() {
        val h = Harness()
        val l1 = h.coordinator.tryAcquireTaskLease()!!
        val l2 = h.coordinator.tryAcquireTaskLease()!!
        val l3 = h.coordinator.tryAcquireTaskLease()!!
        assertEquals(3, h.coordinator.activeTaskCount())

        h.coordinator.requestShutdown()
        l1.release()
        l2.release()
        assertFalse(h.coordinator.isTerminated())
        assertEquals(1, h.coordinator.activeTaskCount())

        val ran = CountDownLatch(1)
        h.coordinator.execute { ran.countDown() }
        assertTrue(ran.await(2, TimeUnit.SECONDS))

        l3.release()
        assertTrue(awaitCondition { h.coordinator.isTerminated() })
        assertEquals(0, h.coordinator.activeTaskCount())
        assertEquals(1, h.tracking.shutdownCalls.get())
    }

    @Test
    fun shutdownRejectsNewLeasesAndExecutorRejectsOnlyAfterRealShutdown() {
        val h = Harness()
        val lease = h.coordinator.tryAcquireTaskLease()!!
        h.coordinator.requestShutdown()
        assertNull("new leases must be rejected immediately on shutdown request", h.coordinator.tryAcquireTaskLease())
        assertNull(h.coordinator.tryAcquireTaskLease())

        // Still accepts callbacks while the existing lease keeps the executor alive.
        val ran = CountDownLatch(1)
        h.coordinator.execute { ran.countDown() }
        assertTrue(ran.await(2, TimeUnit.SECONDS))

        lease.release()
        assertTrue(awaitCondition { h.coordinator.isTerminated() })
        assertNull(h.coordinator.tryAcquireTaskLease())
        var rejected = false
        try {
            h.coordinator.execute { }
        } catch (_: RejectedExecutionException) {
            rejected = true
        }
        assertTrue("execute must reject after the executor has shut down", rejected)
    }

    @Test
    fun concurrentAcquireReleaseAndShutdownHaveNoRacesOrLeak() {
        val h = Harness()
        val workers = 8
        val iterations = 200
        val start = CountDownLatch(1)
        val firstAcquired = CountDownLatch(1)
        val acquired = AtomicInteger(0)
        val released = AtomicInteger(0)
        val failures = Collections.synchronizedList(mutableListOf<Throwable>())

        val threads = (0 until workers).map {
            Thread {
                try {
                    start.await()
                    repeat(iterations) {
                        val lease = h.coordinator.tryAcquireTaskLease()
                        if (lease != null) {
                            acquired.incrementAndGet()
                            firstAcquired.countDown()
                            Thread.yield()
                            lease.release()
                            released.incrementAndGet()
                        }
                    }
                } catch (t: Throwable) {
                    failures.add(t)
                }
            }
        }
        threads.forEach { it.start() }
        start.countDown()
        assertTrue(firstAcquired.await(2, TimeUnit.SECONDS))
        val closer = Thread { h.coordinator.requestShutdown() }
        closer.start()
        threads.forEach { it.join(5_000) }
        closer.join(5_000)

        assertTrue(awaitCondition { h.coordinator.isTerminated() })
        assertTrue(failures.isEmpty())
        assertEquals(0, h.coordinator.activeTaskCount())
        assertEquals(acquired.get(), released.get())
        assertEquals(1, h.tracking.shutdownCalls.get())
        assertTrue(h.coordinator.isShutdownRequested())
        assertNull(h.coordinator.tryAcquireTaskLease())
    }

    @Test
    fun shutdownRequestInsideCallbackCompletesRemainingCallbacksAndReleasesOnce() {
        val h = Harness()
        val lease = h.coordinator.tryAcquireTaskLease()!!
        val shutdownInsideCallback = CountDownLatch(1)
        h.coordinator.execute {
            h.coordinator.requestShutdown()
            shutdownInsideCallback.countDown()
        }
        assertTrue(shutdownInsideCallback.await(2, TimeUnit.SECONDS))
        assertTrue(h.coordinator.isShutdownRequested())
        assertFalse(h.coordinator.isTerminated())
        assertEquals(0, h.tracking.shutdownCalls.get())

        val nextCallback = CountDownLatch(1)
        h.coordinator.execute { nextCallback.countDown() }
        assertTrue(nextCallback.await(2, TimeUnit.SECONDS))

        h.coordinator.releaseTaskLease(lease)
        h.coordinator.releaseTaskLease(lease)
        lease.release()
        assertTrue(awaitCondition { h.coordinator.isTerminated() })
        assertEquals(1, h.tracking.shutdownCalls.get())
        assertEquals(0, h.coordinator.activeTaskCount())
    }

    @Test
    fun repeatedShutdownAndLeaseReleasesShutDownExactlyOnce() {
        val h = Harness()
        val l1 = h.coordinator.tryAcquireTaskLease()!!
        val l2 = h.coordinator.tryAcquireTaskLease()!!
        h.coordinator.requestShutdown()
        h.coordinator.requestShutdown()
        h.coordinator.close()
        l1.release()
        l1.release()
        h.coordinator.releaseTaskLease(l1)
        assertFalse(h.coordinator.isTerminated())
        l2.release()
        l2.release()
        h.coordinator.releaseTaskLease(l2)
        assertTrue(awaitCondition { h.coordinator.isTerminated() })
        assertEquals(1, h.tracking.shutdownCalls.get())
        assertEquals(0, h.coordinator.activeTaskCount())
    }

    @Test
    fun callbackExceptionIsReportedAndLaterCallbacksStillRun() {
        val h = Harness()
        val lease = h.coordinator.tryAcquireTaskLease()!!
        h.coordinator.execute { throw IllegalStateException("callback failed") }
        val after = CountDownLatch(1)
        val ran = AtomicInteger(0)
        h.coordinator.execute {
            ran.incrementAndGet()
            after.countDown()
        }
        assertTrue(after.await(2, TimeUnit.SECONDS))
        assertEquals(1, ran.get())
        assertTrue(h.errors.isNotEmpty())
        assertTrue(h.errors.first() is IllegalStateException)
        lease.release()
        h.coordinator.requestShutdown()
        assertTrue(awaitCondition { h.coordinator.isTerminated() })
    }

    @Test
    fun shutdownRequestIsNonBlockingWhileTaskIsActive() {
        val h = Harness()
        val lease = h.coordinator.tryAcquireTaskLease()!!
        val start = System.nanoTime()
        h.coordinator.requestShutdown()
        val elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start)
        assertTrue("requestShutdown must not wait for active tasks (elapsed=${elapsedMs}ms)", elapsedMs < 500)
        assertFalse(h.coordinator.isTerminated())
        lease.release()
        assertTrue(awaitCondition { h.coordinator.isTerminated() })
    }

    @Test
    fun concurrentTaskCompletionsAndShutdownStress() {
        repeat(20) { round ->
            val h = Harness()
            val taskCount = 8
            val leases = (0 until taskCount).map { h.coordinator.tryAcquireTaskLease()!! }
            val start = CountDownLatch(1)
            val completed = AtomicInteger(0)
            leases.forEach { lease ->
                h.coordinator.execute {
                    try {
                        start.await(2, TimeUnit.SECONDS)
                        completed.incrementAndGet()
                    } finally {
                        lease.release()
                    }
                }
            }
            val shutdownThread = Thread {
                try {
                    start.countDown()
                    h.coordinator.requestShutdown()
                } catch (t: Throwable) {
                    h.errors.add(t)
                }
            }
            shutdownThread.start()
            shutdownThread.join(5_000)

            assertTrue("round $round did not terminate", awaitCondition { h.coordinator.isTerminated() })
            assertEquals(taskCount, completed.get())
            assertEquals(0, h.coordinator.activeTaskCount())
            assertEquals(1, h.tracking.shutdownCalls.get())
            assertTrue("round $round errors: ${h.errors}", h.errors.isEmpty())
        }
    }
}
