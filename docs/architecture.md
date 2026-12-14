# GliHub 3.0 架构与设计

本文档作为 GliHub 3.0 的架构设计权威说明（Single Source of Truth），严格基于当前仓库源码梳理系统边界、端云协同数据流、目录职责、核心实现机制与关键技术决策。

---

## 1. 项目概述与范围

**GliHub 3.0** 是一款面向石油化工、危化品储运与制造企业的 **端云协同、插件化选装、低算力友好 AI 工业安全风控与应急决策平台**。项目在严格保留四大确定性安全评价方法（Dow F&EI、LEC、TNT 当量、SCL）的前提下，构建了从边缘视觉感知、中心多模态复核、法规知识溯源到隐患工单闭环与应急情景推演的全链路底座。

### 已实现 vs 未实现 / 边界说明

| 维度 | 当前已实现能力（代码可验证） | 明确边界 / 尚未覆盖项 |
| --- | --- | --- |
| **确定性安全评价** | Dow F&EI、LEC、TNT 当量后果模拟（含空间影响半径 `R1~R4` 与关联设备/人员计算）、SCL 检查表、版本化公式/系数/输入快照追溯（`V5`）、历史归档与动态风险重评提醒 | 专业第三方流体扩散 CFD 仿真与实景 GIS 地图引擎未内置 |
| **中心 AI 插件体系** | 7 层可插拔选装插件（`mod-yolov5` / `mod-yolo26` / `mod-rfdetr` / `mod-yoloe` / `mod-vlm` / `mod-llm-rag` / `mod-ocr`）、`UnifiedInferenceRuntime` 有界并发与 512MB LRU 淘汰、0 插件安全降级 | `mod-rfdetr` 默认仅面向 GPU 环境（`requires_gpu: true`），CPU 档位自动置灰降级；真实工业数据集精度指标待验证 |
| **独立边缘自治节点** | `edge-yolo26/` 零中心依赖运行、YOLO26 四任务（`detect`/`pose`/`seg`/`obb`）无 NMS INT8 推理、静止降帧、Polygon ROI 围栏、多路 RTSP 独立故障隔离（`ResilientStreamWorker`）、可靠关键告警队列（不淘汰未 ACK 高危 + DLQ）、Ed25519 签名 OTA（含自检自动回滚）、每设备 HMAC 认证及 mTLS 客户端、`:8091` 调试台 | 边缘设备大规模集群自动灰度编排与自动化 CA 签发体系尚未建设 |
| **业务闭环、审计与隔离** | RBAC（用户/角色/菜单/部门/岗位/字典/参数/公告）、视觉告警复核与证据摘要校验、重大危险源图谱、`ehs_async_task` 有界异步任务与容错熔断、追加写哈希链审计（`ehs_audit_log`）、RAG 法规库时效过滤与 Prompt 防护、渐进式 `tenant_id` 与 `/ws/alerts` 认证租户隔离（详见 [`data-boundaries.md`](./architecture/data-boundaries.md)） | 多租户数据库物理隔离（独立库/Schema 拆分运行态）、工作流可视化审批编排 |
| **跨平台工程、可观测与供应链** | Docker Compose 单编排 + `lite`/`standard`/`performance` 资源档位、全链路 `X-Request-Id` 与 `X-Contract-Version: 3.0`、`.github/workflows/{ci,security-supply-chain,release}.yml` SHA 固定 CI/CD、五域 CycloneDX 1.5 SBOM 与最小权限数据库角色脚本（`sql/p1_db_roles_least_privilege.sql`） | Windows 原生服务守护（systemd / Windows Service 注册脚本）未内置；PG `glihub_app` 非超级用户切换需按环境部署执行；Docker Daemon 启动与 Trivy/Cosign 云端验证 |

---

## 2. 系统架构与数据流

### 2.1 端云协同总体架构

