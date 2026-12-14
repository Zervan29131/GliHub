# GliHub 3.0 接口与数据参考

本文档作为 GliHub 3.0 的接口索引、内部契约、CLI 规范、插件协议与核心数据模型的权威参考。在线详细 Schema 可直接通过运行时 OpenAPI 文档查看：
- 后端中台 OpenAPI 3.1：`http://localhost:<BACKEND_PORT>/swagger-ui.html`（JSON 契约：`/v3/api-docs`）
- 中心 AI 服务 FastAPI 文档：`http://localhost:8090/docs`

---

## 1. 认证与通信约定

| 通道 | 鉴权方式 | 统一响应 / 协议约定 |
| --- | --- | --- |
| **中台管理 REST API** | 请求头 `Authorization: Bearer <jwt>`（通过 `/login` 获取） | 统一响应头 `X-Contract-Version: 3.0` 与 `X-Request-Id`；单对象返回 `AjaxResult`（`{ code, msg, data }`）；分页返回 `TableDataInfo`；全局异常附带 `traceId`；超 53-bit `Long` 按字符串安全序列化 |
| **边缘接入网关 `/ehs/edge/*`** | 每设备 `HMAC-SHA256`（`X-Edge-Node`、`X-Edge-Credential-Id`、`X-Edge-Timestamp`、±300s 防篡改、`X-Edge-Nonce` 防重放、`X-Edge-Signature`）及一次性 Enroll Token（`/ehs/edge/enroll`）；支持 `X-Edge-Token` 显式灰度过渡 | 告警批处理按 `eventId`/`alertUuid` 幂等去重、事务提交后 ACK 及 `ehs_edge_ingest_dlq` 死信重放；OTA 清单校验 Ed25519 签名 + `version_seq` 防回滚 |
| **实时告警 WebSocket** | 端点 `/ws/alerts`（`EhsWebSocketConfig` 注册，`TenantWebSocketHandshakeInterceptor` 校验 `?token=` 与用户租户归属） | JSON 文本帧按租户隔离广播实时视觉告警与工单状态变更事件 |
| **可观测与健康端点** | `GET /actuator/health`、`/actuator/health/liveness`、`/actuator/health/readiness`、`/actuator/info`、`/actuator/prometheus` | 探针匿名可访；`prometheus`/`info` 受内网/角色策略保护（生产 Nginx 默认拦截公网直访） |
| **知识库问答 SSE** | `POST /ehs/kb/chat/stream`（`text/event-stream`） | 流式返回法规检索引用与回答分片 |
| **中心 AI 服务 `/api/v1/*`** | 内部服务间 HTTP 调用（默认无独立鉴权，建议仅内网/容器网络暴露） | JSON 响应携带 `X-Contract-Version: 3.0` 与结构化异常信封（`detail/code/msg/traceId`）；`/api/v1/rag/chat/stream` 返回 SSE 流；静态挂载于 `/outputs/*` |

---

## 2. 后端中台核心接口索引（`backend/`）

### 2.1 认证与系统基础（RBAC）
- **认证与验证码**：`GET /captchaImage`、`POST /login`、`GET /getInfo`、`GET /getRouters`、`POST /logout`
- **通用文件**：`/common`（上传/下载/资源访问等 5 个端点）
- **系统管理**：`/system/user`（含 `/system/user/profile`）、`/system/role`、`/system/menu`、`/system/dept`、`/system/post`（含设备台账扩展）、`/system/dict/type`、`/system/dict/data`、`/system/config`、`/system/notice`

### 2.2 EHS 业务闭环与态势（`com.glihub.web.controller.ehs`）

