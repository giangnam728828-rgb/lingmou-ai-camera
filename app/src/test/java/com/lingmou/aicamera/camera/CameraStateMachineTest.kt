package com.lingmou.aicamera.camera

import org.junit.Assert.assertEquals
import org.junit.Test

class CameraStateMachineTest {
    @Test
    fun fullOpenAndCloseLifecycleTransitions() {
        val machine = CameraStateMachine(CameraState.NO_PERMISSION)
        assertEquals(CameraState.IDLE, machine.onEvent(CameraEvent.PERMISSION_GRANTED))
        assertEquals(CameraState.OPENING, machine.onEvent(CameraEvent.OPEN_REQUESTED))
        assertEquals(CameraState.CONFIGURING_SESSION, machine.onEvent(CameraEvent.DEVICE_OPENED))
        assertEquals(CameraState.PREVIEWING, machine.onEvent(CameraEvent.SESSION_CONFIGURED))
        assertEquals(CameraState.CLOSED, machine.onEvent(CameraEvent.RELEASED))
        assertEquals(CameraState.OPENING, machine.onEvent(CameraEvent.OPEN_REQUESTED))
    }

    @Test
    fun captureStatesAllowOnlyOneInFlightAndReturnToPreviewing() {
        val machine = CameraStateMachine(CameraState.PREVIEWING)
        assertEquals(CameraState.CAPTURING, machine.onEvent(CameraEvent.CAPTURE_REQUESTED))
        assertEquals("second capture request is ignored while capturing", CameraState.CAPTURING, machine.onEvent(CameraEvent.CAPTURE_REQUESTED))
        assertEquals(CameraState.PREVIEWING, machine.onEvent(CameraEvent.CAPTURE_FINISHED))
        assertEquals("capture finish without capture start is ignored", CameraState.PREVIEWING, machine.onEvent(CameraEvent.CAPTURE_FINISHED))
    }

    @Test
    fun switchCameraTransitionsThroughSwitchingToPreviewing() {
        val machine = CameraStateMachine(CameraState.PREVIEWING)
        assertEquals(CameraState.SWITCHING, machine.onEvent(CameraEvent.SWITCH_REQUESTED))
        // While switching, capture and switch requests are ignored.
        assertEquals(CameraState.SWITCHING, machine.onEvent(CameraEvent.CAPTURE_REQUESTED))
        assertEquals(CameraState.SWITCHING, machine.onEvent(CameraEvent.SWITCH_REQUESTED))
        assertEquals(CameraState.CONFIGURING_SESSION, machine.onEvent(CameraEvent.DEVICE_OPENED))
        assertEquals(CameraState.PREVIEWING, machine.onEvent(CameraEvent.SESSION_CONFIGURED))
        // Switch can also complete via explicit SWITCH_COMPLETED.
        assertEquals(CameraState.SWITCHING, machine.onEvent(CameraEvent.SWITCH_REQUESTED))
        assertEquals(CameraState.PREVIEWING, machine.onEvent(CameraEvent.SWITCH_COMPLETED))
    }

    @Test
    fun errorAndRecoveryTransitions() {
        val machine = CameraStateMachine(CameraState.PREVIEWING)
        assertEquals(CameraState.ERROR, machine.onEvent(CameraEvent.FAILURE))
        // Preview/capture events are rejected in ERROR.
        assertEquals(CameraState.ERROR, machine.onEvent(CameraEvent.CAPTURE_REQUESTED))
        assertEquals(CameraState.RECOVERING, machine.onEvent(CameraEvent.RECOVERY_STARTED))
        assertEquals(CameraState.CONFIGURING_SESSION, machine.onEvent(CameraEvent.DEVICE_OPENED))
        assertEquals(CameraState.PREVIEWING, machine.onEvent(CameraEvent.SESSION_CONFIGURED))
    }

    @Test
    fun permissionAndReleaseTransitions() {
        val machine = CameraStateMachine(CameraState.NO_PERMISSION)
        assertEquals(CameraState.NO_PERMISSION, machine.onEvent(CameraEvent.PERMISSION_DENIED))
        assertEquals(CameraState.IDLE, machine.onEvent(CameraEvent.PERMISSION_GRANTED))
        assertEquals(CameraState.NO_PERMISSION, machine.onEvent(CameraEvent.PERMISSION_DENIED))
        assertEquals(CameraState.CLOSED, machine.onEvent(CameraEvent.RELEASED))
        assertEquals("failure after closed keeps closed", CameraState.CLOSED, machine.onEvent(CameraEvent.FAILURE))
    }

    @Test
    fun invalidTransitionsKeepCurrentStateStable() {
        assertEquals(CameraState.IDLE, CameraStateMachine.reduce(CameraState.IDLE, CameraEvent.CAPTURE_REQUESTED))
        assertEquals(CameraState.IDLE, CameraStateMachine.reduce(CameraState.IDLE, CameraEvent.SESSION_CONFIGURED))
        assertEquals(CameraState.NO_PERMISSION, CameraStateMachine.reduce(CameraState.NO_PERMISSION, CameraEvent.OPEN_REQUESTED))
        assertEquals(CameraState.OPENING, CameraStateMachine.reduce(CameraState.OPENING, CameraEvent.CAPTURE_REQUESTED))
    }
}