```mermaid
flowchart LR
    subgraph Edge["独立边缘计算节点 edge-yolo26 (:8091, 零中心依赖)"]
        EStream["StreamReader<br/>RTSP / USB / 视频 / 图像"]
        EPipe["EdgeVisionPipeline<br/>YOLO26 无NMS INT8 + ROI过滤"]
        EQueue[("SQLite WAL<br/>offline_outbox.db")]
        EWeb["微型调试台 :8091<br/>ROI绘制 / OTA热更新"]
        EStream --> EPipe --> EQueue
        EWeb -. 配置与调试 .-> EPipe
    end

    subgraph Web["前端工作台 frontend (Vue 3.5 + Vite 6.4)"]
        UI["态势指挥舱 / 确定性评价<br/>边缘管理 / 插件选装 / 工单闭环"]
    end

    subgraph Center["后端中台 backend (Spring Boot 4.2 + JDK 25)"]
        Gateway["EhsEdgeGatewayController<br/>/ehs/edge/* (HMAC + Nonce / Enroll)"]
        Controllers["EHS & System Controllers<br/>JWT + RBAC + OpenAPI 3.1"]
        ClosedLoop["EhsClosedLoopService<br/>EhsEdgeService"]
        WS["WebSocket /ws/alerts<br/>SSE /ehs/kb/chat/stream"]
        AiClient["AiServiceClient<br/>HTTP + 确定性降级兜底"]
        Gateway --> ClosedLoop
        Controllers --> ClosedLoop
        ClosedLoop --> AiClient
        ClosedLoop --> WS
    end

    subgraph AI["中心模块化 AI 服务 ai-service (:8090, 可选/0插件可用)"]
        PM["PrecisionManager<br/>硬件加速自探测"]
        Reg["PluginRegistry<br/>7 层 manifest.json 热开关"]
        PVis["视觉插件<br/>yolov5 / yolo26 / rfdetr / yoloe"]
        PMulti["多模态与大脑插件<br/>vlm / llm-rag / ocr"]
        PM --> Reg --> PVis
        Reg --> PMulti
    end

    subgraph Infra["存储与外部推理"]
        PG[("PostgreSQL 18<br/>+ pgvector + Flyway V1~V4")]
        VK[("Valkey 9<br/>纯JSON会话/缓存")]
        LLM["Ollama Q4_K_M /<br/>OpenAI 兼容 API (可选)"]
    end

    EQueue -- "心跳/配置拉取/批量告警/Ed25519 OTA<br/>每设备 HMAC + TLS/mTLS" --> Gateway
    UI -- "REST + SSE + WS<br/>(/dev-api 或 /prod-api)" --> Controllers
    WS -. 实时告警广播 .-> UI
    ClosedLoop --> PG
    Controllers --> VK
    AiClient -- "HTTP /api/v1/*" --> Reg
    PMulti --> PG
    PMulti -. 可选 .-> LLM
```

### 2.2 核心业务闭环数据流

1. **端云告警闭环**：`edge-yolo26` 帧级推理与 Polygon ROI 过滤 → 本地写入 SQLite WAL 队列（`edge_alert_outbox`）→ 联网时批量 POST 至 `/ehs/edge/alerts/batch`（按 `alertUuid` 幂等去重）→ `EhsEdgeService` 落库 `ehs_vision_alert`、可选调用中心 VLM 复核与 RAG 法条匹配、自动创建 `ehs_hazard_order` 并通过 `/ws/alerts` 实时推送前端。
2. **中心视觉分析与整改复核**：前端上传图片或选定样本 → `EhsVisionController` → `EhsClosedLoopService.executeVisionAnalyze()` → `AiServiceClient` 调用 `/api/v1/vision/analyze` → 返回检测框与 VLM 复核结果（若 `ai-service` 不可用则触发降级兜底）→ 自动生成隐患工单 → 整改后经 `/ehs/order/{orderId}/rectify-*` 二次复核闭环。
3. **动态风险评价与应急推演**：前端计算四大确定性算法指标并归档至 `/ehs/evaluate/calc-and-save` → 后端结合部门近期真实告警与未闭环工单数量返回动态重评触发信号（`(alerts + orders) >= 2`）→ 重大危险源推演在 `EhsClosedLoopService.runEmergencySimulation()` 中完成确定性 TNT 当量及 `R1~R4` 半径计算，再调用 `/api/v1/agents/emergency-card` 生成处置行动卡（离线自动回退确定性模板）。

---

## 3. 项目目录与模块职责

