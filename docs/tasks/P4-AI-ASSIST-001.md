# P4-AI-ASSIST-001 任务书｜本地 AI 场景识别与摄影辅助

- 项目：灵眸相机 LINGMOU AI CAMERA
- 仓库：https://github.com/giangnam728828-rgb/lingmou-ai-camera
- 任务编号：P4-AI-ASSIST-001
- 目标设备：vivo X300 Pro（V2502A / PD2502）
- 执行角色：编码 AI
- 验收角色：主管 AI / 独立审计 AI
- 任务状态：已实现待真机验收

## 1. 基线

- `main`：`dacaeb1b11b67cd845f216f793a02aa9b20a23be`（未修改）
- P3 分支 `feat/p3-camera2-engine`：启动时 head `415c4ea3742cc55ca3ebf4ac82ec41fdc21144d8`（P3 文档收尾后），PR #3 OPEN 未合并
- P2 分支 `feat/p2-x300-capability-probe` / PR #2：不变
- P4 分支 `feat/p4-ai-assist-001` 基于 P3 最新 head 创建；PR #4 目标分支暂为 `feat/p3-camera2-engine`（堆叠 PR）
- 不得自行合并任何 PR，不修改 `main`，不把 `:camera-probe` 合入正式应用

## 2. 目标

在现有 Camera2 + Compose 架构上增加本地 AI 摄影辅助第一阶段：

1. AI 场景识别
2. 人像主体识别与基础构图辅助
3. 画面光线分析
4. 水平线、倾斜角度与拍摄角度建议

本阶段仅识别、分析、提示，不负责自动控制相机参数；自动参数决策留 P5，AI 一键拍摄留 P6。

## 3. 模型与离线要求

- bundled 本地模型依赖：`com.google.mlkit:image-labeling:17.0.9`、`com.google.mlkit:face-detection:16.1.7`
- 版本统一放在 `gradle/libs.versions.toml`，不散落
- 安装后无需联网下载模型，不使用 Firebase 托管模型，不增加 INTERNET 权限，不上传取景画面，不保存 AI 临时帧
- 模型初始化失败不影响普通相机预览与拍照
- 人脸检测仅用于人脸框/位置，不做身份识别、身份匹配或情绪推断
- 不引入依赖 Google Play Services 下载的物体框模型；非人像构图使用明确标注局限性的显著性/边缘启发式，不包装为语义物体识别
- 场景类别映射：人像/风景/食物/宠物/建筑·城市/植物/室内/天空·海岸·山景/夜景·低光/其他·未知；不直接展示原始模型标签
- UI 提示需通过置信度与连续帧稳定性防抖，不确定时显示“正在识别/未识别”

## 4. Camera2 实时分析链

- 保持 Camera2 架构，不允许改用 CameraX
- 新增独立 `YUV_420_888` 分析输出；从 `SCALER_STREAM_CONFIGURATION_MAP` 获取支持尺寸，按预览比例优先约 `640×360`/`640×480`，不得假设固定尺寸
- `ImageReader` `maxImages=2`；只把分析 Surface 加入预览重复请求，不改变 JPEG 拍照输出路径
- **P0 降级**：先尝试 `预览 + JPEG + AI YUV`；AI YUV/Session 配置失败时释放 AI 资源并重试 `预览 + JPEG`，传统拍照继续可用，UI 显示 AI 暂不可用，不得判普通相机启动失败
- 处理：`acquireLatestImage()`；独立 AI 工作线程不阻塞 CameraThread/主线程；最多一个完整推理在途；频率上限约 2 FPS；繁忙时丢弃旧帧不积压；所有路径正确关闭 `Image`；generation token 防止切换/后台/Session 重建后过期结果覆盖新状态；不长期保存高分辨率 Bitmap/帧
- 优先使用 ML Kit 从 Camera2 `YUV_420_888` `Image` 创建输入并传正确旋转角度

## 5. 功能模块

- 场景识别：`SceneClassifier` 接口、`MlKitSceneClassifier` 适配、`SceneLabelMapper`、`SceneConfidenceEvaluator`、`SceneAnalysisResult`
- 人像构图：主体过居中、偏离推荐构图区域、头顶留白不足、多人拥挤；三分线可开关；人脸框/提示位置复用 P3 预览变换链映射到当前预览坐标（前后摄/旋转/镜像/裁剪）
- 非人像构图：中心/三分线参考、基于显著性与边缘的主体区域估计、主体偏左/偏右建议、适用时留白提醒；能力不足时降低置信度
- 光线分析：从低分辨率亮度提取均值/中位/暗部比例/高光比例/分布/对比度/四周亮度差/人脸与背景差；提示“可能偏暗/高光可能过曝/暗部细节可能不足/可能存在逆光/光线可能不均匀/当前光线条件较好”；阈值可配置可单测；提示使用“可能/建议”
- 水平线辅助：边缘/线段候选、角度估算、达置信度阈值才提示倾斜、按场景类别决定是否显示、质量不足隐藏、阈值约 1.5° 起且可配置；不改变预览旋转或 JPEG 方向

## 6. UI 要求

- 在现有正式拍摄界面加入 AI 辅助层，延续现有设计，预览仍为视觉主体
- AI 信息不遮挡快门、变焦、EV 与主要拍摄区域
- 独立“AI 辅助”开关与“构图参考线”开关
- 显示简短场景标签与当前最重要一条建议
- 人脸框、水平参考线仅有效检测时显示，无有效结果不显示空白装饰框
- 关闭 AI 后停止不必要推理；UI 不因推理卡顿

## 7. 禁止事项

不允许：自动修改 ISO/快门/EV/变焦/AF/AE；自动拍照/AI 一键拍照；CameraX；隐藏 API/反射/vivo 私有接口；网络权限或远程图像上传；因模型失败影响普通相机；假实现只有 UI 没有真实能力。

## 8. 测试与验收

- JVM 单测至少覆盖：原始标签映射、场景置信度与防抖、亮度直方图与亮暗判定、逆光边界、人脸位置到预览坐标（前后摄/旋转/镜像/裁剪）、水平线角度、构图规则、AI 开关与状态流转、帧节流/单帧在途/丢弃、generation token 与过期回调、Image 关闭与异常路径、AI Session 失败后回退传统相机
- 构建命令：`./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleDebug :app:assembleDebugAndroidTest --continue --stacktrace --no-daemon`
- 要求 JVM 测试通过、Lint 无 error、Debug/AndroidTest APK 成功、git diff 检查通过、Android CI 与 Secret Scan 成功；仪器测试编译通过时须标记“未执行”
- vivo X300 Pro 真机验收场景：人像/风景/食物/宠物/室内与建筑识别、夜景与低光、逆光、人脸构图、三分线开关、水平线与倾斜、前后摄切换、横竖屏、AI 关闭拍照、AI 输出配置失败降级、连续运行稳定性
- 离线测试：飞行模式首次启动 AI 辅助仍可运行，确认无模型下载/图像上传
- 观察预览流畅度、拍照延迟、内存增长、设备发热
- 交付物：P3 文档收尾提交 SHA、P4 基线/分支、PR #4、修改文件、模型依赖与 APK 体积变化、JVM/Lint/CI/Secret Scan 结果、APK 与 SHA-256、AndroidTest 构建情况、真机/离线/性能记录、未完成项与风险
