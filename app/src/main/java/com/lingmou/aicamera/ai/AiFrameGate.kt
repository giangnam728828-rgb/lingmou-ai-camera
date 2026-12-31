package com.lingmou.aicamera.ai

data class FramePermit(val id: Long, val generation: Long)

/**
 * Pure frame admission control for AI inference:
 *  - at most one inference in flight,
 *  - start-to-start interval enforces an upper FPS bound (default 2 FPS),
 *  - a generation token invalidates results from before camera switches/session rebuilds.
 * Busy/throttled frames are dropped (ImageReader.acquireLatestImage means no queue builds up).
 */
class AiFrameGate(
    private val minIntervalNanos: Long = 500_000_000L,
    private val clock: () -> Long = { System.nanoTime() },
) {
    private var generation: Long = 0L
    private var inFlightId: Long = 0L
    private var nextId: Long = 1L
    private var lastStartNanos: Long = Long.MIN_VALUE

    @Synchronized
    fun newGeneration(): Long {
        generation++
        lastStartNanos = Long.MIN_VALUE
        return generation
    }

    @Synchronized
    fun currentGeneration(): Long = generation

    @Synchronized
    fun tryAcquire(frameGeneration: Long, nowNanos: Long = clock()): FramePermit? {
        if (frameGeneration != generation) return null
        if (inFlightId != 0L) return null
        if (lastStartNanos != Long.MIN_VALUE && nowNanos - lastStartNanos < minIntervalNanos) return null
        val id = nextId++
        inFlightId = id
        lastStartNanos = nowNanos
        return FramePermit(id, frameGeneration)
    }

    @Synchronized
    fun isCurrent(frameGeneration: Long): Boolean = frameGeneration == generation

    @Synchronized
    fun complete(permit: FramePermit) {
        if (inFlightId == permit.id) inFlightId = 0L
    }

    @Synchronized
    fun busy(): Boolean = inFlightId != 0L
}
