# GliHub 3.0 P0 安全与可靠性整改总结报告

> 项目仓库：`https://github.com/Zervan29131/GliHub`（分支：`dev`，基线版本：`v3.0.0` / `3.0.1-dev`）  
> 文档口径：所有修改、依赖版本与测试结论均来自当前工作区实测执行记录，禁止虚构或外推。

---

## 1. 原始问题清单与代码定位

1. **P0-01 依赖漏洞与文件/反代脆弱面**：
   - `backend/pom.xml`：`poi-ooxml 4.1.2`（涉及 `CVE-2025-31672` 等漏洞）、`fastjson2 2.0.53`。
   - `backend/.../poi/ExcelUtil.java`、`FileUploadUtils.java`、`MimeTypeUtils.java`、`FileUtils.java`、`CommonController.java`：缺重复 ZIP 条目/压缩炸弹校验、扩展名含 `html/htm/swf/flv/rar/gz/bz2`、Excel 解析未限行及资源未显式释放、`/common/download` 规范路径 containment 校验不完整。
   - `ai-service/api/routes.py`、`edge-yolo26/web/app.py`：上传接口无字节上限（HTTP 413）及后缀白名单。
   - `frontend/Dockerfile`、`frontend/nginx.conf`：`nginx:1.27-alpine` 基础镜像、缺安全响应头、SSE 缓冲风险与 TLS/mTLS 参考模板缺失。
   - `docker-compose.yml`、`.env.example`：基础设施端口直接暴露至全部网卡，存在默认 `EDGE_SHARED_TOKEN` 示例值。
2. **P0-02 开源许可证与 AI 资产不透明**：
   - `ultralytics`（`AGPL-3.0 OR Ultralytics-Enterprise`）、`yolov5_helmet*.onnx`（外部 `best.pt` 导出）及 `data/calib_samples/`（`BikesHelmets*`、`zidane.jpg`）缺少许可证台账、元数据标注与商用合规运行门禁。
3. **P0-03 确定性评价隔离与防 AI 污染**：
   - `EhsEvaluateController.java` `/calc-and-save` 直接信前端传回计算摘要，缺少后端独立算法引擎复算与人工确认硬校验，AI 参数推荐与应急输出缺乏边界声明与篡改校验。
4. **P0-04 PostgreSQL 18 卷挂载错误与非一致性备份**：
   - `docker-compose.yml` 将 `pgvector/pgvector:pg18` 错误挂载到 `/var/lib/postgresql/data`（与 PG18 `/var/lib/postgresql/18/docker` 及父挂载点 `/var/lib/postgresql` 不兼容）。
   - `scripts/glihub_cli.py` 缺乏 `pg_dump -Fc`、SQLite Online Backup、SHA256 manifest 与安全恢复演练。
5. **P0-05 边缘关键告警队列易丢失与中心假 ACK**：
   - `edge-yolo26/sync/offline_queue.py` 5000 条环形队列可覆盖未确认高危告警，缺少 DLQ 与紧急落盘。
   - `EhsEdgeService.java` 缺少逐事件事务提交后 ACK 语义、死信表与时间链审计。
6. **P0-06 全局共享静态 Edge Token 与无签名 OTA**：
   - `/ehs/edge/*` 使用单一共享 `X-Edge-Token`，无设备级私钥 HMAC、时间戳、Nonce 防重放及 mTLS 支持。
   - `ota_updater.py` 无 Ed25519 签名、防回滚序列号与推理自检回滚机制。

---

## 2. 已完成整改项

