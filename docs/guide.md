# GliHub 3.0 开发与部署指南

本文档覆盖环境准备、配置与环境变量参考、本地开发与模块扩展、构建与三端部署（Docker / 源码 / 独立边缘打包）以及高频排错。

---

## 1. 环境与依赖要求

### 1.1 工具链基线

| 组件 | 推荐版本 / 要求 | 说明与来源依据 |
| --- | --- | --- |
| **Java / JDK** | OpenJDK 25 LTS（最低兼容 JDK 21 LTS） | `backend/pom.xml` 配置 `java.version=25`、`maven.compiler.release=21`；容器采用 `eclipse-temurin:25-*`；内置 `./mvnw` 无需单独装 Maven |
| **Node.js / npm** | Node.js 24+ LTS（兼容 20+） | `frontend/Dockerfile` 使用 `node:24-alpine`；依赖安装使用 `npm install --legacy-peer-deps` |
| **Python & `uv`** | Python `>=3.11`（推荐 `3.12`）+ `uv` | `ai-service/pyproject.toml` 与 `edge-yolo26/pyproject.toml` 均使用 `uv` 管理虚拟环境与可选插件 extras |
| **数据库与缓存** | PostgreSQL 18（含 `pgvector` 扩展）+ Valkey 9（或兼容 Redis） | 见 `docker-compose.yml`（`pgvector/pgvector:pg18`、`valkey/valkey:9-alpine`） |
| **容器运行时（可选）** | Docker + Docker Compose v2 | 跨平台一键启动与三端迁移推荐方式 |

### 1.2 三端（macOS / Windows / Linux）差异说明
- **macOS（Apple Silicon / Intel）**：可通过 Homebrew 安装 `openjdk@25`、`uv`、`node`；`scripts/glihub_cli.py e2e` 会自动优先探测 `/opt/homebrew/opt/openjdk@25`。
- **Windows**：建议使用 WSL2 运行 Docker Compose；本地源码启动时 Maven Wrapper 使用 `.\mvnw.cmd`，Python 虚拟环境路径为 `.venv\Scripts\python.exe`。
- **Linux（amd64 / arm64）**：Docker 镜像均支持多架构构建；无独显主机默认使用 `cpu-int8` 档位（`onnxruntime` CPU/OpenVINO），`ai-service/Dockerfile` 已预装 `libglib2.0-0`、`libgl1` 与中文字体 `fonts-wqy-zenhei`。

运行环境与硬件自检：
```bash
python3 scripts/glihub_cli.py check-env
```

---

## 2. 配置与环境变量说明

> **安全提示**：下表中的密码、JWT 密钥与 `EDGE_SHARED_TOKEN` 默认值均来自仓库 `.env.example` / `application.yml`，**仅限本地开发联调使用，生产部署前必须全部替换为高强度随机密钥**。

> 跨平台依赖锁定、认证/实验/不支持矩阵及部署档位映射详见 [`docs/deployment/compatibility-matrix.md`](./deployment/compatibility-matrix.md)；JVM/系统资源调优详见 [`docs/operations/performance-tuning.md`](./operations/performance-tuning.md)；分级日志与 Prometheus/Grafana 可观测性配置详见 [`docs/operations/observability.md`](./operations/observability.md)。

### 2.1 根目录 `.env`（Docker Compose 全局编排，模板见 [`.env.example`](../.env.example)）

