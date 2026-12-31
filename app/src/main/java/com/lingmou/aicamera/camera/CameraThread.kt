package com.lingmou.aicamera.camera

import android.os.Handler
import android.os.HandlerThread
import java.util.concurrent.Executor

/**
 * Dedicated serial thread for every Camera2 operation and callback. All engine state is confined
 * to this thread; UI calls are posted here and UI updates are posted back to the main thread.
 */
class CameraThread(name: String = "lingmou-camera") : AutoCloseable {
    private val thread = HandlerThread(name).apply { start() }
    val handler: Handler = Handler(thread.looper)
    val executor: Executor = Executor { command -> handler.post(command) }

    fun post(block: () -> Unit): Boolean = handler.post(block)

    fun postDelayed(delayMs: Long, block: () -> Unit): Boolean =
        handler.postDelayed(Runnable { block() }, delayMs)

    fun removeCallbacks(runnable: Runnable) {
        handler.removeCallbacks(runnable)
    }

    override fun close() {
        handler.removeCallbacksAndMessages(null)
        thread.quitSafely()
        try {
            thread.join(1500L)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        }
    }
}