| 阶段 | 已实施关键工程改造 |
|---|---|
| **P0-01** | Apache POI 升级 `5.4.1`、Fastjson2 升级 `2.0.66`；新建 `OfficeFileSecurityValidator`（`ZipSecureFile minInflateRatio=0.01`、重复 ZIP 条目/炸弹/穿越拦截）；加固前后端/AI/边缘文件上传与下载；npm `overrides` 清零 High/Critical 漏洞；升级 `nginx:1.28-alpine` 并硬化 `nginx.conf` + 新增 `nginx.tls.conf.example`；Compose 基础设施端口绑定 `127.0.0.1` 并清理默认共享口令。 |
| **P0-02** | 完成 Maven/npm/Python/镜像及模型权重/校准数据集审计；创建 `THIRD_PARTY_NOTICES.md`、`docs/compliance/third-party-licenses.md`、`docs/compliance/model-license-matrix.md`；补充 7 插件与 `models_manifest.json` 完整合规元数据；实现 `ai-service` 与 `edge-yolo26` `commercial-strict` 运行门禁。 |
| **P0-03** | 新建 `DeterministicSafetyEngine`（原封不动保留 Dow F&EI/LEC/TNT/SCL 公式）；新增 `/ehs/evaluate/compute`；`/calc-and-save` 强制服务端复算并要求 `humanConfirmed=true`；`sanitizeAiRecommendedParams` 拦截 AI 篡改计算输出或越界参数；全链条附带 SIS/ESD 安全边界声明；增强 `GliHubConfig.resolveSampleImageFile` 与 `ai-service/config.py:resolve_path` 对 `calib_samples/` 样本的平滑回退。 |
| **P0-04** | 修复 `docker-compose.yml` PG18 `PGDATA` 与 `/var/lib/postgresql` 挂载；Valkey 增加 `--appendfsync everysec`；边缘增加持久卷 `edge_data`；`scripts/glihub_cli.py` 实现 `pg_dump -Fc` + SQLite Online Backup + `backup_manifest.json` SHA256 校验、防覆盖安全恢复及自动化 `backup-drill`。 |
| **P0-05** | 新增 Flyway V4 迁移（`ehs_edge_ingest_dlq` 与全时间链字段）；边缘重构持久 WAL 状态机（不淘汰未 ACK 关键告警、低磁盘保护 + JSONL 紧急落盘、指数退避+抖动、DLQ）；后端通过 `TransactionTemplate` 实现先持久化提交后 ACK 与 DLQ 落库重放。 |
| **P0-06** | 新增 `EdgeSecurityService`（AES-256-GCM 凭证存储、每设备 HMAC-SHA256 + ±300s + Redis/本地 Nonce 防重放、一次性 Enroll/轮转/吊销）；边缘新增 HTTPS/mTLS 客户端配置与请求签名；JDK 25 `OtaManifestSigner` + CLI `ota-keygen`/`ota-sign` + 边缘 `OtaModelUpdater`（Ed25519 验签 + 防回滚 `version_seq` + 隔离 staging + ONNX `infer()` 自检 + `.rollback` 原子回退）。 |

---

## 3. 修改文件清单及原因

### 新增核心源码与测试/运维文件
- [`backend/src/main/resources/db/migration/V4__p0_security_reliability_remediation.sql`](../../backend/src/main/resources/db/migration/V4__p0_security_reliability_remediation.sql)：Flyway V4 增量表与字段（评价溯源、高可靠告警时间链、DLQ 表、设备凭证与 OTA 签名任务）。
- [`backend/src/main/java/com/glihub/common/utils/poi/OfficeFileSecurityValidator.java`](../../backend/src/main/java/com/glihub/common/utils/poi/OfficeFileSecurityValidator.java)：Office OOXML/OLE2 魔数、ZIP Bomb 膨胀率、`CVE-2025-31672` 重复条目与路径穿越拦截。
- [`backend/src/main/java/com/glihub/ehs/engine/DeterministicSafetyEngine.java`](../../backend/src/main/java/com/glihub/ehs/engine/DeterministicSafetyEngine.java)：四大确定性安全评价独立 Java 引擎及 AI 参数消毒器。
- [`backend/src/main/java/com/glihub/ehs/security/EdgeSecurityService.java`](../../backend/src/main/java/com/glihub/ehs/security/EdgeSecurityService.java)、[`OtaManifestSigner.java`](../../backend/src/main/java/com/glihub/ehs/security/OtaManifestSigner.java)：每设备 HMAC 鉴权、防重放与 Ed25519 OTA 清单验签/签名器。
- [`backend/src/test/java/com/glihub/ehs/OfficeUploadSecurityTest.java`](../../backend/src/test/java/com/glihub/ehs/OfficeUploadSecurityTest.java)、[`DeterministicSafetyEngineGoldenTest.java`](../../backend/src/test/java/com/glihub/ehs/DeterministicSafetyEngineGoldenTest.java)、[`EdgeSecurityAndReliabilityTest.java`](../../backend/src/test/java/com/glihub/ehs/EdgeSecurityAndReliabilityTest.java)：P0 安全、确定性计算与边缘可靠性自动化 JUnit 测试套件。
- [`ai-service/test_p0_ai_compliance.py`](../../ai-service/test_p0_ai_compliance.py)、[`edge-yolo26/test_p0_edge.py`](../../edge-yolo26/test_p0_edge.py)：AI 合规/上传/溯源与边缘 outbox/Ed25519 OTA 自动化 Python 单测。
- [`frontend/nginx.tls.conf.example`](../../frontend/nginx.tls.conf.example)：生产 HTTPS/WSS 与边缘 mTLS 反向代理配置模板。
- [`THIRD_PARTY_NOTICES.md`](../../THIRD_PARTY_NOTICES.md)、[`docs/compliance/third-party-licenses.md`](../compliance/third-party-licenses.md)、[`docs/compliance/model-license-matrix.md`](../compliance/model-license-matrix.md)、`docs/remediation/p0-*.md`：合规声明与整改交付件。

