package com.lingmou.aicamera.camera

/** Unified camera lifecycle states exposed to the UI. */
enum class CameraState {
    NO_PERMISSION,
    IDLE,
    OPENING,
    CONFIGURING_SESSION,
    PREVIEWING,
    CAPTURING,
    SWITCHING,
    RECOVERING,
    ERROR,
    CLOSED,
}

enum class CameraEvent {
    PERMISSION_GRANTED,
    PERMISSION_DENIED,
    OPEN_REQUESTED,
    DEVICE_OPENED,
    SESSION_CONFIGURED,
    CAPTURE_REQUESTED,
    CAPTURE_FINISHED,
    SWITCH_REQUESTED,
    SWITCH_COMPLETED,
    FAILURE,
    RECOVERY_STARTED,
    RELEASED,
}

/**
 * Deterministic camera state machine. Invalid events leave the current state unchanged so that
 * late callbacks or duplicate UI taps can never move the engine into an impossible state.
 */
class CameraStateMachine(initial: CameraState = CameraState.NO_PERMISSION) {
    var state: CameraState = initial
        private set

    fun onEvent(event: CameraEvent): CameraState {
        state = reduce(state, event)
        return state
    }

    fun forceState(target: CameraState) {
        state = target
    }

    companion object {
        fun reduce(current: CameraState, event: CameraEvent): CameraState = when (event) {
            CameraEvent.PERMISSION_GRANTED ->
                if (current == CameraState.NO_PERMISSION || current == CameraState.ERROR) CameraState.IDLE else current
            CameraEvent.PERMISSION_DENIED ->
                if (current == CameraState.NO_PERMISSION || current == CameraState.IDLE) CameraState.NO_PERMISSION else current
            CameraEvent.OPEN_REQUESTED ->
                if (current == CameraState.IDLE || current == CameraState.ERROR || current == CameraState.CLOSED) {
                    CameraState.OPENING
                } else {
                    current
                }
            CameraEvent.DEVICE_OPENED ->
                if (current == CameraState.OPENING || current == CameraState.SWITCHING || current == CameraState.RECOVERING) {
                    CameraState.CONFIGURING_SESSION
                } else {
                    current
                }
            CameraEvent.SESSION_CONFIGURED ->
                if (current == CameraState.OPENING || current == CameraState.CONFIGURING_SESSION ||
                    current == CameraState.SWITCHING || current == CameraState.RECOVERING
                ) {
                    CameraState.PREVIEWING
                } else {
                    current
                }
            CameraEvent.CAPTURE_REQUESTED ->
                if (current == CameraState.PREVIEWING) CameraState.CAPTURING else current
            CameraEvent.CAPTURE_FINISHED ->
                if (current == CameraState.CAPTURING) CameraState.PREVIEWING else current
            CameraEvent.SWITCH_REQUESTED ->
                if (current == CameraState.PREVIEWING || current == CameraState.ERROR) CameraState.SWITCHING else current
            CameraEvent.SWITCH_COMPLETED ->
                if (current == CameraState.SWITCHING) CameraState.PREVIEWING else current
            CameraEvent.FAILURE ->
                if (current == CameraState.CLOSED) CameraState.CLOSED else CameraState.ERROR
            CameraEvent.RECOVERY_STARTED ->
                if (current == CameraState.ERROR) CameraState.RECOVERING else current
            CameraEvent.RELEASED -> CameraState.CLOSED
        }
    }
}

enum class FocusUiState { IDLE, FOCUSING, FOCUSED, FAILED }