```text
GliHub/
├── backend/                                 # Spring Boot 4.2 + OpenJDK 25 中台
│   ├── pom.xml                              # Maven 依赖与版本（3.0.0，compiler release 21）
│   ├── Dockerfile                           # 多阶段构建（temurin:25-jdk/jre，G1GC 默认 + 紧凑对象头，支持 JVM_GC_OPTS 切换 ZGC）
│   └── src/main/
│       ├── java/com/glihub/
│       │   ├── common/                      # 通用基类、异常、工具（SpringUtils / SecurityUtils / DictUtils）
│       │   ├── framework/                   # 安全认证、JWT、Valkey 纯 JSON 缓存、Web/MyBatis/切面配置
│       │   ├── system/                      # RBAC 基础业务（用户/角色/菜单/部门/岗位/字典/配置/公告）
│       │   ├── ehs/                         # EHS 核心域：client / domain / engine / mapper / security / service / websocket
│       │   └── web/controller/              # REST 控制器（common / system / ehs）
│       └── resources/
│           ├── application.yml              # 主配置（数据源、Flyway、Valkey、JWT、XSS、Tomcat/Hikari/Bulkhead 参数化）
│           ├── db/migration/                # Flyway 权威迁移脚本（V1 ~ V5）
│           └── mapper/                      # MyBatis XML 映射文件
├── frontend/                                # Vue 3.5 + TypeScript 5.8 + Vite 6.4 工作台
│   ├── package.json & tsconfig.json         # 依赖脚本、TS/vue-tsc、ESLint 10、Vitest 5 与 Playwright 1.66
│   ├── Dockerfile & nginx.conf              # node:24-alpine npm ci 构建 + nginx:1.28-alpine (/prod-api + nginx.tls.conf.example)
│   └── src/
│       ├── api/ & schemas/ & types/         # TypeScript API 封装、Zod v4 运行时校验与 OpenAPI 生成类型
│       ├── utils/ & store/                  # 确定性评价 calc、大整数保护、Auth/ErrorCode 与 Pinia TS Store
│       └── views/                           # 态势指挥舱、6 大已迁移 TS 业务视图与 RBAC 页面
├── ai-service/                              # FastAPI 中心模块化 AI 服务（:8090）
│   ├── main.py & config.py                  # FastAPI 入口与 pydantic-settings 配置
│   ├── pyproject.toml & Dockerfile          # uv 依赖与 7 插件 / 3 档位可选 extras
│   ├── api/routes.py                        # /api/v1/* 全部接口路由
│   ├── core/                                # plugin_registry.py（插件注册与降级）、precision.py（硬件精度路由）
│   ├── plugins/mod_*/                       # 7 个标准插件（manifest.json + plugin.py）
│   ├── adapters/ & vlm/ & rag/ & agents/    # 视觉适配器、VLM 复核器、pgvector 混合检索、评价/应急 Agent
│   └── verify_v3_plugins.py                 # 7 插件与 0 插件模式自动化验证脚本
├── edge-yolo26/                             # 零中心依赖独立边缘计算节点（:8091）
│   ├── main.py & config.example.yaml        # 入口与边缘 YAML 配置模板
│   ├── pyproject.toml & Dockerfile.edge     # 极简 ONNX 运行时依赖与多架构镜像
│   ├── core/                                # config_loader / precision_runtime / pipeline / roi_filter / stream_reader
│   ├── sync/                                # offline_queue（SQLite WAL）/ cloud_client / ota_updater
│   ├── web/app.py                           # :8091 微型 Web 调试台与本地 API
│   ├── scripts/export_int8_models.py        # YOLO26n & YOLOv5 安全帽静态 INT8 (QDQ) 导出脚本
│   └── benchmark_cpu.py                     # 纯 CPU 推理延迟、内存与断网续传基准脚本
├── scripts/
│   ├── glihub_cli.py                        # 跨平台统一运维 CLI（纯 Python 标准库）
│   └── e2e_verify.sh                        # E2E 验证快捷入口封装
├── sql/                                     # 手工参考与历史归档 SQL（glihub.sql / v2 / v3 升级脚本）
├── docs/                                    # 架构、指南、接口数据参考、状态与发布规范文档
├── .github/release.yml                      # GitHub Automatic Release Notes 分类配置
├── docker-compose.yml & .env.example        # 多 Profile 容器编排与环境变量模板
├── README.md / AGENTS.md / CHANGELOG.md / VERSION
```

---

## 4. 核心技术实现