| 域 | 方法与路径 | 核心职责 |
| --- | --- | --- |
| **态势与视觉** | `GET /ehs/dashboard/overview` | 全域态势指挥舱指标聚合（AI 健康、场所热力、危险源、工单闭环率、边缘节点） |
| | `GET/POST/PUT /ehs/vision/models`、`DELETE /ehs/vision/models/{modelId}` | 视觉模型台账管理并合并 `ai-service` 实时就绪状态 |
| | `GET /ehs/vision/points`、`GET /ehs/vision/samples` | 监控点位列表与测试样本列表 |
| | `POST /ehs/vision/detect/upload`、`POST /ehs/vision/detect/sample` | 双阶段视觉检测 + VLM 复核 + 落库告警 + 自动转工单 + WS 广播 |
| | | `GET /ehs/vision/alerts`、`PUT /ehs/vision/alerts/{alertId}/{convert-order\|dismiss\|review}`、`GET /ehs/vision/alerts/{alertId}/evidence` | 视觉告警查询、转工单、误报忽略、人工复核状态更新与证据摘要校验 |
| **异步任务与不可变审计** | `GET /ehs/tasks`、`GET /ehs/tasks/{taskId}`、`POST /ehs/tasks/{taskId}/retry`、`GET /ehs/audit/logs`、`GET /ehs/audit/verify` | 查询/重试持久化有界异步任务（`ehs_async_task`）；分页审计查询与 SHA256 哈希链防篡改校验（`ehs_audit_log`） |
| **隐患工单** | `GET /ehs/order/list`、`GET /ehs/order/{orderId}`、`POST/PUT /ehs/order`、`DELETE /ehs/order/{orderIds}` | 隐患工单台账 CRUD |
| | `POST /ehs/order/{orderId}/rectify-upload`、`POST /ehs/order/{orderId}/rectify-sample` | 整改照片视觉复核与工单闭环 |
| **动态安全评价** | `GET /ehs/evaluate/dynamic-status`、`GET /ehs/evaluate/records` | 查询部门动态风险联动状态与历史评价归档记录 |
| | `POST /ehs/evaluate/compute`、`POST /ehs/evaluate/calc-and-save`、`POST /ehs/evaluate/tnt-impact` | 纯 Java `DeterministicSafetyEngine` 复算、强制人工确认归档四大评价与 TNT 空间影响范围 |
| | `POST /ehs/evaluate/ai-assist`、`POST /ehs/evaluate/ai-report` | AI 参数辅助建议（需人工确认）与综合评价报告生成/入库 |
| **危险源与应急** | `GET /ehs/hazard/profiles`、`GET /ehs/hazard/{hazardId}/graph`、`POST/PUT/DELETE /ehs/hazard*` | 重大危险源档案 CRUD 与关联知识图谱（设备/点位/工单/演练/法规） |
| | `POST /ehs/emergency/simulate`、`GET /ehs/emergency/drills` | 确定性 TNT 情景推演 + 应急处置行动卡生成与演练记录查询 |
| **法规知识库** | `GET /ehs/kb/docs`、`GET /ehs/kb/docs/{docId}/chunks`、`DELETE /ehs/kb/docs/{docId}` | 法规文档与条款切片管理 |
| | `POST /ehs/kb/ingest`、`POST /ehs/kb/upload`、`GET /ehs/kb/recommend`、`POST /ehs/kb/chat/stream` | 文档解析入库、语义推荐与 SSE 流式法规问答 |
| **AI 插件管理** | `GET /ehs/plugins`、`POST /ehs/plugins/{pluginId}/toggle`、`POST /ehs/plugins/profile`、`POST /ehs/plugins/open-vocab` | 查询/热切换 7 层插件、切换低精度档位、开放词汇零样本排查 |
| **边缘网关** | `POST /ehs/edge/enroll`、`POST /ehs/edge/register`、`POST /ehs/edge/heartbeat`、`GET /ehs/edge/config/{nodeCode}` | 一次性入网兑换凭证、边缘节点注册、心跳上报与配置热下发（每设备 HMAC 认证） |
| | `POST /ehs/edge/alerts/batch`、`GET /ehs/edge/ota/download/{modelFile}` | 断网续传告警幂等批量接入、Ed25519 签名量化模型 OTA 下载 |
| | `GET /ehs/edge/nodes`、`POST /ehs/edge/nodes/{nodeCode}/{provision,rotate,disable,revoke}`、`PUT /ehs/edge/channels/roi`、`GET /ehs/edge/dlq`、`POST /ehs/edge/dlq/{dlqId}/replay`、`GET /ehs/edge/ota/models`、`POST /ehs/edge/ota/push` | 中心端管理边缘节点/凭证生命周期、下发 ROI、死信重放与推送签名 OTA（JWT） |

