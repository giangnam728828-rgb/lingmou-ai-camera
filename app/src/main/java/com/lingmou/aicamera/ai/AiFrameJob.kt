package com.lingmou.aicamera.ai

import java.util.concurrent.atomic.AtomicBoolean

/**
 * Owns exactly-once release of one AI frame: closes its resource (media.Image) once and releases
 * its [FramePermit] once, on success, failure, cancellation, stale generation, watchdog expiry,
 * executor rejection or engine close. Callbacks decide UI updates; lifecycle release is always
 * performed even when the result is expired or a watchdog already invalidated it.
 */
class AiFrameJob(
    private val resource: AutoCloseable,
    private val permit: FramePermit,
    private val gate: AiFrameGate,
    private val releaseAction: (() -> Unit)? = null,
) {
    private val closed = AtomicBoolean(false)
    private val finished = AtomicBoolean(false)

    fun closeOnce() {
        if (closed.compareAndSet(false, true)) {
            AiResourceGuard.use(resource) { }
        }
    }

    /**
     * Atomically finishes the job exactly once: closes the resource and releases the permit.
     * Returns false when the job was already finished (duplicate callbacks, watchdog race).
     */
    fun finish(success: Boolean, error: Throwable?, expired: Boolean): Boolean {
        if (!finished.compareAndSet(false, true)) return false
        closeOnce()
        gate.complete(permit)
        releaseAction?.invoke()
        return true
    }

    fun isFinished(): Boolean = finished.get()
}
