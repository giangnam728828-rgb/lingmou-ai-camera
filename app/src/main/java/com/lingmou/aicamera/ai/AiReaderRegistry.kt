package com.lingmou.aicamera.ai

import java.util.IdentityHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

enum class AiReaderState { ACTIVE, DEFERRED, CLOSED }

enum class AiFrameReaderOutcome { KEEP_OPEN, CLOSED, ALREADY_CLOSED, UNKNOWN_KEEP_OPEN }

/**
 * Ownership registry for AI ImageReaders.
 *
 * A reader is ACTIVE while its session is current. When the session is rebuilt/closed but an ML Kit
 * chain still owns an acquired Image, the reader becomes DEFERRED: it remains open until the last
 * associated frame reaches its real terminal state. Normal frame completion on an ACTIVE reader
 * never closes it. Readers are matched by object identity, and each reader is closed at most once.
 *
 * State transitions and close calls should run on the camera serial thread; [finishFrame] is safe
 * to call from the AI thread as a fallback after engine shutdown, but still closes exactly once.
 */
class AiReaderRegistry<T : AutoCloseable> {
    private val leases = IdentityHashMap<T, AiReaderLease<T>>()

    @Synchronized
    fun register(reader: T, detach: (() -> Unit)? = null): AiReaderLease<T> {
        val existing = leases[reader]
        if (existing != null && existing.state != AiReaderState.CLOSED) return existing
        val lease = AiReaderLease(reader, detach)
        leases[reader] = lease
        return lease
    }

    @Synchronized
    fun beginFrame(reader: T): Boolean {
        val lease = leases[reader] ?: return false
        return lease.retain()
    }

    /**
     * Called when one frame's underlying task reached terminal state. Keeps an ACTIVE reader open,
     * closes a DEFERRED reader exactly once, and never closes an unknown/new reader.
     */
    @Synchronized
    fun finishFrame(reader: T): AiFrameReaderOutcome {
        val lease = leases[reader] ?: return AiFrameReaderOutcome.UNKNOWN_KEEP_OPEN
        return when (lease.release()) {
            AiFrameReaderOutcome.KEEP_OPEN -> AiFrameReaderOutcome.KEEP_OPEN
            AiFrameReaderOutcome.CLOSED -> {
                lease.closeOnce()
                AiFrameReaderOutcome.CLOSED
            }
            else -> lease.stateOutcome()
        }
    }

    /**
     * Called on the camera thread when the reader's session is rebuilt/closed. If frames are still
     * in flight the reader is deferred; otherwise it is closed immediately.
     */
    @Synchronized
    fun deactivate(reader: T): AiReaderState {
        val lease = leases[reader] ?: return AiReaderState.CLOSED
        if (lease.state == AiReaderState.CLOSED) return AiReaderState.CLOSED
        return if (lease.inFlightCount.get() > 0) {
            lease.state = AiReaderState.DEFERRED
            AiReaderState.DEFERRED
        } else {
            lease.closeOnce()
            AiReaderState.CLOSED
        }
    }

    @Synchronized
    fun state(reader: T): AiReaderState? = leases[reader]?.state

    @Synchronized
    fun deferredReaders(): List<T> = leases.entries
        .filter { it.value.state == AiReaderState.DEFERRED }
        .map { it.key }

    @Synchronized
    fun closeAllDeferred(): Int {
        var closed = 0
        leases.values.forEach { lease ->
            if (lease.state == AiReaderState.DEFERRED && lease.inFlightCount.get() == 0) {
                lease.closeOnce()
                closed++
            } else if (lease.state == AiReaderState.DEFERRED) {
                // In-flight frames still own this reader; leave it to finishFrame.
            }
        }
        return closed
    }

    @Synchronized
    fun closeAll(): Int {
        var closed = 0
        leases.values.forEach { lease ->
            if (lease.state != AiReaderState.CLOSED && lease.inFlightCount.get() == 0) {
                lease.closeOnce()
                closed++
            }
        }
        return closed
    }

    @Synchronized
    fun size(): Int = leases.size
}

class AiReaderLease<T : AutoCloseable>(
    val reader: T,
    private val detach: (() -> Unit)? = null,
) {
    @Volatile
    var state: AiReaderState = AiReaderState.ACTIVE
        internal set

    internal val inFlightCount = AtomicInteger(0)
    private val closed = AtomicBoolean(false)

    internal fun retain(): Boolean {
        if (state != AiReaderState.ACTIVE) return false
        inFlightCount.incrementAndGet()
        return true
    }

    internal fun release(): AiFrameReaderOutcome {
        val remaining = inFlightCount.updateAndGet { current -> (current - 1).coerceAtLeast(0) }
        return when {
            state == AiReaderState.CLOSED -> AiFrameReaderOutcome.ALREADY_CLOSED
            state == AiReaderState.DEFERRED && remaining == 0 -> AiFrameReaderOutcome.CLOSED
            else -> AiFrameReaderOutcome.KEEP_OPEN
        }
    }

    fun closeOnce() {
        if (closed.compareAndSet(false, true)) {
            try {
                detach?.invoke()
            } catch (_: Throwable) {
            }
            try {
                reader.close()
            } catch (_: Throwable) {
            }
            state = AiReaderState.CLOSED
        }
    }

    fun stateOutcome(): AiFrameReaderOutcome = when (state) {
        AiReaderState.ACTIVE -> AiFrameReaderOutcome.KEEP_OPEN
        AiReaderState.DEFERRED -> AiFrameReaderOutcome.CLOSED
        AiReaderState.CLOSED -> AiFrameReaderOutcome.ALREADY_CLOSED
    }
}
