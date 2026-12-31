package com.lingmou.aicamera.ai

/**
 * Independent timeout degradation supervisor for AI frame tasks.
 *
 * The supervisor owns its own watchdog schedule and strike counter, so a permanently hung ML Kit
 * Task can still reach the degradation threshold even though its [FramePermit] stays held and no
 * further frames can enter the single-flight [AiFrameGate]. Timeouts are tracked against the
 * still-unfinished task (resource-level), not against a UI generation token: a hung task keeps
 * blocking the single-flight gate across session rebuilds, so it must not be hidden by a new
 * generation. Generation-scoped result/failure callbacks remain guarded separately.
 *
 * Timing contract:
 *  - The first timeout check fires after [timeoutMs] while the task is still unfinished.
 *  - Each check increments the strike count; after [degradeThreshold] strikes the supervisor is
 *    degraded, invokes [onDegraded] exactly once for that watch, and stops scheduling further
 *    checks. The watch stays registered until the underlying task finishes so the caller can know
 *    that the hung resource is still outstanding.
 *  - Timeout never closes Image, never releases FramePermit/Reader lease and never closes the
 *    Model Client; those remain owned by the frame job / registry / client coordinator until the
 *    real Task terminal state.
 *
 * Recovery requires an explicit [reset] once no watched task is unfinished ([canReset] true).
 */
class AiTimeoutSupervisor(
    private val timeoutMs: Long,
    private val degradeThreshold: Int = AiFailurePolicyConfig.DEFAULT.watchdogExpiredThreshold,
    private val scheduler: WatchdogScheduler = ScheduledWatchdogScheduler,
    private val onDegraded: () -> Unit = {},
) : AutoCloseable {
    private class Watch(
        val token: Long,
        val frameGeneration: Long,
        val isFinished: () -> Boolean,
    ) {
        var handle: WatchdogHandle? = null
        var strikes: Int = 0
        var tickSeq: Long = 0L
        var degradedEmitted: Boolean = false
    }

    private val lock = Any()
    private val watches = LinkedHashMap<Long, Watch>()
    private var nextToken = 1L

    @Volatile
    private var degraded = false

    @Volatile
    private var closed = false

    val isDegraded: Boolean get() = degraded

    val isClosed: Boolean get() = closed

    /** Number of watched tasks that have not reached their real terminal state yet. */
    fun activeWatchCount(): Int = synchronized(lock) { watches.size }

    fun strikesFor(token: Long): Int = synchronized(lock) { watches[token]?.strikes ?: 0 }

    /**
     * Starts timeout tracking for one in-flight task. Returns a positive watch token, or -1 when
     * the supervisor is closed or already degraded (the caller must not submit a new AI task).
     */
    fun startWatch(frameGeneration: Long, isFinished: () -> Boolean): Long {
        synchronized(lock) {
            if (closed || degraded) return -1L
            val watch = Watch(nextToken++, frameGeneration, isFinished)
            watches[watch.token] = watch
            scheduleNextLocked(watch)
            return watch.token
        }
    }

    /** Called when the underlying task reaches its real success/failure/cancel terminal state. */
    fun onFrameFinished(token: Long) {
        synchronized(lock) {
            val watch = watches.remove(token) ?: return
            watch.handle?.cancel()
            watch.handle = null
        }
    }

    private fun scheduleNextLocked(watch: Watch) {
        if (closed || degraded || watch.degradedEmitted) return
        val seq = ++watch.tickSeq
        val delay = timeoutMs.coerceAtLeast(1L)
        watch.handle = scheduler.schedule(delay) { onTick(watch.token, seq) }
    }

    private fun onTick(token: Long, seq: Long) {
        var signalDegraded = false
        synchronized(lock) {
            if (closed) return
            val watch = watches[token] ?: return
            if (watch.tickSeq != seq || watch.degradedEmitted) return
            if (watch.isFinished()) {
                watches.remove(token)
                watch.handle = null
                return
            }
            if (degraded) {
                // Another hung task already degraded the subsystem; stop ticking, keep the watch
                // registered until this task really finishes.
                watch.degradedEmitted = true
                watch.handle = null
                return
            }
            watch.strikes++
            if (watch.strikes >= degradeThreshold.coerceAtLeast(1)) {
                watch.degradedEmitted = true
                watch.handle = null
                watches.values.forEach { other ->
                    other.handle?.cancel()
                    other.handle = null
                }
                degraded = true
                signalDegraded = true
            } else {
                scheduleNextLocked(watch)
            }
        }
        if (signalDegraded) onDegraded()
    }

    /** True when degradation can be cleared safely: no watched task remains unfinished. */
    fun canReset(): Boolean = synchronized(lock) { !closed && watches.isEmpty() }

    /**
     * Clears the degraded state. Returns false (and keeps degraded) while any watched task is still
     * unfinished or the supervisor is closed. Never touches task resources.
     */
    fun reset(): Boolean {
        synchronized(lock) {
            if (closed || watches.isNotEmpty()) return false
            degraded = false
            return true
        }
    }

    fun watchGeneration(token: Long): Long? = synchronized(lock) { watches[token]?.frameGeneration }

    override fun close() {
        synchronized(lock) {
            if (closed) return
            closed = true
            watches.values.forEach { watch ->
                watch.handle?.cancel()
                watch.handle = null
            }
            watches.clear()
        }
    }
}
