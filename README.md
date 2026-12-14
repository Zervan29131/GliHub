# GliHub 3.0 — 端云协同、插件化选装、低算力友好的 AI 工业安全风控与应急决策平台

**GliHub 3.0** 面向石油化工、危化品储运及制造企业，在保留四大确定性安全评价算法的基础上，进一步融合模块化人工智能、低精度量化推理、边缘自治计算与跨平台部署能力，构建新一代智能 EHS（环境、健康与安全）管理底座。

平台完整保留以下四大安全评价方法：

1. **Dow F&EI**：道氏火灾爆炸指数法。
2. **LEC**：作业条件危险性分析法。
3. **TNT**：TNT 当量事故后果模拟法。
4. **SCL**：安全检查表法。

GliHub 3.0 的核心架构定位为：

**7 大开源 AI 插件按需选装 + 面向无独显设备的低精度量化推理 + 独立 YOLO26 边缘自治节点 + 三大操作系统统一目录迁移。**

AI 模块作为辅助分析与决策支持能力，不替代确定性安全评价算法及专业人员的最终安全判断。

---

## 一、核心能力与架构特性

### 1.1 七大开源 AI 插件模块化选装

GliHub 3.0 采用安装级与运行级双解耦架构。

各 AI 插件通过 `ai-service/plugins/` 下的 `manifest.json` 描述模块信息，并通过 `uv sync --extra <mod>` 实现按需安装与依赖管理。

即使不安装任何 AI 插件，核心安全评价、台账管理及 RBAC 权限管理功能仍可独立运行。

#### AI 插件矩阵

| 插件 | 模型或技术方案 | 核心用途 |
|---|---|---|
| `mod-yolov5` | YOLOv5 / 静态 INT8 | 兼容存量 `best.pt` 自训练模型 |
| `mod-yolo26` | YOLO26 / INT8 | 无 NMS 实时视觉检测与多任务分析 |
| `mod-rfdetr` | RF-DETR / GPU FP16 | 高精度目标检测 |
| `mod-yoloe` | YOLOE | 开放词汇与零样本隐患排查 |
| `mod-vlm` | Qwen3-VL / InternVL3 / GGUF Q4_K_M | 多模态场景理解与误报复核 |
| `mod-llm-rag` | DeepSeek / Qwen / pgvector | 法规检索、依据溯源与辅助报告生成 |
| `mod-ocr` | DeepSeek-OCR 2 / PP-OCR | 法规文档、作业票证及图文信息解析 |

各插件可根据业务需求、硬件条件及模型兼容性独立选装，避免非必要依赖与资源占用。

### 1.2 低算力设备适配与低精度量化推理

平台提供三种主要推理配置：

| 运行配置 | 技术路线 | 适用场景 |
|---|---|---|
| `cpu-int8` | CPU INT8 量化推理 | 无独显笔记本、轻量云主机、工控机 |
| `local-q4` | GGUF Q4_K_M 量化推理 | 本地离线大语言模型及多模态分析 |
| `gpu-pro` | GPU FP16 等加速推理 | 高精度、高吞吐量 AI 分析 |

内置硬件加速环境自动探测机制，根据模型与运行环境的兼容性选择适用的计算后端：

```text
CUDA
  ↓
Apple Silicon
  ↓
DirectML
  ↓
OpenVINO
  ↓
ARM64 / AVX2 CPU INT8
```

同时支持 CPU 线程自适应限制、静止画面动态降帧及低资源占用运行策略。

面向 8 GB 内存无独显笔记本及 2 核 4 GB 轻量云主机等低算力环境，平台以 `cpu-int8` 作为主要部署方案。

#### 参考性能指标

| 指标 | 参考值 |
|---|---:|
| 单帧无 NMS 视觉推理耗时 | 约 26 ms |
| 理论单路推理帧率 | 37+ FPS |
| 边缘节点常驻内存 | 约 306 MB |

上述指标为参考性能数据，实际表现取决于处理器型号、模型规模、输入分辨率、量化方式及运行环境，具体以对应测试报告为准。

### 1.3 独立 YOLO26 边缘自治节点

`edge-yolo26/` 为完全独立的 Ultralytics YOLO26 边缘计算节点，可脱离中心平台单独部署运行。

节点无需依赖 PostgreSQL、Valkey 或 Spring Boot 等中心服务，即可完成本地视觉推理、事件记录及断网缓存。

#### 核心能力

