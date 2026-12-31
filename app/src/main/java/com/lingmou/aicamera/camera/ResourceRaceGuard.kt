package com.lingmou.aicamera.camera

/**
 * Coordinates an asynchronously delivered resource (CameraDevice, CameraCaptureSession) with a
 * timeout so that exactly one side closes it. Used to prevent late callbacks from leaking or
 * double-closing camera resources after a timeout or stale-session condition.
 */
class ResourceRaceGuard<T : Any> {
    private val lock = Any()
    private var abandoned = false
    private var delivered = false
    private var accepted: T? = null

    /**
     * Called by the async callback. Returns true when the callback must immediately close the
     * resource itself (timeout already happened, duplicate delivery, or initial delivery failed).
     */
    fun deliver(resource: T, onAccepted: () -> Unit = {}): Boolean {
        val closeImmediately: Boolean
        synchronized(lock) {
            if (abandoned || delivered) {
                closeImmediately = true
            } else {
                delivered = true
                accepted = resource
                closeImmediately = false
            }
        }
        if (!closeImmediately) onAccepted()
        return closeImmediately
    }

    /**
     * Called by the waiting side when it gives up. Returns the resource if it was delivered just
     * before abandonment so the waiter must close it; later deliveries are rejected.
     */
    fun abandon(): T? {
        synchronized(lock) {
            abandoned = true
            val value = accepted
            accepted = null
            return value
        }
    }

    /** Called by the waiting side to take ownership after a successful wait. */
    fun claim(): T? {
        synchronized(lock) {
            if (abandoned) return null
            val value = accepted
            accepted = null
            return value
        }
    }

    fun isAbandoned(): Boolean = synchronized(lock) { abandoned }
}
