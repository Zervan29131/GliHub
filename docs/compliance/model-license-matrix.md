# AI 模型权重、量化产物与数据集授权矩阵（Model License Matrix）

> **核心合规原则**：
> 1. **禁止假设**：将 Ultralytics PyTorch `.pt` 导出为 `.onnx` / `.int8.onnx` 或拆分为独立进程（`edge-yolo26` / `ai-service`）通过 HTTP 通信，**均不能自动消除上游 AGPL-3.0 的 Copyleft 与网络使用公开源码义务（AGPL-3.0 第 13 条）**。
> 2. **未明确前禁止标称闭源商用**：在法律或维护者签署书面确认前，所有受限或来源不明权重一律保持 `RESTRICTED_AGPL_OR_COMMERCIAL` / `REVIEW_REQUIRED` 状态。
> 3. **运行时受控门禁**：在 `ai-service`（`COMPLIANCE_MODE=commercial-strict`）和 `edge-yolo26`（`EDGE_COMPLIANCE_MODE=commercial-strict`）下，未显式设置 `RESTRICTED_MODEL_LICENSE_ACK=true` / `EDGE_RESTRICTED_LICENSE_ACK=true` 时，系统自动阻止启用或加载受限模型。

---

## 1. 本地持久化与内置模型资产矩阵（`data/models/` 与 7 插件）

| 资产 / 插件 | 来源与导出方式 | 软件 / 权重许可证 | 商业使用与分发状态 | 运行时隔离与整改控制 |
| --- | --- | --- | --- | --- |
| **`yolo26n.pt` 及导出 `yolo26n.{onnx,fp16.onnx,int8.onnx}`**（`mod-yolo26` & `edge-yolo26`） | 上游 `ultralytics` 导出 + ORT QDQ INT8 | **`AGPL-3.0-only OR Ultralytics-Enterprise`** | **`RESTRICTED_AGPL_OR_COMMERCIAL`**（闭源商用/SaaS 需向 Ultralytics 购买 Enterprise 商业授权，或开源全平台源码） | 已在 `models_manifest.json` 与 `mod_yolo26/manifest.json` 标记 `requires_commercial_ack=true`；`commercial-strict` 模式下未授权禁止加载 |
| **`yolov5_helmet.{onnx,fp16.onnx,int8.onnx}`**（`mod-yolov5` & `edge-yolo26` 辅助头盔检测） | `yolov5target-main/runs/train/exp15/weights/best.pt` via `torch.onnx.export` | 代码：`AGPL-3.0 / GPL-3.0`；权重：**`REVIEW_REQUIRED`** | **`REVIEW_REQUIRED`**（`yolov5target-main` 未纳入当前仓库，`best.pt` 原始训练数据许可不明确） | 已标记 `requires_commercial_ack=true`；`commercial-strict` 下锁定禁用 |
| **校准数据集样本**（`data/calib_samples/*.png/.jpg`，`zidane.jpg`、`bus.jpg`、`BikesHelmets*.png`） | Ultralytics 示例图 + `hatdata` / Kaggle `BikesHelmets` | **`UNKNOWN / REVIEW_REQUIRED`** | **禁止直接打包作为商业发行版资产再分发**（仅建议在本地/隔离量化校准环节使用，商用分发前须替换为自采或明确 CC0 授权工业样本） | `data/` 目录已被 `.gitignore` 排除出源码仓库；需对备份包内的校准图做商用发行清理 |
| **YOLOE 开放词汇模型**（`mod-yoloe`） | `ultralytics>=8.4` + CLIP prompt | **`AGPL-3.0-only OR Ultralytics-Enterprise`** | **`RESTRICTED_AGPL_OR_COMMERCIAL`** | 已标记 `requires_commercial_ack=true`；停用时降级至双语规则语义映射 |
| **RF-DETR**（`mod-rfdetr`） | `rfdetr>=1.0.0` (DINOv2 主干) | **`Apache-2.0`**（代码与官方基础权重） | **`PERMISSIVE`**（保留版权与 NOTICE 后可商用） | 可作为 **全开源商用无 AGPL 传染视觉检测替代方案**（需 GPU 或后续导出 ONNX 自测） |
| **Qwen3-VL / InternVL3 / Qwen3**（`mod-vlm` & `mod-llm-rag`，含 GGUF `Q4_K_M`） | 本地 Ollama（`MIT`）或远端 OpenAI 兼容 API | Qwen3-VL-4B / Qwen3-8B / Qwen3-Embedding-0.6B 为 **`Apache-2.0`**；InternVL3 或 Qwen2.5 72B+ / 特定微调量化版 **`VERIFY_MODEL_CARD`** | **`VERIFY_MODEL_CARD`**（核心小参数官方模型为 Apache-2.0，但不同社区 GGUF 再分发与特定尺寸条款需随版本核对） | 本项目仅保存 HTTP API 适配器，不自带 GGUF 权重文件；离线可 100% 降级至确定性规则与模板引擎 |
| **DeepSeek-OCR 2 / PP-OCR**（`mod-ocr`） | 远端 API 或本地 `pypdf` (`BSD-3`) / PP-OCR (`Apache-2.0`) | **`PERMISSIVE`**（内置仅含 `pypdf`；外接 API 受供应商服务条款约束） | **`PERMISSIVE`**（外接云端 OCR API 需审查数据出境与企业隐私协议） | 支持纯本地 `pypdf` 无权重安全运行 |