| 功能 | 技术实现 |
|---|---|
| 目标检测 | `detect` |
| 姿态估计 | `pose` |
| 实例分割 | `seg` |
| 旋转边界框检测 | `obb` |
| 断网缓存与联网续传 | SQLite WAL 环形缓存机制 |
| 区域入侵检测 | 多边形电子围栏（Polygon ROI） |
| 模型热更新 | OTA 更新与 Ed25519 签名 + SHA-256 校验 |
| 本地可视化调试 | `:8091` 微型 Web 调试台 |

边缘节点适用于树莓派 5、RK3588、工业计算机及普通个人计算机等设备，具体推理性能取决于硬件与模型适配情况。

### 1.4 现代化技术栈与跨平台部署

平台支持 macOS、Windows 与 Linux，通过统一目录结构、依赖管理、容器化编排及备份恢复机制，实现跨平台部署与迁移。

| 架构层 | 技术栈 |
|---|---|
| 后端中台 | OpenJDK 25 LTS、Spring Boot 4.2.0、Jackson 3 |
| 数据库连接池 | HikariCP |
| 数据库版本迁移 | Flyway（V1–V5） |
| API 规范 | OpenAPI 3.1（`X-Contract-Version: 3.0`） |
| 前端工作台 | Node.js 22+ / 24 LTS、Vue 3.5、TypeScript 5.8、Vite 6.4、Zod 4 |
| 前端组件与状态管理 | Element Plus、Pinia |
| 关系型数据库 | PostgreSQL 18 |
| 向量检索 | pgvector |
| 缓存服务 | Valkey 9.x |
| AI 服务 | Python 3.12+、FastAPI、uv |
| 容器编排 | Docker Compose |
| 边缘本地存储 | SQLite WAL |

后端采用紧凑对象头（`-XX:+UseCompactObjectHeaders`）、默认实测优选 `G1GC`（可在 `performance` 档位切换 `ZGC`）及虚拟线程技术，并保留 JDK 21 LTS 字节码兼容性（`release=21`）。

Valkey 采用纯 JSON 序列化方案，避免依赖 AutoType 自动类型解析机制。

模型权重、校准样本、上传文件、边缘抓拍及持久化数据统一归集至 `./data/`，降低跨设备部署与数据迁移的复杂度。

---

## 二、仓库目录结构

```text
GliHub/
├── backend/                 # Java 后端中台
│                            # 安全评价引擎、边缘接入网关、Flyway V1–V4
├── frontend/                # Vue 前端工作台
│                            # 态势指挥舱、ROI 框选、插件管理、动态评价
├── ai-service/              # FastAPI 模块化 AI 中心服务
│                            # Precision Manager、七大可选 AI 插件
├── edge-yolo26/             # 独立 YOLO26 边缘自治节点
│                            # INT8 推理、SQLite 缓存、Web 调试台
├── scripts/
│   └── glihub_cli.py        # 跨平台统一管理 CLI（Python 标准库）
├── sql/                     # PostgreSQL 初始化与增量归档脚本
├── data/                    # 统一持久化数据目录
│   ├── models/              # 模型权重
│   ├── calib_samples/       # 量化校准样本
│   ├── uploads/             # 用户上传文件
│   ├── edge_snaps/          # 边缘事件抓拍
│   └── backups/             # 备份与迁移快照
└── docker-compose.yml       # 多 Profile 容器化编排
```

---

## 三、跨平台快速启动

支持 macOS、Windows 与 Linux，提供 Docker Compose 容器化部署和本地源码部署两种方式。

### 3.1 方式 A：Docker Compose 容器化启动（推荐）

初始化环境配置。

macOS / Linux：

```bash
cp .env.example .env
```

Windows PowerShell：

```powershell
Copy-Item .env.example .env
```

根据实际业务需求选择以下运行模式。

#### 模式 A：CPU INT8 端云协同模式

适用于无独显设备，启动核心平台、CPU INT8 AI 服务及独立边缘节点。

```bash
docker compose --profile cpu-int8 --profile edge up -d
```

#### 模式 B：极简零 AI 模式

仅启动确定性安全评价、台账管理及基础业务服务，降低系统资源占用。

```bash
docker compose up -d
```

#### 模式 C：本地离线大模型模式

适用于具有 16 GB 及以上内存的设备，启动本地 Ollama 量化模型服务。

```bash
docker compose --profile local-q4 up -d
```

实际内存需求取决于模型参数规模、上下文长度、量化等级及并发数量。

### 3.2 方式 B：本地源码开发启动

适用于开发调试、模型量化及模块级测试。

以下命令以 macOS / Linux Shell 为例。

#### 步骤 1：环境与硬件加速自检