| 变量名 | 默认值 | 作用说明 |
| --- | --- | --- |
| `DEPLOY_PROFILE` | `cpu-int8` | 部署档位：`core`（0-AI 核心）/ `ai-lite`（兼容 `cpu-int8`）/ `ai-standard` / `local-q4` / `gpu`（兼容 `gpu-pro`）/ `edge` / `observability` |
| `POSTGRES_IMAGE` / `VALKEY_IMAGE` / `OLLAMA_IMAGE` | 见 `.env.example` | 锁定或自定义容器基础镜像版本与仓库摘要 |
| `PROMETHEUS_IMAGE` / `GRAFANA_IMAGE` | `prom/prometheus:v3.2.1` / `grafana/grafana-oss:11.5.2` | 可选 `--profile observability` 监控栈镜像（默认仅绑定 `127.0.0.1`） |
| `AI_ALLOW_EXTERNAL_EGRESS` | `false` | 是否允许 `ai-service` 向外部 LLM/VLM 接口发起请求（默认关闭，开启需配置外部策略） |
| `AI_EXTRAS` | `--extra cpu-int8` | 构建 `ai-service` 镜像时安装的插件 extras，置空 `""` 可构建 0 插件最小镜像 |
| `GLIHUB_DATA_DIR` | `./data` | 统一持久化目录（挂载 PG、Valkey、模型、抓拍、上传件、Ollama） |
| `POSTGRES_DB` / `POSTGRES_USER` / `POSTGRES_PASSWORD` / `POSTGRES_PORT` | `glihub` / `postgres` / `postgres` / `5432` | PostgreSQL 18 连接参数与宿主机映射端口 |
| `VALKEY_PORT` / `REDIS_PASSWORD` | `6379` / 空 | Valkey 9 端口与认证密码 |
| `BACKEND_PORT` / `AI_SERVICE_PORT` / `EDGE_PORT` / `FRONTEND_PORT` | `8080` / `8090` / `8091` / `8088` | 四大服务对外映射端口 |
| `EDGE_MASTER_KEY` / `EDGE_OTA_PUBLIC_KEY` / `EDGE_SHARED_TOKEN` | `glihub.edge*` | 空（`.env.example` 已移除默认共享口令） | 每设备 AES-256-GCM 主密钥、Ed25519 OTA 验签公钥及可选兼容过渡共享口令 |
| `JWT_SECRET` | `glihub-v3-...`（模板示例值） | 中台 JWT HMAC 签名密钥（生产必改，建议 >= 32 字节） |
| `VLM_BASE_URL` / `VLM_API_KEY` / `VLM_MODEL` | `http://host.docker.internal:11434/v1` / 空 / `qwen3-vl:4b` | OpenAI 兼容多模态复核模型配置（不可达时自动降级规则引擎） |
| `LLM_BASE_URL` / `LLM_API_KEY` / `LLM_MODEL` | `http://host.docker.internal:11434/v1` / 空 / `qwen3:8b` | OpenAI 兼容安全大脑/RAG 推理模型配置 |
| `EMBEDDING_BASE_URL` / `EMBEDDING_API_KEY` / `EMBEDDING_MODEL` | 空 / 空 / `Qwen/Qwen3-Embedding-0.6B` | 向量化接口配置（留空使用本地轻量特征回退） |

### 2.2 后端中台配置（`backend/src/main/resources/application.yml`）

| 环境变量 | 配置路径 | 默认值 | 说明 |
| --- | --- | --- | --- |
| `SERVER_PORT` | `server.port` | `8080` | 后端监听端口（本地配合 Vite 默认代理可设为 `8081`） |
| `DB_URL` / `DB_USERNAME` / `DB_PASSWORD` | `spring.datasource.*` | `jdbc:postgresql://localhost:5432/glihub` / `postgres` / `postgres` | PostgreSQL 连接配置 |
| `FLYWAY_ENABLED` | `spring.flyway.enabled` | `true` | 启动自动执行 `V1~V5` 迁移（`baseline-version: 2`） |
| `REDIS_HOST` / `REDIS_PORT` / `REDIS_DB` / `REDIS_PASSWORD` | `spring.data.redis.*` | `localhost` / `6379` / `0` / 空 | Valkey / Redis 连接配置 |
| `AI_SERVICE_URL` / `AI_TIMEOUT_MS` | `glihub.aiServiceUrl` / `glihub.aiTimeoutMs` | `http://127.0.0.1:8090` / `35000` | 中心 AI 服务地址与超时毫秒 |
| `GLIHUB_UPLOAD_PATH` / `GLIHUB_MODELS_DIR` / `GLIHUB_EDGE_SNAPS_DIR` | `glihub.profile` / `modelsDir` / `edgeSnapsDir` | `../data/uploads` / `../data/models` / `../data/edge_snaps` | 持久化文件存储目录 |
| `AI_OUTPUT_DIR` / `SAMPLE_IMAGE_DIR` | `glihub.aiOutputDir` / `sampleImageDir` | `../ai-service/outputs` / `../../yolov5target-main/data/images` | AI 标注图输出目录与测试样本图目录 |
| `EDGE_SHARED_TOKEN` / `EDGE_MASTER_KEY` / `JWT_SECRET` | `glihub.edge*` / `token.secret` | 见模板（生产必设强随机密钥） | 边缘每设备密钥加密主密钥、可选过渡令牌与 JWT 密钥 |
| `COMPLIANCE_MODE` / `RESTRICTED_MODEL_LICENSE_ACK` | `ai-service/config.py` & `edge-yolo26` | `dev` / `false` | 商用严格模式下（`commercial-strict`）默认拦截未确认 AGPL-3.0/`REVIEW_REQUIRED` 模型；`EDGE_COMPLIANCE_MODE` / `EDGE_RESTRICTED_LICENSE_ACK` 同理 |

