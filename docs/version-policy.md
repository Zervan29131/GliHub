# GliHub 版本管理规范

本文档定义 GliHub 项目的版本号格式、升级条件、Git Tag 规范及多模块版本同步原则，确保所有历史与未来版本均可准确追溯、向后兼容。

相关文档与配置：
- 当前开发版本声明：[VERSION](../VERSION)
- 变更日志：[CHANGELOG.md](../CHANGELOG.md)
- 标准发布流程：[release-process.md](./release-process.md)
- 正式发布说明模板：[release-template.md](./release-template.md)
- 自动 Release Notes 配置：[.github/release.yml](../.github/release.yml)

---

## 1. 版本号格式

本项目采用 **Semantic Versioning（语义化版本 2.0.0）** 规范：

```text
MAJOR.MINOR.PATCH
```

- **仓库声明文件与子模块配置**使用纯数字形式（不含 `v` 前缀）：例如 `3.0.0`、`3.0.1-dev`。
- **Git Tag 与 GitHub Release**统一带小写 `v` 前缀：例如 `v3.0.0`、`v3.0.1`。
- **预发布 / 开发版本后缀**：
  - `-dev`：正在 `dev` 分支进行的日常开发基线（例如 `3.0.1-dev`）。
  - `-alpha.N` / `-beta.N` / `-rc.N`：对应 GitHub Pre-release 阶段测试版本（例如 `v3.1.0-rc.1`）。

### 通用演进阶段参考

| 版本阶段 | 阶段含义 |
| :--- | :--- |
| `v0.1.0` | 初始可运行原型版本 |
| `v0.2.0` | 核心业务功能逐步完善 |
| `v0.5.0` | 主要功能模块基本完成 |
| `v0.9.0` | 进入全面集成与稳定性测试（Candidate） |
| `v1.0.0` | 第一个正式稳定生产版本 |
| `v3.x.y`（当前） | GliHub 3.0 端云协同、7 层 AI 插件化与边缘自治演进周期 |

> 注：仓库已保留既有历史 Git Tags（`v1.0.1`、`v2.0.0`、`v3.0.0`），后续所有迭代均以此为基线严格顺延，不得篡改或虚构历史版本。

---

## 2. MAJOR、MINOR、PATCH 升级条件

| 版本位 | 升级条件（结合 GliHub 四端协同场景） | 示例 |
| :--- | :--- | :--- |
| **MAJOR**（主版本号） | 发生不兼容的架构重构或破坏性接口变更：如中台 REST/WebSocket API 协议破坏性修改、数据库结构不向后兼容迁移、边缘节点与中心通信契约重大变更、核心评价引擎输入/输出结构不兼容调整或重大技术栈跨代升级。 | `v2.0.0` → `v3.0.0` |
| **MINOR**（次版本号） | 在**保持向后兼容**的前提下新增功能或能力扩展：如新增 AI 模型选装插件、新增业务管理页面或统计维度、新增 Flyway 增量脚本（仅增表/增列且有默认值）、扩展 Edge-YOLO26 推理任务或 CLI 子命令、性能显著提升但接口兼容。 | `v3.0.0` → `v3.1.0` |
| **PATCH**（修订号） | 在**保持完全兼容**的前提下进行的问题修复与小幅优化：如前端交互/样式兼容性 Bug 修复、后端空指针或并发边界修复、文档与配置修正、安全漏洞补丁、依赖小版本安全升级。 | `v3.0.0` → `v3.0.1` |

---

## 3. 开发版本与正式版本的区别

| 维度 | 开发版本（Development / Pre-release） | 正式版本（Stable Release） |
| :--- | :--- | :--- |
| **典型标识** | `VERSION` 中为 `3.0.1-dev`；或临时预发布 `v3.1.0-rc.1` | `VERSION` 为纯三位 `X.Y.Z`；Git Tag 为 `vX.Y.Z` |
| **所在分支** | 主要位于 `dev` 或特性分支 | 经过验证并合入 `main` 分支的目标 Commit |
| **变更日志位置** | 持续记录在 `CHANGELOG.md` 的 `## [Unreleased]` 区块 | 从 `[Unreleased]` 归档至 `## [vX.Y.Z] - YYYY-MM-DD` |
| **Tag 与 Release 状态** | `-dev` 开发态禁止创建正式 Tag；`-rc.N` 在 GitHub 必须勾选 `Pre-release` | 必须创建 Annotated Git Tag，并在 GitHub 发布正式 Release |
| **禁止事项** | 严禁将未发布版本或 `-dev` 版本标记为 `Latest` / `Stable` | 严禁在存在已知阻断级 Defect 时直接标记为 `Latest` |

