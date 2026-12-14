# GliHub 3.0 P1 数据边界、权限模型与决策可追溯架构

## 1. 服务间数据与权限边界

| 主体 / 账务角色 | 职能范围 | PostgreSQL 授权边界（[`sql/p1_db_roles_least_privilege.sql`](../../sql/p1_db_roles_least_privilege.sql)） | 安全红线 |
| --- | --- | --- | --- |
| **`glihub_migrator`** | 仅用于 Flyway `V1~V5` 架构迁移 | 仅限运维迁移阶段 `USAGE, CREATE ON SCHEMA public` 与 DDL 变更 | **严禁作为 Spring Boot 或 AI Service 运行时数据库账号** |
| **`glihub_app`** | Spring Boot 中心业务中台运行时账号 | 业务表与系统表 `SELECT/INSERT/UPDATE/DELETE`；对 `ehs_audit_log` **仅限 `SELECT, INSERT`**，通过 `REVOKE UPDATE, DELETE` 及数据库触发器双重阻断改写；`NOSUPERUSER` | 禁止 DDL，禁止运行超级用户账号 |
| **`glihub_ai`** | FastAPI `ai-service` RAG 检索只读账号 | **仅授予 `ehs_kb_document`、`ehs_kb_chunk` 的 `SELECT` 权限**；撤销其余全部表权限；会话强制 `statement_timeout = '8s'`（检索事务内部另设 `SET LOCAL statement_timeout = '5000'`） | **严禁直接写入或修改** `ehs_eval_record`、`ehs_hazard_order`、`ehs_audit_log`、`sys_user` 或边缘凭据 |
| **`glihub_ops_ro`** | 运维指标与只读诊断账号 | 仅对 `ehs_async_task`、`ehs_edge_node`、`ehs_edge_ingest_dlq`、`ehs_vision_alert` 授予 `SELECT`，`statement_timeout = '5s'` | 只读隔离 |

> **说明**：Schema 授权与独立数据库角色属于**同库内的逻辑最小权限边界（Logical Least-Privilege Boundary）**，不能替代物理实例隔离；在测试与单机演示默认配置中 `postgres` 仍可用于快速拉起，生产provisioning须执行 `sql/p1_db_roles_least_privilege.sql` 并切换对应服务连接串。

---

## 2. 渐进式多租户与遗留数据归属治理（P1-06）

- **单企业向后兼容**：已知种子组织树（`sys_dept.dept_id IN (100..200)`）及其关联种子档案在 [`V5__p1_production_engineering.sql`](../../backend/src/main/resources/db/migration/V5__p1_production_engineering.sql) 中映射为 `tenant_id = 'default-enterprise'`。
- **禁止静默误分配历史遗留数据**：任何 `dept_id IS NULL` 或无法确定归属的历史行均显式标记为 **`UNASSIGNED_LEGACY`**，绝不静默归入任意租户；[`TenantAccessGuard`](../../backend/src/main/java/com/glihub/ehs/security/TenantAccessGuard.java) 禁止普通用户访问 `UNASSIGNED_LEGACY` 资源（返回 HTTP `403`），仅超级管理员可审查与人工重新归属。
- **全链路强制隔离执行面**：
  - **业务 CRUD 与导出/态势总览**：`EhsClosedLoopService`、`EhsAsyncTaskController`、`EhsAuditController` 统一注入 `TenantAccessGuard`，列表过滤 `tenant_id`，单条读写/删除/复核/工单转化核验 `requireTenantMatch`，跨租户越权返回 HTTP `403`。
  - **事故证据文件下载**：`GET /ehs/vision/alerts/{alertId}/evidence` 同步校验 `tenant_id` 与磁盘文件 `evidence_sha256`（篡改或不一致返回 HTTP `409 Conflict`）。
  - **RAG 知识库共享与隔离**：公共法规标识 `SHARED_REGULATION` 全租户只读可读、仅管理员可删除；企业私有制度写入当前 `tenant_id`，检索条件限制 `(d.tenant_id = 'SHARED_REGULATION' OR d.tenant_id = :tenantId)`。
  - **边缘节点防跨租户部门伪造**：`EhsEdgeService` 对 `/ehs/edge/register` 与 `/ehs/edge/alerts/batch` 调用 `assertEdgeDeptAuthorized(nodeCode, deptId)`；若归属 A 租户（或 `default-enterprise`）的边缘节点在报文内伪造 B 租户 `deptId`，立即返回 HTTP `403` 并将原始报文写入 `ehs_edge_ingest_dlq`（`error_code = 'CROSS_TENANT_SPOOF'`）。
  - **WebSocket 认证与租户广播**：`EhsWebSocketConfig` 新增 `TenantWebSocketHandshakeInterceptor`，握手期通过 `TokenService` 校验 `?token=` 或 `Authorization` 头 JWT，未授权返回 `401`；`broadcastTenantEvent` 仅向相同 `tenantId` 的已认证会话推送实时告警。

