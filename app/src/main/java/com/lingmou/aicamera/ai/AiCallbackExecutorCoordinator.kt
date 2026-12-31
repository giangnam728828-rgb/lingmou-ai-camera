package com.lingmou.aicamera.ai

import java.util.concurrent.Executor
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Owns the lifecycle of the serial executor used for ML Kit Task callbacks.
 *
 * Why this exists: an ML Kit Task can complete long after the camera engine is closed. If the
 * engine shuts down the callback executor immediately, the Task's success/failure/cancel listener
 * is rejected and the frame never reaches its terminal cleanup (Image, Reader lease, FramePermit,
 * model-client lease). This coordinator decouples "stop accepting new AI work" from "the executor
 * is no longer needed":
 *
 *  - Every Task chain acquires one [TaskLease] before it is launched; the lease is released only
 *    after the Task chain's real terminal callback (including model-use release and resource
 *    cleanup) has finished. Watchdog timeout is NOT a terminal state and never releases a lease.
 *  - [requestShutdown] immediately rejects new leases ([tryAcquireTaskLease] returns null) and is
 *    idempotent. If no lease is active the executor shuts down immediately; otherwise it stays
 *    alive until the last lease is released, then shuts down exactly once.
 *  - [execute] dispatches callbacks for already-admitted tasks. It remains usable while leases are
 *    active even after shutdown was requested, and rejects only once the executor has actually
 *    been shut down. New chains must never be launched through [execute] without a lease; the
 *    engine uses [tryAcquireTaskLease] for admission.
 *  - Callback exceptions are reported through [onCallbackError] (never silently dropped) while
 *    the executor thread remains healthy for remaining callbacks.
 *
 * All lifecycle methods are non-blocking; shutdown never waits for tasks on the calling thread
 * (CameraThread/Main Thread). Tests can inject an [ExecutorService].
 */
class AiCallbackExecutorCoordinator(
    private val executor: ExecutorService = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "lingmou-ai-callback").apply { isDaemon = true }
    },
    private val onCallbackError: (Throwable) -> Unit = { error -> error.printStackTrace() },
) : Executor, AutoCloseable {
    /** One Task chain's right to keep using the callback executor until its real terminal state. */
    inner class TaskLease internal constructor() : AutoCloseable {
        private val released = AtomicBoolean(false)

        val isReleased: Boolean get() = released.get()

        fun release() {
            if (released.compareAndSet(false, true)) {
                releaseLease()
            }
        }

        override fun close() = release()
    }

    private val lock = Any()
    private var activeTasks = 0
    private var shutdownRequested = false
    private var shutdownStarted = false

    fun isShutdownRequested(): Boolean = synchronized(lock) { shutdownRequested }

    fun activeTaskCount(): Int = synchronized(lock) { activeTasks }

    fun isTerminated(): Boolean {
        val started = synchronized(lock) { shutdownStarted }
        return started && executor.isTerminated
    }

    /**
     * Acquires a lease for one new Task chain. Returns null once shutdown has been requested; the
     * caller must then not submit any new AI analysis task.
     */
    fun tryAcquireTaskLease(): TaskLease? = synchronized(lock) {
        if (shutdownRequested || shutdownStarted) return null
        activeTasks++
        TaskLease()
    }

    /** Idempotent lease release (delegates to [TaskLease.release]). */
    fun releaseTaskLease(lease: TaskLease) {
        lease.release()
    }

    /**
     * Requests shutdown. New leases are rejected from this point on; in-flight leases keep the
     * executor alive. When the last lease is released the executor is shut down exactly once.
     * Non-blocking and idempotent.
     */
    fun requestShutdown() {
        synchronized(lock) {
            shutdownRequested = true
            if (activeTasks == 0) startShutdownLocked()
        }
    }

    private fun releaseLease() {
        synchronized(lock) {
            if (activeTasks > 0) activeTasks--
            if (shutdownRequested && activeTasks == 0) startShutdownLocked()
        }
    }

    private fun startShutdownLocked() {
        if (!shutdownStarted) {
            shutdownStarted = true
            executor.shutdown()
        }
    }

    /**
     * Dispatches one callback runnable. While leases are active this remains available after
     * [requestShutdown] so late ML Kit Task terminal callbacks can still execute. Rejects only
     * after the underlying executor has actually been shut down. Callback exceptions are routed to
     * [onCallbackError] so one failing callback does not kill the serial executor.
     */
    override fun execute(command: Runnable) {
        synchronized(lock) {
            if (shutdownStarted) {
                throw RejectedExecutionException("AI callback executor is shut down")
            }
            val guarded = Runnable {
                try {
                    command.run()
                } catch (t: Throwable) {
                    reportCallbackError(t)
                }
            }
            executor.execute(guarded)
        }
    }

    private fun reportCallbackError(error: Throwable) {
        try {
            onCallbackError(error)
        } catch (handlerFailure: Throwable) {
            error.addSuppressed(handlerFailure)
            error.printStackTrace()
        }
    }

    /** Equivalent to [requestShutdown]; never blocks. */
    override fun close() = requestShutdown()
}