---

## 3. 中心 AI 服务与边缘节点内部契约

### 3.1 中心 AI 服务（`ai-service/api/routes.py`，前缀 `/api/v1`）

| 分组 | 方法与路径 | 功能说明 |
| --- | --- | --- |
| **运行态、可观测与插件** | `GET /api/v1/health`、`GET /api/v1/ready`、`GET /api/v1/metrics` | 返回部署档位、硬件加速探测、模型加载/显存预算、就绪状态与 Prometheus 文本指标 |
| | `GET /api/v1/plugins`、`POST /api/v1/plugins/{plugin_id}/toggle` | 列出 7 层插件安装/启用状态；动态开关与精度/端点配置 |
| | `GET /api/v1/precision/profile`、`POST /api/v1/precision/profile` | 查询与切换全局 `deploy_profile` / `preferred_precision` / `imgsz` |
| **视觉与 OCR** | `GET /api/v1/vision/models`、`POST /api/v1/vision/register` | 列出已加载适配器并动态注册自定义权重路径 |
| | `POST /api/v1/vision/analyze`、`POST /api/v1/vision/analyze-upload`、`POST /api/v1/vision/open-vocab` | 图像路径/Base64/文件上传检测、开放词汇排查（含可选 VLM 复核） |
| | `POST /api/v1/vision/recheck`、`POST /api/v1/ocr/parse` | 整改前后图像复核对比、法规/票证/SDS 文档 OCR 与条款切分 |
| **RAG 与 Agent** | `POST /api/v1/rag/ingest`、`POST /api/v1/rag/search`、`POST /api/v1/rag/chat/stream` | 文档入库向量化、混合条款检索与 SSE 流式问答 |
| | `POST /api/v1/agents/eval-assist`、`POST /api/v1/agents/eval-report`、`POST /api/v1/agents/emergency-card` | 评价参数辅助、Markdown 评价报告与现场应急行动卡生成 |

### 3.2 独立边缘节点本地接口（`edge-yolo26/web/app.py`，默认 `:8091`）

| 方法与路径 | 功能说明 |
| --- | --- |
| `GET /` | 内置微型单页 Web 调试台（Canvas ROI 框选、实时测试与队列监控） |
| `GET /api/health`、`GET /api/ready`、`GET /api/metrics`、`GET /api/config` | 查看节点编码、就绪探测、Prometheus 文本指标（含 RTSP 断线/Outbox/OTA 指标）及硬件/通道配置 |
| `POST /api/config/roi` | 在线更新指定通道的归一化 `[0.0~1.0]` 多边形 ROI、`task_type` 与阈值 |
| `GET /api/samples`、`POST /api/infer/test` | 列出本地样本并执行单帧测试推理（返回 `detections` 与 `annotated_b64`） |
| `GET /api/queue`、`POST /api/queue/flush` | 查看 SQLite 离线队列积压状态并手动触发向中心补传 |
| `POST /api/ota/apply` | 触发指定模型文件的 OTA 下载、SHA256 校验与热加载 |

---

## 4. 统一管理 CLI 契约（`scripts/glihub_cli.py`）

纯 Python 3 标准库实现，跨 macOS / Windows / Linux 运行：