### 修改的关键源码与配置
- **后端构建与文件安全**：[`backend/pom.xml`](../../backend/pom.xml)、[`Excel.java`](../../backend/src/main/java/com/glihub/common/annotation/Excel.java)、[`ExcelUtil.java`](../../backend/src/main/java/com/glihub/common/utils/poi/ExcelUtil.java)、[`MimeTypeUtils.java`](../../backend/src/main/java/com/glihub/common/utils/file/MimeTypeUtils.java)、[`FileUploadUtils.java`](../../backend/src/main/java/com/glihub/common/utils/file/FileUploadUtils.java)、[`FileUtils.java`](../../backend/src/main/java/com/glihub/common/utils/file/FileUtils.java)、[`CommonController.java`](../../backend/src/main/java/com/glihub/web/controller/common/CommonController.java)、[`SysUserController.java`](../../backend/src/main/java/com/glihub/web/controller/system/SysUserController.java)。
- **后端 EHS 评价、边缘网关与配置**：[`GliHubConfig.java`](../../backend/src/main/java/com/glihub/common/config/GliHubConfig.java)、[`SecurityConfig.java`](../../backend/src/main/java/com/glihub/framework/config/SecurityConfig.java)、[`application.yml`](../../backend/src/main/resources/application.yml)、[`EhsEvaluateController.java`](../../backend/src/main/java/com/glihub/web/controller/ehs/EhsEvaluateController.java)、[`EhsVisionController.java`](../../backend/src/main/java/com/glihub/web/controller/ehs/EhsVisionController.java)、[`EhsHazardOrderController.java`](../../backend/src/main/java/com/glihub/web/controller/ehs/EhsHazardOrderController.java)、[`EhsEdgeGatewayController.java`](../../backend/src/main/java/com/glihub/web/controller/ehs/EhsEdgeGatewayController.java)、[`EhsClosedLoopService.java`](../../backend/src/main/java/com/glihub/ehs/service/EhsClosedLoopService.java)、[`EhsEdgeService.java`](../../backend/src/main/java/com/glihub/ehs/service/EhsEdgeService.java)、[`EhsEvalRecord.java`](../../backend/src/main/java/com/glihub/ehs/domain/EhsEvalRecord.java)、[`EhsEmergencyDrill.java`](../../backend/src/main/java/com/glihub/ehs/domain/EhsEmergencyDrill.java)、[`EhsVisionAlert.java`](../../backend/src/main/java/com/glihub/ehs/domain/EhsVisionAlert.java)、[`EhsEvalRecordMapper.xml`](../../backend/src/main/resources/mapper/ehs/EhsEvalRecordMapper.xml)、[`EhsHazardProfileMapper.xml`](../../backend/src/main/resources/mapper/ehs/EhsHazardProfileMapper.xml)、[`EhsVisionMapper.xml`](../../backend/src/main/resources/mapper/ehs/EhsVisionMapper.xml)、[`GliHubV2ClosedLoopE2ETest.java`](../../backend/src/test/java/com/glihub/ehs/GliHubV2ClosedLoopE2ETest.java)。
- **前端**：[`frontend/package.json`](../../frontend/package.json)、`frontend/package-lock.json`、[`frontend/Dockerfile`](../../frontend/Dockerfile)、[`frontend/nginx.conf`](../../frontend/nginx.conf)、[`frontend/src/views/system/evaluate/index.vue`](../../frontend/src/views/system/evaluate/index.vue)。
- **AI 与边缘服务**：[`ai-service/config.py`](../../ai-service/config.py)、[`core/plugin_registry.py`](../../ai-service/core/plugin_registry.py)、[`api/routes.py`](../../ai-service/api/routes.py)、[`agents/eval_agent.py`](../../ai-service/agents/eval_agent.py)、[`agents/emergency_agent.py`](../../ai-service/agents/emergency_agent.py)、`ai-service/plugins/mod_*/manifest.json`、[`ai-service/pyproject.toml`](../../ai-service/pyproject.toml)、[`ai-service/uv.lock`](../../ai-service/uv.lock)；[`edge-yolo26/core/config_loader.py`](../../edge-yolo26/core/config_loader.py)、[`core/pipeline.py`](../../edge-yolo26/core/pipeline.py)、[`sync/offline_queue.py`](../../edge-yolo26/sync/offline_queue.py)、[`sync/cloud_client.py`](../../edge-yolo26/sync/cloud_client.py)、[`sync/ota_updater.py`](../../edge-yolo26/sync/ota_updater.py)、[`web/app.py`](../../edge-yolo26/web/app.py)、[`scripts/export_int8_models.py`](../../edge-yolo26/scripts/export_int8_models.py)、[`config.example.yaml`](../../edge-yolo26/config.example.yaml)、[`pyproject.toml`](../../edge-yolo26/pyproject.toml)、[`uv.lock`](../../edge-yolo26/uv.lock)、[`data/models/models_manifest.json`](../../data/models/models_manifest.json)。
- **编排与运维脚本**：[`docker-compose.yml`](../../docker-compose.yml)、[`.env.example`](../../.env.example)、[`scripts/glihub_cli.py`](../../scripts/glihub_cli.py)。

