package com.lingmou.aicamera.ai

import java.lang.ref.WeakReference
import java.util.IdentityHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

enum class AiReaderState { ACTIVE, DEFERRED, CLOSED }

enum class AiFrameReaderOutcome { KEEP_OPEN, CLOSED, ALREADY_CLOSED, UNKNOWN_KEEP_OPEN }

/**
 * Ownership registry for AI ImageReaders.
 *
 * A reader is ACTIVE while its session is current. When the session is rebuilt/closed but an ML Kit
 * chain still owns an acquired Image, the reader becomes DEFERRED: it remains registered and open
 * until the last associated frame reaches its real terminal state. Normal frame completion on an
 * ACTIVE reader never closes it. Readers are matched by object identity, and each reader is closed
 * at most once.
 *
 * Once a reader is safely closed (immediately when idle, or after the last deferred frame finishes),
 * it is removed from the identity map so closed readers are never strongly retained. A weak
 * identity tombstone remembers recently closed readers so duplicate terminal callbacks still get
 * [AiFrameReaderOutcome.ALREADY_CLOSED] without pinning the reader in memory.
 *
 * State transitions and close calls should run on the camera serial thread; [finishFrame] is safe
 * to call from the AI thread as a fallback after engine shutdown, but still closes exactly once.
 */
class AiReaderRegistry<T : AutoCloseable> {
    private val leases = IdentityHashMap<T, AiReaderLease<T>>()
    private val closedMarkers = ArrayList<WeakReference<T>>()

    @Synchronized
    fun register(reader: T, detach: (() -> Unit)? = null): AiReaderLease<T> {
        pruneClosedMarkersLocked()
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
     * closes a DEFERRED reader exactly once and removes it from the registry, and never closes an
     * unknown/new reader.
     */
    @Synchronized
    fun finishFrame(reader: T): AiFrameReaderOutcome {
        val lease = leases[reader]
        if (lease == null) {
            return if (isClosedMarker(reader)) {
                AiFrameReaderOutcome.ALREADY_CLOSED
            } else {
                AiFrameReaderOutcome.UNKNOWN_KEEP_OPEN
            }
        }
        return when (val outcome = lease.release()) {
            AiFrameReaderOutcome.KEEP_OPEN -> AiFrameReaderOutcome.KEEP_OPEN
            AiFrameReaderOutcome.CLOSED -> {
                lease.closeOnce()
                removeAndMarkClosedLocked(reader)
                AiFrameReaderOutcome.CLOSED
            }
            else -> outcome
        }
    }

    /**
     * Called on the camera thread when the reader's session is rebuilt/closed. If frames are still
     * in flight the reader stays registered as DEFERRED; otherwise it is closed immediately and
     * removed from the registry.
     */
    @Synchronized
    fun deactivate(reader: T): AiReaderState {
        val lease = leases[reader] ?: return AiReaderState.CLOSED
        if (lease.state == AiReaderState.CLOSED) {
            removeAndMarkClosedLocked(reader)
            return AiReaderState.CLOSED
        }
        return if (lease.inFlightCount.get() > 0) {
            lease.state = AiReaderState.DEFERRED
            AiReaderState.DEFERRED
        } else {
            lease.closeOnce()
            removeAndMarkClosedLocked(reader)
            AiReaderState.CLOSED
        }
    }

    @Synchronized
    fun state(reader: T): AiReaderState? {
        val lease = leases[reader]
        if (lease != null) return lease.state
        return if (isClosedMarker(reader)) AiReaderState.CLOSED else null
    }

    @Synchronized
    fun deferredReaders(): List<T> = leases.entries
        .filter { it.value.state == AiReaderState.DEFERRED }
        .map { it.key }

    @Synchronized
    fun closeAllDeferred(): Int {
        var closed = 0
        val iterator = leases.entries.iterator()
        while (iterator.hasNext()) {
            val entry = iterator.next()
            val lease = entry.value
            if (lease.state == AiReaderState.DEFERRED && lease.inFlightCount.get() == 0) {
                lease.closeOnce()
                iterator.remove()
                markClosedLocked(entry.key)
                closed++
            } else if (lease.state == AiReaderState.DEFERRED) {
                // In-flight frames still own this reader; leave it to finishFrame.
            }
        }
        pruneClosedMarkersLocked()
        return closed
    }

    @Synchronized
    fun closeAll(): Int {
        var closed = 0
        val iterator = leases.entries.iterator()
        while (iterator.hasNext()) {
            val entry = iterator.next()
            val lease = entry.value
            if (lease.state != AiReaderState.CLOSED && lease.inFlightCount.get() == 0) {
                lease.closeOnce()
                iterator.remove()
                markClosedLocked(entry.key)
                closed++
            }
        }
        pruneClosedMarkersLocked()
        return closed
    }

    /** Number of live (ACTIVE + DEFERRED) leases currently registered. */
    @Synchronized
    fun size(): Int = leases.size

    private fun removeAndMarkClosedLocked(reader: T) {
        leases.remove(reader)
        markClosedLocked(reader)
        pruneClosedMarkersLocked()
    }

    private fun markClosedLocked(reader: T) {
        closedMarkers.add(WeakReference(reader))
        // Keep only the most recent tombstones so even weak bookkeeping stays bounded.
        while (closedMarkers.size > MAX_CLOSED_MARKERS) {
            closedMarkers.removeAt(0)
        }
    }

    private fun isClosedMarker(reader: T): Boolean {
        var found = false
        val iterator = closedMarkers.iterator()
        while (iterator.hasNext()) {
            val value = iterator.next().get()
            if (value == null) {
                iterator.remove()
            } else if (value === reader) {
                found = true
            }
        }
        return found
    }

    private fun pruneClosedMarkersLocked() {
        val iterator = closedMarkers.iterator()
        while (iterator.hasNext()) {
            if (iterator.next().get() == null) iterator.remove()
        }
    }

    private companion object {
        const val MAX_CLOSED_MARKERS = 32
    }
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
