# AGENTS.md — GliHub AI 编程代理协作规范

本文件面向 Codex、Antigravity 等 AI 编程代理及协作者，仅提供**上下文导航、常用命令、修改红线与文档同步约束**；详细设计、配置与接口定义请直接查阅 `docs/` 权威文档，禁止在此重复拷贝正文。

---

## 1. 项目定位与文档索引

**GliHub 3.0** 是面向石油化工、危化品储运与制造企业的端云协同 AI 工业安全风控与应急决策平台（当前开发版本见 [`VERSION`](./VERSION)，最新正式发布 `v3.0.0`）。

| 目标需求 | 查阅文档 |
| --- | --- |
| 了解系统架构、端云数据流、目录职责、核心实现与关键技术决策 | [`docs/architecture.md`](./docs/architecture.md) |
| 搭建本地环境、配置环境变量、扩展插件/模块、Docker/源码/边缘部署与排错 | [`docs/guide.md`](./docs/guide.md) |
| 查询 REST/WebSocket/SSE/Edge/AI 接口、CLI 命令、插件契约与数据库表结构 | [`docs/reference.md`](./docs/reference.md) |
| 查看验证矩阵、已知问题/技术债（含 DI 审查）、发版索引与演进规划 | [`docs/release-and-status.md`](./docs/release-and-status.md) |
| 第三方开源许可证、模型/数据集授权矩阵与 NOTICE | [`THIRD_PARTY_NOTICES.md`](./THIRD_PARTY_NOTICES.md) · [`docs/compliance/third-party-licenses.md`](./docs/compliance/third-party-licenses.md) · [`docs/compliance/model-license-matrix.md`](./docs/compliance/model-license-matrix.md) |
| P0 / P1 / P2 整改报告与总报告 | [`docs/remediation/p0-report.md`](./docs/remediation/p0-report.md) · [`p1-report.md`](./docs/remediation/p1-report.md) · [`p2-report.md`](./docs/remediation/p2-report.md) · [`p2-acceptance.md`](./docs/remediation/p2-acceptance.md) · [`final-report.md`](./docs/remediation/final-report.md) |
| P1/P2 专题、性能调优与 ADR | [`docs/deployment/compatibility-matrix.md`](./docs/deployment/compatibility-matrix.md) · [`docs/ai/model-validation.md`](./docs/ai/model-validation.md) · [`docs/architecture/data-boundaries.md`](./docs/architecture/data-boundaries.md) · [`docs/operations/observability.md`](./docs/operations/observability.md) · [`docs/operations/performance-tuning.md`](./docs/operations/performance-tuning.md) · [`docs/architecture/adr/`](./docs/architecture/adr/README.md) |
| 版本号规范、Release SOP 与变更历史 | [`docs/version-policy.md`](./docs/version-policy.md) · [`docs/release-process.md`](./docs/release-process.md) · [`CHANGELOG.md`](./CHANGELOG.md) |

---

## 2. 核心目录与模块职责速查