---

## 4. Git Tag 命名与维护规范

1. **命名格式**：统一使用 `vMAJOR.MINOR.PATCH`（或预发布 `vMAJOR.MINOR.PATCH-rc.N`），全部小写 `v`，不允许使用无 `v` 前缀或 `release-` 等非标准命名。
2. **强制使用 Annotated Tag（附注标签）**：
   ```bash
   git tag -a v3.0.1 -m "Release v3.0.1"
   ```
   附注标签会记录打标人、时间戳与发布附注，便于长期审计追溯。（注：历史标签 `v1.0.1`、`v2.0.0`、`v3.0.0` 为早期创建的 Lightweight Tag，按不可变原则原样保留，从下一正式版本起统一严格执行 Annotated Tag。）
3. **不可变原则**：已推送到 `origin` 或已关联 GitHub Release 的 Git Tag **严禁删除、强推覆盖或重新指向其他 Commit**；若发现发布后严重缺陷，必须发布新的 PATCH 版本（如 `v3.0.2`）修复。

---

## 5. 版本号变更与多模块同步原则

GliHub 包含多端工程与服务，正式发布时必须先完成全量核对并保持版本号一致（日常 `-dev` 开发阶段仅更新根目录 `VERSION`，不频繁改动子模块构建配置，待正式发版封版时统一同步）：

| 序号 | 文件路径 | 字段 / 格式 | 作用范围 |
| :---: | :--- | :--- | :--- |
| 1 | [VERSION](../VERSION) | 单行纯文本（如 `3.0.1` / `3.0.1-dev`） | 仓库单一开发版本权威声明 |
| 2 | `backend/pom.xml` | `<version>` 与 `<glihub.version>` | Spring Boot 4.2 中台构建产物件与运行时元数据 |
| 3 | `backend/src/main/resources/application.yml` | `glihub.version` | 后端启动欢迎页及接口版本字段 |
| 4 | `frontend/package.json` | `"version"` | Vue 3.5 + Vite 前端包版本声明 |
| 5 | `ai-service/pyproject.toml` | `[project].version` | FastAPI 模块化 AI 中心服务包版本 |
| 6 | `ai-service/main.py` | `FastAPI(..., version=...)` | OpenAPI `/docs` 展示版本号 |
| 7 | `edge-yolo26/pyproject.toml` | `[project].version` | 独立 YOLO26 边缘计算节点包版本 |

**变更原则**：
- 任意子模块发生需要独立发版的变更时，项目整体版本号按影响最大的变更级别（`MAJOR` > `MINOR` > `PATCH`）统一递增，不单独拆分子版本号。
- 每次正式发版归档时，`VERSION`、`README.md`、`CHANGELOG.md`、Git Tag 与上述子模块版本声明必须保持一致。

---

## 6. 版本兼容性原则

1. **确定性安全评价计算兼容**：同一 `MAJOR` 主版本（`3.x.y`）内，Dow F&EI（道氏火灾爆炸指数法）、LEC（作业条件危险性分析法）、TNT（爆炸当量事故后果模拟法）与 SCL（安全检查表法）核心数学公式计算口径与结果字段保持 100% 向后兼容。
2. **数据库平滑升级**：Flyway 迁移脚本（`backend/src/main/resources/db/migration/V*.sql`）严格遵循**只增不改**原则，任何既有已发布的迁移脚本不得就地修改，确保低版本实例可直接无损升级。
3. **端云协同与数据目录兼容**：`edge-yolo26/` 与后端中台 `/ehs/edge/*` 接口在同一主版本内保持向后兼容；统一持久化目录 `./data/` 必须支持跨版本与跨平台（macOS / Windows / Linux）平滑拷贝与备份恢复。
4. **0 选装兼容保证**：无论未来新增何种 AI 插件（`ai-service/plugins/mod_*/`），核心平台在 0 插件启用状态下必须维持正常启动与完整确定性业务能力。
