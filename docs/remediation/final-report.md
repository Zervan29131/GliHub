# GliHub 3.0 工程安全与架构演进终期总报告（P0 + P1 + P2）

- **产品版本**：`3.0.1-dev`（基于 `v3.0.0` `8b434cb0`）
- **定位**：端云协同、插件化选装、低算力友好的工业 EHS 安全风控与应急决策支持平台（非 SIS/ESD 独立安全联锁系统）。

---

## 1. 三阶段全量整改任务总览

| 阶段 | 核心目标 | 任务项与最终状态 |
| --- | --- | --- |
| **P0 安全与可靠性基线** | 堵住高危依赖、许可证边界、算法防篡改、持久备份、告警可靠性与边缘认证 OTA | `P0-01` **PARTIAL**（POI 5.4.1/Nginx 1.28/上传防护已落地；Nginx 容器运行态 `BLOCKED`，`echarts` 等 4 项受控 moderate 入例外台账）· `P0-02` **PASS（合规审查项待法务签字）** · `P0-03` **PASS** · `P0-04` **PASS（PG18 容器重挂载未运行）** · `P0-05` **PASS** · `P0-06` **PASS**（详见 [`p0-acceptance.md`](./p0-acceptance.md)） |
| **P1 生产工程化与企业治理** | 锁依赖、统一运行时、舱壁熔断与异步任务、追溯防篡改、可观测、最小权限与租户隔离 | `P1-01` **PASS**（Darwin ARM64 认证/Linux amd64 CI 覆盖，Win/Linux ARM64 真机待测）· `P1-02` **PARTIAL**（运行时与评估框架 PASS，工业数据集精度 `PENDING_LABELED_DATASET`）· `P1-03` **PASS** · `P1-04` **PASS** · `P1-05` **PASS（容器采集 `BLOCKED`）** · `P1-06` **PASS**（详见 [`p1-acceptance.md`](./p1-acceptance.md)） |
| **P2 架构优化与可持续工程** | TS 渐进迁移、Jackson 3 单一契约、JVM/系统资源实测优化、SHA 固定 CI/CD 与 SBOM、清债与 ADR | `P2-01` **PASS** · `P2-02` **PASS** · `P2-03` **PASS** · `P2-04` **PASS（本地）** · `P2-05` **PASS**（详见 [`p2-acceptance.md`](./p2-acceptance.md)） |

---

## 2. 原始架构 vs 整改后架构差异

| 维度 | P0 前基线（`v3.0.0`） | P0+P1+P2 整改后（`3.0.1-dev`） |
| --- | --- | --- |
| **算法与 AI 边界** | 存在 LLM 直接替代或污染风险边界风险 | `DeterministicSafetyEngine` 锁死四大确定性算法 + Golden Master 测试 + AI 参数消毒 + `humanConfirmed` 门禁 |
| **依赖注入与 JSON 契约** | 多处 `@Autowired`/Controller 直连 Mapper、Transaction 内发 HTTP、Fastjson2 与 Jackson 混用 | 0 处字段注入、TransactionTemplate 边界隔离、全量移除 Fastjson2 收敛 Jackson 3（`3.1.8`）、`X-Contract-Version: 3.0`、>53-bit Long 字符串化 |
| **前端类型与质量保障** | 纯 JS 无类型、无单测与 E2E、存在旧版本漏洞 | TypeScript 5.8 + OpenAPI 自动生成类型 + Zod v4 运行时校验 + ESLint 10（0 警告）+ Vitest 5 + Playwright 1.66 + 核心 6 页 TS 迁移 |
| **JVM 与系统资源** | 硬编码 ZGC + 无界 `max-wait: -1ms` + 隐式 OpenCV/ORT 线程 | 实测默认 `G1GC + CompactObjectHeaders`（RSS 降 ~46%）+ 容器内存比例 + 有界连接池/舱壁 + ORT/OpenCV 显式线程上限 + `lite`/`standard`/`performance` 三档 |
| **边缘安全与可靠性** | 长期共享 `X-Edge-Token`、环形缓存可能丢告警、无签名模型更新 | 每设备 AES-GCM + HMAC + Nonce 防重放、SQLite WAL 不淘汰未 ACK 高危告警 + 事务 ACK + DLQ、Ed25519 签名 OTA 自动回滚 |
| **持久化与多租户安全** | `pgvector/pg18` 卷路径错位风险、超级用户直连、无审计防篡改 | PG18 `PGDATA` 对齐 + `pg_dump -Fc`/SQLite Online/SHA256 `backup-drill`、最小权限 SQL 角色、追加写哈希链 `ehs_audit_log` 触发器、`tenant_id` 渐进隔离 |
| **CI/CD 与供应链** | 无 `.github/workflows/`、无 SBOM、无漏洞例外机制 | 3 套全 SHA 固定工作流（含 JDK 21/25 矩阵）、5 域 CycloneDX 1.5 SBOM、`supply_chain_guard.py`、漏洞例外台账与禁带权重/密钥的 `release-bundle` |