---

## 2. 为何不能假设 ONNX 导出或独立进程能消除 AGPL 义务

1. **衍生作品（Derivative Work）风险**：直接从 AGPL-3.0 模型代码与官方预训练 `.pt` 权重导出的 ONNX 计算图与权重张量，在法律实践中仍极大概率被认定为原权重或训练程序的衍生/修改版本，而非独立无关的“通用数据文件”。
2. **AGPL-3.0 网络交互条款（Section 13）**：即使将 `edge-yolo26` 或 `ai-service` 作为独立 Python 进程运行并通过 HTTP/JSON 供 `backend` 调用，若整个 GliHub 平台通过网络向最终用户提供基于该 AGPL 组件的功能，仍可能触发向网络用户提供相应完整源码的义务。
3. **工程应对策略**：GliHub 3.0 的 0 插件架构允许在商业闭源发行时选择：
   - **路线 A**：向 Ultralytics 采购商业授权（并替换自采合规数据集重训）；
   - **路线 B**：在 `commercial-strict` 模式下关闭/不分发 `mod-yolov5` / `mod-yolo26` / `mod-yoloe` 及 `.onnx` 权重，改用 Apache-2.0 生态模型（如 RF-DETR、RT-DETR 等）或纯 0-AI 确定性底座。

---

## 3. 待法务 / 维护者书面确认清单（Action Required）

| 待确认项 | 涉及文件/插件 | 所需决策 |
| --- | --- | --- |
| **L-01：项目定位与商业授权** | `mod-yolo26`、`mod-yoloe`、`edge-yolo26` | 确认项目以 AGPL-3.0 兼容开源模式发布，还是采购 Ultralytics Enterprise 商用许可，或在商用包中移除 YOLO 系列改用 Apache-2.0 检测器。 |
| **L-02：`yolov5_helmet` 历史权重与 `BikesHelmets` 数据集溯源** | `data/models/yolov5_helmet*.onnx`、`data/calib_samples/` | 确认 `yolov5target-main/runs/train/exp15/weights/best.pt` 及 `hatdata`/`BikesHelmets` 数据集的原始许可证与可再分发性。 |
| **L-03：GGUF / 本地大模型权重分发条款** | `docker-compose.yml` (`ollama`)、`mod-vlm`、`mod-llm-rag` | 若向客户离线交付预拉取的模型体积包，须逐一归档具体模型版本的上游 Model Card 与 LICENSE 文件。 |
| **L-04：`psycopg` LGPL-3.0 合规声明** | `ai-service/pyproject.toml` | 确认容器分发时附带 `THIRD_PARTY_NOTICES.md` 并保留 Python Wheel 可替换性声明。 |