---

## 4. 依赖升级前后版本对比表

| 所属模块 | 组件 / 基础镜像 | 升级前版本 | 升级后版本 | 变更理由 |
|---|---|---|---|---|
| `backend/` | `org.apache.poi:poi` & `poi-ooxml` | `4.1.2` | **`5.4.1`** | 修复 `CVE-2025-31672` 及旧版 XML/ZIP 解析安全漏洞 |
| `backend/` | `com.alibaba.fastjson2:fastjson2` | `2.0.53` | **`2.0.66`** | 应用稳定分支安全与缺陷修复补丁 |
| `frontend/` (Docker) | Nginx 基础镜像 | `nginx:1.27-alpine` | **`nginx:1.28-alpine`** | 迁移至仍在维护的 Nginx 1.28 稳定线（**注：镜像运行态实测因 Docker 未启动 `BLOCKED`**） |
| `frontend/` (npm overrides) | `decode-uri-component` / `braces` / `micromatch` / `postcss` | 旧传递锁定版 | `^0.5.1` / `^3.0.3` / `^4.0.8` / `^8.5.34` | 消除 High / Critical 级别 npm audit 漏洞（剩余 3 项 moderate 为跨主版本项） |
| `ai-service/` & `edge-yolo26/` | `cryptography` | 未声明直接依赖 | **`>=44.0.0`（锁定 `51.0.1`）** | 支撑边缘端 Ed25519 OTA 数字签名验证与 HMAC/TLS 工具链 |

---

## 5. 数据库迁移与配置变更兼容性说明

1. **数据库向后兼容性**：
   - 未篡改已发布的 `V1__*.sql` ~ `V3__*.sql`；全部结构增量均位于新增 [`V4__p0_security_reliability_remediation.sql`](../../backend/src/main/resources/db/migration/V4__p0_security_reliability_remediation.sql)（已使用 `ADD COLUMN IF NOT EXISTS` / `CREATE TABLE IF NOT EXISTS` / `CREATE INDEX IF NOT EXISTS` 保证幂等）。
   - 在全新干净 PostgreSQL 空库实测从 V1 到 V4 全量迁移全部 `success = t`（共 28 张 `public` 业务与元数据表）。
2. **边缘认证平滑迁移策略**：
   - 新增 `EDGE_MASTER_KEY`（服务端 AES-256-GCM 密文主密钥，推荐 >=32 字节）与 `EDGE_OTA_PUBLIC_KEY`（Ed25519 公钥）。
   - 保留 `EDGE_SHARED_TOKEN` 可选兼容位仅面向存量灰度过渡阶段（需显式配置环境变量，`.env.example` 与 `application.yml` 不再携带默认口令），建议生产完全禁用共享口令改用每设备凭证 + HMAC 认证。
