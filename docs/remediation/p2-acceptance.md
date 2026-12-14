# GliHub 3.0 P2 验收与三阶段综合回归矩阵（p2-acceptance）

- **状态定义**：
  - `PASS`：已由实际命令、测试输出或可核验产物在本工作区验证通过；
  - `PARTIAL`：代码、框架或自动化配置已落地并验证部分边界，仍依赖外部数据/远端环境补全最终闭环；
  - `BLOCKED`：受限于当前执行环境条件（如本机 Docker Daemon 未运行、本机未安装 Trivy/Cosign CLI），已在文档与脚本中给出完整复现路径且不伪报通过。

---

## 1. P2 分项任务验收矩阵（`P2-01` ~ `P2-05`）

| 任务编号 | 验收项 | 状态 | 实测命令与可核验依据 |
| --- | --- | --- | --- |
| **P2-01** | 前端渐进式 TypeScript、OpenAPI->TS、Zod v4、ESLint 10、Vitest & Playwright | **PASS** | `cd frontend && npm run typecheck && npm run lint && npm run test:unit && npm run build:prod && npm run test:e2e && python3 ../scripts/generate_openapi_types.py --input ../docs/contracts/openapi-v3.json --output src/types/openapi.generated.ts --check`：`vue-tsc` 0 错、`eslint --max-warnings=0` 0 警告、`vitest` 3 文件 8 用例全通过、`vite build` 2047 模块、Playwright Chrome 1/1 PASS、`OPENAPI_TS_SYNC_OK (1559 lines)`；`npm audit --omit=dev` 仅 1 项受控 moderate（`echarts <6.1.0`，已入台账） |
| **P2-02** | 后端移除 `fastjson2`、统一 Jackson 3、大整数/精度/契约头与 Valkey 安全失效 | **PASS** | `ContractAndJsonUnificationTest`（5/5 PASS），`fastjson` 在 `backend/`（除 `ContractAndJsonUnificationTest` 反向 `Class.forName` 断言与 `target/` 外）出现 `0` 次；`ai-service/test_p2_resource_and_contract.py`（3/3 OK）验证 `X-Contract-Version: 3.0` 与错误信封 |
| **P2-03** | JDK 21 字节码兼容验证、Pre/Post-P2 实测基准、容器 JVM 默认 `G1GC+CompactHeaders`、ORT/OpenCV 线程上限与三级资源档位 | **PASS** | `javap -v` 验证类文件 `major version: 65`（JDK 21）；`scripts/benchmark_system.py` 输出 Pre/Post 对比报告（`G1GC+CompactHeaders` 相比 `ZGC` 负载 RSS `409.75 MB` vs `763.03 MB`）；`glihub_cli.py resource-profile --tier lite` 与 3 档 `docker compose --env-file ... config -q` 通过 |
| **P2-04** | SHA 固定 GitHub Actions、五域 CycloneDX 1.5 SBOM、漏洞例外台账、受控 Release 包与 `SHA256SUMS` | **PASS（本机 CLI 工具链受限）** | `python3 scripts/glihub_cli.py sbom --verify` 生成 5 份 `.cdx.json`（Backend 149 / Frontend 528 / AI 116 / Edge 87 / Containers+Models 16）并通过 5 项守卫；`glihub_cli.py release-bundle` + `shasum -a 256 -c SHA256SUMS` 11/11 OK 且 0 个模型/私钥泄露；远端 Runner / Trivy / Cosign 将于 GitHub Actions 触发时运行 |
| **P2-05** | 删除 10 个废弃类、历史 SQL 归档标注、5 篇 ADR、文档与报告同步 | **PASS** | `BackendDependencyInjectionTest` + 全量回归 24/24 PASS、`supply_chain_guard.py --verify-only` 0 密钥/0 本机绝对路径、相对 Markdown 链接校验全通过 |

---

## 2. 三阶段 15 项综合验收矩阵（P0 + P1 + P2）

