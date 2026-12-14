# GliHub 3.0 P0 源码审计清单（P0 Security & Reliability Audit）

> 审计范围：`backend/`、`frontend/`、`ai-service/`、`edge-yolo26/`、`scripts/glihub_cli.py`、`docker-compose.yml`、`.env.example`、`data/models/` 与 `data/calib_samples/`。  
> 所有问题均基于真实源码、锁文件及构建配置逐行核验，不以文档描述代替代码事实。

---

## 一、P0-01：依赖安全、文件上传与基础镜像审计

| 编号 | 风险等级 | 源码/配置位置 | 原始问题与适用性分析 | 整改状态 |
|---|---|---|---|---|
| **A-01** | **Critical / High** | `backend/pom.xml` (`poi-ooxml 4.1.2`) | 旧版 Apache POI `4.1.2` 存在 `CVE-2025-31672`（OOXML ZIP 重复条目与异常包结构解析风险）及历史 XML/OOXML 安全漏洞，且内部依赖 `CTMarker` 与旧 `RoundingMode` int 常量。 | **已整改**：升级至 `poi.version=5.4.1`，配合显式 `OfficeFileSecurityValidator` 阻断重复 ZIP 条目与炸弹负载。 |
| **A-02** | **High** | `backend/pom.xml` (`fastjson2 2.0.53`) | 存在社区维护版本安全补丁滞后风险。 | **已整改**：升级至 `fastjson.version=2.0.66`（无大版本 API 破坏性变更）。 |
| **A-03** | **High** | `backend/src/main/java/com/glihub/common/utils/poi/ExcelUtil.java`、`FileUploadUtils.java`、`MimeTypeUtils.java`、`FileUtils.java`、`CommonController.java` | 原文件上传允许 `html`/`htm`/`swf`/`flv`/`rar`/`gz`/`bz2` 等高风险类型，缺少解压压缩比/最大条目/重复条目/Magic Header 校验；`/common/download` 未严格做规范路径（canonical containment）校验，且 `delete` 参数空指针风险（未用 `Boolean.TRUE.equals(delete)`）；Excel 解析缺少行数上限及显式工作簿释放（`SXSSFWorkbook.dispose()`）。 | **已整改**：新增 `OfficeFileSecurityValidator`（`minInflateRatio=0.01`、单条目上限 `32MB`、最大文件条目 `1000`、路径穿越/重复条目拦截）；Excel 导入限制 `MAX_IMPORT_ROWS=10000`；收敛扩展名白名单与 20MB/10MB 大小上限及魔数匹配；加固上传/下载路径边界校验。 |
| **A-04** | **Medium** | `ai-service/api/routes.py`、`edge-yolo26/web/app.py` | `/api/v1/vision/analyze-upload` 与边缘测试上传端点未做有界流读取与后缀白名单拦截，存在大文件 OOM 与恶意扩展名上传风险。 | **已整改**：统一强制限流 20MB（`HTTP 413`）及安全图像扩展名白名单（`HTTP 400`）。 |
| **A-05** | **High** | `frontend/Dockerfile`、`frontend/nginx.conf` | 基础镜像使用 `nginx:1.27-alpine`；`nginx.conf` 未配置 `server_tokens off`、通用安全响应头（`X-Content-Type-Options` / `X-Frame-Options` / `Referrer-Policy` / `Permissions-Policy`）、专用 SSE/WebSocket 无缓冲代理块及生产 TLS/mTLS 参考模板。 | **已整改**：升级至 `nginx:1.28-alpine`；增加安全响应头、`$connection_upgrade`、SSE 无缓冲与 WebSocket 独立 location；新增 `frontend/nginx.tls.conf.example`。**（注：Docker 运行时容器测试因宿主机 Docker Daemon 未启动而处于 `BLOCKED`）** |
| **A-06** | **Medium** | `frontend/package.json`、`frontend/package-lock.json` | 传递依赖存在 `decode-uri-component` / `braces` / `micromatch` / `postcss` 旧版风险；剩余 `echarts` 与 dev 构建链 `unplugin-auto-import`/`minimatch` 需大版本跨级升级。 | **部分整改 (`PARTIAL`)**：通过 npm `overrides` 锁定安全补丁后，`npm audit` 结果 `high=0, critical=0, moderate=3`；剩余 3 项 moderate 为主版本跨级项，已记录待后续兼容性评估。 |
| **A-07** | **High** | `docker-compose.yml`、`.env.example` | PostgreSQL、Valkey 等内部端口未显式绑定 `127.0.0.1`；`.env.example` 提供固定默认 `EDGE_SHARED_TOKEN` 易被直接带入生产。 | **已整改**：通过 `${GLIHUB_BIND_ADDR:-127.0.0.1}` 约束基础设施宿主绑定；移除默认共享密钥示例硬编码。 |

