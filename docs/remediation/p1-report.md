# GliHub 3.0 P1 生产工程化实施报告（Report）

## 1. 概述与实施结果摘要

在完整保留四大确定性安全评价算法（Dow F&EI、LEC、TNT 当量法、SCL）数学语义、纯 CPU 0 插件可运行底座及边缘单目录自治原则的前提下，完成了 **P1-01 ~ P1-06** 生产工程化改造，并在独立临时 PostgreSQL 库（`glihub_p1_test`，验证完毕后已删除，不污染 `glihub` 主库）上完成自动化集成与性能测试。

---

## 2. 分项实施与关键文件清单

### P1-01 依赖锁定与跨平台兼容矩阵
- **Backend**：[`backend/pom.xml`](../../backend/pom.xml) 引入 `maven-enforcer-plugin:3.5.0`（`RequireJavaVersion [21,)`、`RequireMavenVersion [3.9.0,)`、`BanDuplicatePomDependencyVersions`）、`spring-boot-starter-actuator` 与 `micrometer-registry-prometheus`。
- **Frontend**：[`frontend/Dockerfile`](../../frontend/Dockerfile) 改为 `COPY package.json package-lock.json ./` + `npm ci --legacy-peer-deps`。
- **AI & Edge Python**：[`ai-service/pyproject.toml`](../../ai-service/pyproject.toml) 将 `ultralytics` 移出 `local-q4` 并补齐 `ai-lite`、`ai-standard`、`gpu`（`sys_platform == 'linux' or sys_platform == 'win32'`）与 `export` 分离；生成 [`ai-service/uv.lock`](../../ai-service/uv.lock)（116 包）与 [`edge-yolo26/uv.lock`](../../edge-yolo26/uv.lock)（87 包）；[`ai-service/Dockerfile`](../../ai-service/Dockerfile) 与 [`edge-yolo26/Dockerfile.edge`](../../edge-yolo26/Dockerfile.edge) 固定 `ghcr.io/astral-sh/uv:0.6.6`、`uv sync --frozen --no-dev --no-install-project` 与 `UVICORN_WORKERS=1`。
- **Compose 与模型清单**：[`docker-compose.yml`](../../docker-compose.yml) 与 [`.env.example`](../../.env.example) 参数化镜像版本并支持全部档位别名及 `observability` Profile；[`scripts/glihub_cli.py`](../../scripts/glihub_cli.py) 新增档位别名；[`data/models/models_manifest.json`](../../data/models/models_manifest.json) 与 [`edge-yolo26/scripts/export_int8_models.py`](../../edge-yolo26/scripts/export_int8_models.py) 补齐 `model_version`、`onnx_ir_version=8`、`onnx_opset=17`、`quantization_type`、`input_shape=[1,3,640,640]`、`min_ort_version=1.19.0` 及可用 EP 列表。详见 [`docs/deployment/compatibility-matrix.md`](../deployment/compatibility-matrix.md)。

### P1-02 AI 推理运行时统一与模型质量验收
- 新增 [`ai-service/core/unified_runtime.py`](../../ai-service/core/unified_runtime.py) 并加固 [`ai-service/core/precision.py`](../../ai-service/core/precision.py)、[`ai-service/core/plugin_registry.py`](../../ai-service/core/plugin_registry.py)、[`mod_yolo26`](../../ai-service/plugins/mod_yolo26/plugin.py)、[`mod_yolov5`](../../ai-service/plugins/mod_yolov5/plugin.py)、[`ai-service/api/routes.py`](../../ai-service/api/routes.py) 及 [`edge-yolo26/core/precision_runtime.py`](../../edge-yolo26/core/precision_runtime.py)：实现 protobuf preflight、`ort.get_available_providers()` 真实 EP 探测、容器与宿主机边界说明、跨插件会话共享、512MB LRU 内存预算、`unload_plugin` 卸载、`BoundedSemaphore` + `ThreadPoolExecutor` 异步隔离。
- 新增 [`ai-service/eval/model_validator.py`](../../ai-service/eval/model_validator.py) 与 [`scripts/evaluate_models.py`](../../scripts/evaluate_models.py)，已在 `Darwin arm64` + ORT `1.32.0` 上完成全部 6 个 ONNX 权重的实测推理基准与 FP32 一致性测量（真实工业标注精度保持 `PENDING_LABELED_DATASET`），详见 [`docs/ai/model-validation.md`](../ai/model-validation.md)。

