package com.lingmou.aicamera.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

/**
 * F-P4-08: AI analysis computation must run on a dedicated serial background executor, never the
 * main thread; UI delivery stays on the main executor; generation gating and executor lifecycle
 * are covered without Android.
 */
class AiAnalysisDispatcherTest {
    private fun singleThread(name: String): ExecutorService =
        Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, name).apply { isDaemon = true }
        }

    private fun awaitShutdown(executor: ExecutorService) {
        executor.shutdownNow()
        executor.awaitTermination(2, TimeUnit.SECONDS)
    }

    private fun sampleFrame(): FrameAnalysis = FrameAnalysis(
        scene = SceneState(SceneCategory.LANDSCAPE, 0.9f, SceneStatus.STABLE),
        light = LightAnalysis(
            LightMetrics(
                mean = 120f, median = 120f, contrast = 40f, stdDev = 30f,
                darkFraction = 0.1f, highlightFraction = 0.05f,
                topMean = 120f, bottomMean = 120f, leftMean = 120f, rightMean = 120f,
                centerMean = 120f, edgeMean = 120f, faceMean = null, backgroundMean = null,
            ),
            emptyList(),
        ),
        composition = null,
        saliency = null,
        horizon = HorizonEstimate(0f, 0f, false),
        horizonAdvice = null,
        faces = emptyList(),
    )

    @Test
    fun analysisRunsOnBackgroundThreadAndUiCallbackRunsOnMainExecutor() {
        val compute = singleThread("test-ai-analysis")
        val main = singleThread("test-main")
        val generation = AtomicLong(1L)
        val dispatcher = AiAnalysisDispatcher(compute, main, { it == generation.get() })
        try {
            val done = CountDownLatch(1)
            val computeThread = AtomicReference<String>()
            val uiThread = AtomicReference<String>()
            val delivered = AtomicReference<FrameAnalysis>()
            assertTrue(
                dispatcher.submit(
                    generation = 1L,
                    compute = {
                        computeThread.set(Thread.currentThread().name)
                        sampleFrame()
                    },
                    onUi = {
                        uiThread.set(Thread.currentThread().name)
                        delivered.set(it)
                        done.countDown()
                    },
                ),
            )
            assertTrue(done.await(2, TimeUnit.SECONDS))
            assertEquals("test-ai-analysis", computeThread.get())
            assertEquals("test-main", uiThread.get())
            assertNotNull(delivered.get())
        } finally {
            dispatcher.close()
            awaitShutdown(main)
        }
    }

    @Test
    fun multipleFramesAreComputedAndDeliveredInSubmissionOrder() {
        val compute = singleThread("test-ai-analysis-order")
        val main = singleThread("test-main-order")
        val dispatcher = AiAnalysisDispatcher(compute, main, { true })
        try {
            val computeOrder = Collections.synchronizedList(mutableListOf<Int>())
            val uiOrder = Collections.synchronizedList(mutableListOf<Int>())
            val done = CountDownLatch(5)
            for (index in 0 until 5) {
                val frameIndex = index
                assertTrue(
                    dispatcher.submit(
                        generation = 1L,
                        compute = {
                            computeOrder.add(frameIndex)
                            sampleFrame()
                        },
                        onUi = {
                            uiOrder.add(frameIndex)
                            done.countDown()
                        },
                    ),
                )
            }
            assertTrue(done.await(3, TimeUnit.SECONDS))
            assertEquals(listOf(0, 1, 2, 3, 4), computeOrder.toList())
            assertEquals(listOf(0, 1, 2, 3, 4), uiOrder.toList())
        } finally {
            dispatcher.close()
            awaitShutdown(main)
        }
    }

    @Test
    fun staleGenerationResultIsDroppedBeforeAndAfterCompute() {
        val compute = singleThread("test-ai-analysis-stale")
        val main = singleThread("test-main-stale")
        val generation = AtomicLong(1L)
        val dispatcher = AiAnalysisDispatcher(compute, main, { it == generation.get() })
        try {
            val startedOld = CountDownLatch(1)
            val releaseOld = CountDownLatch(1)
            val newDelivered = CountDownLatch(1)
            val delivered = Collections.synchronizedList(mutableListOf<String>())
            assertTrue(
                dispatcher.submit(
                    generation = 1L,
                    compute = {
                        startedOld.countDown()
                        releaseOld.await(2, TimeUnit.SECONDS)
                        sampleFrame()
                    },
                    onUi = { delivered.add("old") },
                ),
            )
            assertTrue(startedOld.await(2, TimeUnit.SECONDS))
            generation.set(2L)
            // Stale generation at submission time is rejected immediately.
            assertFalse(dispatcher.submit(1L, { sampleFrame() }, { delivered.add("stale") }))
            assertTrue(
                dispatcher.submit(
                    generation = 2L,
                    compute = { sampleFrame() },
                    onUi = {
                        delivered.add("new")
                        newDelivered.countDown()
                    },
                ),
            )
            releaseOld.countDown()
            assertTrue(newDelivered.await(2, TimeUnit.SECONDS))
            // Allow the old compute task to finish and attempt delivery.
            compute.submit { }.get(2, TimeUnit.SECONDS)
            assertEquals(listOf("new"), delivered.toList())
        } finally {
            dispatcher.close()
            awaitShutdown(main)
        }
    }

    @Test
    fun sessionRebuildOldGenerationCallbackCannotPolluteNewSession() {
        val compute = singleThread("test-ai-analysis-rebuild")
        val main = singleThread("test-main-rebuild")
        val generation = AtomicLong(10L)
        val dispatcher = AiAnalysisDispatcher(compute, main, { it == generation.get() })
        try {
            val oldStarted = CountDownLatch(1)
            val releaseOld = CountDownLatch(1)
            val newDone = CountDownLatch(1)
            val delivered = Collections.synchronizedList(mutableListOf<String>())
            assertTrue(
                dispatcher.submit(
                    generation = 10L,
                    compute = {
                        oldStarted.countDown()
                        releaseOld.await(2, TimeUnit.SECONDS)
                        sampleFrame()
                    },
                    onUi = { delivered.add("session-10") },
                ),
            )
            assertTrue(oldStarted.await(2, TimeUnit.SECONDS))
            // Session rebuild bumps generation before the old computation finishes.
            generation.set(11L)
            assertTrue(
                dispatcher.submit(
                    generation = 11L,
                    compute = { sampleFrame() },
                    onUi = {
                        delivered.add("session-11")
                        newDone.countDown()
                    },
                ),
            )
            releaseOld.countDown()
            assertTrue(newDone.await(2, TimeUnit.SECONDS))
            compute.submit { }.get(2, TimeUnit.SECONDS)
            assertEquals(listOf("session-11"), delivered.toList())
        } finally {
            dispatcher.close()
            awaitShutdown(main)
        }
    }

    @Test
    fun closedDispatcherRejectsNewSubmissions() {
        val compute = singleThread("test-ai-analysis-closed")
        val main = singleThread("test-main-closed")
        val dispatcher = AiAnalysisDispatcher(compute, main, { true })
        val uiCalls = AtomicInteger(0)
        try {
            dispatcher.close()
            assertTrue(dispatcher.isClosed)
            assertFalse(
                dispatcher.submit(
                    generation = 1L,
                    compute = { sampleFrame() },
                    onUi = { uiCalls.incrementAndGet() },
                ),
            )
            assertTrue(compute.isTerminated || compute.awaitTermination(2, TimeUnit.SECONDS))
            assertEquals(0, uiCalls.get())
        } finally {
            awaitShutdown(main)
        }
    }

    @Test
    fun inFlightComputationFinishesSafelyDuringCloseWithoutUiDelivery() {
        val compute = singleThread("test-ai-analysis-inflight")
        val main = singleThread("test-main-inflight")
        val dispatcher = AiAnalysisDispatcher(compute, main, { true })
        try {
            val started = CountDownLatch(1)
            val release = CountDownLatch(1)
            val computeFinished = CountDownLatch(1)
            val uiCalls = AtomicInteger(0)
            assertTrue(
                dispatcher.submit(
                    generation = 1L,
                    compute = {
                        started.countDown()
                        release.await(2, TimeUnit.SECONDS)
                        computeFinished.countDown()
                        sampleFrame()
                    },
                    onUi = { uiCalls.incrementAndGet() },
                ),
            )
            assertTrue(started.await(2, TimeUnit.SECONDS))
            dispatcher.close()
            assertFalse(dispatcher.submit(1L, { sampleFrame() }, { uiCalls.incrementAndGet() }))
            release.countDown()
            assertTrue(computeFinished.await(2, TimeUnit.SECONDS))
            assertTrue(compute.awaitTermination(2, TimeUnit.SECONDS))
            assertNull(main.submit { }.get(2, TimeUnit.SECONDS))
            // The completed computation notices the closed dispatcher and delivers no UI update.
            assertEquals(0, uiCalls.get())
        } finally {
            awaitShutdown(main)
        }
    }

    @Test
    fun backgroundComputationExceptionIsContainedAndNextFrameStillRuns() {
        val compute = singleThread("test-ai-analysis-error")
        val main = singleThread("test-main-error")
        val errorSeen = AtomicReference<Throwable>()
        val errorThread = AtomicReference<String>()
        val errorLatch = CountDownLatch(1)
        val dispatcher = AiAnalysisDispatcher(
            compute,
            main,
            { true },
            onError = {
                errorSeen.set(it)
                errorThread.set(Thread.currentThread().name)
                errorLatch.countDown()
            },
        )
        try {
            val nextDone = CountDownLatch(1)
            val nextDelivered = AtomicInteger(0)
            assertTrue(
                dispatcher.submit(
                    generation = 1L,
                    compute = { throw IllegalStateException("analysis failed") },
                    onUi = { },
                ),
            )
            assertTrue(errorLatch.await(2, TimeUnit.SECONDS))
            assertTrue(errorSeen.get() is IllegalStateException)
            assertEquals("test-main-error", errorThread.get())
            assertTrue(
                dispatcher.submit(
                    generation = 1L,
                    compute = { sampleFrame() },
                    onUi = {
                        nextDelivered.incrementAndGet()
                        nextDone.countDown()
                    },
                ),
            )
            assertTrue(nextDone.await(2, TimeUnit.SECONDS))
            assertEquals(1, nextDelivered.get())
        } finally {
            dispatcher.close()
            awaitShutdown(main)
        }
    }

    @Test
    fun uiCallbackExceptionIsContainedAndDoesNotBreakSubsequentFrames() {
        val compute = singleThread("test-ai-analysis-uierror")
        val main = singleThread("test-main-uierror")
        val errorSeen = AtomicReference<Throwable>()
        val dispatcher = AiAnalysisDispatcher(
            compute,
            main,
            { true },
            onError = { errorSeen.set(it) },
        )
        try {
            val firstUiDone = CountDownLatch(1)
            val secondUiDone = CountDownLatch(1)
            assertTrue(
                dispatcher.submit(
                    generation = 1L,
                    compute = { sampleFrame() },
                    onUi = {
                        firstUiDone.countDown()
                        throw IllegalStateException("ui failure")
                    },
                ),
            )
            assertTrue(firstUiDone.await(2, TimeUnit.SECONDS))
            assertTrue(
                dispatcher.submit(
                    generation = 1L,
                    compute = { sampleFrame() },
                    onUi = { secondUiDone.countDown() },
                ),
            )
            assertTrue(secondUiDone.await(2, TimeUnit.SECONDS))
            main.submit { }.get(2, TimeUnit.SECONDS)
            assertTrue(errorSeen.get() is IllegalStateException)
        } finally {
            dispatcher.close()
            awaitShutdown(main)
        }
    }
}