```bash
python3 scripts/glihub_cli.py check-env
```

#### 步骤 2：按需安装 AI 插件

安装 CPU INT8 配置及边缘节点：

```bash
python3 scripts/glihub_cli.py install --modules cpu-int8 --with-edge
```

验证零 AI 插件运行模式：

```bash
python3 scripts/glihub_cli.py install --modules none
```

#### 步骤 3：模型量化与导出

生成 YOLO26n 及自训练安全帽检测模型的静态 INT8（QDQ）ONNX 权重。

```bash
python3 scripts/glihub_cli.py quantize
```

#### 步骤 4：启动各模块服务

以下服务应在独立终端中分别启动，并确保所需数据库及相关依赖服务已就绪。

**中心 AI 服务**

```bash
cd ai-service
./.venv/bin/python main.py
```

**边缘自治节点**

```bash
cd edge-yolo26
./.venv/bin/python main.py --port 8091
```

**Java 后端中台**

```bash
cd backend
./mvnw spring-boot:run
```

**前端工作台**

```bash
cd frontend
npm install --legacy-peer-deps
npm run dev
```

Windows 环境下，应根据实际安装情况使用 `python`、`.\.venv\Scripts\python.exe` 及 `.\mvnw.cmd` 等对应命令。

#### 默认服务端口

| 服务 | 端口 |
|---|---:|
| 前端工作台 | `5173` |
| Java 后端中台 | `8080 / 8081` |
| 中心 AI 服务 | `8090` |
| 边缘自治节点 | `8091` |

---

## 四、独立边缘节点拆分部署

`edge-yolo26/` 支持脱离完整 GliHub 仓库独立部署，无需在边缘设备上安装中心平台。

### 4.1 生成便携部署包

在开发设备中执行：

```bash
python3 scripts/glihub_cli.py edge-pack
```

生成包含 INT8 模型权重的边缘部署包，参考体积约为 19 MB，实际大小取决于模型及打包内容。

默认输出路径：

```text
data/backups/glihub-edge-yolo26-standalone.tar.gz
```

### 4.2 解压并启动边缘节点

将部署包复制至目标设备，确保 Python、uv 等基础运行环境已就绪。

```bash
tar -xzf glihub-edge-yolo26-standalone.tar.gz
cd edge-yolo26
uv sync
./.venv/bin/python main.py
```

启动后，访问本地 Web 调试台：

