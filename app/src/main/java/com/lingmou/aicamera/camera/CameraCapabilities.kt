package com.lingmou.aicamera.camera

/** Public Camera2 lens-facing values mapped without assuming any fixed camera IDs. */
enum class LensFacing { BACK, FRONT, EXTERNAL, UNKNOWN }

object CameraMetadataMaps {
    const val LENS_FACING_FRONT_CODE = 0
    const val LENS_FACING_BACK_CODE = 1
    const val LENS_FACING_EXTERNAL_CODE = 2

    const val AF_STATE_INACTIVE = 0
    const val AF_STATE_PASSIVE_SCAN = 1
    const val AF_STATE_PASSIVE_FOCUSED = 2
    const val AF_STATE_ACTIVE_SCAN = 3
    const val AF_STATE_FOCUSED_LOCKED = 4
    const val AF_STATE_NOT_FOCUSED_LOCKED = 5

    fun lensFacing(code: Int?): LensFacing = when (code) {
        LENS_FACING_FRONT_CODE -> LensFacing.FRONT
        LENS_FACING_BACK_CODE -> LensFacing.BACK
        LENS_FACING_EXTERNAL_CODE -> LensFacing.EXTERNAL
        else -> LensFacing.UNKNOWN
    }

    fun lensFacingName(code: Int?): String = lensFacing(code).name

    fun hardwareLevelName(code: Int?): String = when (code) {
        0 -> "LIMITED"
        1 -> "FULL"
        2 -> "LEGACY"
        3 -> "LEVEL_3"
        4 -> "EXTERNAL"
        else -> "unavailable"
    }

    fun capabilityName(code: Int): String = when (code) {
        0 -> "BACKWARD_COMPATIBLE"
        1 -> "MANUAL_SENSOR"
        2 -> "MANUAL_POST_PROCESSING"
        3 -> "RAW"
        4 -> "PRIVATE_REPROCESSING"
        5 -> "READ_SENSOR_SETTINGS"
        6 -> "BURST_CAPTURE"
        7 -> "YUV_REPROCESSING"
        8 -> "DEPTH_OUTPUT"
        9 -> "CONSTRAINED_HIGH_SPEED_VIDEO"
        10 -> "MOTION_TRACKING"
        11 -> "LOGICAL_MULTI_CAMERA"
        12 -> "MONOCHROME"
        13 -> "SECURE_VIDEO"
        14 -> "SYSTEM_CAMERA"
        15 -> "OFFLINE_PROCESSING"
        16 -> "ULTRA_HIGH_RESOLUTION_SENSOR"
        17 -> "REMOSAIC_REPROCESSING"
        18 -> "DYNAMIC_RANGE_PROFILES_MAP_MAX_RESOLUTION"
        19 -> "AUTO_NIGHT_MODE_INDICATOR"
        20 -> "COLOR_SPACE_PROFILES_MAP"
        21 -> "PANORAMA"
        else -> "UNKNOWN($code)"
    }

    fun capabilityNames(codes: IntArray?): List<String> =
        codes?.map { capabilityName(it) }?.sorted() ?: emptyList()

    fun afModeName(code: Int): String = when (code) {
        0 -> "OFF"
        1 -> "AUTO"
        2 -> "MACRO"
        3 -> "CONTINUOUS_VIDEO"
        4 -> "CONTINUOUS_PICTURE"
        5 -> "EDOF"
        else -> "UNKNOWN($code)"
    }

    fun aeModeName(code: Int): String = when (code) {
        0 -> "OFF"
        1 -> "ON"
        2 -> "ON_AUTO_FLASH"
        3 -> "ON_ALWAYS_FLASH"
        4 -> "ON_AUTO_FLASH_REDEYE"
        5 -> "ON_EXTERNAL_FLASH"
        else -> "UNKNOWN($code)"
    }

    fun afStateName(code: Int?): String? = when (code) {
        null -> null
        AF_STATE_INACTIVE -> "INACTIVE"
        AF_STATE_PASSIVE_SCAN -> "PASSIVE_SCAN"
        AF_STATE_PASSIVE_FOCUSED -> "PASSIVE_FOCUSED"
        AF_STATE_ACTIVE_SCAN -> "ACTIVE_SCAN"
        AF_STATE_FOCUSED_LOCKED -> "FOCUSED_LOCKED"
        AF_STATE_NOT_FOCUSED_LOCKED -> "NOT_FOCUSED_LOCKED"
        6 -> "PASSIVE_UNFOCUSED"
        else -> "UNKNOWN($code)"
    }

    fun outputFormatName(format: Int): String = when (format) {
        32 -> "RAW_SENSOR"
        35 -> "YUV_420_888"
        256 -> "JPEG"
        0x22 -> "PRIVATE"
        37 -> "RAW10"
        38 -> "RAW12"
        else -> "UNKNOWN($format)"
    }
}
