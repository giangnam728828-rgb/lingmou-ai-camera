package com.lingmou.aicamera.camera

/** Pure capability-catalog selection logic; camera IDs always come from the device. */
data class CameraCandidate(
    val cameraId: String,
    val facing: LensFacing,
    val logicalMultiCamera: Boolean,
    val hardwareLevel: String,
)

data class CameraCatalog(
    val back: CameraCandidate?,
    val front: CameraCandidate?,
    val candidates: List<CameraCandidate>,
) {
    val hasBack: Boolean get() = back != null
    val hasFront: Boolean get() = front != null
    val canSwitch: Boolean get() = hasBack && hasFront

    fun primaryFor(facing: LensFacing): CameraCandidate? = when (facing) {
        LensFacing.BACK -> back
        LensFacing.FRONT -> front
        else -> null
    }

    fun opposite(facing: LensFacing): LensFacing = when (facing) {
        LensFacing.BACK -> LensFacing.FRONT
        LensFacing.FRONT -> LensFacing.BACK
        else -> LensFacing.BACK
    }

    companion object {
        /**
         * Prefers a logical multi-camera for the back lens, otherwise the first reported back
         * camera. Front uses the first reported front camera. Never assumes IDs "0"/"1".
         */
        fun select(candidates: List<CameraCandidate>): CameraCatalog {
            val valid = candidates.filter { it.cameraId.isNotBlank() }
            val backList = valid.filter { it.facing == LensFacing.BACK }
            val frontList = valid.filter { it.facing == LensFacing.FRONT }
            val back = backList.firstOrNull { it.logicalMultiCamera } ?: backList.firstOrNull()
            val front = frontList.firstOrNull { it.logicalMultiCamera } ?: frontList.firstOrNull()
            return CameraCatalog(back = back, front = front, candidates = valid)
        }
    }
}