### 4.1 确定性安全评价与应急推演（禁止 AI 替代数学引擎）
- **前端四大确定性评价交互引擎**：位于 `frontend/src/views/system/evaluate/index.vue`，完整实现 Dow F&EI、LEC、TNT 当量与 SCL 检查表的确定性参数输入、公式演算与结果归档（提交至 `/ehs/evaluate/calc-and-save`）。
- **后端确定性计算引擎与 TNT 空间后果计算**：位于 `backend/src/main/java/com/glihub/ehs/engine/DeterministicSafetyEngine.java` 与 `service/EhsClosedLoopService.java`：
  - `/ehs/evaluate/compute` 与 `/ehs/evaluate/calc-and-save` 均由 `DeterministicSafetyEngine` 严格执行确定性数学复算，入库需满足 `humanConfirmed=true` 人工确认门禁，并由 `sanitizeAiRecommendedParams(...)` 阻止 AI 篡改导出结果或输入越界参数，附加 `SIS_ESD_BOUNDARY_NOTICE` 边界声明；
  - `runEmergencySimulation(...)` 按确定性公式计算 TNT 当量 $W_{\mathrm{TNT}}$ 及死亡半径 $R_1$、重伤半径 $R_2$、轻伤半径 $R_3$、财产损失半径 $R_4$，并结合 `computeTntSpatialImpact(...)` 统计受影响设备与人员；
  - `getDynamicRiskStatus(...)` 与 `EhsEvaluateController.archiveCalc(...)`（经 `EhsClosedLoopService.archiveDeterministicEval(...)`）统计部门近期真实告警与未闭环工单，当 `alertCount + openOrderCount >= 2` 时触发动态重评建议；
  - `AiServiceClient`（`backend/src/main/java/com/glihub/ehs/client/AiServiceClient.java`）基于 Spring `RestClient` 与复用 JDK `HttpClient`（`HTTP_1_1`）封装中心 AI 服务及 SSE 流式调用，一旦 AI 服务不可达或超时即透明回退本地确定性模板，确保核心 EHS 流程零中断。

### 4.2 7 层可插拔 AI 插件与低精度自适应引擎
- **硬件与精度自探测**：`ai-service/core/precision.py` 中的 `PrecisionManager` 自动探测 CUDA、Apple Silicon（CoreML/MPS）、DirectML、OpenVINO 及 CPU（ARM64/AVX2），并管理 `cpu-int8` / `local-q4` / `gpu-pro` 三档部署配置与线程上限。
- **插件发现、依赖隔离与优雅降级**：`ai-service/core/plugin_registry.py` 中的 `PluginRegistry` 扫描 `ai-service/plugins/mod_*/manifest.json`，逐项检查 `required_imports`（是否已通过 `uv sync --extra <uv_extra>` 安装）与 `requires_gpu` 硬件门禁；支持运行时启停（`/api/v1/plugins/{plugin_id}/toggle`）以及 `DISABLE_ALL_PLUGINS=true` 的 0 插件验证模式。
- **混合法规知识检索**：`ai-service/rag/retriever.py` 与 `ai-service/rag/parser.py` 结合 PostgreSQL `pgvector` 与词法特征实现条款切分与混合检索引擎；未配置外部 Embedding/LLM 端点时自动降级为本地确定性模板与词法匹配。

### 4.3 零中心依赖 YOLO26 边缘自治与断网续传
- **无 NMS 低精度推理管线**：`edge-yolo26/core/precision_runtime.py` + `edge-yolo26/core/pipeline.py` 使用 ONNX Runtime 加载静态 INT8（QDQ）权重（默认 `yolo26n.int8.onnx` 与 `yolov5_helmet.int8.onnx`），在无 PyTorch 环境下支持 `detect` / `pose` / `seg` / `obb` 四任务与人帽空间耦合判断。
- **动态降帧与电子围栏**：`edge-yolo26/core/stream_reader.py` 实现静止画面降帧（默认 `0.5 FPS` → 运动触发 `8.0 FPS`）；`edge-yolo26/core/roi_filter.py` 执行归一化 `[0.0, 1.0]` 多边形 ROI 过滤。
- **可靠断网续传、时间链与死信队列**：`edge-yolo26/sync/offline_queue.py` 使用持久化 SQLite WAL 状态机（`PENDING`/`RETRYING`/`ACKED`/`DEAD_LETTER`），严禁环形淘汰未确认高危告警，低磁盘时自动转故障隔离并写入 JSONL 紧急兜底；后端 `EhsEdgeService` 通过 `TransactionTemplate` 在事务提交后返回 ACK，并记录 `ehs_edge_ingest_dlq` 与全时间链字段；
- **Ed25519 签名 OTA 与每设备认证**：`OtaManifestSigner` / `glihub_cli.py ota-sign` 生成 Ed25519 签名清单，`edge-yolo26/sync/ota_updater.py` 在 `.staging/` 验证签名、SHA256、长度、`version_seq` 防回滚与 ONNX `infer()` 冒烟推理后原子切换，异常自动从 `.rollback/` 恢复；`EdgeSecurityService` 管理 AES-256-GCM 每设备密钥与 HMAC + ±300s + Nonce 防重放。

