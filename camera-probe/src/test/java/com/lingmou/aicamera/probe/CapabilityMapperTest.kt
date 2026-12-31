package com.lingmou.aicamera.probe

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CapabilityMapperTest {
    @Test
    fun knownEnumValuesMapToExplicitNames() {
        assertNull(CapabilityMapper.lensFacing(null))
        assertEquals("FRONT", CapabilityMapper.lensFacing(0))
        assertEquals("BACK", CapabilityMapper.lensFacing(1))
        assertEquals("EXTERNAL", CapabilityMapper.lensFacing(2))

        assertNull(CapabilityMapper.hardwareLevel(null))
        assertEquals("LIMITED", CapabilityMapper.hardwareLevel(0))
        assertEquals("FULL", CapabilityMapper.hardwareLevel(1))
        assertEquals("LEGACY", CapabilityMapper.hardwareLevel(2))
        assertEquals("LEVEL_3", CapabilityMapper.hardwareLevel(3))
        assertEquals("EXTERNAL", CapabilityMapper.hardwareLevel(4))

        assertEquals("BACKWARD_COMPATIBLE", CapabilityMapper.capability(0))
        assertEquals("MANUAL_SENSOR", CapabilityMapper.capability(1))
        assertEquals("RAW", CapabilityMapper.capability(3))
        assertEquals("LOGICAL_MULTI_CAMERA", CapabilityMapper.capability(11))
        assertEquals("ULTRA_HIGH_RESOLUTION_SENSOR", CapabilityMapper.capability(16))

        assertEquals("OFF", CapabilityMapper.afMode(0))
        assertEquals("CONTINUOUS_PICTURE", CapabilityMapper.afMode(4))
        assertEquals("OFF", CapabilityMapper.aeMode(0))
        assertEquals("ON", CapabilityMapper.aeMode(1))
        assertEquals("AUTO", CapabilityMapper.awbMode(1))
        assertEquals("ON", CapabilityMapper.oisMode(1))
        assertEquals("PREVIEW_STABILIZATION", CapabilityMapper.videoStabilizationMode(2))
        assertEquals("HDR", CapabilityMapper.sceneMode(18))
        assertEquals("AUTO", CapabilityMapper.controlMode(1))
        assertEquals("CONVERGED", CapabilityMapper.aeState(2))
        assertEquals("FOCUSED_LOCKED", CapabilityMapper.afState(4))
        assertEquals("MOVING", CapabilityMapper.lensState(1))
        assertEquals("NIGHT", CapabilityMapper.extensionName(4))
        assertEquals("HDR", CapabilityMapper.extensionName(3))
        assertEquals("YUV_420_888", CapabilityMapper.outputFormatName(35))
        assertEquals("JPEG", CapabilityMapper.outputFormatName(256))
        assertEquals("RAW_SENSOR", CapabilityMapper.outputFormatName(32))
        assertEquals("RAW10", CapabilityMapper.outputFormatName(37))
        assertEquals("MAX_CAMERAS_IN_USE", CapabilityMapper.cameraErrorName(2))
    }

    @Test
    fun unknownEnumsAreExplicitlyMarked() {
        assertEquals("UNKNOWN(7)", CapabilityMapper.lensFacing(7))
        assertEquals("UNKNOWN(-1)", CapabilityMapper.hardwareLevel(-1))
        assertEquals("UNKNOWN(99)", CapabilityMapper.capability(99))
        assertEquals("UNKNOWN(9)", CapabilityMapper.afMode(9))
        assertEquals("UNKNOWN(9)", CapabilityMapper.aeMode(9))
        assertEquals("UNKNOWN(99)", CapabilityMapper.awbMode(99))
        assertEquals("UNKNOWN(99)", CapabilityMapper.sceneMode(99))
        assertEquals("UNKNOWN(99)", CapabilityMapper.controlMode(99))
        assertEquals("UNKNOWN(99)", CapabilityMapper.extensionName(99))
        assertEquals("UNKNOWN(999)", CapabilityMapper.outputFormatName(999))
        assertEquals("ERROR_UNKNOWN(99)", CapabilityMapper.cameraErrorName(99))
    }

    @Test
    fun nullArraysStayNullEmptyArraysStayEmpty() {
        assertNull(CapabilityMapper.capabilities(null))
        assertNull(CapabilityMapper.afModes(null))
        assertNull(CapabilityMapper.aeModes(null))
        assertNull(CapabilityMapper.oisModes(null))
        assertEquals(emptyList<String>(), CapabilityMapper.sceneModes(IntArray(0)))
        assertEquals(listOf("AUTO", "OFF"), CapabilityMapper.afModes(intArrayOf(1, 0)))
    }

    @Test
    fun logicalPhysicalMappingUsesOnlyDeviceReportedIds() {
        assertTrue(CapabilityMapper.isLogicalMultiCamera(listOf("BACKWARD_COMPATIBLE", "LOGICAL_MULTI_CAMERA")))
        assertFalse(CapabilityMapper.isLogicalMultiCamera(listOf("BACKWARD_COMPATIBLE")))
        assertFalse(CapabilityMapper.isLogicalMultiCamera(null))

        // Never assumes camera "2" is a physical lens unless it is actually listed in cameraIdList.
        assertFalse(CapabilityMapper.isPhysicalCameraOpenable("2", listOf("0", "1")))
        assertTrue(CapabilityMapper.isPhysicalCameraOpenable("2", listOf("0", "1", "2")))
    }

    @Test
    fun afSupportRequiresNonOffMode() {
        assertFalse(CapabilityMapper.isAfTriggerSupported(null))
        assertFalse(CapabilityMapper.isAfTriggerSupported(emptyList()))
        assertFalse(CapabilityMapper.isAfTriggerSupported(listOf("OFF")))
        assertTrue(CapabilityMapper.isAfTriggerSupported(listOf("OFF", "AUTO")))
        assertTrue(CapabilityMapper.isAfTriggerSupported(listOf("CONTINUOUS_PICTURE")))
    }

    @Test
    fun manualTestSettingsUseConservativeTargetsAndClampToValidRange() {
        val settings = CapabilityMapper.selectManualTestSettings(
            IntRangePayload(50, 6400),
            LongRangePayload(1_000L, 1_000_000_000L),
        )
        assertNotNull(settings)
        assertEquals(200, settings?.iso)
        assertEquals(10_000_000L, settings?.exposureTimeNs)

        val clampedLow = CapabilityMapper.selectManualTestSettings(
            IntRangePayload(50, 100),
            LongRangePayload(1_000L, 2_000_000L),
        )
        assertEquals(100, clampedLow?.iso)
        assertEquals(2_000_000L, clampedLow?.exposureTimeNs)

        val clampedHigh = CapabilityMapper.selectManualTestSettings(
            IntRangePayload(800, 6400),
            LongRangePayload(50_000_000L, 2_000_000_000L),
        )
        assertEquals(800, clampedHigh?.iso)
        assertEquals(50_000_000L, clampedHigh?.exposureTimeNs)
    }

    @Test
    fun manualTestSettingsRejectMissingOrInvalidRanges() {
        assertNull(CapabilityMapper.selectManualTestSettings(null, LongRangePayload(1L, 100L)))
        assertNull(CapabilityMapper.selectManualTestSettings(IntRangePayload(50, 100), null))
        assertNull(CapabilityMapper.selectManualTestSettings(IntRangePayload(null, 100), LongRangePayload(1L, 100L)))
        assertNull(CapabilityMapper.selectManualTestSettings(IntRangePayload(200, 100), LongRangePayload(1L, 100L)))
        assertNull(CapabilityMapper.selectManualTestSettings(IntRangePayload(50, 100), LongRangePayload(500L, 100L)))
        assertNull(CapabilityMapper.selectManualTestSettings(IntRangePayload(0, 100), LongRangePayload(1L, 100L)))
    }

    @Test
    fun requestKeyCheckRequiresAllManualKeys() {
        assertFalse(CapabilityMapper.hasManualExposureRequestKeys(null))
        assertFalse(CapabilityMapper.hasManualExposureRequestKeys(listOf("SENSOR_SENSITIVITY", "SENSOR_EXPOSURE_TIME")))
        assertTrue(
            CapabilityMapper.hasManualExposureRequestKeys(
                listOf("CONTROL_AE_MODE", "SENSOR_EXPOSURE_TIME", "SENSOR_SENSITIVITY")
            )
        )
    }

    @Test
    fun sizeSelectionRespectsPixelCapsAndHandlesEmptyInput() {
        val jpegSizes = listOf(
            SizePayload(8000, 6000), // 48MP, above cap
            SizePayload(4000, 3000), // 12MP, at cap
            SizePayload(4000, 2000), // 8MP
        )
        assertEquals(SizePayload(4000, 3000), CapabilityMapper.selectJpegTestSize(jpegSizes))
        // When every reported size exceeds the cap, fall back to the smallest reported size.
        assertEquals(
            SizePayload(4000, 2000),
            CapabilityMapper.selectJpegTestSize(jpegSizes, maxPixels = 1_000_000L),
        )
        assertNull(CapabilityMapper.selectJpegTestSize(emptyList()))

        val previewSizes = listOf(
            SizePayload(1920, 1080), // 2.07MP <= 2.5MP
            SizePayload(3840, 2160), // 8.3MP, above cap
            SizePayload(1280, 720),
        )
        assertEquals(SizePayload(1920, 1080), CapabilityMapper.selectPreviewTestSize(previewSizes))

        val rawTooLarge = listOf(SizePayload(16000, 12000)) // 192MP above safe limit
        assertNull(CapabilityMapper.selectRawTestSize(rawTooLarge))
        assertNotNull(CapabilityMapper.smallestSize(rawTooLarge))
        assertEquals(SizePayload(4000, 3000), CapabilityMapper.selectRawTestSize(listOf(SizePayload(4000, 3000))))
        assertNull(CapabilityMapper.selectRawTestSize(emptyList()))
    }

    @Test
    fun assessmentRequiresAllManualPreconditions() {
        val ok = CapabilityMapper.assess(testCameraEntry())
        assertTrue(ok.manualSensorCapability)
        assertTrue(ok.aeOffModeAvailable)
        assertTrue(ok.manualExposureRequestKeysAvailable)
        assertTrue(ok.manualExposureCandidate)
        assertTrue(ok.afTriggerCandidate)
        assertTrue(ok.rawCapability)
        assertTrue(ok.rawSensorFormatAvailable)
        assertTrue(ok.logicalMultiCameraCapability)
        assertTrue(ok.notes.isNotEmpty())

        val noManualSensor = CapabilityMapper.assess(
            testCameraEntry(capabilities = listOf("BACKWARD_COMPATIBLE", "RAW"))
        )
        assertFalse(noManualSensor.manualExposureCandidate)

        val noAeOff = CapabilityMapper.assess(testCameraEntry(aeModes = listOf("ON")))
        assertFalse(noAeOff.aeOffModeAvailable)
        assertFalse(noAeOff.manualExposureCandidate)

        val missingKeys = CapabilityMapper.assess(
            testCameraEntry(availableRequestKeys = listOf("SENSOR_SENSITIVITY"))
        )
        assertFalse(missingKeys.manualExposureCandidate)

        val unknownKeys = CapabilityMapper.assess(testCameraEntry(availableRequestKeys = null))
        assertFalse(unknownKeys.manualExposureRequestKeysAvailable)
        assertFalse(unknownKeys.manualExposureCandidate)

        val noRange = CapabilityMapper.assess(testCameraEntry(exposureRange = null))
        assertFalse(noRange.manualExposureCandidate)

        val noIsoRange = CapabilityMapper.assess(testCameraEntry(sensitivityRange = null))
        assertFalse(noIsoRange.manualExposureCandidate)

        val noRaw = CapabilityMapper.assess(
            testCameraEntry(capabilities = listOf("BACKWARD_COMPATIBLE"), rawSensorFormatAvailable = false)
        )
        assertFalse(noRaw.rawCapability)
        assertFalse(noRaw.rawSensorFormatAvailable)
        assertFalse(noRaw.logicalMultiCameraCapability)
    }
}