| # | 综合验收维度 | 状态 | 最新回归证据（全部于最后一次代码修改后执行） |
| --- | --- | --- | --- |
| 1 | 四大确定性安全算法结果一致性 | **PASS** | 后端 `DeterministicSafetyEngineGoldenTest`（5/5 PASS）+ 前端 Vitest `ehsCalc.spec.ts`（4/4 PASS）+ `GliHubV2ClosedLoopE2ETest` |
| 2 | 核心 EHS 系统无 AI 独立运行（0-AI） | **PASS** | 后端 6 个核心单测组合在无 `ai-service` 下全数启动与降级运行（24/24 PASS）；`ai-service/verify_v3_plugins.py` `zero_plugin_all_endpoints_200=true` |
| 3 | AI 插件按需安装、启用/禁用与降级 | **PASS** | `verify_v3_plugins.py`（7 插件全部就绪或优雅降级 `mod-rfdetr -> mod-yolo26`，RSS `377.0 MB <= 450 MB`）+ `test_p0_ai_compliance.py`（2/2 OK）+ Playwright AI 插件中心页 PASS |
| 4 | 边缘节点独立自治及断网续传 | **PASS** | `edge-yolo26/test_p0_edge.py`（2/2 OK）+ `EdgeSecurityAndReliabilityTest`（2/2 PASS）+ Playwright 边缘 ROI 画布与 OTA 页面 PASS |
| 5 | 重大告警持久化与幂等处理 | **PASS** | `test_p0_edge.py` 校验 SQLite WAL 不淘汰未 ACK 高危事件、低磁盘 JSONL 兜底与 DLQ；`EdgeSecurityAndReliabilityTest` 验证中心端事务提交后 ACK 与重复 `eventId` 幂等 |
| 6 | 模型 OTA 签名、自检及回滚 | **PASS** | `test_p0_edge.py` 验证 Ed25519 签名、防回滚、伪造签名拒绝与故障模型自动从 `.rollback/` 回滚 |
| 7 | PostgreSQL、SQLite 及 `./data/` 备份恢复 | **PASS** | `python3 scripts/glihub_cli.py backup-drill --source-db glihub_p2_test`：`drill_status=PASS`、`public_tables_verified=30`、`flyway_version="5"`、`verified_files=5`、`sqlite_online_backup_verified=true` |
| 8 | 多租户、不可变审计与数据库权限隔离 | **PASS** | `P1ProductionEngineeringTest`（6/6 PASS）验证 `ehs_audit_log` 触发器防篡改、`TenantAccessGuard`、`AiCallResilienceGuard` 熔断舱壁与 `/ws/alerts` 租户隔离 |
| 9 | AI 推理运行时、模型评估与质量门禁 | **PARTIAL** | 运行时探测/LRU 卸载/RAG 时效与基准耗时通过（`test_p1_runtime_and_rag.py` 5/5 OK、`evaluate_models.py` 基准脚本可执行）；**真实工业标注数据集精度评测尚未提供数据集（`PENDING_LABELED_DATASET`）**，GPU 硬件（CUDA/DirectML/OpenVINO）实机未测 |
| 10 | 前端构建、TS 类型检查及核心业务流 | **PASS** | `vue-tsc`、`eslint`、`vitest`（8/8）、`vite build`、`playwright`（1/1）与 OpenAPI TS 校验全部 PASS |
| 11 | API 契约与跨语言数据兼容性 | **PASS** | `ContractAndJsonUnificationTest`（5/5 PASS）+ `test_p2_resource_and_contract.py`（3/3 OK）+ `ehsSchemas.spec.ts`（>53-bit BigInt 字符串化保护 + Zod v4 校验） |
| 12 | 低算力环境资源使用情况与优化对比 | **PASS** | `scripts/benchmark_system.py` 实测 `g1gc_compact` 负载 RSS `409.75 MB`（相比 ZGC `763.03 MB` 降幅 `46.3%`），`edge-yolo26` 负载 RSS `196.83 MB`，`ai-service` RSS `350.97 MB` |
| 13 | Docker Compose 各认证 Profile 与层级 | **BLOCKED（运行态）** / **PASS（静态配置）** | 8 个 Profile（`core`/`cpu-int8`/`ai-lite`/`ai-standard`/`local-q4`/`gpu`/`edge`/`observability`）与 3 档资源变量通过 `docker compose config -q` 离线校验；**因本机 Docker Daemon 未启动，容器构建与实机启动状态为 `BLOCKED`** |
| 14 | 可观测性及故障状态报告 | **PASS（端点与指标）** / **BLOCKED（容器采集）** | 后端 Actuator Prometheus、AI `/api/v1/{ready,metrics}` 与 Edge `/api/{ready,metrics}`（含 `X-Request-Id` 与 `X-Contract-Version`）单测与基准 Scrape 通过；Prometheus/Grafana 容器实时抓图因 `DOCKER_DOWN` 保持 `BLOCKED` |
| 15 | GitHub Actions、SBOM、漏洞扫描与发布产物 | **PASS（本地可校验项）** | SHA 固定 3 套工作流就绪；`sbom --verify` 生成 5 域 CycloneDX 1.5 SBOM；`release-bundle` 产物 + `SHA256SUMS` 校验 11/11 OK；远端 CI Runner / Trivy / Cosign 需推送 GitHub 后触发执行 |