### 2.3 中心 AI 服务与边缘节点专项配置
- **`ai-service`（模板见 [`ai-service/.env.example`](../ai-service/.env.example)，加载类 `ai-service/config.py`）**：
  - 核心新增项：`DEFAULT_PRECISION`（`int8|fp16|fp32|auto`）、`DEFAULT_DEVICE`（`auto`）、`DEFAULT_IMGSZ`（`640`）、`CPU_THREADS`（`0` 表示自动限制）、`DISABLE_ALL_PLUGINS`（`false`，设为 `true` 验证 0 插件模式）、`YOLOV5_REPO_DIR`（可选存量 YOLOv5 目录）、`OCR_API_BASE_URL` / `OCR_API_KEY` / `OCR_MODEL`（默认 `deepseek-ocr-2`）。
- **`edge-yolo26`（模板见 [`edge-yolo26/config.example.yaml`](../edge-yolo26/config.example.yaml)，加载类 `edge-yolo26/core/config_loader.py`）**：
  - 默认优先读取 `edge-yolo26/config.yaml`，不存在时回退 `config.example.yaml`；支持环境变量覆盖：`EDGE_NODE_CODE`、`EDGE_NODE_NAME`、`EDGE_HOST`、`EDGE_PORT`（默认 `8091`）、`EDGE_CENTER_ENABLED`、`EDGE_CENTER_URL`（默认 `http://127.0.0.1:8081`）、`EDGE_TOKEN`、`EDGE_PRECISION`、`EDGE_PRIMARY_MODEL`、`EDGE_HELMET_MODEL`、`EDGE_IMGSZ`、`EDGE_CPU_THREADS`。
- **`frontend`（`frontend/.env.{development,staging,production}` 与 `frontend/vite.config.js`）**：
  - `VITE_APP_BASE_API`：开发环境 `/dev-api`、预发 `/stage-api`、生产 `/prod-api`；
  - `VITE_PROXY_TARGET`：开发代理目标，默认 `http://localhost:8081`（可在启动前指定 `VITE_PROXY_TARGET=http://localhost:8080` 以对齐后端默认 `8080` 端口）。

---

## 3. 本地开发与模块扩展指南

### 3.1 本地源码四端启动流程

1. **启动基础设施（PostgreSQL 18 + Valkey 9）**：
   ```bash
   cp .env.example .env
   docker compose up -d postgres valkey
   ```
2. **选装 AI 插件并生成静态 INT8 模型（首次）**：
   ```bash
   python3 scripts/glihub_cli.py install --modules cpu-int8 --with-edge
   python3 scripts/glihub_cli.py quantize
   ```
   > 若需验证「0 AI 插件」模式，执行 `python3 scripts/glihub_cli.py install --modules none` 或启动 `ai-service` 时设置 `DISABLE_ALL_PLUGINS=true`。
3. **分别启动四个服务（推荐统一使用 `SERVER_PORT=8081` 对齐前端默认代理与边缘默认配置）**：
   ```bash
   # 终端 1：中心 AI 服务 (:8090)
   cd ai-service && ./.venv/bin/python main.py

   # 终端 2：独立边缘节点 (:8091)
   cd edge-yolo26 && ./.venv/bin/python main.py --port 8091

   # 终端 3：Spring Boot 中台 (:8081；若需默认 8080 则去掉 SERVER_PORT)
   cd backend && SERVER_PORT=8081 ./mvnw spring-boot:run

   # 终端 4：Vue 前端 (:5173)
   cd frontend && npm install --legacy-peer-deps && npm run dev
   ```