3. **PostgreSQL 18 卷迁移注意事项**：
   - 若宿主机 `./data/pgdata` 已按旧 PG 版本结构初始化过，切勿直接将旧数据卷强行挂载至 PG18 的 `/var/lib/postgresql`；应在升级前先执行 `glihub_cli.py backup` 生成 `pg_dump -Fc` 备份，再初始化新卷恢复。

---

## 6. 测试命令、测试结果与验收证据

以下结果全部为最后一次源码修改后真实复跑采集：

| 验证项 | 实际执行命令 | 实测结果摘要 | 状态 |
|---|---|---|---|
| **后端确定性 + 上传安全 + 边缘可靠性 JUnit（离线 AI 模式）** | `DB_URL="jdbc:postgresql://localhost:5432/glihub_p0_test" AI_SERVICE_URL="http://127.0.0.1:19999" EDGE_MASTER_KEY="p0-test-master-key-32bytes-minimum!!" ./mvnw test -Dtest=DeterministicSafetyEngineGoldenTest,OfficeUploadSecurityTest,EdgeSecurityAndReliabilityTest` | **11/11 PASS**（`EdgeSecurityAndReliabilityTest`: 2/2，`OfficeUploadSecurityTest`: 4/4，`DeterministicSafetyEngineGoldenTest`: 5/5；期间 `AiServiceClient` 触发熔断降级但确定性链路全绿）；`flyway_schema_history` V1~V4 均为 `t`。 | `PASS` |
| **后端端云全闭环 E2E** | 临时启动 `uvicorn main:app --port 18090` 后执行 `./mvnw test -Dtest=GliHubV2ClosedLoopE2ETest` | **1/1 PASS**（`GLIHUB_3_0_SPRING_BOOT_4_2_JDK_25_E2E_PASSED`，覆盖视觉样本检测、VLM/RAG 闭环、评价辅助与报告、应急推演、整改复核及每设备 HMAC 注册与批量幂等上报）。 | `PASS` |
| **后端打包构建** | `cd backend && ./mvnw clean package -DskipTests` | 编译 222 个 Java 源文件，生成 `target/glihub-backend.jar`（`71M`），exit 0。 | `PASS` |
| **前端生产构建与依赖审计** | `cd frontend && npm run build:prod && npm audit --json` | Vite 6.4.6 生产构建 exit 0；`npm audit` 漏洞：`critical=0, high=0, moderate=3, low=0`。 | `PASS` / `PARTIAL`（3 moderate 待评估） |
| **AI 合规、上传限流与 0 插件自检** | `cd ai-service && ./.venv/bin/python test_p0_ai_compliance.py && ./.venv/bin/python verify_v3_plugins.py` | `test_p0_ai_compliance.py`：2/2 OK；`verify_v3_plugins.py`：`zero_plugin_all_endpoints_200=true`，`cpu_int8_mode` 下 `mod-yolo26` / `yolov5` / `yoloe` / `vlm` / `llm-rag` / `ocr` 均 `ACTIVE`，RSS 内存 `387.27 MB < 450 MB`。 | `PASS` |
| **独立边缘队列与签名 OTA 单测** | `cd edge-yolo26 && ./.venv/bin/python test_p0_edge.py` | **2/2 OK**（验证关键告警不覆盖淘汰、低磁盘降级与 JSONL 兜底、Ed25519 验签/防篡改/防回滚/ONNX `infer()` 失败自动回滚）。 | `PASS` |
| **V4 一致性备份与跨库恢复演练** | `python3 scripts/glihub_cli.py backup-drill --source-db glihub_p0_test` | `{"drill_status": "PASS", "public_tables_verified": 28, "flyway_version": "4", "verified_files": 5, "sqlite_online_backup_verified": true}`。测试后已清除临时库。 | `PASS` |
| **OTA 密钥生成与签名 CLI 冒烟** | `ota-keygen`（临时 `/tmp` 目录）+ `ota-sign` 签发模型 manifest（测试后已删除临时文件） | exit 0，成功产出 Ed25519 公私钥及签名清单。 | `PASS` |
| **Compose 编排配置校验** | `docker compose --profile cpu-int8 --profile local-q4 --profile edge config --quiet` | exit 0 校验通过。 | `PASS` |
| **Docker 容器构建与运行态启停复测** | `docker info` | 宿主机 Docker Daemon 未运行（`DOCKER_DAEMON_DOWN`），容器化 PG18 挂载重启与 Nginx 1.28-alpine 实机 SSE/WS 代理未能在运行态启动。 | `BLOCKED` |