---

## 3. 最终技术栈与锁定核心版本

- **后端中台**：OpenJDK `25.0.5.1`（编译 `--release 21`，classfile `major version 65`）、Spring Boot `4.2.0`、Jackson `3.1.8`、MyBatis `4.1.0`、PageHelper、Flyway（`V1~V5`，30 张业务表）、Apache POI `5.4.1`、JJWT `0.13.0`、SpringDoc OpenAPI `3.1`、Maven Enforcer `3.5.0`。
- **前端工作台**：Node `22+/24 LTS`、Vue `3.5.13`、TypeScript `5.8.3`、`vue-tsc 2.2.10`、Vite `6.4.6`、Element Plus `2.9.4`、Pinia `2.3.0`、ECharts `5.5.1`、Zod `^4.6.7`、ESLint `10.17.0`、Vitest `5.1.2`、Playwright `1.66.0`、Nginx `1.28-alpine`。
- **AI 与边缘**：Python `3.12+`、`uv` 锁定清单（`ai-service/uv.lock` 116 包、`edge-yolo26/uv.lock` 87 包）、FastAPI、ONNX Runtime、OpenCV（显式线程上限）、SQLite WAL、Ed25519（`cryptography`）。
- **基础设施**：PostgreSQL `18`（`pgvector/pgvector:pg18`）、Valkey `9-alpine`、可选 Ollama `0.6.2` / Prometheus `v3.2.1` / Grafana `11.5.2`。

---

## 4. 主要源码、废弃清理与配置变更

- **新增关键工程资产**：`DeterministicSafetyEngine`、`OfficeFileSecurityValidator`、`EdgeSecurityService`、`OtaManifestSigner`、`AiCallResilienceGuard`、`EhsAsyncTaskService`、`EhsAuditService`、`TenantAccessGuard`、`SafeJsLongSerializer` / `JacksonContractConfig` / `JacksonJsonRedisSerializer` / `JsonUtils`、Flyway `V4` & `V5`、`ai-service/core/unified_runtime.py`、`ai-service/eval/model_validator.py`、`edge-yolo26/core/stream_reader.py`、`frontend/src/{types,schemas,utils/ehsCalc.ts}`、`scripts/{benchmark_system.py,generate_openapi_types.py,supply_chain_guard.py,evaluate_models.py}`、`deploy/profiles/{lite,standard,performance}.env`、`security/vulnerability-exceptions.json`、`.github/workflows/{ci,security-supply-chain,release}.yml`、`docs/architecture/adr/ADR-001..005.md`。
- **已清理冗余代码（10 个废弃 Java 文件）**：`PropertyPreExcludeFilter`、`Md5Utils`、`Base64`、`TreeEntity`、`BusinessStatus`、`GlobalException`、`Arith`、`ExceptionUtil`、`BeanUtils`、`FastJson2JsonRedisSerializer`。

---

## 5. 安全漏洞修复与例外管理

- Apache POI `4.1.2 -> 5.4.1`（覆盖 `CVE-2025-31672`）+ OOXML 解析炸弹与 Zip 重复/超大条目拦截；
- `nginx:1.27-alpine -> 1.28-alpine`；彻底删除 `fastjson2`；
- 前端 `npm audit --omit=dev` 0 High/Critical，仅余 1 项 `runtime` moderate（`echarts <6.1.0`）与 3 项 `devDependency-only` moderate（`css-what`/`glob`/`minimatch`），均已登记在 [`security/vulnerability-exceptions.json`](../../security/vulnerability-exceptions.json) 与 [`.trivyignore.yaml`](../../.trivyignore.yaml)（有效期至 `2027-03-31`）。