4. **访问入口**：
   - 前端开发台：`http://localhost:5173`（默认演示账号 `admin` / `admin123`）
   - OpenAPI 3.1 文档：`http://localhost:8081/swagger-ui.html`（或 `:8080`）
   - 中心 AI 文档：`http://localhost:8090/docs`
   - 边缘本地调试台：`http://127.0.0.1:8091`

### 3.2 常见业务与模块扩展入口

| 扩展场景 | 操作入口与规范 |
| --- | --- |
| **新增 AI 插件（第 8 层等）** | 在 `ai-service/plugins/mod_<name>/` 新建 `manifest.json`（字段契约见 [`docs/reference.md`](./reference.md)）与 `plugin.py`；在 `ai-service/pyproject.toml` 的 `[project.optional-dependencies]` 添加对应 `uv_extra`；在 Flyway 新增迁移向 `ehs_ai_plugin_config` 插入初始记录。 |
| **新增数据库表或字段** | 在 `backend/src/main/resources/db/migration/` 新增 `V5__<desc>.sql`（禁止修改已发布的 `V1~V4`），同步更新 MyBatis Domain / Mapper / XML 与 [`docs/reference.md`](./reference.md)。 |
| **新增前端 EHS 功能页** | 在 `frontend/src/views/ehs/` 新增页面、在 `frontend/src/api/` 封装接口，并通过系统菜单管理或 Flyway 迁移注册 `sys_menu` 路由与权限标识。 |
| **为边缘节点接入摄像头/视频源** | 复制 `edge-yolo26/config.example.yaml` 为 `config.yaml`，在 `channels` 中配置 `stream_source`（支持 `rtsp://`、USB 索引 `"0"`、本地 `.mp4` 或图像目录）与 `task_type`（`detect|pose|seg|obb`）。 |

---

## 4. 构建与部署方式

### 4.1 方式 A：Docker Compose 一键编排（推荐跨平台部署）

```bash
cp .env.example .env
# 修改 .env 中的 POSTGRES_PASSWORD / JWT_SECRET / EDGE_SHARED_TOKEN 等密钥

# 1. 0-AI 纯确定性核心底座（PostgreSQL + Valkey + Backend + Frontend）
docker compose up -d

# 2. 无独显设备推荐（核心 + CPU INT8 中心 AI + 独立边缘节点）
docker compose --profile cpu-int8 --profile edge up -d

# 3. 16GB+ 内存本地全离线大模型（附带 Ollama Q4_K_M 服务）
docker compose --profile local-q4 up -d
```
> **PostgreSQL 18 持久化注意**：`docker-compose.yml` 已配置 `PGDATA=/var/lib/postgresql/18/docker` 并挂载 `${GLIHUB_DATA_DIR:-./data}/pgdata:/var/lib/postgresql`（并已绑定 `${GLIHUB_BIND_ADDR:-127.0.0.1}`），且 Valkey 启用 `--appendfsync everysec`、`edge-yolo26` 挂载独立 `/app/edge_data` 持久卷。
>
> 容器化生产前端默认监听 `http://localhost:8088`，由 `frontend/nginx.conf` 将 `/prod-api/` 反向代理（含安全响应头、WebSocket Upgrade 与 SSE `proxy_buffering off`）至 `http://backend:8080/`；生产 TLS/mTLS 模板见 `frontend/nginx.tls.conf.example`。

### 4.2 方式 B：分模块独立构建

```bash
# 后端可执行 JAR（产物：backend/target/glihub-backend.jar）
cd backend && ./mvnw clean package -DskipTests

# 前端静态产物（产物：frontend/dist/）
cd frontend && npm install --legacy-peer-deps && npm run build:prod
```
> 后端容器运行参数默认采用 G1GC + 紧凑对象头（`JVM_GC_OPTS="-XX:+UseG1GC -XX:MaxGCPauseMillis=50"`、`JAVA_OPTS="-XX:+UseContainerSupport -XX:InitialRAMPercentage=25.0 -XX:MaxRAMPercentage=65.0 -XX:MaxDirectMemorySize=128m -XX:+IgnoreUnrecognizedVMOptions -XX:+UseCompactObjectHeaders -XX:+ExitOnOutOfMemoryError"`）；可通过 `python3 scripts/glihub_cli.py resource-profile --tier lite|standard|performance --apply` 一键切换资源与 GC 档位（详见 [`docs/operations/performance-tuning.md`](./operations/performance-tuning.md)）。