---

## 二、P0-02：开源许可证与 AI 模型资产合规审计

| 编号 | 风险等级 | 审计对象 | 原始问题 | 整改状态 |
|---|---|---|---|---|
| **L-01** | **Critical（法务合规）** | `ultralytics` (`mod-yolo26`, `mod-yoloe`, `edge-yolo26`) | 上游采用 `AGPL-3.0-only OR Ultralytics-Enterprise` 双重授权；原 `manifest.json` 与导出脚本未声明商业使用限制。**不得假设导出 ONNX 或拆分为 HTTP 微服务就能自动规避 AGPL-3.0 第 13 条网络交互公开源码义务。** | **已整改（工程隔离）**：全部 7 个插件 `manifest.json` 与 `data/models/models_manifest.json` 补齐软件/权重/商业状态/SHA256/尺寸元数据；新增 `COMPLIANCE_MODE=commercial-strict` 与 `EDGE_COMPLIANCE_MODE=commercial-strict` 运行时阻止未授权加载（返回 HTTP 403 / `LICENSE_RESTRICTED`）；输出 [`docs/compliance/third-party-licenses.md`](../compliance/third-party-licenses.md)、[`docs/compliance/model-license-matrix.md`](../compliance/model-license-matrix.md) 与 [`THIRD_PARTY_NOTICES.md`](../../THIRD_PARTY_NOTICES.md)。 |
| **L-02** | **High** | `data/models/yolov5_helmet*.onnx`、`data/calib_samples/*` | `yolov5_helmet` 来自外部 `yolov5target-main/runs/train/exp15/weights/best.pt`，原仓库与校准样本（`zidane.jpg`、`bus.jpg`、`BikesHelmets*.png`）缺乏可追溯授权声明。 | **已整改（标记 + 隔离）**：全部标记为 `REVIEW_REQUIRED` / `UNKNOWN`，在 `commercial-strict` 模式下默认禁止加载；禁止直接打包校准样本进入商业发行包。 |
| **L-03** | **Medium** | `ai-service` (`psycopg` / `psycopg-binary` `>=3.2`) | 采用 `LGPL-3.0-only`，分发容器镜像时需履行用户库可替换性与声明保留义务。 | **已整改**：已在 [`THIRD_PARTY_NOTICES.md`](../../THIRD_PARTY_NOTICES.md) 显式披露动态导入机制与 LGPL-3.0 声明。 |
| **L-04** | **Low** | `mod-vlm` / `mod-llm-rag` / Ollama GGUF | `ai-service` 自身仅含 HTTP 客户端适配器（不内嵌权重），但外部 Ollama/GGUF 模型权重受独立 Model Card 约束。 | **已整改**：标注 `VERIFY_MODEL_CARD`，并记录离线确定性规则/模板兜底策略。 |

---

## 三、P0-03：确定性安全评价计算独立性与安全边界审计

