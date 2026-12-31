package com.lingmou.aicamera.ai

import com.google.android.gms.tasks.Task
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit

interface WatchdogHandle {
    fun cancel()
}

/** Schedules a one-shot result watchdog. The action must never release the frame resource. */
fun interface WatchdogScheduler {
    fun schedule(delayMs: Long, action: () -> Unit): WatchdogHandle
}

object ScheduledWatchdogScheduler : WatchdogScheduler {
    private val executor = Executors.newSingleThreadScheduledExecutor { runnable ->
        Thread(runnable, "lingmou-ai-watchdog").apply { isDaemon = true }
    }

    override fun schedule(delayMs: Long, action: () -> Unit): WatchdogHandle {
        if (delayMs <= 0L) {
            action()
            return object : WatchdogHandle {
                override fun cancel() = Unit
            }
        }
        val future: ScheduledFuture<*> = executor.schedule(action, delayMs, TimeUnit.MILLISECONDS)
        return object : WatchdogHandle {
            override fun cancel() {
                future.cancel(false)
            }
        }
    }
}

private class ChainState {
    var stageIndex = 0
    var finished = false
    var expired = false
    var watchdog: WatchdogHandle? = null
}

/**
 * Serial ML Kit-style Task chain for one AI frame. Starts the next stage only after the previous
 * Task actually succeeded. The frame resource and permit are released exactly once after the
 * underlying final task succeeded, failed, or was canceled — even if a UI watchdog already expired
 * or the frame generation became stale. Watchdog expiry never closes an in-flight media.Image.
 */
class AiTaskChainRunner(
    private val gate: AiFrameGate,
    private val watchdogTimeoutMs: Long = 4_000L,
    private val watchdogScheduler: WatchdogScheduler = ScheduledWatchdogScheduler,
    private val callbackExecutor: Executor = Executor { it.run() },
) {
    fun run(
        job: AiFrameJob,
        stages: List<() -> Task<out Any?>>,
        onStageResult: (index: Int, result: Any?) -> Unit = { _, _ -> },
        onCompleted: (expired: Boolean) -> Unit,
        onStageFailed: (stage: Int, error: Throwable, expired: Boolean) -> Unit,
        onWatchdogExpired: (() -> Unit)? = null,
    ) {
        val state = ChainState()
        if (stages.isEmpty()) {
            finishSuccess(job, state, onCompleted)
            return
        }
        if (watchdogTimeoutMs > 0L) {
            state.watchdog = watchdogScheduler.schedule(watchdogTimeoutMs) {
                val first = synchronized(state) {
                    if (state.finished) {
                        false
                    } else {
                        state.expired = true
                        true
                    }
                }
                if (first) onWatchdogExpired?.invoke()
            }
        }
        startStage(job, state, stages, onStageResult, onCompleted, onStageFailed)
    }

    private fun startStage(
        job: AiFrameJob,
        state: ChainState,
        stages: List<() -> Task<out Any?>>,
        onStageResult: (Int, Any?) -> Unit,
        onCompleted: (Boolean) -> Unit,
        onStageFailed: (Int, Throwable, Boolean) -> Unit,
    ) {
        val index = synchronized(state) {
            if (state.finished) return
            state.stageIndex
        }
        val task = try {
            stages[index]()
        } catch (t: Throwable) {
            finishFailed(job, state, index, t, onStageFailed)
            return
        }
        task.addOnSuccessListener(callbackExecutor) { result ->
            onTaskSuccess(job, state, stages, index, result, onStageResult, onCompleted, onStageFailed)
        }
        task.addOnFailureListener(callbackExecutor) { error ->
            finishFailed(job, state, index, error, onStageFailed)
        }
        task.addOnCanceledListener(callbackExecutor) {
            finishFailed(job, state, index, AiTaskCanceledException(), onStageFailed)
        }
    }

    private fun onTaskSuccess(
        job: AiFrameJob,
        state: ChainState,
        stages: List<() -> Task<out Any?>>,
        index: Int,
        result: Any?,
        onStageResult: (Int, Any?) -> Unit,
        onCompleted: (Boolean) -> Unit,
        onStageFailed: (Int, Throwable, Boolean) -> Unit,
    ) {
        val isCurrent = synchronized(state) {
            !state.finished && index == state.stageIndex
        }
        if (!isCurrent) return
        try {
            onStageResult(index, result)
        } catch (t: Throwable) {
            finishFailed(job, state, index, t, onStageFailed)
            return
        }
        val action: Pair<ChainAction, Boolean> = synchronized(state) {
            if (state.finished || index != state.stageIndex) {
                ChainAction.NONE to false
            } else if (index + 1 >= stages.size) {
                state.finished = true
                state.watchdog?.cancel()
                val expired = state.expired
                job.finish(success = true, error = null, expired = expired)
                ChainAction.COMPLETE to expired
            } else {
                state.stageIndex = index + 1
                ChainAction.NEXT to false
            }
        }
        when (action.first) {
            ChainAction.COMPLETE -> try {
                onCompleted(action.second)
            } finally {
                job.onTerminalCallbackComplete()
            }
            ChainAction.NEXT -> startStage(job, state, stages, onStageResult, onCompleted, onStageFailed)
            ChainAction.NONE -> Unit
        }
    }

    private fun finishFailed(
        job: AiFrameJob,
        state: ChainState,
        stage: Int,
        error: Throwable,
        onStageFailed: (Int, Throwable, Boolean) -> Unit,
    ) {
        val expired = synchronized(state) {
            if (state.finished) {
                return
            }
            state.finished = true
            state.watchdog?.cancel()
            job.finish(success = false, error = error, expired = state.expired)
            state.expired
        }
        try {
            onStageFailed(stage, error, expired)
        } finally {
            job.onTerminalCallbackComplete()
        }
    }

    private fun finishSuccess(job: AiFrameJob, state: ChainState, onCompleted: (Boolean) -> Unit) {
        val expired = synchronized(state) {
            if (state.finished) return
            state.finished = true
            state.watchdog?.cancel()
            job.finish(success = true, error = null, expired = state.expired)
            state.expired
        }
        try {
            onCompleted(expired)
        } finally {
            job.onTerminalCallbackComplete()
        }
    }

    private enum class ChainAction { NONE, NEXT, COMPLETE }
}

/** Submits one AI frame to the AI executor; rejection closes the frame and releases its permit. */
object AiFrameHandoff {
    fun trySubmit(
        executor: java.util.concurrent.Executor,
        job: AiFrameJob,
        task: () -> Unit,
    ): Boolean = try {
        executor.execute(task)
        true
    } catch (t: Throwable) {
        try {
            job.finish(success = false, error = t, expired = false)
        } catch (finishFailure: Throwable) {
            t.addSuppressed(finishFailure)
        }
        // A rejected execution is reported to the caller; severe Errors (e.g. OOM) are cleaned up
        // and rethrown rather than silently swallowed.
        if (t is Error) throw t
        false
    }
}