### P1-03 服务容错、有界异步队列与多路 RTSP 隔离
- 新增 [`AiCallResilienceGuard`](../../backend/src/main/java/com/glihub/ehs/resilience/AiCallResilienceGuard.java) 并在 [`AiServiceClient`](../../backend/src/main/java/com/glihub/ehs/client/AiServiceClient.java) 落地交互/后台双舱壁并发限流、滑动/固定窗限流、连续 5 次失败熔断及仅限幂等 GET 的受控重试，同时在 [`GlobalExceptionHandler`](../../backend/src/main/java/com/glihub/framework/web/exception/GlobalExceptionHandler.java) 修复 `ResponseStatusException` HTTP 状态码透传。
- 启用 [`GliHubApplication`](../../backend/src/main/java/com/glihub/GliHubApplication.java) `@EnableScheduling`，新增 [`EhsAsyncTaskService`](../../backend/src/main/java/com/glihub/ehs/service/EhsAsyncTaskService.java) 与 [`EhsAsyncTaskController`](../../backend/src/main/java/com/glihub/web/controller/ehs/EhsAsyncTaskController.java)，基于 `ehs_async_task` 提供幂等键去重、`MAX_ACTIVE_QUEUE_DEPTH=200`（超限返回 HTTP `429`）、`FOR UPDATE SKIP LOCKED` 认领、指数退避、`DEAD_LETTER` 死信重放与崩溃超时锁恢复（`locked_at < now - 300s`）。
- 在 [`edge-yolo26/core/stream_reader.py`](../../edge-yolo26/core/stream_reader.py) 与 [`pipeline.py`](../../edge-yolo26/core/pipeline.py) 新增 `ResilientStreamWorker` 与 `CameraWorkerPool`，为多路 RTSP 提供每路独立线程、超时控制、有界帧队列（`maxsize=2` 丢弃旧帧）与断线指数退避重连。

### P1-04 ~ P1-06 可追溯、可观测性与权限隔离
- 数据库迁移 [`V5__p1_production_engineering.sql`](../../backend/src/main/resources/db/migration/V5__p1_production_engineering.sql) 与最小权限账号脚本 [`sql/p1_db_roles_least_privilege.sql`](../../sql/p1_db_roles_least_privilege.sql)：扩展算法/模型/法规追溯字段、`ehs_audit_log` 触发器只追加审计、PG GIN 全文索引、`ehs_async_task` 与渐进式多租户 `tenant_id`（无法确认归属的历史行标为 `UNASSIGNED_LEGACY`）。
- 完整架构与实测细节分别记录于 [`docs/architecture/data-boundaries.md`](../architecture/data-boundaries.md) 与 [`docs/operations/observability.md`](../operations/observability.md)。

---

## 3. 依赖与数据库兼容性影响

- **新增 Maven 依赖**：`spring-boot-starter-actuator`、`io.micrometer:micrometer-registry-prometheus`、`maven-enforcer-plugin:3.5.0`。
- **Flyway V5**：遵循“禁止就地篡改 `V1~V4`”红线，纯增量新增 `V5__p1_production_engineering.sql`；`V5` 在 PostgreSQL 16.16 与 `glihub_p1_test` 库实测一次迁移成功。
- **向后兼容**：单企业存量用户及种子机构自动映射 `tenant_id = 'default-enterprise'`；边缘离线无 AI 模式（`core`）无需任何额外依赖即可启动。

---

## 4. 自动化测试与构建实际结果