---

## 7. 未解决风险与原因说明

1. **Docker 容器运行态实机验收阻塞（`BLOCKED`）**：本机 Docker Desktop 守护进程未运行，故 `frontend/Dockerfile`（`nginx:1.28-alpine`）、`docker-compose.yml`（PG18 `/var/lib/postgresql` 重建持久性与 Valkey AOF）及多 Profile 容器网络联调仅完成 `compose config` 静态校验，尚未完成实时容器启停验收。
2. **前端 `npm audit` 剩余 3 个 Moderate 传递漏洞（`PARTIAL`）**：`echarts@5.x`（升级需至 `6.1.0` 主版本）及开发构建链 `unplugin-auto-import` / `minimatch`（升级需至 `21.1.0` 主版本）。经评估为中等风险且均需跨主版本改造，未擅自升级以免破坏 ECharts 图表或 Vite 插件兼容性。
3. **边缘 HTTP 上传端与 mTLS 实网双向证书握手**：`edge-yolo26/web/app.py` 的 20MB/扩展名校验已完成静态与路由落位，但独立专项 HTTP 413 测试及真实双向 TLS（mTLS）CA 证书链仅具备配置/客户端能力，需配合运维签发证书环境实测。

---

## 8. 需人工确认的商业授权或生产配置项

1. **Ultralytics AGPL-3.0 / Enterprise 商用路线决策**：需法务与项目维护者明确商业发行形态——采购 Ultralytics Enterprise 授权、开源全平台源码，或在 `COMPLIANCE_MODE=commercial-strict` 模式下仅分发 Apache-2.0（`mod-rfdetr` 等）或 0-AI 底座。
2. **`yolov5_helmet` 历史权重与 `data/calib_samples/` 溯源清理**：当前环境不存在 `yolov5target-main/`；现存 `yolov5_helmet*.onnx` 及 `BikesHelmets*` / `zidane.jpg` 等样本已标记 `REVIEW_REQUIRED` / `UNKNOWN`，商用打包前须替换为企业自有或明确 CC0/Apache-2.0 数据集重训。
3. **生产密钥与非对称密钥注入**：上线前必须通过独立密钥管理系统注入强随机 `JWT_SECRET`、`EDGE_MASTER_KEY`（>=32B）与 `POSTGRES_PASSWORD`，并使用 `ota-keygen` 生成的正式私钥离线保管、仅将 `EDGE_OTA_PUBLIC_KEY` 下发至边缘节点与后端校验配置。

---

## 9. 回滚方案

1. **应用源码与依赖回滚**：所有变更当前均工作区未提交状态，针对单文件或依赖调整可通过 `git diff` 精准回退指定文件（严禁在未经确认下运行破坏性全局重置覆盖其余成果）。
2. **边缘模型 OTA 回滚**：`edge-yolo26/sync/ota_updater.py` 每次原子切换均将上一可用版本保存至 `.rollback/`；若新模型触发校验/推理异常会自动回滚；手动恢复时替换回 `.rollback/` 下文件即可（注意：`anti-rollback` 已拒绝旧 `version_seq` 远程下发，如确需远程降级才显式传入 `--allow-rollback` 并由运维授权）。
3. **数据库与资产恢复**：使用 `python3 scripts/glihub_cli.py backup` 生成的 `.tar.gz`（含 `postgres_dump.fc` 与 `backup_manifest.json`），通过 `python3 scripts/glihub_cli.py restore <archive> --confirm-overwrite` 执行校验与 `pg_restore` 整库恢复；如需回退 V4 表变更，需在恢复前备份库的前提下由 DBA 评审执行。

---

## 10. 下一阶段 P1 实施前置条件

1. 在具备可用 Docker Engine / Docker Compose 的机器上补齐 PG18 重建卷、Valkey AOF 与 `nginx:1.28-alpine` 容器运行态 SSE/WebSocket 回归（见 [`p0-acceptance.md`](./p0-acceptance.md) 中的阻断恢复命令）。
2. 完成商业授权书面拍板与自有数据集重训（消除 `REVIEW_REQUIRED` 权重依赖）。
3. 将 `backend` 历史 DI 债务（`DI-01`~`DI-08`，如 `ResourcesConfig`/`GliHubConfig` 静态字段竞态、`AiServiceClient` 迁移至 `RestClient` 池化客户端）与 `.github/workflows/` CI 流水线纳入 P1 迭代排期。