| 目录 / 文件 | 技术栈 | 核心职责 |
| --- | --- | --- |
| `backend/` | OpenJDK 25 LTS（`release=21`）· Spring Boot `4.2.0` · Jackson 3 · MyBatis `4.1.0` · Flyway | RBAC 权限中台、EHS 闭环编排、边缘接入网关（`/ehs/edge/*`）、动态风险联动、TNT 空间影响计算、`X-Contract-Version: 3.0` 统一契约与 WebSocket 告警广播 |
| `frontend/` | Vue `3.5` · TypeScript `5.8` · Vite `6.4` · Zod `4.6` · Vitest/Playwright | 管理工作台、态势指挥舱、四大确定性安全评价交互计算器、边缘 ROI 框选、7 层 AI 插件选装中心与 OpenAPI 生成类型校验 |
| `ai-service/` | Python `>=3.11` (`uv`) · FastAPI · ONNX Runtime · `psycopg` | 中心模块化 AI 服务（`:8090`），包含 `PrecisionManager`、7 层可插拔选装插件（`plugins/mod_*/`）、`pgvector` 混合 RAG 与 Agent 推演 |
| `edge-yolo26/` | Python `>=3.11` (`uv`) · ONNX Runtime · OpenCV · SQLite WAL | 零中心依赖独立边缘推理节点（`:8091`），支持 YOLO26 四任务无 NMS INT8、动态降帧、Polygon ROI、可靠断网续传与 Ed25519 签名 OTA（含自检自动回滚） |
| `scripts/glihub_cli.py` | Python 3 纯标准库 | 跨平台统一运维 CLI（`check-env` / `resource-profile` / `install` / `quantize` / `edge-pack` / `backup` / `restore` / `backup-drill` / `ota-keygen` / `ota-sign` / `sbom` / `release-bundle` / `e2e`） |
| `sql/` & `backend/.../db/migration/` | PostgreSQL 18 (`pgvector`) | Flyway `V1~V5` 自动迁移脚本与 `sql/p1_db_roles_least_privilege.sql` 最小权限角色脚本（权威表结构以 Flyway 迁移为准） |
| `data/` | 本地统一持久化卷 | 量化权重（`models/`）、校准图（`calib_samples/`）、上传件（`uploads/`）、边缘抓拍（`edge_snaps/`）与备份（`backups/`） |

---

## 3. 常用命令速查

> 本地源码联调时请注意端口约定：`backend` 默认 `SERVER_PORT=8080`，而 `frontend/vite.config.js`、`edge-yolo26/config.example.yaml` 与 `scripts/glihub_cli.py e2e` 默认指向 `http://127.0.0.1:8081`（可通过环境变量统一，详见 [`docs/guide.md`](./docs/guide.md)）。

```bash
# 环境与硬件加速自检
python3 scripts/glihub_cli.py check-env

# 安装 AI 插件与边缘虚拟环境（--modules none 可验证 0 插件模式）
python3 scripts/glihub_cli.py install --modules cpu-int8 --with-edge

# 导出并静态 INT8 量化 YOLO26 / YOLOv5 模型
python3 scripts/glihub_cli.py quantize

# 后端构建与闭环集成测试（需 PostgreSQL、Valkey 与 ai-service 就绪）
cd backend && ./mvnw clean package -DskipTests
cd backend && ./mvnw test -Dtest=GliHubV2ClosedLoopE2ETest

# 前端类型检查、Lint、单测与生产构建
cd frontend && npm install --legacy-peer-deps && npm run typecheck && npm run lint && npm run test:unit && npm run build:prod

# 中心 AI 服务与边缘节点本地启动
cd ai-service && ./.venv/bin/python main.py
cd edge-yolo26 && ./.venv/bin/python main.py --port 8091

# 模块级自检 / 模型评估 / P0~P2 全量单测 / SBOM 与资源档位切换
cd ai-service && ./.venv/bin/python verify_v3_plugins.py
cd ai-service && ./.venv/bin/python test_p2_resource_and_contract.py
./ai-service/.venv/bin/python scripts/evaluate_models.py --max-images 16 --out-json data/eval/model_validation_report.json
cd backend && ./mvnw test -Dtest=P1ProductionEngineeringTest,ContractAndJsonUnificationTest,BackendDependencyInjectionTest,EdgeSecurityAndReliabilityTest,OfficeUploadSecurityTest,DeterministicSafetyEngineGoldenTest
cd edge-yolo26 && ./.venv/bin/python benchmark_cpu.py
python3 scripts/glihub_cli.py resource-profile --tier standard
python3 scripts/glihub_cli.py sbom --verify
python3 scripts/glihub_cli.py e2e --backend-url http://127.0.0.1:8081

# Docker Compose 启动（0-AI 核心 / 轻量 CPU / 本地 Q4 / 可选可观测性栈）
docker compose up -d
docker compose --profile cpu-int8 --profile edge up -d
docker compose --profile local-q4 up -d
docker compose --profile observability up -d
```