---

## 6. 性能优化前后实测对比

在 `Darwin 27.2.0 arm64`（8C / OpenJDK `25.0.5.1`）同负载对比下：
- **默认 JVM 切换（`ZGC` -> `G1GC + CompactObjectHeaders`）**：后端负载常驻内存由基线 ZGC `793.80 MB` 降至 `409.75 MB`（降幅约 `48.4%`）；同一版本内 `g1gc_compact` 相比 `g1gc_nocompact`（`553.52 MB`）节省 `143.77 MB`；可重打包 JAR 体积由 `75.62 MB` 降至 `73.47 MB`。高并发/大内存服务器仍可在 `performance` 档位切回 `ZGC` 以获取更低 P99 延迟（实测 `36.619 ms`、`746.96 RPS`）。
- **AI & 边缘 CPU INT8（`yolo26n.int8.onnx`）**：`edge-yolo26` 热推理 P50 `36.75 ms` / P95 `39.02 ms`、Outbox 入队 P95 `0.403 ms`、RSS `196.83 MB`；`ai-service` 热推理 P50 `85.93 ms` / P95 `213.48 ms`、RSS `350.97 MB`。详情见 [`docs/operations/performance-tuning.md`](../operations/performance-tuning.md)。

---

## 7. 数据库迁移与 API 契约兼容性

- 所有结构演进严格通过 Flyway `V1~V5` 追加执行（共 30 张表），历史 `sql/glihub*.sql` 已加归档标识且未篡改 `V1~V5`。
- 前后端及 Python 均对齐 `X-Contract-Version: 3.0`；Valkey 缓存对历史 `fastjson2` 残留数据采用安全解析失败单 Key 自动失效；前端通过 `protectLargeIntegersInJson` 与 `SafeJsLongSerializer` 保持大整数无损兼容。

---

## 8. 软件与模型许可证及待确认事项

- 核心自研代码（Java/Vue/CLI/Guard）均为宽松开源许可；**关键受限资产**在于 Ultralytics (`AGPL-3.0-only` / Ultralytics Enterprise) 与 Qwen/YOLOv5 权重（详见 [`THIRD_PARTY_NOTICES.md`](../../THIRD_PARTY_NOTICES.md) 与 [`model-license-matrix.md`](../compliance/model-license-matrix.md)）。
- 生产商用前需法务/维护者确认：如不购买 Ultralytics 商业授权，应使用 `COMPLIANCE_MODE=commercial-strict` 禁用受限插件或替换为纯商用友好自训权重；公开 `release-bundle` 已通过工具门禁强制排除全部 `.onnx`/`.pt`/`.gguf` 模型文件。

---

## 9. 官方支持与认证部署矩阵

| 架构 / 方式 | 官方定位 | 验证状态 |
| --- | --- | --- |
| `core`（0-AI 纯底座） | **官方支持** | 宿主机 JDK 25 + PG + Valkey 全量单测验证通过 |
| `ai-lite` / `cpu-int8` / `ai-standard` | **官方支持（无独显 CPU 首选）** | Darwin ARM64 实测通过；Linux amd64 通过 CI 定义 |
| `edge`（独立节点） | **官方支持** | 单目录 + SQLite + INT8 ONNX + OTA 实测通过 |
| `local-q4` / `gpu` | **实验性/可选增强** | 依赖 Ollama / NVIDIA CUDA 容器环境，实机 GPU 未测 |
| Windows WSL2 / Linux ARM64 物理工控机 | **待实机复测** | 当前仅提供跨平台锁文件与理论支持，未完成真机端到端回归 |

---

## 10. 最终全量验证执行记录（最新代码后）