| 编号 | 风险等级 | 源码位置 | 原始问题 | 整改状态 |
|---|---|---|---|---|
| **S-01** | **High** | `backend/src/main/java/com/glihub/web/controller/ehs/EhsEvaluateController.java`、`frontend/src/views/system/evaluate/index.vue` | 原 `/ehs/evaluate/calc-and-save` 直接持久化前端传入结果摘要，缺少后端纯Java确定性算法复算与 `humanConfirmed` 人工确认门禁；AI 参数推荐缺少派生输出字段（`fei`/`d`/`wtnt`/`r1~r4` 等）注入防护。 | **已整改**：创建纯确定性计算引擎 [`DeterministicSafetyEngine.java`](../../backend/src/main/java/com/glihub/ehs/engine/DeterministicSafetyEngine.java)（完整保留 Dow F&EI、LEC、TNT、SCL 数学公式与阈值）；后端新增 `/ehs/evaluate/compute`，并在 `/calc-and-save` 强制服务端重算 + `humanConfirmed=true` 门禁 + `sanitizeAiRecommendedParams` 拒绝 AI 篡改计算输出。 |
| **S-02** | **Observation（未改动公式）** | `frontend/src/views/system/evaluate/index.vue`、`GliHubV2ClosedLoopE2ETest.java` | 审计发现页面初始化静态样例文本中的手工近似值（如 Dow `area=761.08` 对比公式精确输出 $\pi \times (0.256 \times 60.8)^2 \approx 761.09$；TNT `r1=13.00, r2=32.58, r3=60.37, r4=29.15` 对比公式精确输出 `r1=12.98, r2=32.60, r3=60.41, r4=28.43`）。按约束 **严禁未经授权更改算法公式或阈值**，保留原有公式，仅将 Golden Master 断言对齐至真实公式精确结果。 | **已记录与对齐**（Formula unchanged）。 |
| **S-03** | **Medium** | `ai-service/agents/eval_agent.py`、`emergency_agent.py`、`EhsClosedLoopService.java` | 报告与行动卡缺少明确“严禁用于 SIS/ESD/安全联锁独立动作依据”及人工复核边界声明与结构化来源标识（`DETERMINISTIC_ENGINE` vs `AI_ASSISTED`）。 | **已整改**：全链路附加 `SIS_ESD_BOUNDARY_NOTICE` 与 `contentSource` 溯源标记，AI 离线时通过 `EdgeSecurityAndReliabilityTest` 验证确定性服务 100% 正常可用。 |

---

## 四、P0-04：PostgreSQL 18 持久化、缓存配置与备份恢复审计

| 编号 | 风险等级 | 源码/配置位置 | 原始问题 | 整改状态 |
|---|---|---|---|---|
| **P-01** | **Critical（数据丢失风险）** | `docker-compose.yml` (`postgres` 服务) | 使用 `pgvector/pgvector:pg18` 镜像却挂载到旧路径 `/var/lib/postgresql/data`。PostgreSQL 18 官方镜像已将默认结构调整为 `PGDATA=/var/lib/postgresql/18/docker`（且期望父挂载点 `/var/lib/postgresql`），原挂载配置会导致容器重建后数据脱离持久卷或触发初始化冲突。 | **已整改**：在 `docker-compose.yml` 显式设置 `PGDATA: /var/lib/postgresql/18/docker` 并将卷挂载修正为 `${GLIHUB_DATA_DIR:-./data}/pgdata:/var/lib/postgresql`。 |
| **P-02** | **Medium** | `docker-compose.yml` (`valkey`, `edge-yolo26`) | Valkey 未设置 `--appendfsync everysec`；`edge-yolo26` 缺少独立的 `/app/edge_data` 持久卷导致容器重建丢失 SQLite WAL 出站队列与滚动备份状态。 | **已整改**：补充 Valkey `--appendfsync everysec` 与 `edge_data` 持久卷。 |
| **P-03** | **High** | `scripts/glihub_cli.py` (`backup`, `restore`) | 原 `backup` 仅打包 `./data/` 目录文件，既未执行 `pg_dump -Fc`（忽略 PostgreSQL 事务一致性），也未通过 SQLite Online Backup API 捕获 WAL 状态，更缺少 SHA256 清单、路径穿越/符号链接拦截与覆盖确认保护。 | **已整改**：重写 `backup`（`pg_dump -Fc` + `sqlite3.Connection.backup` + `backup_manifest.json`）、`restore`（路径穿越检查 + 清单 SHA256 校验 + `--confirm-overwrite` + `pg_restore`）与自动化 `backup-drill`（已在独立临时库通过 28 表 + Flyway V4 全量校验）。 |