---

## 4. 代码修改红线与人工确认项

### 严禁违反的工程红线
1. **确定性安全评价底线**：严禁让 LLM / VLM 替代或篡改四大确定性安全评价算法（Dow F&EI、LEC、TNT 当量、SCL）的数学公式与定级规则；AI 仅允许做参数推荐（需人工确认）、法规检索与报告解读。
2. **0 插件与无独显可用性**：改动 `ai-service/` 或 `backend/` 调用链路时，必须保持「0 插件选装」及「`ai-service` 离线」时的确定性降级兜底，不得因未装可选依赖或无 GPU 导致主服务崩溃。
3. **边缘零中心依赖**：`edge-yolo26/` 严禁引入 PostgreSQL、Valkey、Spring Boot 或重型 PyTorch 强依赖，必须保持可单目录独立运行与打包。
4. **数据库迁移规范**：已发布的 Flyway 脚本（`V1__*.sql` ~ `V4__*.sql`）不可就地篡改结构，新增或变更表结构必须新增更高版本号迁移脚本（如 `V5__*.sql`）。
5. **敏感信息与路径卫生**：严禁提交真实密钥、API Key、生产口令或本机个人绝对路径；`data/` 下的运行产物与本地 `.env` 不得纳入 Git 版本控制。
6. **受控 Git 操作**：未经用户明确授权，禁止执行 `git commit`、`git push`、`git tag`、强推、历史改写或创建 GitHub Release。

### 需先获得人工确认的高风险变更
- 修改安全认证与鉴权链（`SecurityConfig`、`JwtAuthenticationTokenFilter`、`TokenService`、`EdgeSecurityService`、`OtaManifestSigner`、`EDGE_MASTER_KEY`/`EDGE_SHARED_TOKEN` 校验逻辑）；
- 调整核心业务闭环状态机、事务边界或依赖注入重构（历史 DI 技术债见 [`docs/release-and-status.md`](./docs/release-and-status.md)）；
- 修改 `docker-compose.yml` 卷挂载路径、`./data/` 目录布局或升级核心框架大版本（Spring Boot / JDK / PostgreSQL / Vue）；
- 变更正式版本号（`VERSION`、`pom.xml`、`package.json`、`pyproject.toml`）或归档 `CHANGELOG.md`。

---

## 5. 文档同步规则（Docs as Code）

提交代码改动时，按变更范围同步更新唯一权威文档（Single Source of Truth）：

| 代码改动类型 | 必须同步更新的文档 |
| --- | --- |
| 新增/删除子模块、调整端云架构、修改核心业务闭环或数据/租户边界 | [`docs/architecture.md`](./docs/architecture.md) · [`docs/architecture/data-boundaries.md`](./docs/architecture/data-boundaries.md) |
| 增删环境变量、变更端口/配置项、修改构建/Docker/兼容矩阵或可观测性配置 | [`docs/guide.md`](./docs/guide.md) · [`docs/deployment/compatibility-matrix.md`](./docs/deployment/compatibility-matrix.md) · [`docs/operations/observability.md`](./docs/operations/observability.md) |
| 增改后端/AI/边缘 API、WebSocket/SSE、CLI 子命令、插件 `manifest.json` 字段或 Flyway 表结构 | [`docs/reference.md`](./docs/reference.md) |
| 新增测试套件、更新模型质量验证指标、修复或新发现已知缺陷/技术债 | [`docs/release-and-status.md`](./docs/release-and-status.md) · [`docs/ai/model-validation.md`](./docs/ai/model-validation.md) |
| 功能发布、破坏性变更或发版流程演进 | [`CHANGELOG.md`](./CHANGELOG.md)（及必要时 [`docs/release-process.md`](./docs/release-process.md)） |
| 快速启动入口或顶层导航发生变化 | [`README.md`](./README.md) 与本文件 [`AGENTS.md`](./AGENTS.md) |
