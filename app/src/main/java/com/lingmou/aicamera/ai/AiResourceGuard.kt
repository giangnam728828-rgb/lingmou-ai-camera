package com.lingmou.aicamera.ai

/**
 * Always closes an owned AI frame/resource on success, failure or exception; close failures are
 * suppressed so they never mask the primary result or break the camera thread.
 */
object AiResourceGuard {
    inline fun <T : AutoCloseable, R> use(resource: T, block: (T) -> R): R {
        try {
            return block(resource)
        } finally {
            try {
                resource.close()
            } catch (_: Throwable) {
            }
        }
    }
}
