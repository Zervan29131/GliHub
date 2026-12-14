# GliHub 3.0 P1 生产工程化验收清单（Acceptance Matrix）

> 状态约定：`PASS`（已实现并在最终代码状态下实测通过）｜`PARTIAL`（核心路径已实现并通过本机验证，但部分次要环境或平台未覆盖）｜`FAIL`（未通过）｜`BLOCKED`（受限于缺少 Docker 运行时、特定硬件或真实标注集）。

---

## 1. P1-01 ~ P1-06 分项验收矩阵

| 域 | 验收条目 | 状态 | 可核验依据 |
| --- | --- | --- | --- |
| **P1-01** | Maven Enforcer（Java ≥ 21、Maven ≥ 3.9.0、禁重复依赖）、Spring Boot `4.2.0` / MyBatis / PageHelper / SpringDoc 兼容性 | `PASS` | `backend/pom.xml`；`./mvnw clean package -DskipTests` 与 5 套测试通过。 |
| **P1-01** | 前端锁文件构建 (`npm ci`) 与 Python `ai-service/uv.lock` (116 包)、`edge-yolo26/uv.lock` (87 包) 及训练/导出依赖分离 | `PASS` | `frontend/Dockerfile`、`ai-service/pyproject.toml`、`ai-service/uv.lock`、`edge-yolo26/uv.lock`、`npm run build:prod` PASS、`uv sync` PASS；容器内 `uv sync --frozen` 静态入 Dockerfile（实机构建因 Docker 离线标记为下项）。 |
| **P1-01** | Compose 部署档位 (`core` / `ai-lite` / `ai-standard` / `local-q4` / `gpu` / `edge` / `observability`) 与镜像变量锁定 | `PARTIAL` | 8 套 `docker compose config --quiet` 全过，CLI `install` 兼容新旧档位；`models_manifest.json` 含 IR/Opset/输入维度元数据；**容器实际拉起构建与多平台运行因 Docker 未启动未实测**。 |
| **P1-01** | 跨平台运行矩阵（Linux x86/ARM64、Windows DirectML、NVIDIA CUDA、macOS Apple Silicon） | `PARTIAL` | **macOS `arm64` 原生全栈 + ORT CoreML/CPU 实测 `PASS`**；Linux 容器、`gpu` (CUDA)、Windows DirectML、OpenVINO 本轮未具备对应宿主机/GPU 硬件，标记 `BLOCKED`/未验证，已在 `compatibility-matrix.md` 诚实区分。 |
| **P1-02** | 统一 `UnifiedInferenceRuntime`（protobuf preflight、EP 真实探测与降级语义、跨插件会话共享、`unload_plugin`、`BoundedSemaphore` 并发与事件循环隔离） | `PASS` | `ai-service/test_p1_runtime_and_rag.py`（5/5 OK）与 `verify_v3_plugins.py` PASS；`edge-yolo26/core/precision_runtime.py` 同步加入 `inspect_edge_onnx_file`。 |
| **P1-02** | 模型运行时基准、FP32 vs FP16 vs INT8 一致性工具及工业数据集评价（P/R/F1/mAP/OKS/mask-IoU/OBB-IoU/5 类场景） | `PARTIAL` | 评估引擎与 16 张 `calib_samples` 上的 P50/P95/FPS/RSS/Parity 实测完成（见 `model-validation.md`）；**真实工业现场带标注集与场景标签缺失，工业准确度严格标为 `PENDING_LABELED_DATASET`**。 |
| **P1-03** | 远程 AI 限流、熔断、双舱壁隔离、受控 GET 重试及虚拟线程连接保护 | `PASS` | `AiCallResilienceGuard` + `AiServiceClient`；`P1ProductionEngineeringTest.testResilienceCircuitBreakerAndBoundedAsyncTaskQueue` 实测熔断打开/拒绝/恢复通过。 |
| **P1-03** | PostgreSQL 有界持久化异步队列 (`ehs_async_task`：幂等键、深度上限 429、`SKIP LOCKED`、退避、崩溃锁恢复、死信重放) | `PASS` | `EhsAsyncTaskService` + `EhsAsyncTaskController`；`P1ProductionEngineeringTest` 实测去重、10 分钟僵尸锁恢复、`AI_REPORT -> DEAD_LETTER -> retry` 与 200 上限 `429` 全部通过。 |
| **P1-03** | 边缘多路 RTSP 断线重连、超时、有界帧队列（`maxsize=2`）与摄像头级故障隔离 | `PASS` | `edge-yolo26/test_p1_stream_and_metrics.py` 实测断流摄像头进入 `RECONNECTING` 退避，健康摄像头持续推帧且队列丢弃旧帧不增长。 |
| **P1-04** | 四大确定性算法版本化追溯、`ehs_vision_alert` AI 原文与人工复核分离、证据 SHA-256 完整性防篡改与 180 天保留期 | `PASS` | `DeterministicSafetyEngineGoldenTest`（5/5）+ `P1ProductionEngineeringTest` 实测算法/公式版本持久化、`/review` 与 `/evidence` 正常下载 `200` 及文件篡改拦截 `409 Conflict`。 |
| **P1-04** | 只追加不可变业务审计日志（PG `BEFORE UPDATE OR DELETE` 触发器 + SHA-256 哈希链校验） | `PASS` | `V5` 触发器与 `EhsAuditService`；`P1ProductionEngineeringTest` 实测 `/ehs/audit/verify-chain` `valid=true` 且原生 SQL `UPDATE`/`DELETE` 触发异常阻断。 |
| **P1-04** | RAG 法规生命周期元数据过滤、PG GIN 混合检索、`statement_timeout`、Prompt 注入清洗与外发脱敏拦截 | `PASS` | `V5` + `ai-service/rag/retriever.py` + `core/prompt_guard.py`；`test_p1_runtime_and_rag.py` 实测注入清理、外部非本机端点拦截与废止法规剔除 PASS。 |
| **P1-05** | `X-Request-Id` 全链路透传、Logback/Python 体积上限滚动与敏感字段脱敏、Actuator 健康/就绪探针、低基数 Prometheus 指标与 Nginx/Spring 安全隔离 | `PARTIAL` | Backend (`P1ProductionEngineeringTest`)、AI (`/api/v1/ready`, `/api/v1/metrics`)、Edge (`/api/ready`, `/api/metrics`) 全部实测通过；**`--profile observability` 下的 Prometheus + Grafana 容器实机抓取因 Docker 未运行处于 `BLOCKED`**。 |
| **P1-06** | PostgreSQL 最小权限角色（`glihub_ai` 只读 RAG、`glihub_app` 只追加审计）、历史记录非静默 `UNASSIGNED_LEGACY` 标记 | `PASS` | `sql/p1_db_roles_least_privilege.sql` + `V5`；`P1ProductionEngineeringTest` 在真实 `glihub_p1_test` 库执行角色脚本并验证 `SET LOCAL ROLE glihub_ai` 写入 `ehs_eval_record`/`ehs_audit_log` 被拒、仅管理员可访问 `UNASSIGNED_LEGACY`。 |
| **P1-06** | 多租户 IDOR、跨租户导出/证据下载/RAG/异步任务隔离、边缘 `deptId` 跨租户防伪造及 WebSocket JWT 握手 + 租户广播隔离 | `PASS` | `P1ProductionEngineeringTest.testMultiTenantIdorEvidenceIntegrityAndEdgeSpoofingIsolation` 实测跨租户 403、边缘伪造 403 + `CROSS_TENANT_SPOOF` DLQ 入库、WebSocket 握手无/坏 Token 拒绝 401 及合法 JWT 绑定租户 `tenant-beta`。 |

---

## 2. 外部依赖环境就绪后的补测复现命令

```bash
# 1. 启动容器基础设施与可观测监控栈（需 Docker Daemon 运行中）
cp .env.example .env
# 在 .env 填入高强度随机 POSTGRES_PASSWORD / JWT_SECRET / EDGE_MASTER_KEY / EDGE_OTA_PUBLIC_KEY
docker compose --profile cpu-int8 --profile edge --profile observability up -d --build

# 2. 验证 Nginx 屏蔽外网抓取 Actuator Prometheus（应返回 403）
curl -i http://127.0.0.1:${FRONTEND_PORT:-8088}/actuator/prometheus

# 3. 如有企业带标签真实工业视觉数据集，执行正式精度验收
./ai-service/.venv/bin/python scripts/evaluate_models.py --labels-json /path/to/industrial_labels.json
```
