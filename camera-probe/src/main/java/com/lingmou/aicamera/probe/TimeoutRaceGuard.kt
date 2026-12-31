package com.lingmou.aicamera.probe

/**
 * Coordinates an asynchronous resource callback with a waiting thread timeout so that exactly one
 * side owns closing the resource even when timeout and callback race.
 *
 * - deliver() is called from the async callback. It returns true when the callback must close the
 *   resource immediately (already abandoned due to timeout/failure, or duplicate delivery).
 * - abandon() is called by the waiter when it gives up; it returns a resource delivered just before
 *   abandonment so the waiter can close it. All later deliveries are rejected.
 * - claim() is called by the waiter after a successful wait.
 */
class TimeoutRaceGuard<T : Any> {
    private val lock = Any()
    private var abandoned = false
    private var deliveredOnce = false
    private var accepted: T? = null

    fun deliver(resource: T, onFirstDelivery: () -> Unit): Boolean {
        val closeImmediately: Boolean
        synchronized(lock) {
            if (abandoned || deliveredOnce) {
                closeImmediately = true
            } else {
                deliveredOnce = true
                accepted = resource
                closeImmediately = false
            }
        }
        if (!closeImmediately) {
            onFirstDelivery()
        }
        return closeImmediately
    }

    fun abandon(): T? {
        synchronized(lock) {
            abandoned = true
            val value = accepted
            accepted = null
            return value
        }
    }

    fun claim(): T? {
        synchronized(lock) {
            if (abandoned) return null
            val value = accepted
            accepted = null
            deliveredOnce = true
            return value
        }
    }
}
