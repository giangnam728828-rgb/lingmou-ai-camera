package com.lingmou.aicamera.ai

/**
 * Ownership guard for the resources acquired for one AI frame before handoff to [AiFrameJob].
 *
 * Before [markHandedOff], [abort] releases everything that was actually acquired — Image (caller
 * ownership), Reader frame lease and FramePermit — exactly once, in a safe order, and is
 * idempotent. After [markHandedOff], [abort] is a no-op: [AiFrameJob] owns cleanup and performs it
 * exactly once when the underlying Task reaches its real terminal state.
 */
class AiFrameHandoffGuard(
    private val closeImage: () -> Unit,
    private val releaseReaderLease: () -> Unit,
    private val releasePermit: (FramePermit) -> Unit,
) {
    private var readerLeaseHeld = false
    private var heldPermit: FramePermit? = null
    private var handedOff = false
    private var cleaned = false

    val isHandedOff: Boolean get() = handedOff

    val isCleaned: Boolean get() = cleaned

    fun hasReaderLease(): Boolean = readerLeaseHeld

    fun heldPermit(): FramePermit? = heldPermit

    /** Attempts to acquire the Reader frame lease; returns false when denied (no lease held). */
    fun acquireReaderLease(acquire: () -> Boolean): Boolean {
        if (handedOff || cleaned) return false
        val acquired = acquire()
        if (acquired) readerLeaseHeld = true
        return acquired
    }

    /** Attempts to acquire the single-flight FramePermit; returns null when denied. */
    fun acquirePermit(acquire: () -> FramePermit?): FramePermit? {
        if (handedOff || cleaned) return null
        val permit = acquire()
        if (permit != null) heldPermit = permit
        return permit
    }

    /** Transfers resource ownership to the frame job; subsequent [abort] calls do nothing. */
    fun markHandedOff() {
        if (!cleaned) handedOff = true
    }

    /**
     * Releases all pre-handoff resources exactly once. Safe to call multiple times and after
     * handoff (no-op). Cleanup failures are suppressed so they cannot mask the original failure;
     * every other resource is still released.
     */
    fun abort() {
        if (handedOff || cleaned) return
        cleaned = true
        try {
            closeImage()
        } catch (_: Throwable) {
        }
        val permit = heldPermit
        heldPermit = null
        if (permit != null) {
            try {
                releasePermit(permit)
            } catch (_: Throwable) {
            }
        }
        if (readerLeaseHeld) {
            readerLeaseHeld = false
            try {
                releaseReaderLease()
            } catch (_: Throwable) {
            }
        }
    }
}

/**
 * Runs the frame handoff block with guaranteed pre-handoff cleanup.
 *
 * - Normal return without handoff: [AiFrameHandoffGuard.abort] runs in `finally`.
 * - Non-fatal exception (`Exception`): resources are cleaned, then [onNonFatal] is notified
 *   instead of rethrowing, so one bad frame cannot break subsequent frames.
 * - Severe errors (`Error`, including `OutOfMemoryError`): resources are cleaned and the error is
 *   rethrown — never silently swallowed.
 * - After [AiFrameHandoffGuard.markHandedOff], cleanup belongs to [AiFrameJob]; this helper never
 *   releases handed-off resources again.
 */
object AiFrameHandoffPolicy {
    inline fun guarded(
        guard: AiFrameHandoffGuard,
        onNonFatal: (Throwable) -> Unit = {},
        block: () -> Unit,
    ) {
        try {
            block()
        } catch (t: Throwable) {
            guard.abort()
            if (t is Error) throw t
            try {
                onNonFatal(t)
            } catch (_: Throwable) {
            }
        } finally {
            guard.abort()
        }
    }
}