| 验证项目 | 执行命令 | 实测结果 |
| --- | --- | --- |
| Backend DI + P0 + P1 集成测试 | `DB_URL=jdbc:postgresql://localhost:5432/glihub_p1_test ./mvnw test -Dtest=BackendDependencyInjectionTest,DeterministicSafetyEngineGoldenTest,OfficeUploadSecurityTest,EdgeSecurityAndReliabilityTest,P1ProductionEngineeringTest` | **19/19 PASS**（0 失败，0 跳过；含 PostgreSQL `glihub_ai` 只读角色验证、`ehs_audit_log` 触发器拦截、队列 HTTP 429、跨租户 HTTP 403、证据篡改 HTTP 409、边缘跨租户防伪造 403+DLQ、WebSocket 握手鉴权、Actuator Prometheus 权限校验） |
| 端云全链路 E2E 回归 | 启动临时 `ai-service:18090` 并执行 `./mvnw test -Dtest=GliHubV2ClosedLoopE2ETest` | **1/1 PASS**（输出 `=== GLIHUB_3_0_SPRING_BOOT_4_2_JDK_25_E2E_PASSED ===`） |
| Backend 打包与 Enforcer | `./mvnw clean package -DskipTests` | **PASS**（Enforcer 3 条规则全过，生成 `target/glihub-backend.jar` `76M`） |
| Frontend 生产构建 | `cd frontend && npm run build:prod` | **PASS**（Vite `6.4.6` 转换 1944 个模块无报错） |
| AI Service 自检与 P1 单测 | `cd ai-service && ./.venv/bin/python verify_v3_plugins.py && ./.venv/bin/python test_p1_runtime_and_rag.py` | **PASS**（0-plugin + cpu-int8 `rss_memory_mb=373.78MB`；`test_p1_runtime_and_rag.py` 5/5 OK） |
| Edge YOLO26 P0 + P1 单测 | `cd edge-yolo26 && ./.venv/bin/python test_p0_edge.py && ./.venv/bin/python test_p1_stream_and_metrics.py` | **PASS**（`test_p0_edge.py` 2/2 OK；`test_p1_stream_and_metrics.py` 3/3 OK） |
| ONNX 模型性能与一致性评估 | `./ai-service/.venv/bin/python scripts/evaluate_models.py --max-images 16 --out-json data/eval/model_validation_report.json` | **PASS**（6 个模型 P50/P95/FPS/FP32-Parity 实测完成，真实精度标为 `PENDING_LABELED_DATASET`） |
| Compose 全 Profile 静态校验 | `docker compose [--profile ...] config --quiet`（8 档） | **PASS**（`core`/`cpu-int8`/`ai-lite`/`ai-standard`/`local-q4`/`gpu`/`edge`/`observability` 全部退出码 0） |

---

## 5. 未解决问题、外部阻塞与回滚方案

1. **未解决问题与外部阻塞**：
   - Docker Desktop 守护进程未在当前校验机运行，因此多阶段容器镜像实际构建（`npm ci`、`uv sync --frozen`）、Nginx `/actuator/prometheus` 403 实机响应及 Prometheus/Grafana 容器抓取处于 **`BLOCKED`**；
   - 缺少真实 NVIDIA CUDA / Windows DirectML / Linux x86 OpenVINO 硬件及企业带标注工业视觉数据集，对应平台运行时及工业 P/R/F1/mAP 指标处于 **`PARTIAL`/`PENDING_LABELED_DATASET`**。
2. **回滚方案**：
   - **代码回滚**：使用 Git 回退对应 P1 提交或单独通过参数关闭特性（保持 `DEPLOY_PROFILE=cpu-int8`、单企业 `default-enterprise` 默认运行、不启用 `--profile observability`）；
   - **数据库回滚**：如仅需降级至 V4 状态，先使用 P0 验证过的 `glihub_cli.py backup` 快照恢复（生产切勿直接删除已有审计数据）；V5 追加字段与新表在兼容模式下均允许旧逻辑继续读写；若需撤除独立 PG 角色可执行 `DROP ROLE IF EXISTS glihub_migrator, glihub_app, glihub_ai, glihub_ops_ro;`。
