# Changelog

本项目的所有重要变更都将记录在此文件中。版本号遵循 [Semantic Versioning](https://semver.org/lang/zh-CN/) 规范，详细规则见 [版本管理规范](./docs/version-policy.md)。

## [Unreleased]

### Added
- 新增仓库根目录版本声明文件 `VERSION`（当前开发版本：`3.0.1-dev`）。
- 新增版本变更日志文件 `CHANGELOG.md`，建立 `[Unreleased]` 与正式版本归档规范。
- 新增版本管理文档 `docs/version-policy.md`、Release 发布 SOP `docs/release-process.md` 与正式 Release 模板 `docs/release-template.md`。
- 新增 GitHub Automatic Release Notes 配置文件 `.github/release.yml`（基于 GitHub 默认内置标签分类）。
- 新增轻量演进版项目技术文档体系：`AGENTS.md`（AI 编程代理协作规范与导航）、`docs/architecture.md`（架构与设计）、`docs/guide.md`（开发与部署指南）、`docs/reference.md`（接口与数据参考）及 `docs/release-and-status.md`（测试、发布索引与已知技术债）。
- 新增 Flyway `V4__p0_security_reliability_remediation.sql`（扩展评价溯源、边缘告警时间链、`ehs_edge_ingest_dlq` 死信队列、每设备 HMAC 凭证与 Ed25519 签名 OTA 任务字段）。
- 新增纯 Java 确定性评价引擎 `DeterministicSafetyEngine`（完整保留 Dow F&EI/LEC/TNT/SCL 公式并支持 `/ehs/evaluate/compute` 与 AI 参数消毒）、`OfficeFileSecurityValidator`、`EdgeSecurityService`、`OtaManifestSigner` 与 `frontend/nginx.tls.conf.example`。
- 新增 P0 合规与整改交付文档：`THIRD_PARTY_NOTICES.md`、`docs/compliance/{third-party-licenses,model-license-matrix}.md`、`docs/remediation/p0-{audit,report,acceptance}.md`。
- `scripts/glihub_cli.py` 新增一致性备份演练（`backup-drill`）、Ed25519 密钥生成/签名（`ota-keygen`/`ota-sign`）与 `--strict-commercial` 安装开关。

- **P2 架构优化与可持续工程化（`P2-01` ~ `P2-05`）**：
  - `P2-01`：前端渐进式 TypeScript 迁移，引入 `typescript` (`5.8.3`)、`vue-tsc`、`eslint` 10（`+ vue-eslint-parser`）、`prettier`、`vitest` (`5.1.2`)、`playwright` (`1.66.0`) 与 `zod` (`^4.6.7`)；新增 `scripts/generate_openapi_types.py` 从 `docs/contracts/openapi-v3.json` 生成强类型契约；迁移 7 个核心 JS 模块至 `.ts` 及 6 个核心业务 Vue 组件至 `<script setup lang="ts">`，补充 >53-bit 大整数保护与 Vitest/Playwright 测试。
  - `P2-02`：后端 JSON 契约统一，全量移除 `fastjson2` 依赖并删除 10 个确认废弃/冗余 Java 工具类；标准化为 Spring Boot 4.2 原生 Jackson 3（`tools.jackson.databind`），新增 `SafeJsLongSerializer`、`JacksonContractConfig`、`JacksonJsonRedisSerializer`、`JsonUtils` 与全链路响应头 `X-Contract-Version: 3.0`；AI 与边缘节点对齐结构化错误信封（`detail/code/msg/traceId`）并新增 `ContractAndJsonUnificationTest`。
  - `P2-03`：实测驱动 JVM 与系统资源优化，基于 `scripts/benchmark_system.py` 将容器默认 `JVM_GC_OPTS` 由 ZGC 调整为 `-XX:+UseG1GC -XX:MaxGCPauseMillis=50` 并保留 `-XX:+UseCompactObjectHeaders` 与容器内存比例参数（`performance` 档仍可切换 ZGC）；参数化 HikariCP、Lettuce（`max-wait: 3000ms`）、Tomcat、`AiCallResilienceGuard` 舱壁及 Python ORT/OpenCV 线程上限（`ORT_INTRA_THREADS` / `ORT_INTER_THREADS` / `OPENCV_NUM_THREADS`）；新增 `deploy/profiles/{lite,standard,performance}.env` 单 Compose 三级资源档位与 `glihub_cli.py resource-profile`。
  - `P2-04`：完善 `.github/workflows/{ci,security-supply-chain,release}.yml`（全部第三方 Action 固定 40 位 Commit SHA，覆盖 JDK 21 & 25 矩阵、路径变更过滤与人工门禁 Release），新增 `scripts/supply_chain_guard.py` 生成五域 CycloneDX 1.5 SBOM（`glihub_cli.py sbom` / `release-bundle`），建立 `security/vulnerability-exceptions.json` 与 `.trivyignore.yaml` 例外台账。
  - `P2-05`：为 `sql/glihub*.sql` 历史脚本添加归档横幅，新增 5 篇 `docs/architecture/adr/`、`docs/operations/performance-tuning.md` 及 P2/三阶段汇总报告（`docs/remediation/{p2-audit,p2-report,p2-acceptance,final-report}.md`）。

- 新增 `BackendDependencyInjectionTest` 后端 P1 依赖注入、生命周期、过滤器去重与事务契约自动化测试套件。
- **P1 生产工程化（`P1-01` ~ `P1-06`）**：
  - `P1-01`：引入 Maven Enforcer (`3.5.0`)、`ai-service/uv.lock`（116 包）、`edge-yolo26/uv.lock`（87 包）、`frontend/Dockerfile` `npm ci` 锁构建、Docker Compose `ai-lite`/`ai-standard`/`gpu`/`observability` Profile 与镜像版本参数化，以及 ONNX 模型元数据扩展（Opset/IR/EP）。
  - `P1-02`：新增 `ai-service/core/unified_runtime.py` 统一推理运行时（`BoundedSemaphore` + `ThreadPoolExecutor` + 512MB LRU 淘汰）与 `ai-service/eval/model_validator.py` / `scripts/evaluate_models.py` 模型评估框架。
  - `P1-03`：新增 `AiCallResilienceGuard`（并发舱壁、令牌桶限流、熔断与 GET 受控重试）、Flyway `V5__p1_production_engineering.sql`、`EhsAsyncTaskService` 持久化有界异步任务队列表（`ehs_async_task`）及 `edge-yolo26/core/stream_reader.py` 多路 RTSP 独立隔离与断线重连。
  - `P1-04`：补全四大评价版本化追溯快照（`formula_version`/`coefficient_version`/`standard_reference`/`calculation_steps`）、视觉告警模型追溯与人工复核（`/ehs/vision/alerts/{alertId}/{review,evidence}`）、不可变追加写 SHA256 哈希链审计表 `ehs_audit_log`（PostgreSQL 触发器禁止 `UPDATE`/`DELETE`）及 RAG 法规时效过滤与 Prompt Injection 防护。
  - `P1-05`：新增 Spring Boot Actuator + Micrometer Prometheus、`/api/v1/{ready,metrics}`（AI）、`/api/{ready,metrics}`（Edge）、`TraceIdFilter` `X-Request-Id` 全链路关联日志及可选 `observability` Profile（Prometheus v3.2.1 + Grafana 11.5.2）。
  - `P1-06`：新增 `sql/p1_db_roles_least_privilege.sql` 最小权限数据库角色基线、`TenantAccessGuard` 渐进式多租户隔离与 WebSocket `/ws/alerts` 认证令牌及租户广播隔离。
  - 新增 `P1ProductionEngineeringTest`（6/6 PASS）、`ai-service/test_p1_runtime_and_rag.py`（5/5 OK）及 `edge-yolo26/test_p1_stream_and_metrics.py`（3/3 OK）。

### Changed
- 完善 `README.md`，补充版本与发布信息、技术文档导航表，对齐工具链版本描述（`Node.js 24+ LTS` / `Python 3.11+`）并同步更新仓库目录结构说明。
- `ai-service` 与 `edge-yolo26` 全量插件/模型清单补齐开源许可证与商业使用元数据，并增加 `COMPLIANCE_MODE=commercial-strict` 受限模型运行门禁。
- 重构 `edge-yolo26/sync/offline_queue.py` 与 `EhsEdgeService`，禁止环形队列淘汰未确认关键告警，落实逐事件事务提交后 ACK 与死信重放。

- 完成后端 P1 Spring 依赖注入与生命周期全面重构（清理 `DI-01` ~ `DI-08`）：全部 46 个后端类统一迁移为构造器注入（0 处 `@Autowired`/`@Resource` 字段注入），移除所有 EHS Controller 对 Mapper/`JdbcTemplate` 的直连；将 `SysConfigServiceImpl` / `SysDictTypeServiceImpl` 预热迁移至 `SmartInitializingSingleton`、`PermitAllUrlProperties` 改为纯元数据扫描、关闭 `JwtAuthenticationTokenFilter` 重复 Servlet 注册并以 `CorsConfigurationSource` 替代 `CorsFilter`、`DataSourceAspect` 改为 `@ConditionalOnBean(DynamicDataSource.class)`；全部 `@Transactional` 补齐 `rollbackFor = Exception.class` 并将 `EhsClosedLoopService` 外部 HTTP 调用移出数据库事务（写操作收拢至 `TransactionTemplate`，告警 WebSocket 提交后广播）；`AiServiceClient` 从已弃用的 `RestTemplate` 重构为 Spring `RestClient` + 复用 JDK `HttpClient`；补齐全部 `@Value` 默认值与 `SpringUtils.getAopProxy` 安全兜底。

### Fixed
- 修复 `docker-compose.yml` 中 `pgvector/pgvector:pg18` 卷挂载路径（`PGDATA=/var/lib/postgresql/18/docker`，挂载 `/var/lib/postgresql`），补充 Valkey `--appendfsync everysec` 与 `edge_data` 持久卷。
- 修复样本路径解析在缺少外部 `yolov5target-main` 目录时对 `./data/calib_samples/` 样本的自动回退。

### Removed
- 移除 `.env.example` 中硬编码默认 `EDGE_SHARED_TOKEN` 示例口令。

### Security
- 后端升级 Apache POI `4.1.2` -> `5.4.1`（覆盖 `CVE-2025-31672`），并在 P2-02 彻底移除 `fastjson2` 依赖统一收敛至 Jackson 3（消除 JDK 25 `sun.misc.Unsafe::arrayBaseOffset` 弃用告警与潜在多态反序列化面）；通过 `supply_chain_guard.py` 强制校验密钥、本机路径、模型 SHA-256、Action 固定 SHA 与例外台账有效期。
- 前端核心 API/状态管理升级为 `TypeScript 5.8 + Zod ^4.6.7`，消除全部高危/严重级生产 npm 漏洞；`nginx:1.27-alpine` -> `1.28-alpine` 升级并锁定安全响应头。
- 前端基础镜像升级 `nginx:1.27-alpine` -> `1.28-alpine`，补充安全响应头与 SSE/WebSocket 代理配置；锁定 npm `overrides` 消除 High/Critical 漏洞。
- 边缘网关接入升级为每设备独立凭证 + AES-256-GCM 存储 + HMAC-SHA256 + 时间窗 + Redis/本地 Nonce 防重放；OTA 升级引入 Ed25519 签名、防回滚、ONNX 推理自检与自动回滚。

### Known Issues
- 宿主机 Docker Daemon 未启动导致容器镜像构建、PG18/Nginx 1.28 运行态与 `--profile observability` 实时监控验证保持 `BLOCKED`；外部 `trivy`、`osv-scanner` 与 `cosign` CLI 未在本机预装，CI 扫描与 Provenance/Cosign 签名将在 GitHub Actions 运行时生效；前端 `npm audit --omit=dev` 仅存 `echarts <6.1.0` 1 项 moderate（另含 3 类 dev 链路 moderate 均已登记在 `security/vulnerability-exceptions.json`）；真实工业标注数据集、GPU 硬件与 Windows/Linux ARM64 实机回归待补齐（模型精度指标状态为 `PENDING_LABELED_DATASET`）。

## [v3.0.0] - 2026-11-27

> 对应 Git Tag `v3.0.0`（Commit `8c3c1fb5`，`Merge pull request #3 from Zervan29131/dev`；包含前序提交 `4b936ef5` / PR #2 合入的 AI 服务与编排基线）。

### Added
- 新增独立可脱离中心运行的 Ultralytics YOLO26 边缘计算节点（`edge-yolo26/`），支持 `detect` / `pose` / `seg` / `obb` 四任务 ONNX 无 NMS INT8 推理、SQLite WAL 断网续传、Polygon ROI 电子围栏与 `:8091` 本地调试台。
- 新增 `ai-service/` 七层开源模型模块化选装体系（`mod-yolov5`、`mod-yolo26`、`mod-rfdetr`、`mod-yoloe`、`mod-vlm`、`mod-llm-rag`、`mod-ocr`）与低精度推理管理核心（`PrecisionManager`），支持 0 选装安全降级与纯 CPU `cpu-int8` 推理。
- 新增多 Profile 容器编排 `docker-compose.yml`、环境变量模板 `.env.example`、跨平台工程基线配置 `.editorconfig` / `.gitattributes` 以及统一命令行运维工具 `scripts/glihub_cli.py`。

- **P2 架构优化与可持续工程化（`P2-01` ~ `P2-05`）**：
  - `P2-01`：前端渐进式 TypeScript 迁移，引入 `typescript` (`5.8.3`)、`vue-tsc`、`eslint` 10（`+ vue-eslint-parser`）、`prettier`、`vitest` (`5.1.2`)、`playwright` (`1.66.0`) 与 `zod` (`^4.6.7`)；新增 `scripts/generate_openapi_types.py` 从 `docs/contracts/openapi-v3.json` 生成强类型契约；迁移 7 个核心 JS 模块至 `.ts` 及 6 个核心业务 Vue 组件至 `<script setup lang="ts">`，补充 >53-bit 大整数保护与 Vitest/Playwright 测试。
  - `P2-02`：后端 JSON 契约统一，全量移除 `fastjson2` 依赖并删除 10 个确认废弃/冗余 Java 工具类；标准化为 Spring Boot 4.2 原生 Jackson 3（`tools.jackson.databind`），新增 `SafeJsLongSerializer`、`JacksonContractConfig`、`JacksonJsonRedisSerializer`、`JsonUtils` 与全链路响应头 `X-Contract-Version: 3.0`；AI 与边缘节点对齐结构化错误信封（`detail/code/msg/traceId`）并新增 `ContractAndJsonUnificationTest`。
  - `P2-03`：实测驱动 JVM 与系统资源优化，基于 `scripts/benchmark_system.py` 将容器默认 `JVM_GC_OPTS` 由 ZGC 调整为 `-XX:+UseG1GC -XX:MaxGCPauseMillis=50` 并保留 `-XX:+UseCompactObjectHeaders` 与容器内存比例参数（`performance` 档仍可切换 ZGC）；参数化 HikariCP、Lettuce（`max-wait: 3000ms`）、Tomcat、`AiCallResilienceGuard` 舱壁及 Python ORT/OpenCV 线程上限（`ORT_INTRA_THREADS` / `ORT_INTER_THREADS` / `OPENCV_NUM_THREADS`）；新增 `deploy/profiles/{lite,standard,performance}.env` 单 Compose 三级资源档位与 `glihub_cli.py resource-profile`。
  - `P2-04`：完善 `.github/workflows/{ci,security-supply-chain,release}.yml`（全部第三方 Action 固定 40 位 Commit SHA，覆盖 JDK 21 & 25 矩阵、路径变更过滤与人工门禁 Release），新增 `scripts/supply_chain_guard.py` 生成五域 CycloneDX 1.5 SBOM（`glihub_cli.py sbom` / `release-bundle`），建立 `security/vulnerability-exceptions.json` 与 `.trivyignore.yaml` 例外台账。
  - `P2-05`：为 `sql/glihub*.sql` 历史脚本添加归档横幅，新增 5 篇 `docs/architecture/adr/`、`docs/operations/performance-tuning.md` 及 P2/三阶段汇总报告（`docs/remediation/{p2-audit,p2-report,p2-acceptance,final-report}.md`）。

- 新增 `BackendDependencyInjectionTest` 后端 P1 依赖注入、生命周期、过滤器去重与事务契约自动化测试套件。

### Changed
- 后端中台（`backend/`）升级至 Spring Boot 4.2.0、OpenJDK 25 LTS（兼容 JDK 21 LTS）、HikariCP 连接池、Flyway 数据库迁移与 OpenAPI 3.1 接口文档。
- 前端工作台（`frontend/`）升级至 Vue 3.5、Vite 6.4、Element Plus 与 Pinia，并配套边缘管理与模型选装中心界面。
- 统一 `backend/pom.xml`、`backend/src/main/resources/application.yml`、`frontend/package.json`、`ai-service/pyproject.toml`、`ai-service/main.py` 与 `edge-yolo26/pyproject.toml` 版本号为 `3.0.0`。

### Removed
- 移除 `ai-service/adapters/` 下旧版分散模型适配器文件，统一收拢重构至 `ai-service/plugins/mod_*/`。

### Known Issues
- 该版本对应的历史 Git Tag `v3.0.0` 为 Lightweight Tag；自后续版本起按 [版本管理规范](./docs/version-policy.md) 统一采用 Annotated Tag（`git tag -a`）。

## [v2.0.0] - 2026-11-27

> 对应 Git Tag `v2.0.0`（Commit `f1d88db2`，`Merge pull request #1 from Zervan29131/refactor/clean-v2`）。

- **P2 架构优化与可持续工程化（`P2-01` ~ `P2-05`）**：
  - `P2-01`：前端渐进式 TypeScript 迁移，引入 `typescript` (`5.8.3`)、`vue-tsc`、`eslint` 10（`+ vue-eslint-parser`）、`prettier`、`vitest` (`5.1.2`)、`playwright` (`1.66.0`) 与 `zod` (`^4.6.7`)；新增 `scripts/generate_openapi_types.py` 从 `docs/contracts/openapi-v3.json` 生成强类型契约；迁移 7 个核心 JS 模块至 `.ts` 及 6 个核心业务 Vue 组件至 `<script setup lang="ts">`，补充 >53-bit 大整数保护与 Vitest/Playwright 测试。
  - `P2-02`：后端 JSON 契约统一，全量移除 `fastjson2` 依赖并删除 10 个确认废弃/冗余 Java 工具类；标准化为 Spring Boot 4.2 原生 Jackson 3（`tools.jackson.databind`），新增 `SafeJsLongSerializer`、`JacksonContractConfig`、`JacksonJsonRedisSerializer`、`JsonUtils` 与全链路响应头 `X-Contract-Version: 3.0`；AI 与边缘节点对齐结构化错误信封（`detail/code/msg/traceId`）并新增 `ContractAndJsonUnificationTest`。
  - `P2-03`：实测驱动 JVM 与系统资源优化，基于 `scripts/benchmark_system.py` 将容器默认 `JVM_GC_OPTS` 由 ZGC 调整为 `-XX:+UseG1GC -XX:MaxGCPauseMillis=50` 并保留 `-XX:+UseCompactObjectHeaders` 与容器内存比例参数（`performance` 档仍可切换 ZGC）；参数化 HikariCP、Lettuce（`max-wait: 3000ms`）、Tomcat、`AiCallResilienceGuard` 舱壁及 Python ORT/OpenCV 线程上限（`ORT_INTRA_THREADS` / `ORT_INTER_THREADS` / `OPENCV_NUM_THREADS`）；新增 `deploy/profiles/{lite,standard,performance}.env` 单 Compose 三级资源档位与 `glihub_cli.py resource-profile`。
  - `P2-04`：完善 `.github/workflows/{ci,security-supply-chain,release}.yml`（全部第三方 Action 固定 40 位 Commit SHA，覆盖 JDK 21 & 25 矩阵、路径变更过滤与人工门禁 Release），新增 `scripts/supply_chain_guard.py` 生成五域 CycloneDX 1.5 SBOM（`glihub_cli.py sbom` / `release-bundle`），建立 `security/vulnerability-exceptions.json` 与 `.trivyignore.yaml` 例外台账。
  - `P2-05`：为 `sql/glihub*.sql` 历史脚本添加归档横幅，新增 5 篇 `docs/architecture/adr/`、`docs/operations/performance-tuning.md` 及 P2/三阶段汇总报告（`docs/remediation/{p2-audit,p2-report,p2-acceptance,final-report}.md`）。

- 新增 `BackendDependencyInjectionTest` 后端 P1 依赖注入、生命周期、过滤器去重与事务契约自动化测试套件。

### Changed
- 完成仓库工程结构清理与规范化重构，核心源码与数据库脚本统一组织为 `backend/`、`frontend/` 与 `sql/` 目录，并新增根目录 `.gitignore`。

### Removed
- 清理早期多套并存的备份目录与 IDE 本地配置残留（`GliHub-back/`、`GliHub-front/`、`front/`、`ruoyi-*`、`ruoyilog/`、`.idea/` 等）。

## [v1.0.1] - 2026-11-27

> 对应 Git Tag `v1.0.1`（Commit `14243c62`，提交前后端备份）。

### Added
- 提交早期前后端工程源码、数据脚本及基础文档初始基线备份（按仓库现存 Git Tag `v1.0.1` 追溯）。

[Unreleased]: https://github.com/Zervan29131/GliHub/compare/v3.0.0...HEAD
[v3.0.0]: https://github.com/Zervan29131/GliHub/compare/v2.0.0...v3.0.0
[v2.0.0]: https://github.com/Zervan29131/GliHub/compare/v1.0.1...v2.0.0
[v1.0.1]: https://github.com/Zervan29131/GliHub/releases/tag/v1.0.1
