package com.lingmou.aicamera.probe

/** Renders a human-readable Markdown report for supervisor review. Pure Kotlin, unit-testable. */
object ProbeMarkdown {
    private fun text(value: Any?): String {
        val s = value?.toString()
        return if (s.isNullOrEmpty()) CapabilityMapper.NOT_REPORTED else s
    }

    private fun cell(value: Any?): String = text(value).replace("|", "\\|").replace("\n", " ")

    private fun listText(values: List<*>?): String {
        if (values == null) return CapabilityMapper.NOT_REPORTED
        if (values.isEmpty()) return "[]"
        return values.joinToString(", ") { text(it) }
    }

    private fun mapText(map: Map<String, Any?>?): String {
        if (map == null) return CapabilityMapper.NOT_REPORTED
        if (map.isEmpty()) return "{}"
        return map.entries.joinToString("; ") { "${it.key}=${text(it.value)}" }
    }

    private fun sizeText(size: SizePayload?): String = size?.let { "${it.width}x${it.height}" } ?: CapabilityMapper.NOT_REPORTED

    private fun rangeText(lower: Any?, upper: Any?): String {
        if (lower == null && upper == null) return CapabilityMapper.NOT_REPORTED
        return "[${text(lower)}, ${text(upper)}]"
    }

    fun render(report: ProbeReport): String {
        val sb = StringBuilder()
        sb.appendLine("# 灵眸相机能力诊断报告（P2-X300-CAPABILITY-001）")
        sb.appendLine()
        sb.appendLine("- schemaVersion: `${report.schemaVersion}`")
        sb.appendLine("- generatedAtUtc: `${report.generatedAtUtc}`")
        sb.appendLine("- 设备: ${text(report.device.manufacturer)} ${text(report.device.model)} (${text(report.device.device)})")
        sb.appendLine("- 采集范围: 仅 Android 公开 Camera2 API；本机采集，无网络上传。")
        sb.appendLine()

        sb.appendLine("## 1. 设备信息")
        sb.appendLine()
        sb.appendLine("| 字段 | 值 |")
        sb.appendLine("| --- | --- |")
        for ((key, value) in report.device.toMap()) {
            sb.appendLine("| $key | ${cell(value)} |")
        }
        sb.appendLine()

        sb.appendLine("## 2. 摄像头清单（cameraInventory）")
        sb.appendLine()
        if (report.cameraInventory.isEmpty()) {
            sb.appendLine("未枚举到摄像头，或扫描尚未执行/失败。")
        } else {
            sb.appendLine("| Camera ID | Lens Facing | Hardware Level | Openable | Focal(mm) | Sensor(mm) | Pixel Array | Active Array | Zoom Range | Flash | Physical IDs | RAW Cap | RAW_SENSOR Format |")
            sb.appendLine("| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |")
            for (c in report.cameraInventory) {
                val sensor = c.sensorPhysicalSizeMm?.let { "${it.widthMm}x${it.heightMm}" }
                val active = c.activeArraySize?.let { "[${it.left},${it.top},${it.right},${it.bottom}] (${it.right - it.left}x${it.bottom - it.top})" }
                val zoom = if (c.zoomRatioRange == null) null else rangeText(c.zoomRatioRange.lower, c.zoomRatioRange.upper)
                val rawCap = c.capabilities?.contains("RAW") == true
                sb.appendLine(
                    "| ${cell(c.cameraId)} | ${cell(c.lensFacing)} | ${cell(c.hardwareLevel)} | ${cell(c.openable)} | " +
                        "${cell(listText(c.focalLengthsMm))} | ${cell(sensor)} | ${cell(sizeText(c.pixelArraySize))} | " +
                        "${cell(active)} | ${cell(zoom)} | ${cell(c.flashAvailable)} | ${cell(listText(c.physicalCameraIds))} | " +
                        "${cell(rawCap)} | ${cell(c.rawSensorFormatAvailable)} |"
                )
            }
            sb.appendLine()
            sb.appendLine("### 各摄像头能力明细")
            sb.appendLine()
            for (c in report.cameraInventory) {
                sb.appendLine("#### Camera ID `${c.cameraId}`")
                sb.appendLine()
                sb.appendLine("- capabilities: ${listText(c.capabilities)}")
                sb.appendLine("- apertures(F): ${listText(c.aperturesF)}")
                sb.appendLine("- exposureTimeRangeNs: ${rangeText(c.exposureTimeRangeNs?.lower, c.exposureTimeRangeNs?.upper)}")
                sb.appendLine("- sensitivityRangeIso: ${rangeText(c.sensitivityRangeIso?.lower, c.sensitivityRangeIso?.upper)}")
                sb.appendLine("- maxAnalogSensitivity: ${text(c.maxAnalogSensitivity)}")
                sb.appendLine("- afModes: ${listText(c.afModes)}")
                sb.appendLine("- aeModes: ${listText(c.aeModes)}")
                sb.appendLine("- awbModes: ${listText(c.awbModes)}")
                sb.appendLine("- oisModes: ${listText(c.oisModes)}")
                sb.appendLine("- videoStabilizationModes: ${listText(c.videoStabilizationModes)}")
                val comp = c.exposureCompensation
                sb.appendLine(
                    "- exposureCompensation: range=${if (comp?.range == null) CapabilityMapper.NOT_REPORTED else rangeText(comp.range.lower, comp.range.upper)}, " +
                        "step=${text(comp?.step)}"
                )
                sb.appendLine("- sceneModes: ${listText(c.sceneModes)}")
                sb.appendLine("- hdr.sceneModes: ${listText(c.hdr.sceneModes)}")
                sb.appendLine("- hdr.supportedExtensions (CameraExtensionCharacteristics): ${listText(c.hdr.supportedExtensions)}")
                sb.appendLine("- hdr.extensionsQueryError: ${text(c.hdr.extensionsQueryError)}")
                for (note in c.hdr.notes) sb.appendLine("  - HDR 说明: $note")
                sb.appendLine("- availableRequestKeys (${c.availableRequestKeys?.size ?: 0}): ${listText(c.availableRequestKeys)}")
                sb.appendLine("- availableResultKeys (${c.availableResultKeys?.size ?: 0}): ${listText(c.availableResultKeys)}")
                sb.appendLine("- outputFormats:")
                val formats = c.outputFormats
                if (formats == null || formats.isEmpty()) {
                    sb.appendLine("  - ${CapabilityMapper.NOT_REPORTED}")
                } else {
                    for (f in formats) {
                        val sizes = if (f.sizes.isEmpty()) "[]" else f.sizes.joinToString(", ") { "${it.width}x${it.height}" }
                        sb.appendLine("  - ${f.format}: sizes=[$sizes]; minFrameDurationNs=${text(f.minFrameDurationNs)}")
                    }
                }
                if (c.enumerationErrors.isNotEmpty()) {
                    sb.appendLine("- enumerationErrors: ${c.enumerationErrors.joinToString("; ")}")
                }
                sb.appendLine()
            }
        }

        sb.appendLine("## 3. 逻辑/物理摄像头映射（logicalPhysicalMapping）")
        sb.appendLine()
        if (report.logicalPhysicalMapping.isEmpty()) {
            sb.appendLine("无映射数据（尚未扫描）。")
        } else {
            for (m in report.logicalPhysicalMapping) {
                sb.appendLine("### 逻辑 Camera ID `${m.logicalCameraId}`")
                sb.appendLine()
                sb.appendLine("- LOGICAL_MULTI_CAMERA capability: ${m.logicalMultiCameraCapability}")
                sb.appendLine("- physicalCameraIds: ${listText(m.physicalCameraIds)}")
                if (m.physicalCameras.isEmpty()) {
                    sb.appendLine("- 无物理摄像头条目。")
                } else {
                    sb.appendLine()
                    sb.appendLine("| Physical ID | In cameraIdList (openable) | Lens Facing | Hardware Level | Focal(mm) | Sensor(mm) | Pixel Array | characteristicsError |")
                    sb.appendLine("| --- | --- | --- | --- | --- | --- | --- | --- |")
                    for (p in m.physicalCameras) {
                        val sensor = p.sensorPhysicalSizeMm?.let { "${it.widthMm}x${it.heightMm}" }
                        sb.appendLine(
                            "| ${cell(p.physicalCameraId)} | ${cell(p.openable)} | ${cell(p.lensFacing)} | ${cell(p.hardwareLevel)} | " +
                                "${cell(listText(p.focalLengthsMm))} | ${cell(sensor)} | ${cell(sizeText(p.pixelArraySize))} | ${cell(p.characteristicsError)} |"
                        )
                    }
                }
                sb.appendLine()
            }
        }

        sb.appendLine("## 4. 能力评估（capabilityTests，仅基于公开 API 声明）")
        sb.appendLine()
        if (report.capabilityTests.isEmpty()) {
            sb.appendLine("无能力评估（尚未扫描）。")
        } else {
            sb.appendLine("| Camera ID | MANUAL_SENSOR | AE OFF | Manual Request Keys | Manual Candidate | AF Trigger Candidate | RAW Cap | RAW_SENSOR Format | LOGICAL_MULTI_CAMERA |")
            sb.appendLine("| --- | --- | --- | --- | --- | --- | --- | --- | --- |")
            for (a in report.capabilityTests) {
                sb.appendLine(
                    "| ${cell(a.cameraId)} | ${cell(a.manualSensorCapability)} | ${cell(a.aeOffModeAvailable)} | " +
                        "${cell(a.manualExposureRequestKeysAvailable)} | ${cell(a.manualExposureCandidate)} | ${cell(a.afTriggerCandidate)} | " +
                        "${cell(a.rawCapability)} | ${cell(a.rawSensorFormatAvailable)} | ${cell(a.logicalMultiCameraCapability)} |"
                )
            }
            sb.appendLine()
            for (a in report.capabilityTests) {
                sb.appendLine("- Camera `${a.cameraId}`: ${a.notes.joinToString(" ")}")
            }
        }
        sb.appendLine()

        sb.appendLine("## 5. 运行时测试（runtimeTests）")
        sb.appendLine()
        if (report.runtimeTests.isEmpty()) {
            sb.appendLine("尚未执行任何运行时测试（未验证）。请由用户在真机上主动点击测试按钮后重新导出报告。")
            sb.appendLine()
        } else {
            for (r in report.runtimeTests) {
                sb.appendLine("### `${r.cameraId}` / `${r.test}` → **${r.status}**")
                sb.appendLine()
                sb.appendLine("- status: ${r.status}")
                sb.appendLine("- startedAtUtc: ${text(r.startedAtUtc)}; durationMs: ${text(r.durationMs)}; timedOut: ${r.timedOut}")
                sb.appendLine("- message: ${text(r.message)}")
                sb.appendLine("- requestValues (仅成功设置的参数): ${mapText(r.requestValues)}")
                sb.appendLine("- requestStatus: ${mapText(r.requestStatus)}")
                sb.appendLine("- captureResult (实际返回): ${mapText(r.captureResult)}")
                val out = r.output
                if (out == null) {
                    sb.appendLine("- output: ${CapabilityMapper.NOT_REPORTED}")
                } else {
                    sb.appendLine(
                        "- output: format=${text(out.format)}, size=${text(out.width)}x${text(out.height)}, " +
                            "byteCount=${text(out.byteCount)}, savedFileName=${text(out.savedFileName)}, sha256=${text(out.sha256)}, " +
                            "savedInAppPrivateDir=${out.savedInAppPrivateDir}"
                    )
                }
                sb.appendLine("- errorType: ${text(r.errorType)}; errorMessage: ${text(r.errorMessage)}")
                for (note in r.notes) sb.appendLine("  - note: $note")
                sb.appendLine()
            }
        }

        sb.appendLine("## 6. 错误列表（errors）")
        sb.appendLine()
        if (report.errors.isEmpty()) {
            sb.appendLine("无错误记录。")
        } else {
            sb.appendLine("| stage | cameraId | type | message |")
            sb.appendLine("| --- | --- | --- | --- |")
            for (e in report.errors) {
                sb.appendLine("| ${cell(e.stage)} | ${cell(e.cameraId)} | ${cell(e.type)} | ${cell(e.message)} |")
            }
        }
        sb.appendLine()

        sb.appendLine("## 7. 限制与说明（limitations）")
        sb.appendLine()
        for (item in report.limitations) {
            sb.appendLine("- $item")
        }
        sb.appendLine()

        sb.appendLine("## 8. 未验证声明")
        sb.appendLine()
        sb.appendLine("- 本报告由诊断工具生成；`runtimeTests` 中不存在成功记录的能力均视为未验证。")
        sb.appendLine("- 本工具未在 CI 中运行 `connectedDebugAndroidTest`；vivo X300 Pro 的真机能力结论须以真机运行后导出的报告为准。")
        sb.appendLine("- 不得将 Android 公共 API 的声明或系统相机具备的功能等同于第三方 APP 已实测可用。")
        sb.appendLine()
        return sb.toString()
    }
}
