package com.lingmou.aicamera.ai

import java.util.concurrent.Executor
import java.util.concurrent.ExecutorService
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Serial background dispatcher for AI frame analysis (luma/light/saliency/composition/horizon).
 *
 * Computation runs on the caller-provided compute executor (a dedicated single-thread background
 * executor in production, never the Android main thread or CameraThread). The finished result is
 * delivered through [uiExecutor] (the main thread in production); callers still re-check their own
 * camera-thread state before mutating UI state. Ordering is preserved by the serial compute
 * executor; generation checks at submission, before compute and before UI delivery drop stale
 * results after session rebuilds or AI toggles.
 *
 * Errors thrown by [compute] or [onUi] are caught and reported through [onError] (never crash the
 * camera thread or main thread). [close] stops accepting new work and calls [ExecutorService.shutdown]
 * so already-running computations finish safely without delivering UI updates.
 */
class AiAnalysisDispatcher(
    private val computeExecutor: ExecutorService,
    private val uiExecutor: Executor,
    private val isCurrentGeneration: (Long) -> Boolean,
    private val onError: (Throwable) -> Unit = {},
) : AutoCloseable {
    private val closed = AtomicBoolean(false)

    val isClosed: Boolean get() = closed.get()

    /**
     * Submits one analysis computation. Returns false when the dispatcher is closed, the generation
     * is already stale, or the compute executor rejected the task (e.g. shutting down). A rejected
     * or stale submission is a safe drop; it never throws into the camera/AI callback thread.
     */
    fun submit(
        generation: Long,
        compute: () -> FrameAnalysis,
        onUi: (FrameAnalysis) -> Unit,
    ): Boolean {
        if (closed.get() || !isCurrentGeneration(generation)) return false
        return try {
            computeExecutor.execute {
                if (closed.get() || !isCurrentGeneration(generation)) return@execute
                val result = try {
                    compute()
                } catch (t: Throwable) {
                    deliverError(generation, t)
                    return@execute
                }
                if (closed.get() || !isCurrentGeneration(generation)) return@execute
                try {
                    uiExecutor.execute {
                        if (closed.get() || !isCurrentGeneration(generation)) return@execute
                        try {
                            onUi(result)
                        } catch (t: Throwable) {
                            reportError(t)
                        }
                    }
                } catch (_: RejectedExecutionException) {
                    // UI executor is shutting down (activity/engine closed); drop the result safely.
                }
            }
            true
        } catch (_: RejectedExecutionException) {
            false
        }
    }

    private fun deliverError(generation: Long, error: Throwable) {
        try {
            uiExecutor.execute {
                if (!closed.get() && isCurrentGeneration(generation)) reportError(error)
            }
        } catch (_: RejectedExecutionException) {
            // UI executor already closed; background error has been safely contained.
        }
    }

    private fun reportError(error: Throwable) {
        try {
            onError(error)
        } catch (_: Throwable) {
        }
    }

    override fun close() {
        if (closed.compareAndSet(false, true)) {
            computeExecutor.shutdown()
        }
    }
}
