# GliHub 3.0 P1 AI 推理运行时统一与模型质量验收报告

## 1. 统一推理运行时架构（`UnifiedInferenceRuntime`）

针对此前 `mod-yolov5` 与 `mod-yolo26` 插件各自重复初始化 `LowPrecisionOnnxRunner`、无内存上限与异步阻塞问题，P1-02 新增统一运行时抽象 [`ai-service/core/unified_runtime.py`](../../ai-service/core/unified_runtime.py) 并同步加固 [`edge-yolo26/core/precision_runtime.py`](../../edge-yolo26/core/precision_runtime.py)：

1. **纯 Python ONNX Preflight 校验**：无需在运行时镜像引入重型 `onnx` 库，直接解析 protobuf header 验证 `ir_version <= 11`、`11 <= ai.onnx opset <= 22`、非空计算图及 SHA-256。
2. **真实 Execution Provider 探测与降级语义**：调用 `ort.get_available_providers()`，显式区分「宿主机硬件存在」与「当前容器/ORT 轮子可执行 EP」，若请求 GPU/CUDA 但容器无 `CUDAExecutionProvider` 则显式记录 `fallback_triggered = true` 与降级原因并回退 `CPUExecutionProvider`；INT8 QDQ 在 Apple Silicon 默认直走 ARM64 CPU 以避免 CoreML 子图切分退化。
3. **跨插件共享会话池与内存预算**：以解析后模型路径为键实现线程安全会话复用（`mod-yolov5` 与 `mod-yolo26` 共享同一份 `yolo26n.int8.onnx` / `yolov5_helmet.int8.onnx` 实例）；设定 `max_model_memory_mb = 512` MB LRU 淘汰预算，并在插件停用时调用 `unload_plugin(plugin_id)` 释放无引用模型及内存。
4. **并发与事件循环隔离**：使用 `BoundedSemaphore(inference_concurrency=2)` 与专用 `ThreadPoolExecutor` 承接 CPU 密集型 ONNX 推理（`run_in_executor`），避免阻塞 FastAPI Web 异步事件循环；镜像默认锁定 `UVICORN_WORKERS=1` 并在多 Worker 场景发出内存倍增告警。

---

## 2. 模型评价体系与量化原则

评估工具实现于 [`ai-service/eval/model_validator.py`](../../ai-service/eval/model_validator.py) 与 CLI 入口 [`scripts/evaluate_models.py`](../../scripts/evaluate_models.py)：

- **检测与电子围栏指标**：支持 Precision、Recall、F1、mAP@0.5、漏报率（Miss Rate）、误报率（False Positive Rate）与多边形 ROI（`point_in_polygon`）过滤评估。
- **多任务专用指标**：支持姿态估计 `compute_pose_oks`（COCO OKS）、实例分割 `compute_mask_iou`、旋转框 `compute_rotated_obb_iou`。
- **五类工业压力场景分组**：`low_light`（低照度）、`occlusion`（遮挡）、`far_distance`（远距离小目标）、`complex_background`（复杂工业背景）、`camera_angle`（不同俯仰/安装视角）。
- **量化分级原则**：
  - 确定性安全评价（Dow / LEC / TNT / SCL）完全隔离于 AI 模型量化，不经受任何低精度误差。
  - FP32 作为对应视觉模型的评估基准，INT8/FP16 为可选加速格式；对未经过真实带标注工业场景数据集验证的权重，**严禁仅凭量化对齐率宣称达到投产精度门槛**。

---

## 3. 实测性能与量化输出一致性基准（Mac Arm64 真实测量）

> **实测硬件与条件**：`Darwin 27.2.0 (arm64)`、Python `3.12.16`、`onnxruntime 1.32.0`、可用 EP `['CoreMLExecutionProvider', 'AzureExecutionProvider', 'CPUExecutionProvider']`、非容器原生宿主机执行；输入样本为 `data/calib_samples/` 下 `16` 张静态图片（输入尺寸 `[1, 3, 640, 640]`，`conf_thres=0.35, iou_thres=0.45`，每个模型预热 2 帧后测量）。命令：`./ai-service/.venv/bin/python scripts/evaluate_models.py --max-images 16 --out-json data/eval/model_validation_report.json`。

| 模型文件 | 精度/量化 | 实际执行 EP | 体积 (MB) | P50 延迟 (ms) | P95 延迟 (ms) | 吞吐 (FPS) | RSS 总计 (MB) | 样本检出框数 | 相对 FP32 IoU≥0.5 匹配率 / 平均 IoU | 真实工业场景精度（P/R/F1/mAP） |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| `yolo26n.onnx` | `FP32` | `CoreMLExecutionProvider` | 9.502 | 22.54 | 27.96 | 45.32 | 259.98 | 114 | `1.0`（基准） | `PENDING_LABELED_DATASET` |
| `yolo26n.fp16.onnx` | `FP16` | `CoreMLExecutionProvider` | 4.846 | 21.36 | 23.24 | 51.81 | 277.22 | 114 | `1.0000` / `1.0000` (114/114) | `PENDING_LABELED_DATASET` |
| `yolo26n.int8.onnx` | `INT8_QDQ` | `CPUExecutionProvider` | 4.536 | 27.38 | 37.77 | 35.50 | 313.34 | 101 | `0.8596` / `0.9208` (98/114) | `PENDING_LABELED_DATASET` |
| `yolov5_helmet.onnx` | `FP32` | `CoreMLExecutionProvider` | 27.084 | 27.48 | 32.10 | 37.16 | 398.72 | 39 | `1.0`（基准） | `PENDING_LABELED_DATASET` |
| `yolov5_helmet.fp16.onnx` | `FP16` | `CoreMLExecutionProvider` | 13.642 | 27.95 | 31.94 | 36.35 | 443.41 | 39 | `1.0000` / `1.0000` (39/39) | `PENDING_LABELED_DATASET` |
| `yolov5_helmet.int8.onnx` | `INT8_QDQ` | `CPUExecutionProvider` | 14.251 | 41.89 | 66.49 | 22.94 | 506.66 | 36 | `0.8974` / `0.9466` (35/39) | `PENDING_LABELED_DATASET` |

> **诚实说明（不编造未测数据）**：
> - 上述测量证明了在当前宿主机上的运行时延迟、吞吐、内存占用以及量化模型相对于 FP32 模型的框位置/类别一致率（Parity）；同时证明在 Apple Silicon 宿主机上 `FP16` via CoreML 已达到比 `INT8_QDQ` 更高的吞吐与 `100%` 相对 FP32 对齐。
> - 仓库内当前不含带完整人工真值标签及五大压力场景标签的工业现场测试集（安全帽、人员闯入、跌倒、姿态 OKS、分割 mIoU、旋转框 OBB），因此对应真实工业场景 Precision / Recall / F1 / mAP@0.5 / 漏报率 / 误报率严格保持 **`PENDING_LABELED_DATASET`**，待企业提供标注集后执行 `scripts/evaluate_models.py --labels-json <ground_truth.json>` 补齐验收。