[http://127.0.0.1:8091](http://127.0.0.1:8091)

可进行电子围栏绘制、实时视觉推理与边缘节点调试。

当中心平台不可达时，边缘节点通过本地 SQLite 缓存事件；网络恢复后，自动向中心平台续传待同步数据。

---

## 五、跨设备备份迁移与端到端验收

### 5.1 导出迁移快照

将量化模型权重、抓拍图片、持久化文件及数据库快照归集为统一迁移包。

```bash
python3 scripts/glihub_cli.py backup
```

### 5.2 恢复迁移快照

在目标设备中准备兼容的运行环境及项目代码后，执行恢复命令：

```bash
python3 scripts/glihub_cli.py restore data/backups/glihub_v3_snapshot_xxx.tar.gz --confirm-overwrite
# 可选：端到端备份恢复演练
python3 scripts/glihub_cli.py backup-drill
```

支持 macOS、Windows 与 Linux 之间的数据备份与恢复。跨平台迁移时，应重新构建与目标操作系统及处理器架构相关的运行环境和二进制依赖。

### 5.3 端到端自动化验收

执行纯 CPU（`cpu-int8`）端云协同全链路自动化验收：

```bash
python3 scripts/glihub_cli.py e2e
```

### 5.4 默认账户与接口文档

| 项目 | 默认配置 |
|---|---|
| 管理员账号 | `admin` |
| 初始密码 | `admin123` |
| Swagger UI | http://localhost:8080/swagger-ui.html |
| OpenAPI 3.1 | http://localhost:8080/v3/api-docs |
| 边缘调试台 | http://127.0.0.1:8091 |

**安全提示：** 默认账号及密码仅适用于本地开发与初始部署。正式投入生产环境前，应修改默认密码，并配置访问控制、网络隔离及必要的身份认证机制。

---

## 六、仓库信息、版本管理与 Atelier 项目导航

### 6.1 仓库信息

| 项目 | 内容 |
|---|---|
| 项目名称 | GliHub |
| 当前稳定版本 | `v3.0.0` |
| 版本管理平台 | GitHub |
| GitHub 仓库 | [Zervan29131/GliHub](https://github.com/Zervan29131/GliHub) |
| 发布记录 | [GitHub Releases](https://github.com/Zervan29131/GliHub/releases) |

### 6.2 活跃分支

| 分支 | 定位 |
|---|---|
| `main` | 稳定版本与正式发布基线 |
| `dev` | 功能开发与集成联调 |
| `refactor/clean-v2` | 模块精简、架构重构与冗余清理 |

### 6.3 历史版本记录

| 版本 | 状态 | 核心主题 |
|---|---|---|
| `v3.0.0` | Latest | 端云协同、七大插件化选装与低算力工业安全风控平台 |
| `v2.0.0` | 已发布 | 全新架构版：安全评价与安全信息管理系统 |
| `v1.0.1` | 已发布 | 旧版本维护包（Maintenance Release） |

**当前版本发布信息**

| 项目 | 内容 |
|---|---|
| Release Tag | `v3.0.0` |
| Commit | `8c3c1fb` |
| 发布日期 | 2026-11-27 |
| 详细记录 | [RELEASES.md](./RELEASES.md) |

### 6.4 当前 Atelier 阶段定位

GliHub `v3.0.0` 已完成阶段性开发并发布至 GitHub。

下一阶段以架构收敛、工程治理与标准化建设为主，暂不以大规模新增功能为主要目标。

重点工作包括：

1. 明确核心功能与可选模块的业务边界。
2. 精简非必要功能、重复模块及冗余依赖。
3. 降低模块之间的耦合程度。
4. 完善跨平台部署及端到端验收机制。
5. 建立标准化 GitHub Release 与版本记录流程。
6. 在核心架构稳定后，逐步推进新特性迭代。

### 6.5 项目内部导航

| 文档 | 用途 |
|---|---|
| [tasks.md](./tasks.md) | 任务管理与重构看板 |
| [RELEASES.md](./RELEASES.md) | Release 管理与版本记录 |
| [prompts/README.md](./prompts/README.md) | 重构、开发与发版提示词 |
| [logs/iterations.md](./logs/iterations.md) | 开发迭代与验收运行日志 |
| [version-control-sop.md](../../04_Workflows/version-control-sop.md) | 通用版本控制标准操作流程 |

### 6.6 技术文档、合规声明与 P0/P1 整改报告导航

| 文档 | 用途 |
|---|---|
| [`AGENTS.md`](./AGENTS.md) | AI 编程代理协作规范与工程红线 |
| [`docs/architecture.md`](./docs/architecture.md) · [`docs/architecture/data-boundaries.md`](./docs/architecture/data-boundaries.md) | 系统架构设计、渐进式租户隔离与数据库最小权限边界 |
| [`docs/guide.md`](./docs/guide.md) · [`docs/deployment/compatibility-matrix.md`](./docs/deployment/compatibility-matrix.md) | 开发/部署/排错指南与 P1 跨平台依赖锁定及部署档位矩阵 |
| [`docs/operations/observability.md`](./docs/operations/observability.md) · [`docs/operations/performance-tuning.md`](./docs/operations/performance-tuning.md) · [`docs/ai/model-validation.md`](./docs/ai/model-validation.md) | 分层可观测性、JVM/系统资源调优（lite/standard/performance）与 ONNX 模型质量验证框架 |
| [`docs/reference.md`](./docs/reference.md) · [`docs/release-and-status.md`](./docs/release-and-status.md) · [`docs/architecture/adr/`](./docs/architecture/adr/README.md) | 接口/CLI/表结构参考、测试/技术债状态与架构决策记录（ADR） |
| [`THIRD_PARTY_NOTICES.md`](./THIRD_PARTY_NOTICES.md) · [`docs/compliance/`](./docs/compliance/model-license-matrix.md) · [`security/vulnerability-exceptions.json`](./security/vulnerability-exceptions.json) | 第三方许可证声明、AI 模型/数据集授权矩阵与漏洞例外台账 |
| [`docs/remediation/p0-report.md`](./docs/remediation/p0-report.md) · [`p1-report.md`](./docs/remediation/p1-report.md) · [`p2-report.md`](./docs/remediation/p2-report.md) · [`p2-acceptance.md`](./docs/remediation/p2-acceptance.md) · [`final-report.md`](./docs/remediation/final-report.md) | P0/P1/P2 三阶段整改报告、逐项验收矩阵与终期综合交付报告 |

---

**GliHub 3.0**

以确定性安全评价为核心，以模块化 AI 为辅助，以边缘自治为延伸，构建低算力友好、可独立部署、可持续演进的工业安全数字化基础平台。