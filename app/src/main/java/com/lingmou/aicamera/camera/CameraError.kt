package com.lingmou.aicamera.camera

enum class CameraErrorCode {
    PERMISSION_DENIED,
    NO_CAMERA,
    CAMERA_IN_USE,
    MAX_CAMERAS_IN_USE,
    CAMERA_DISABLED,
    CAMERA_DISCONNECTED,
    CAMERA_DEVICE_ERROR,
    CAMERA_SERVICE_ERROR,
    OPEN_TIMEOUT,
    SESSION_CONFIGURE_FAILED,
    SESSION_TIMEOUT,
    CAPTURE_FAILED,
    CAPTURE_TIMEOUT,
    SAVE_FAILED,
    AF_UNSUPPORTED,
    PHYSICAL_ROUTE_UNSUPPORTED,
    PHYSICAL_ROUTE_FAILED,
    UNKNOWN,
}

data class CameraFailure(
    val code: CameraErrorCode,
    val detail: String? = null,
) {
    val userMessage: String
        get() = when (code) {
            CameraErrorCode.PERMISSION_DENIED -> "未获得相机权限，无法预览和拍摄。"
            CameraErrorCode.NO_CAMERA -> "未找到可用的摄像头。"
            CameraErrorCode.CAMERA_IN_USE -> "相机正被其他应用占用，请关闭其他相机应用后重试。"
            CameraErrorCode.MAX_CAMERAS_IN_USE -> "系统同时打开的相机数量已达上限。"
            CameraErrorCode.CAMERA_DISABLED -> "相机已被系统或设备策略禁用。"
            CameraErrorCode.CAMERA_DISCONNECTED -> "相机连接已断开，请重试。"
            CameraErrorCode.CAMERA_DEVICE_ERROR -> "相机设备发生错误，请重试。"
            CameraErrorCode.CAMERA_SERVICE_ERROR -> "相机服务异常，请重试。"
            CameraErrorCode.OPEN_TIMEOUT -> "打开相机超时，请重试。"
            CameraErrorCode.SESSION_CONFIGURE_FAILED -> "配置预览会话失败，请重试。"
            CameraErrorCode.SESSION_TIMEOUT -> "配置预览会话超时，请重试。"
            CameraErrorCode.CAPTURE_FAILED -> "拍照失败，请重试。"
            CameraErrorCode.CAPTURE_TIMEOUT -> "拍照超时，请重试。"
            CameraErrorCode.SAVE_FAILED -> "照片保存失败，请重试。"
            CameraErrorCode.AF_UNSUPPORTED -> "当前摄像头不支持自动对焦。"
            CameraErrorCode.PHYSICAL_ROUTE_UNSUPPORTED -> "该物理摄像头不支持第三方独立输出。"
            CameraErrorCode.PHYSICAL_ROUTE_FAILED -> "物理摄像头路由测试失败。"
            CameraErrorCode.UNKNOWN -> "相机发生未知错误，请重试。"
        }
}

object CameraErrorMapper {
    // Values mirror android.hardware.camera2.CameraDevice StateCallback error constants.
    fun deviceError(error: Int): CameraFailure = when (error) {
        1 -> CameraFailure(CameraErrorCode.CAMERA_IN_USE, "CameraDevice.ERROR_CAMERA_IN_USE")
        2 -> CameraFailure(CameraErrorCode.MAX_CAMERAS_IN_USE, "CameraDevice.ERROR_MAX_CAMERAS_IN_USE")
        3 -> CameraFailure(CameraErrorCode.CAMERA_DISABLED, "CameraDevice.ERROR_CAMERA_DISABLED")
        4 -> CameraFailure(CameraErrorCode.CAMERA_DEVICE_ERROR, "CameraDevice.ERROR_CAMERA_DEVICE")
        5 -> CameraFailure(CameraErrorCode.CAMERA_SERVICE_ERROR, "CameraDevice.ERROR_CAMERA_SERVICE")
        else -> CameraFailure(CameraErrorCode.UNKNOWN, "CameraDevice error=$error")
    }
}
