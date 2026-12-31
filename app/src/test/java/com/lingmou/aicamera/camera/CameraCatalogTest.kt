package com.lingmou.aicamera.camera

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CameraCatalogTest {
    @Test
    fun lensFacingCodesMapToNamesWithoutAssumingCameraIds() {
        assertEquals(LensFacing.FRONT, CameraMetadataMaps.lensFacing(0))
        assertEquals(LensFacing.BACK, CameraMetadataMaps.lensFacing(1))
        assertEquals(LensFacing.EXTERNAL, CameraMetadataMaps.lensFacing(2))
        assertEquals(LensFacing.UNKNOWN, CameraMetadataMaps.lensFacing(9))
        assertEquals(LensFacing.UNKNOWN, CameraMetadataMaps.lensFacing(null))
        assertEquals("BACK", CameraMetadataMaps.lensFacingName(1))
    }

    @Test
    fun hardwareLevelAndCapabilitiesMapKnownAndUnknownValues() {
        assertEquals("LIMITED", CameraMetadataMaps.hardwareLevelName(0))
        assertEquals("FULL", CameraMetadataMaps.hardwareLevelName(1))
        assertEquals("LEGACY", CameraMetadataMaps.hardwareLevelName(2))
        assertEquals("LEVEL_3", CameraMetadataMaps.hardwareLevelName(3))
        assertEquals("unavailable", CameraMetadataMaps.hardwareLevelName(99))
        assertEquals("LOGICAL_MULTI_CAMERA", CameraMetadataMaps.capabilityName(11))
        assertEquals("RAW", CameraMetadataMaps.capabilityName(3))
        assertEquals("UNKNOWN(99)", CameraMetadataMaps.capabilityName(99))
        assertEquals(
            listOf("BACKWARD_COMPATIBLE", "LOGICAL_MULTI_CAMERA"),
            CameraMetadataMaps.capabilityNames(intArrayOf(11, 0)),
        )
        assertEquals(emptyList<String>(), CameraMetadataMaps.capabilityNames(null))
    }

    @Test
    fun catalogPrefersLogicalBackCameraAndFirstFrontRegardlessOfIdValues() {
        val catalog = CameraCatalog.select(
            listOf(
                CameraCandidate("7", LensFacing.BACK, logicalMultiCamera = false, hardwareLevel = "LIMITED"),
                CameraCandidate("42", LensFacing.BACK, logicalMultiCamera = true, hardwareLevel = "LEVEL_3"),
                CameraCandidate("99", LensFacing.FRONT, logicalMultiCamera = false, hardwareLevel = "LIMITED"),
            ),
        )
        assertEquals("42", catalog.back?.cameraId)
        assertEquals("99", catalog.front?.cameraId)
        assertTrue(catalog.canSwitch)
        assertEquals("7", catalog.candidates.first().cameraId)
        assertEquals(LensFacing.FRONT, catalog.opposite(LensFacing.BACK))
        assertEquals(LensFacing.BACK, catalog.opposite(LensFacing.FRONT))
    }

    @Test
    fun catalogFallsBackToFirstBackWhenNoLogicalMultiCamera() {
        val catalog = CameraCatalog.select(
            listOf(
                CameraCandidate("3", LensFacing.BACK, false, "LIMITED"),
                CameraCandidate("4", LensFacing.BACK, false, "FULL"),
            ),
        )
        assertEquals("3", catalog.back?.cameraId)
        assertNull(catalog.front)
        assertFalse(catalog.canSwitch)
        assertEquals(LensFacing.FRONT, catalog.opposite(LensFacing.BACK))
    }

    @Test
    fun emptyCatalogHasNoCameras() {
        val catalog = CameraCatalog.select(emptyList())
        assertNull(catalog.back)
        assertNull(catalog.front)
        assertFalse(catalog.canSwitch)
        assertEquals(LensFacing.BACK, catalog.opposite(LensFacing.UNKNOWN))
    }

    @Test
    fun capabilitiesModelDerivesAfModesAndEvSemantics() {
        val ev = EvCapability(minIndex = -40, maxIndex = 40, step = 0.1f)
        assertTrue(ev.supportsCompensation)
        assertEquals(-4.0f, ev.minEv, 0.0001f)
        assertEquals(4.0f, ev.maxEv, 0.0001f)
        assertEquals(40, ev.clampIndex(999))
        assertEquals(-40, ev.clampIndex(-999))
        assertEquals(1.0f, ev.evFor(10), 0.0001f)

        val caps = CameraCapabilities(
            cameraId = "42",
            lensFacing = LensFacing.BACK,
            hardwareLevel = "LEVEL_3",
            logicalMultiCamera = true,
            physicalCameraIds = listOf("2", "3", "4"),
            focalLengthsMm = listOf(7.0f, 22.48f, 2.32f),
            sensorOrientation = 90,
            activeArray = SensorRect(0, 0, 4000, 3000),
            previewSizes = listOf(SizeI(4096, 2304)),
            jpegSizes = listOf(SizeI(4096, 2304)),
            afModes = listOf("CONTINUOUS_PICTURE", "AUTO", "OFF"),
            aeModes = listOf("ON", "OFF"),
            awbModes = emptyList(),
            evCapability = ev,
            zoomCapability = ZoomCapability(0.67f, 10f, true, 10f, SensorRect(0, 0, 4000, 3000)),
            maxAfRegions = 2,
            maxAeRegions = 2,
            availableRequestKeys = setOf("android.control.afTrigger"),
        )
        assertEquals("CONTINUOUS_PICTURE", caps.preferredAfMode)
        assertTrue(caps.supportsAfTrigger)
        assertTrue(caps.supportsTouchFocusRegions)
        assertEquals(
            "AUTO",
            caps.copy(afModes = listOf("OFF", "AUTO")).preferredAfMode,
        )
        assertNull(caps.copy(afModes = listOf("OFF")).preferredAfMode)
        assertFalse(caps.copy(afModes = listOf("OFF")).supportsAfTrigger)
        assertFalse(caps.copy(maxAfRegions = 0, maxAeRegions = 0).supportsTouchFocusRegions)
    }
}
