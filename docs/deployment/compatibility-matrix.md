# GliHub 3.0 P1 跨平台依赖锁定与部署兼容矩阵

> 状态基线：以仓库实际锁文件、`backend/pom.xml`、`frontend/package-lock.json`、`ai-service/uv.lock`、`edge-yolo26/uv.lock`、`docker-compose.yml` 及实测运行环境为准；**未实测平台均明确标注为「未验证」或「实验性」，绝不虚构兼容性认证。**

---

## 1. 依赖锁定与构建可复现策略

| 模块 | 构建工具与锁文件 | 强约束与隔离措施 | 安全更新与版本策略 |
| --- | --- | --- | --- |
| **backend/** | Maven Wrapper `3.3.4`（Maven `3.9.9`）、`pom.xml` | `maven-enforcer-plugin:3.5.0` 强校验 Java `>= 21`（OpenJDK 25 `release=21`）、Maven `>= 3.9.0` 与 `banDuplicatePomDependencyVersions`；Spring Boot `4.2.0` BOM 管理传递依赖；MyBatis `4.1.0`、PageHelper `2.1.1`、SpringDoc `3.0.1`、POI `5.4.1`、Fastjson2 `2.0.66`、Actuator + Micrometer Prometheus | 依赖安全补丁通过调整 `pom.xml` 属性后全量执行 `./mvnw test` 与 `./mvnw clean package` 验证 |
| **frontend/** | `npm` + `frontend/package-lock.json`（`180 KB`） | `frontend/Dockerfile` 使用 `COPY package.json package-lock.json ./` 与 `npm ci --legacy-peer-deps` 替代漂移的 `npm install`，严格按锁文件安装 Vue `3.5` / Vite `6.4` / Element Plus / ECharts | 更新前于本地重新生成 `package-lock.json` 并运行 `npm run build:prod` |
| **ai-service/** | `uv` + `ai-service/uv.lock`（116 个解析包） | `ai-service/Dockerfile` 固定 `ghcr.io/astral-sh/uv:0.6.6` 与 `uv sync --frozen --no-dev --no-install-project ${AI_EXTRAS}`；将训练/导出重依赖分离至 `export` extra，不再污染 `local-q4` 运行时 | 新增/升级依赖必须提交更新后的 `uv.lock`，禁止容器构建期隐式漂移升级 |
| **edge-yolo26/** | `uv` + `edge-yolo26/uv.lock`（87 个解析包） | `edge-yolo26/Dockerfile.edge` 固定 `uv:0.6.6` 与 `uv sync --frozen --no-dev --no-install-project`；零 PyTorch / PostgreSQL / Spring Boot 依赖 | 独立边缘升级仅同步 `edge-yolo26/pyproject.toml` 与 `uv.lock` |
| **基础镜像与中间件** | `docker-compose.yml` + `.env.example` | 镜像标签通过环境变量集中管理（默认值：`pgvector/pgvector:pg18`、`valkey/valkey:9-alpine`、`ollama/ollama:0.6.2`、`prom/prometheus:v3.2.1`、`grafana/grafana-oss:11.5.2`、`nginx:1.28-alpine`、`eclipse-temurin:25-jre-noble`、`node:24-alpine`、`python:3.12-slim-bookworm`），生产可固定至不可变 digest（`@sha256:...`） | 定时拉取基础镜像漏洞扫描并保留回滚前标签记录 |

---

## 2. 认证部署档位（Deployment Tiers）

为保持与既有 CLI 及 Compose 命令的向后兼容，保留原有 `cpu-int8` / `local-q4` / `gpu-pro` / `edge` 名称并补齐标准档位别名：

| 档位 | Compose Profile | CLI 安装示例 | 包含服务与 AI 能力边界 | 算力/内存定位 | 校验状态 |
| --- | --- | --- | --- | --- | --- |
| **core** | 默认（无 Profile） | `python3 scripts/glihub_cli.py install --modules core` | PostgreSQL + Valkey + Backend + Frontend；**0 AI 依赖**，四大确定性评价算法与 EHS 工单 100% 独立运行 | `2C4G` 轻量主机 / 工控机 | 静态 Compose + `EdgeSecurityAndReliabilityTest` / `P1ProductionEngineeringTest` 断网 AI 验证 **PASS**；Docker 实启 **BLOCKED** |
| **ai-lite** | `--profile ai-lite`（兼容 `cpu-int8`） | `... install --modules ai-lite` | `core` + `ai-service` CPU INT8 视觉推理（YOLOv5/YOLO26），禁用重型 Transformer / LLM | `2C4G~8GB` 无独显 CPU | Python `verify_v3_plugins.py` + `test_p1_runtime_and_rag.py` + `scripts/evaluate_models.py` **PASS** |
| **ai-standard** | `--profile ai-standard`（兼容 `cpu-int8`） | `... install --modules ai-standard` | `ai-lite` + OCR 文档解析 + PG FTS/pgvector RAG 检索（可接合规 API） | `4C8G~16GB` 企业内网 CPU | RAG 单元测试与端云闭环 **PASS** |
| **local-q4** | `--profile local-q4` | `... install --modules local-q4` | `ai-standard` + 本地 `ollama`（GGUF Q4_K_M 多模态/LLM）；**已剥离训练导出依赖 `ultralytics`** | `16GB` Apple Silicon / `8~12GB` 显存站 | 静态 Compose 校验 **PASS**；Ollama 实时大模型拉取推理 **未验证** |
| **gpu** | `--profile gpu`（兼容 `gpu-pro`） | `... install --modules gpu`（仅 Linux/Windows） | 解锁 `onnxruntime-gpu` (`CUDAExecutionProvider`) 与高清模型；Linux 容器需 `nvidia-container-toolkit` | `24GB+` NVIDIA GPU 服务器 | **未验证**（当前验证环境无 NVIDIA GPU） |
| **edge** | `--profile edge` | `... install --with-edge` | 独立 `edge-yolo26` 节点（ONNX Runtime + OpenCV + SQLite WAL + Ed25519 OTA） | Arm64/x86 边缘盒子 | P0/P1 边缘单测与 CPU 评估 **PASS** |
| **export** | 按需 CLI | `python3 scripts/glihub_cli.py quantize` | 独立隔离调用 `ultralytics` + `onnx` + `onnxslim` 执行模型导出与静态 QDQ INT8 量化（不进入运行时容器） | 开发/构建机 | P0 导出产物已验证存在且 IR/Opset 合规 **PASS** |
| **observability** | `--profile observability` | `docker compose --profile observability up -d` | 可选挂载 Prometheus `v3.2.1` + Grafana `11.5.2`（默认仅绑定 `127.0.0.1`） | 生产可观测运维 | 静态 Compose 校验 **PASS**；容器实启 **BLOCKED** |

---

## 3. 操作系统与硬件加速支持矩阵

> **重要物理边界**：Docker Desktop（macOS / Windows）内部的 Linux 容器无法直通宿主机 CoreML (Apple Neural Engine) 或 Windows DirectML；容器内默认运行 `CPUExecutionProvider`，仅当宿主机为 Linux 且配置 NVIDIA Container Toolkit 与 `onnxruntime-gpu` 时方可启用 CUDA。

| 平台与架构 | 运行形态 | ONNX Runtime 后端行为 | 实际测试状态 | 支持分级 |
| --- | --- | --- | --- | --- |
| **macOS Apple Silicon (`Darwin arm64`)** | 宿主机原生运行 | 实测 ORT `1.32.0`，可用 EP：`CoreMLExecutionProvider`（FP32/FP16）、`CPUExecutionProvider`（ARM64 NEON/KleidiAI 执行静态 INT8 QDQ，避开 CoreML 子图切分开销） | **本次已实测 PASS**（Backend JDK 25 + Maven + Vue + AI + Edge 全链路） | **官方支持（开发/边缘调试与宿主机推理）** |
| **Linux x86_64 (`linux/amd64`)** | 容器 / 宿主机原生 CPU | ORT `CPUExecutionProvider`（AVX2/VNNI）或可选 OpenVINO | 本环境仅完成 `Dockerfile` 与 `docker compose config` 静态校验，未在实机运行 | **官方支持设计目标（本环境实机未验证）** |
| **Linux arm64 (`linux/arm64`)** | 容器 / 边缘盒子 | ORT `CPUExecutionProvider`（ARM64 NEON） | 本环境仅完成 `Dockerfile.edge` 与 Compose 静态校验 | **官方支持设计目标（本环境实机未验证）** |
| **Linux x86_64 + NVIDIA GPU** | 容器 (`--profile gpu`) | 需 `onnxruntime-gpu` + `CUDAExecutionProvider` + NVIDIA Container Toolkit | **未验证**（无 NVIDIA GPU 硬件） | **实验性支持** |
| **Windows 11 / WSL2 (`amd64`)** | Docker WSL2 / 原生 Python | 原生 Python 可用 `DmlExecutionProvider`（非 INT8 QDQ）或 CPU；WSL2 容器走 CPU/CUDA | **未验证**（无 Windows 环境） | **实验性支持** |
| **macOS Docker 容器内的 Apple ANE** | Docker Desktop Linux ARM64 容器 | 无法访问宿主 CoreML，强制回退至容器内 CPUExecutionProvider | 已在 `probe_execution_providers` 实现容器边界识别 | **不支持硬件直通** |

---

## 4. 模型权重兼容性清单（`data/models/models_manifest.json`）

| 模型文件 | 模型版本 | 量化类型 | ONNX IR / Opset | 输入张量 | SHA-256（前 16 位） | 最低 ORT / 适用后端 | 许可证审查状态 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| `yolo26n.onnx` | `8.4.220` | `FP32` | `8 / 17` | `[1, 3, 640, 640]` | `813175a9a0f5b046` | `>=1.19.0` · CPU / CoreML / CUDA / DML / OpenVINO | `RESTRICTED_AGPL_OR_COMMERCIAL` |
| `yolo26n.fp16.onnx` | `8.4.220` | `FP16` | `8 / 17` | `[1, 3, 640, 640]` | `ab5281f5c1c21487` | `>=1.19.0` · CoreML / CUDA / FP16 EP | `RESTRICTED_AGPL_OR_COMMERCIAL` |
| `yolo26n.int8.onnx` | `8.4.220` | `INT8_QDQ` | `8 / 17` | `[1, 3, 640, 640]` | `f19d5844e2005b3f` | `>=1.19.0` · 推荐 `CPUExecutionProvider` / OpenVINO | `RESTRICTED_AGPL_OR_COMMERCIAL` |
| `yolov5_helmet.onnx` | `exp15-best` | `FP32` | `8 / 17` | `[1, 3, 640, 640]` | `2bc8c09f7d81294b` | `>=1.19.0` · CPU / CoreML / CUDA | `REVIEW_REQUIRED` |
| `yolov5_helmet.fp16.onnx` | `exp15-best` | `FP16` | `8 / 17` | `[1, 3, 640, 640]` | `d980f7cd608ba5c6` | `>=1.19.0` · CoreML / CUDA | `REVIEW_REQUIRED` |
| `yolov5_helmet.int8.onnx` | `exp15-best` | `INT8_QDQ` | `8 / 17` | `[1, 3, 640, 640]` | `c57cf32bb67b9eb8` | `>=1.19.0` · `CPUExecutionProvider` / OpenVINO | `REVIEW_REQUIRED` |