---

## 3. 版本化决策追溯与防篡改审计体系（P1-04）

### 3.1 确定性安全评价追溯（`ehs_eval_record`）
`DeterministicSafetyEngine` 保留全部 Dow / LEC / TNT / SCL 数学公式与定级阈值零变更，每次计算与归档额外生成并固化：
- `algorithm_version`（`3.0.1`）、`formula_version`（如 `DOW-FEI-7TH-2026`、`LEC-D-2026`、`TNT-VCE-2026`、`SCL-RATE-2026`）
- `coefficient_version`、`standard_reference`
- `calculation_steps_json`（逐步计算明细）、`operator_id`、`reviewer_id`

### 3.2 AI 视觉推理与人工复核分离（`ehs_vision_alert`）
- **AI 原始快照固化**：保存 `model_version`、`model_sha256`、`quantization_type`（如 `INT8_QDQ`）、`inference_backend`（如 `CPUExecutionProvider`）、`max_confidence`、`threshold_version`、`ai_raw_result_json`、`evidence_sha256`、`retention_until`（默认 180 天）。
- **人工复核隔离**：新增 `PUT /ehs/vision/alerts/{alertId}/review`，仅更新 `human_review_conclusion`、`final_conclusion`、`reviewer_id`、`handle_status` 与 `handled_at`，严禁改写原始 `ai_raw_result_json`。

### 3.3 只追加防篡改审计日志（`ehs_audit_log`）
- 数据库层通过触发器 `trg_ehs_audit_log_immutable`（`BEFORE UPDATE OR DELETE`）在 PostgreSQL 引擎层硬阻断任何修改/删除操作（抛出 SQLSTATE `42501`）。
- 应用层 [`EhsAuditService`](../../backend/src/main/java/com/glihub/ehs/service/EhsAuditService.java) 使用事务级 `pg_advisory_xact_lock` 按租户串行化链接 `prev_hash` 与标准化 JSON SHA-256 `entry_hash`，并通过 `GET /ehs/audit/verify-chain` 在线校验整条哈希链完整性。

### 3.4 法规 RAG 治理与 Prompt 安全边界（[`ai-service/core/prompt_guard.py`](../../ai-service/core/prompt_guard.py)）
- 文档治理字段：`source_authority`、`applicable_region`、`applicable_industry`、`effective_date`、`repeal_date`、`doc_version`、`validity_status`。
- PG 混合检索（[`ai-service/rag/retriever.py`](../../ai-service/rag/retriever.py)）：使用 GIN 全文索引 `idx_ehs_kb_chunk_fts` 的 `ts_rank_cd` + 向量/JSONB 余弦评分，强制过滤失效/废止条文（`validity_status = 'EFFECTIVE'` 且未过废止日）；并内置 Prompt 注入清洗、`verified_from_db` 引用核验及外部非本机 LLM 端点外发拦截/密钥脱敏（默认 `AI_ALLOW_EXTERNAL_EGRESS=false`）。