| 测试 / 校验项 | 实际执行结果 |
| --- | --- |
| 后端 `clean package` + Enforcer + `build-info` + `javap` | **PASS**（4.48s，226 源码文件，`major version: 65`） |
| 后端 P0/P1/P2 核心单测组合（6 套件） | **PASS**（**24/24**：`BackendDependencyInjectionTest` 2/2、`P1ProductionEngineeringTest` 6/6、`EdgeSecurityAndReliabilityTest` 2/2、`OfficeUploadSecurityTest` 4/4、`ContractAndJsonUnificationTest` 5/5、`DeterministicSafetyEngineGoldenTest` 5/5） |
| 后端 + 临时 `ai-service`（`:18090`）闭环集成测试 | **PASS**（`GliHubV2ClosedLoopE2ETest` 1/1，耗时 15.48s） |
| PostgreSQL + SQLite 一致性备份演练 (`backup-drill`) | **PASS**（30 张表、Flyway v5、5 份哈希校验文件、`sqlite_online_backup_verified=true`） |
| 前端 TypeScript / Lint / Vitest / Vite / Playwright / OpenAPI TS | **PASS**（`vue-tsc` 0 错、`eslint` 0 警告、`vitest` 8/8、Playwright Chrome 1/1、`vite build` 2047 模块、`OPENAPI_TS_SYNC_OK`） |
| Python AI Service 套件 & 锁文件校验 | **PASS**（`uv lock --check` 116 包、`verify_v3_plugins.py` 377MB、`test_p0` 2/2、`test_p1` 5/5、`test_p2` 3/3） |
| Python Edge 节点套件 & 锁文件校验 | **PASS**（`uv lock --check` 87 包、`test_p0_edge.py` 2/2、`test_p1_stream_and_metrics.py` 3/3） |
| Compose 8 Profile + 3 资源档位离线校验 | **PASS**（`docker compose config -q` 全数通过） |
| 供应链守卫 (`sbom --verify`) & Release 包校验 | **PASS**（5 域 SBOM、`release-bundle` 0 模型/密钥泄露、`shasum -a 256 -c SHA256SUMS` 11/11 OK） |

---

## 11. 已知限制与剩余技术债务

1. **Docker Daemon 未运行**：容器镜像构建、Compose 运行时启动及 Prometheus/Grafana 实时抓图均为 `BLOCKED`。
2. **工业场景真值数据集缺口**：安全帽/入侵/跌倒/电子围栏工业样本精度保持 `PENDING_LABELED_DATASET`。
3. **非关键性编码技术债**：`ai-service/api/routes.py` 仍存在模块级全局变量直接引用；本地开发端口存在后端默认 `8080` 与前端代理/Edge 默认 `8081` 的历史约定差异；前端保留了非核心系统管理页面的 `.js` 共存实现（渐进迁移策略）。
4. **外部扫描工具本地缺失**：`trivy` / `osv-scanner` / `cosign` 未在本机安装，需在 GitHub Actions 运行时完成远端扫描与签名存证。

---

## 12. 升级与回滚指南

- **由 `v3.0.0` 升级至 `3.0.1-dev`**：
  1. 使用 `python3 scripts/glihub_cli.py backup` 备份现网库与 `./data/`；
  2. 拉取代码并按环境执行 `python3 scripts/glihub_cli.py resource-profile --tier standard --apply`；
  3. 确保新增必需密钥（`JWT_SECRET`、`EDGE_MASTER_KEY` 等）通过 `.env` 注入，启动后 Flyway 自动迁移 `V4` / `V5`。
- **回滚**：停止容器后使用 `glihub_cli.py restore <backup.tar.gz> --confirm-overwrite` 恢复备份快照并切回上一稳定 Tag `v3.0.0`。

---

## 13. 发布准备情况结论

- **工程架构与核心确定性平台**：**已具备开源及受控内部验证发布条件（READY FOR CONTROLLED PRE-RELEASE / `v3.0.1-rc`）** — 核心评价算法 0 漂移、0-AI 模式完全独立、全栈构造器注入/Jackson 3/TS+Zod/SBOM 全部通过本地自动化门禁。
- **生产全面商用交付前置阻断条件**：在正式面向外部客户封闭商业交付前，仍必须完成以下 4 项动作：**（1）启动 Docker Daemon 完成容器全栈与可观测栈联调验收；（2）合入远端 GitHub Actions 完成 Trivy 扫描与 JDK 21/25 云端流水线实战验证；（3）补充现场真实工业标注数据集完成模型 Precision/Recall/mAP 签字验收；（4）针对 Ultralytics AGPL-3.0 与存量权重完成商业授权或商用等价替代确认。**
