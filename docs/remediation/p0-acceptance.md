# GliHub 3.0 P0 整改验收清单（Acceptance Matrix）

> 状态约定：
> - `PASS`：代码已修改、配置已到位且在最后一次改动后经实测命令直接通过；
> - `PARTIAL`：主体防护或核心路径已实现并部分验证，但存在明确剩余边界或低优先次要未覆盖项；
> - `FAIL`：当前验证未通过（本次无 `FAIL`）；
> - `BLOCKED`：受外部运行环境限制（如宿主机 Docker Daemon 未启动、商业法务待签署），无法在本轮完成实机验证或拍板。

---

## 一、P0-01 ~ P0-06 分项验收矩阵

| 域 | 验收条目 | 状态 | 实测 / 证据摘要 |
|---|---|---|---|
| **P0-01** | Apache POI 4.1.2 → 5.4.1（含 `CVE-2025-31672` 重复条目、Zip Bomb、解析限制） | `PASS` | `backend/pom.xml` 已升级；`OfficeUploadSecurityTest`（4/4 PASS）；`mvn clean package` 成功。 |
| **P0-01** | Fastjson2 2.0.53 → 2.0.66 与上传/下载路径穿越加固 | `PASS` | `MimeTypeUtils` / `FileUploadUtils` / `FileUtils` / `CommonController` / `SysUserController` 已加固并通过单测。 |
| **P0-01** | AI 与边缘上传大小/类型限制 | `PARTIAL` | `ai-service/api/routes.py` 已通过 `test_p0_ai_compliance.py`（HTTP 413 实测 PASS）；`edge-yolo26/web/app.py` 已实现相同校验逻辑但未单列边缘 HTTP 413 用例。 |
| **P0-01** | Frontend npm 安全依赖整改（`package-lock.json` 锁定） | `PARTIAL` | `npm run build:prod` PASS，`high=0, critical=0`；剩余 `moderate=3`（`echarts`、`unplugin-auto-import`、`minimatch` 跨主版本）已记录原因。 |
| **P0-01** | Nginx 1.27 → 1.28-alpine、安全头、HTTP/WS/SSE 反代及 TLS 模板 | `BLOCKED` | `Dockerfile`/`nginx.conf`/`nginx.tls.conf.example` 配置已就位，因**宿主机 Docker Daemon 未启动**，容器运行时 HTTP/WS/SSE 代理未实机验证。 |
| **P0-01** | Compose 基础设施端口绑定 `127.0.0.1` 与默认共享密钥清理 | `PASS` | `docker compose --profile cpu-int8 --profile local-q4 --profile edge config --quiet` exit 0。 |
| **P0-02** | 第三方软件与模型权重/数据集许可证矩阵与 `THIRD_PARTY_NOTICES.md` | `PASS` | 输出 `docs/compliance/*.md` 与 `THIRD_PARTY_NOTICES.md`；7 插件与 `models_manifest.json` 全量标明。 |
| **P0-02** | 受限模型（AGPL / `REVIEW_REQUIRED`）运行门禁（`commercial-strict`） | `PASS` | `ai-service/test_p0_ai_compliance.py` 实测 `403 LICENSE_RESTRICTED` 通过；`edge-yolo26` 代码已同步实现。 |
| **P0-02** | 商业授权与存量权重合法性最终拍板（Ultralytics / `yolov5_helmet` / 样本集） | `BLOCKED` | 需维护者与法务团队书面确认商业授权及数据来源（见 `docs/compliance/model-license-matrix.md` 第 3 节）。 |
| **P0-03** | 四大确定性算法公式/阈值完整保留与服务端复算隔离 | `PASS` | `DeterministicSafetyEngineGoldenTest`（5/5 PASS），服务端强制 `/calc-and-save` 重算。 |
| **P0-03** | AI 参数注入拦截、`humanConfirmed` 门禁与 0-AI 离线完全可用 | `PASS` | `EdgeSecurityAndReliabilityTest`（`AI_SERVICE_URL=http://127.0.0.1:19999` 离线模式下 PASS）；AI Agents 输出附加 `SIS_ESD_BOUNDARY_NOTICE` 与 `contentSource`。 |
| **P0-04** | PG18 `PGDATA` + `/var/lib/postgresql` Compose 挂载与 Valkey AOF / 边缘卷 | `BLOCKED` | `docker-compose.yml` 静态配置通过 `compose config`；因**Docker Daemon 未启动**，容器删除重建后持久化测试无法实机执行。 |
| **P0-04** | `pg_dump -Fc` + SQLite Online Backup + SHA256 清单备份恢复演练 | `PASS` | `glihub_cli.py backup-drill` 对含 V4 库实测 PASS（28 表、`flyway_version="4"`、`verified_files=5`、`sqlite_online_backup_verified=true`）。 |
| **P0-05** | 边缘关键告警永不被环形队列淘汰、低磁盘降级与 JSONL 紧急落盘 | `PASS` | `edge-yolo26/test_p0_edge.py` 实测关键告警非淘汰、退避重试、DLQ 与回滚全部通过。 |
| **P0-05** | 后端先事务提交后 ACK（`TransactionTemplate`）、时间链与 `ehs_edge_ingest_dlq` | `PASS` | Flyway V4 迁移成功，`EdgeSecurityAndReliabilityTest` 与 `GliHubV2ClosedLoopE2ETest` 幂等与 ACK 验证通过。 |
| **P0-06** | 移除全局硬编码 `X-Edge-Token`，改为每设备 HMAC + 时间窗 + Nonce 防重放 | `PASS` | `EdgeSecurityAndReliabilityTest` 实测篡改签名、过期时间戳、重放攻击均返回 401/403，轮转与吊销后旧凭证立即失效。 |
| **P0-06** | 边缘 TLS/mTLS 传输配置能力 | `PARTIAL` | `edge-yolo26` 客户端与 `nginx.tls.conf.example` 均已支持 mTLS/CA；尚无现网 CA 证书环境下握手实测用例。 |
| **P0-06** | Ed25519 签名 OTA、防回滚、隔离暂存、ONNX `infer()` 自检与自动回退 | `PASS` | `edge-yolo26/test_p0_edge.py` 实测坏签名拦截、防回滚版本拒绝与推理失败 `.rollback/` 自动恢复通过；CLI `ota-keygen`/`ota-sign` 冒烟 PASS。 |

---

## 二、待Docker环境就绪后的阻断项补测命令

在本地启动 Docker Desktop 或在 CI/生产容器宿主机上执行以下命令即可完成本轮标注 `BLOCKED` 的容器实机复测：

```bash
# 1. 验证 Nginx 1.28-alpine 与后端/AI 构建及端口绑定
cp .env.example .env
# 在 .env 中填入强随机 POSTGRES_PASSWORD / JWT_SECRET / EDGE_MASTER_KEY / EDGE_OTA_PUBLIC_KEY
docker compose --profile cpu-int8 --profile edge up -d --build

# 2. 验证 PostgreSQL 18 卷持久化（重建容器后数据仍在）
docker compose exec postgres psql -U postgres -d glihub -c "SELECT version, success FROM flyway_schema_history ORDER BY installed_rank;"
docker compose rm -sf postgres && docker compose up -d postgres
docker compose exec postgres psql -U postgres -d glihub -c "SELECT count(*) FROM sys_user;"

# 3. 验证 Nginx HTTP / SSE / WebSocket 代理与安全响应头
curl -I http://127.0.0.1:8088/prod-api/captchaImage
```