### 4.3 方式 C：独立边缘盒子单目录拆分部署

无需部署中心平台或复制全仓库，详见 [`edge-yolo26/README.md`](../edge-yolo26/README.md)：
```bash
# 开发机打包便携部署包（含 INT8 量化权重）
python3 scripts/glihub_cli.py edge-pack

# 边缘端解压运行（断网自动缓存 SQLite，联网自动续传）
tar -xzf data/backups/glihub-edge-yolo26-standalone.tar.gz
cd edge-yolo26 && uv sync && ./.venv/bin/python main.py
```

### 4.4 单目录跨机迁移（备份与恢复）

```bash
python3 scripts/glihub_cli.py backup
python3 scripts/glihub_cli.py restore data/backups/glihub_v3_snapshot_<timestamp>.tar.gz --confirm-overwrite
# 一致性自动化恢复演练（pg_dump -Fc + SQLite Online Backup + SHA256 清单核验）
python3 scripts/glihub_cli.py backup-drill
```
> 每次备份自动生成 `postgres_dump.fc`、SQLite WAL 热备份及 `backup_manifest.json`（SHA256 校验）；`restore` 默认拦截路径穿越、清单失配与未经 `--confirm-overwrite` 的覆盖。

---

## 5. 常见排错（Troubleshooting）

| 现象 / 报错 | 常见原因 | 排查与解决方式 |
| --- | --- | --- |
| **前端开发台接口全部 500 / ECONNREFUSED** | `backend` 默认启动在 `8080`，而 `frontend/vite.config.js` 默认代理至 `http://localhost:8081` | 启动后端时指定 `SERVER_PORT=8081`，或启动前端时指定 `VITE_PROXY_TARGET=http://localhost:8080` |
| **边缘节点上报告警被拒（401 / 403）** | 边缘端 `EDGE_TOKEN`（`config.yaml` 中 `center.edge_token`）与后端 `EDGE_SHARED_TOKEN` 不一致，或 `center.base_url` 端口不对 | 核对两端 Token 完全一致，并用 `curl -i http://127.0.0.1:8081/ehs/edge/nodes` 验证后端可达性 |
| **后端启动报 `PropertySourcesPlaceholderConfigurer` / `@Value` 缺失** | 自定义外部配置覆盖时遗漏了 `xss.excludes` / `xss.urlPatterns` / `token.*` 等无默认值的配置项 | 保持 `application.yml` 中 `xss.*`、`token.*`、`user.password.*` 键完整存在（相关已知技术债见 [`docs/release-and-status.md`](./release-and-status.md)） |
| **AI 视觉检测提示模型不存在或 `runtimeReady=false`** | 未运行量化导出，`data/models/` 下缺少 `yolo26n.int8.onnx` 或 `yolov5_helmet.int8.onnx` | 执行 `python3 scripts/glihub_cli.py quantize` 导出静态 INT8 模型，或检查 `MODELS_DIR` 挂载路径 |
| **本地未装 Ollama / 未配 VLM API Key 时接口是否报错** | 正常降级行为而非故障 | `mod-vlm` 与 `mod-llm-rag` 会自动切至内置确定性违章定级规则器与标准 Markdown 报告模板，可在 `/api/v1/health` 与返回字段 `generated_by` 确认 |
| **`npm install` 在前端报 peer dependency 冲突** | Vue 3.5 + Element Plus / 插件间 peer 声明差异 | 统一使用 `npm install --legacy-peer-deps`（与 `frontend/Dockerfile` 保持一致） |
| **OpenJDK 25 报不支持 `-XX:+UseCompactObjectHeaders`** | 实际运行的 `JAVA_HOME` 指向旧版 JDK | 加上 `-XX:+IgnoreUnrecognizedVMOptions` 或切换至 OpenJDK 25 LTS |
| **样本检测接口找不到样本图片** | `SAMPLE_IMAGE_DIR` 默认指向仓库外相邻目录 `../../yolov5target-main/data/images` | 在本地设置 `SAMPLE_IMAGE_DIR=./data/calib_samples` 或使用上传接口 `/ehs/vision/detect/upload` |