| 子命令 | 关键参数 | 功能说明 |
| --- | --- | --- |
| `check-env` | 无 | 探测 OS/CPU/内存/GPU、JDK/Node/Python/`uv`/Docker，推荐 `DEPLOY_PROFILE` |
| `resource-profile` | `--tier <lite\|standard\|performance>`、`--apply` | 查看或将三档资源上限、JVM GC 参数与 ORT/OpenCV 线程配额写入 `.env` |
| `install` | `--modules <none\|cpu-int8\|local-q4\|逗号列表>`、`--with-edge`、`--strict-commercial` | 通过 `uv` 按需同步 `ai-service` 可选 extras 与 `edge-yolo26` 虚拟环境；`--strict-commercial` 拦截受限插件提示 |
| `quantize` | `--imgsz <int, 默认 640>` | 调用 `edge-yolo26/scripts/export_int8_models.py` 导出静态 INT8（QDQ）ONNX 权重 |
| `edge-pack` | 无 | 生成独立边缘部署包至 `data/backups/glihub-edge-yolo26-standalone.tar.gz` |
| `backup` | 无 | 执行 `pg_dump -Fc` + SQLite Online Backup + SHA256 `backup_manifest.json` 打包至 `data/backups/glihub_v3_snapshot_*.tar.gz` |
| `restore` | `<archive>`、`--confirm-overwrite` | 校验路径穿越与 SHA256 清单并经显式确认后恢复 `./data/` 与 PostgreSQL 库 |
| `backup-drill` | `--source-db` 等 | 创建临时 PostgreSQL 演练库执行备份→校验→恢复全链路闭环验证（含 Flyway 与表计数校验） |
| `ota-keygen` / `ota-sign` | `--out-dir` / `--model`、`--private-key`、`--version-seq` 等 | 在指定安全目录生成 Ed25519 密钥对并签发防回滚 `.ota.json` OTA 清单 |
| `sbom` | `--out-dir`（默认 `data/sbom`）、`--verify` | 生成五域 CycloneDX 1.5 SBOM（Maven/npm/AI uv/Edge uv/容器与模型）并校验锁文件、SHA-256、密钥/路径、Action 固定 SHA 与例外台账 |
| `release-bundle` | `--out-dir`（默认 `data/releases`） | 打包可验证的构建产物、五域 SBOM 与 `SHA256SUMS`，硬性阻断 `.onnx`/`.pt`/`.gguf` 权重及私钥/.env 泄露 |
| `e2e` | `--backend-url`（默认 `:8081`）、`--ai-url`（`:8090`）、`--edge-url`（`:8091`） | 执行中心 AI + 边缘节点 + 断网续传 + JDK 25 `GliHubV2ClosedLoopE2ETest` 全闭环验收 |

---

## 5. 7 层 AI 插件 `manifest.json` 契约

每个插件位于 `ai-service/plugins/mod_<name>/manifest.json`，核心字段定义如下：
- 必填元数据：`plugin_id`、`name`、`layer`、`order`、`description`、`entrypoint`（`<module>:<ClassName>`）
- 依赖与硬件门禁：`uv_extra`、`requires_gpu`、`default_enabled`、`min_ram_mb`、`required_imports`
- 精度与降级：`supported_precisions`、`default_precision_cpu`、`fallback_behavior`

| `order` | `plugin_id` | `uv_extra` | `requires_gpu` | 默认启用 | 离线/停用降级策略 |
| :---: | --- | --- | :---: | :---: | --- |
| 1 | `mod-yolov5` | `yolov5` | `false` | `true` | 提示安装命令或由 `edge-yolo26` 独立接管 |
| 2 | `mod-yolo26` | `yolo26` | `false` | `true` | 回退 `mod-yolov5` 或接收独立边缘上报流 |
| 3 | `mod-rfdetr` | `rfdetr` | `true` | `false` | 无独显环境置灰保护内存，降级至 `mod-yolo26` INT8 |
| 4 | `mod-yoloe` | `yoloe` | `false` | `true` | 切换双语 EHS 语义词典映射 + INT8 定位与 VLM 复核 |
| 5 | `mod-vlm` | `vlm` | `false` | `true` | 切换内置「工业 EHS 确定性违章定级规则器」 |
| 6 | `mod-llm-rag` | `llm-rag` | `false` | `true` | 切换确定性 Markdown 报告模板与本地混合检索 |
| 7 | `mod-ocr` | `ocr` | `false` | `true` | 回退本地轻量 PP-OCR INT8 / `pypdf` 结构化切分 |

