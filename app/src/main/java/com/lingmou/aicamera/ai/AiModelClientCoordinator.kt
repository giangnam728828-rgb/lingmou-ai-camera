package com.lingmou.aicamera.ai

import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * Coordinates bundled ML Kit client lifetime with asynchronous Task chains.
 *
 * A frame chain acquires one use lease before the label Task starts and releases it only when the
 * final Task reaches success/failure/cancellation. `requestClose()` marks the coordinator closed;
 * the actual client close happens immediately when idle, otherwise after the last lease release.
 * New analysis frames are rejected once close has been requested. Duplicate close requests close
 * the underlying client exactly once. This never blocks the camera thread.
 */
class AiModelClientCoordinator(
    private val closeClient: () -> Unit,
) {
    private val activeUses = AtomicInteger(0)
    private val closeRequested = AtomicBoolean(false)
    private val closed = AtomicBoolean(false)

    val isAcceptingNewUses: Boolean
        get() = !closeRequested.get() && !closed.get()

    fun activeUses(): Int = activeUses.get()

    fun isCloseRequested(): Boolean = closeRequested.get()

    fun isClosed(): Boolean = closed.get()

    fun tryBeginUse(): Boolean {
        if (!isAcceptingNewUses) return false
        activeUses.incrementAndGet()
        if (!isAcceptingNewUses) {
            // A close request raced with this acquisition; undo and reject.
            endUse()
            return false
        }
        return true
    }

    fun endUse() {
        activeUses.updateAndGet { current -> (current - 1).coerceAtLeast(0) }
        maybeClose()
    }

    fun requestClose(): Boolean {
        val first = closeRequested.compareAndSet(false, true)
        maybeClose()
        return first
    }

    private fun maybeClose() {
        if (closeRequested.get() && activeUses.get() == 0 && closed.compareAndSet(false, true)) {
            try {
                closeClient()
            } catch (_: Throwable) {
            }
        }
    }
}