### 4.4 中台安全、缓存与数据库迁移
- **认证与鉴权**：JWT（`jjwt 0.13.0`）+ Valkey 会话令牌（`TokenService` + `JwtAuthenticationTokenFilter`）保护管理端接口；边缘网关 `/ehs/edge/{register,heartbeat,config/*,alerts/batch,ota/download/*}` 独立采用请求头每设备 HMAC 签名与一次性 Enroll 机制鉴权（`EhsEdgeGatewayController` + `EdgeSecurityService`）。
- **纯 JSON 缓存与跨语言契约统一**：移除 `fastjson2` 后全面标准化为 Spring Boot 4.2 原生 Jackson 3（`tools.jackson.databind` + `JacksonJsonRedisSerializer` + `SafeJsLongSerializer`），三端统一输出 `X-Contract-Version: 3.0` 与结构化错误信封（更多决策见 [`docs/architecture/adr/`](./architecture/adr/README.md)）。
- **虚拟线程与 Flyway 迁移**：`application.yml` 启用 `spring.threads.virtual.enabled: true` 并对 HikariCP、Lettuce 与 AI 舱壁配置显式上限；Flyway（`baseline-on-migrate: true`, `baseline-version: 2`）自动执行 `db/migration/V1~V5`。

---

## 5. 关键技术决策（精简 ADR）

| 决策项 | 当前选型 | 核心考量与权衡 |
| --- | --- | --- |
| **安全评价与 AI 边界** | 确定性公式与 AI 辅助严格分层 | 工业安全评价具有法规与审计刚性，禁止大模型幻觉污染计算数值；AI 仅作辅助与解读，离线自动降级 |
| **AI 能力组织方式** | 7 插件 `manifest.json` + `uv` extras 双解耦 | 兼顾 0 选装低资源启动与按需扩展（CPU INT8 / 本地 Q4 / GPU 全开），避免强绑数 GB 深度学习依赖 |
| **边缘节点架构** | 独立 Python + ONNX Runtime + SQLite WAL | 摆脱中心数据库/缓存/JVM 依赖，可在树莓派/工控机/无独显终端脱离中心长期运行，断网不丢告警 |
| **后端技术栈基线** | OpenJDK 25（`release=21`）+ Spring Boot `4.2.0` + HikariCP + Flyway | 获取虚拟线程与紧凑对象头内存收益，同时保留 JDK 21 字节码兼容；Flyway 取代手工执行 SQL |
| **数据库与向量检索** | 单一 PostgreSQL 18 + `pgvector` | 避免额外部署独立向量数据库，将业务台账、隐患闭环与法规向量统一在一个事务型存储中 |
| **缓存中间件** | Valkey 9（替代 Redis） | 开源协议友好、100% 兼容 Redis 协议，配合 Spring Data Redis + Lettuce 无缝接入 |
| **后端开发默认端口差异** | `application.yml` 默认 `8080`，前端代理/CLI E2E 默认 `8081` | `[待确认：本地开发阶段为避让本机 8080 端口占用引入了 8081 约定，后续是否统一收敛为 8080]` |
| **生产环境 TLS 与多节点扩展** | 当前仅提供单机 Docker Compose 与 Nginx HTTP 反代 | `[待确认：生产环境是否由外部反向代理/Ingress 统一终结 HTTPS/WSS 及承载多副本部署]` |