---

## 五、P0-05 & P0-06：边缘关键告警可靠投递、独立设备认证与签名 OTA 审计

| 编号 | 风险等级 | 源码位置 | 原始问题 | 整改状态 |
|---|---|---|---|---|
| **E-01** | **Critical（告警丢失风险）** | `edge-yolo26/sync/offline_queue.py` | 原队列采用固定 5000 条环形覆盖，满队时**会直接覆盖淘汰未确认的高风险关键告警**；缺少 `event_id`、状态机（`PENDING`/`RETRYING`/`ACKED`/`DEAD_LETTER`）、磁盘空间预警与极端故障 JSONL 紧急落盘；缺少指数退避与毒丸事件死信隔离。 | **已整改**：重构 `offline_queue.py` 与 `pipeline.py`；永不覆盖未 ACK 关键告警（优先清理已 ACK 与低危记录，磁盘低水位拒绝新低危并开启故障态）；增设 JSONL 紧急兜底与指数退避 + 抖动重试。 |
| **E-02** | **High（假 ACK 风险）** | `backend/src/main/java/com/glihub/ehs/service/EhsEdgeService.java` | 原 `ingestEdgeAlertsBatch()` 在大事务外部/未分离边界下处理响应，异常条目缺乏独立隔离，存在事务回滚后仍向边缘返回成功（假 ACK）风险，且缺 `occurred_at`/`received_at`/`acked_at`/`handled_at` 时间链与 DLQ 表。 | **已整改**：Flyway V4 新增 `ehs_edge_ingest_dlq` 与时间链字段；通过 `TransactionTemplate` 实现逐事件持久化并在事务真实提交（`afterCommit` / 显式提交）后才生成 `acceptedEventIds` ACK；毒丸或解析失败条目写入 `ehs_edge_ingest_dlq` 并支持中心重放。 |
| **E-03** | **Critical（身份冒用与重放）** | `EhsEdgeGatewayController.java`、`SecurityConfig.java`、`edge-yolo26/sync/cloud_client.py` | 原全局共用固定 `X-Edge-Token`，无设备级凭证隔离、无签名校验、无时间窗与 Nonce 防重放，单台边缘设备密钥泄露即导致全站边缘网关沦陷。 | **已整改**：新增 `EdgeSecurityService` + Flyway V4 扩展 `ehs_edge_node`；实现每设备独立凭证 + AES-256-GCM 服务端密文保存 + `HMAC-SHA256(nodeCode, credentialId, timestamp, nonce, method, path, bodySha256)` 签名 + ±300s 时间窗 + Redis/本地双层 Nonce 防重放；支持节点凭证签发、一次性 Enroll、轮转、禁用与吊销，以及中心端 TLS/mTLS 客户端配置。 |
| **E-04** | **Critical（供应链投毒与变砖）** | `edge-yolo26/sync/ota_updater.py`、`EhsEdgeService.java`、`scripts/glihub_cli.py` | 原 OTA 仅按文件 SHA256 下载并直接覆盖运行时模型路径：缺少非对称数字签名、无防回滚序列号检查、无隔离暂存、无 ONNX `infer()` 启动前自检及失败自动回滚。 | **已整改**：JDK 25 新增 `OtaManifestSigner`（Ed25519）与 CLI `ota-keygen`/`ota-sign`；`OtaModelUpdater` 先在 `.staging/` 验证 Ed25519 签名、SHA256、文件大小、`version_seq` 单调防回滚及实际 ONNX Runtime `infer()` 冒烟推理，通过后再原子切换并在异常时立即从 `.rollback/` 自动恢复。 |