---

## 6. 核心数据模型（PostgreSQL 18 + Flyway `V1~V5` & 边缘 SQLite）

表结构权威定义位于 `backend/src/main/resources/db/migration/`（`sql/` 目录下文件仅作初始化与历史归档参考）：

| 迁移版本 | 核心表清单 | 业务职责 |
| --- | --- | --- |
| **`V1__init_glihub_core.sql`**（13 表） | `sys_dept`、`sys_user`、`sys_post`、`sys_role`、`sys_menu`、`sys_user_role`、`sys_role_menu`、`sys_role_dept`、`sys_user_post`、`sys_dict_type`、`sys_dict_data`、`sys_config`、`sys_notice` | RBAC 组织架构、菜单权限、系统字典/参数、公告及 `sys_post` 设备台账 |
| **`V2__init_ehs_ai_closed_loop.sql`**（9 表） | `ehs_vision_model`、`ehs_hazard_profile`、`ehs_camera_point`、`ehs_vision_alert`、`ehs_hazard_order`、`ehs_eval_record`、`ehs_kb_document`、`ehs_kb_chunk`、`ehs_emergency_drill` | 视觉模型、重大危险源档案、监控点位、视觉告警、隐患工单、四大评价归档、法规文档与向量分片（`pgvector`）、应急演练行动卡 |
| **`V3__glihub_v3_edge_and_plugins.sql`**（4 表） | `ehs_edge_node`、`ehs_edge_channel`、`ehs_ai_plugin_config`、`ehs_edge_ota_task` | 边缘节点注册与心跳、边缘通道与 Polygon ROI 配置、7 插件持久化状态与端点配置、模型 OTA 任务追踪 |
| **`V4__p0_security_reliability_remediation.sql`**（扩展 5 表 + 新增 1 表：`ehs_edge_ingest_dlq`） | 扩展 `ehs_eval_record`、`ehs_emergency_drill`、`ehs_vision_alert`、`ehs_edge_node`、`ehs_edge_ota_task`；新增 `ehs_edge_ingest_dlq` | 评价人工确认/公式溯源、高可靠告警时间链与 `event_id` 幂等、边缘批量死信重放、每设备 AES-GCM 凭证与 Ed25519 OTA 签名防回滚字段 |
| **`V5__p1_production_engineering.sql`**（扩展 12 表 + 新增 2 表：`ehs_async_task`、`ehs_audit_log`） | 扩展 `sys_dept`、`sys_user`、`ehs_hazard_profile`、`ehs_camera_point`、`ehs_hazard_order`、`ehs_emergency_drill`、`ehs_edge_node`、`ehs_edge_channel`、`ehs_eval_record`、`ehs_vision_alert`、`ehs_kb_document`、`ehs_kb_chunk`；新增 `ehs_async_task`、`ehs_audit_log` | 四大评价公式/系数/步骤快照追溯、视觉告警模型溯源与证据 SHA256、法规时效与 GIN FTS 索引、`tenant_id` 渐进归属（未归属历史行标记 `UNASSIGNED_LEGACY`）、有界异步任务队列表与追加写哈希链审计表（PostgreSQL 触发器禁止 `UPDATE`/`DELETE`） |
| **边缘本地 SQLite（`edge_data/offline_outbox.db`）** | `edge_alert_outbox`（WAL 模式，`PENDING`/`RETRYING`/`ACKED`/`DEAD_LETTER`） | 边缘节点高可靠本地队列（不淘汰未 ACK 关键告警、磁盘低水位 JSONL 兜底、指数退避） |
