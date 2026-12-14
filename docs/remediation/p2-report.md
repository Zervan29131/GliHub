# GliHub 3.0 P2 架构优化与工程治理报告（p2-report）

- **产品基线**：`3.0.1-dev`（基于 `v3.0.0` + P0/P1 整改成果）
- **整改范围**：`P2-01` 前端渐进式 TypeScript 迁移、`P2-02` 后端 JSON 与跨语言契约统一、`P2-03` JVM 与全系统资源配置优化、`P2-04` GitHub Actions CI/CD 与供应链治理、`P2-05` 技术债务清理/ADR/文档完善与三阶段回归。

---

## 1. 分项实施与关键源码变更

### 1.1 `P2-01` 前端渐进式 TypeScript 迁移
- **工具链与配置**：新增 [`frontend/tsconfig.json`](../../frontend/tsconfig.json)（`allowJs: true` 渐进共存、`strict: true` 针对 `.ts`/TS SFC、`vue-tsc --noEmit`）、[`frontend/src/env.d.ts`](../../frontend/src/env.d.ts)、[`frontend/eslint.config.mjs`](../../frontend/eslint.config.mjs)（ESLint 10 + `typescript-eslint` + `eslint-plugin-vue` + `vue-eslint-parser`）、[`frontend/.prettierrc.json`](../../frontend/.prettierrc.json)、[`frontend/vitest.config.ts`](../../frontend/vitest.config.ts) 与 [`frontend/playwright.config.ts`](../../frontend/playwright.config.ts)。
- **依赖安全更新**：升级 `zod ^4.6.7`、`vitest ^5.1.2`、`eslint ^10.17.0`、`jsdom ^31.0.0`、`typescript ~5.8.3`、`vue-tsc ^2.2.10`、`@playwright/test`；`npm audit --omit=dev` 仅余 1 项受控 moderate（`echarts <6.1.0`）。
- **OpenAPI 类型生成与 Zod 运行时校验**：
  - 导出后端实时 OpenAPI 3.1 规范至 [`docs/contracts/openapi-v3.json`](../contracts/openapi-v3.json)（5,976 行），编写 [`scripts/generate_openapi_types.py`](../../scripts/generate_openapi_types.py) 自动生成 [`frontend/src/types/openapi.generated.ts`](../../frontend/src/types/openapi.generated.ts)（1,559 行，支持 `--check` 防漂移）。
  - 新增 [`frontend/src/types/api.ts`](../../frontend/src/types/api.ts)、[`frontend/src/types/ehs.ts`](../../frontend/src/types/ehs.ts)、[`frontend/src/schemas/ehsSchemas.ts`](../../frontend/src/schemas/ehsSchemas.ts)（Zod v4 Schema + `protectLargeIntegersInJson` 超 53-bit `Long` 预保护）与 [`frontend/src/utils/ehsCalc.ts`](../../frontend/src/utils/ehsCalc.ts)（无删改提取四大确定性评价计算函数）。
- **核心模块与组件迁移**：将 `utils/{auth,errorCode,request}`、`api/{login,ehs/index}`、`store/{index,modules/user}` 迁移为 `.ts` 并删除原 `.js` 文件；将 6 个核心业务 Vue 页面（`views/system/evaluate/index.vue`、`views/ehs/vision/workbench.vue`、`views/ehs/edge/index.vue`、`views/ehs/kb/index.vue`、`views/ehs/plugins/index.vue`、`components/EhsAiCopilot/index.vue`）迁移至 `<script setup lang="ts">`（0 `any` / 0 `@ts-ignore`），并补充 Vitest 单元测试与 Playwright 端到端测试。

### 1.2 `P2-02` 后端 JSON 序列化与跨语言契约统一
- **移除 `fastjson2`**：从 [`backend/pom.xml`](../../backend/pom.xml) 删除 `com.alibaba.fastjson2`（2.0.66），删除自建 `FastJson2JsonRedisSerializer.java`；`backend/` 生产源码与 `pom.xml` 中 `fastjson` 出现次数清零，消除了 JDK 25 `sun.misc.Unsafe::arrayBaseOffset` 弃用告警。
- **Jackson 3 单一体系与大整数/精度/防多态约束**：
  - 基于 Spring Boot 4.2 原生 Jackson 3（`tools.jackson.databind:3.1.8`）新增 `SafeJsLongSerializer`（超 JS `Number.MAX_SAFE_INTEGER` `9007199254740991` 序列化为字符串）、`JacksonContractConfig`、`JacksonJsonRedisSerializer`（零 `@class` 多态默认类型实例化）、`JsonUtils`、`JsonMap` 与 `JsonList`。
  - 统一升级 20 余个业务、安全与缓存类（`RedisConfig`、`RedisCache` 增加格式不兼容旧缓存安全受控失效日志、`LoginUser`、`TokenService`、`EhsClosedLoopService`、`EhsEdgeService`、`AiServiceClient`、`OtaManifestSigner`、`EhsAuditService` 等）及 3 个存量集成测试。
- **跨服务契约头与错误信封**：`TraceIdFilter`、`GlobalExceptionHandler` 与 Python `ai-service/main.py`、`edge-yolo26/web/app.py` 均统一返回 `X-Contract-Version: 3.0` 与结构化异常信封（`code`, `msg`, `traceId` / Python 兼容 `detail`）。
- **版本追溯元数据**：在 `backend/pom.xml` 开启 `spring-boot-maven-plugin` `build-info` 目标（生成 `META-INF/build-info.properties`）并新增 `<profile><id>sbom</id>`（`cyclonedx-maven-plugin:2.9.1`）。

### 1.3 `P2-03` JVM 与全系统资源优化
- 基于 `scripts/benchmark_system.py` 对 `zgc_compact`、`g1gc_compact` 与 `g1gc_nocompact` 进行同机压测对比：
  - 将 `backend/Dockerfile` 默认 `JVM_GC_OPTS` 由 ZGC 调整为 `-XX:+UseG1GC -XX:MaxGCPauseMillis=50` 并保留 `-XX:+UseContainerSupport`、`-XX:+IgnoreUnrecognizedVMOptions -XX:+UseCompactObjectHeaders`、`InitialRAMPercentage=25.0` / `MaxRAMPercentage=65.0` / `MaxDirectMemorySize=128m`。
  - 参数化 HikariCP（默认 `max=15`）、Lettuce（`max-active=12`、`max-wait=3000ms` 替代无限 `-1ms`）、Tomcat 线程池及 `AiCallResilienceGuard` 双舱壁，防止虚拟线程无限放大数据库与 AI 并发。
  - 在 `ai-service` 与 `edge-yolo26` 强制应用 `ORT_INTRA_THREADS`、`ORT_INTER_THREADS` 与 `cv2.setNumThreads(OPENCV_NUM_THREADS)` 并于 `/health` 透出，防止多路视频与多模型同时运行时 CPU 过订阅。
  - 新增 [`deploy/profiles/{lite,standard,performance}.env`](../../deploy/profiles/standard.env) 与 CLI 子命令 `glihub_cli.py resource-profile`，在单一 `docker-compose.yml` 下完成三档切换（详细实测数据见 [`performance-tuning.md`](../operations/performance-tuning.md)）。

### 1.4 `P2-04` GitHub Actions CI/CD、软件供应链与受控发布
- **CI/CD 工作流**（所有第三方 Action 均固定完整 40 位 Commit SHA）：
  - [`.github/workflows/ci.yml`](../../.github/workflows/ci.yml)：路径变更过滤 + `supply_chain_guard.py --verify` + Compose 配置核验 + **JDK 21 & 25 双矩阵**（含 PostgreSQL 18 + Valkey 9 容器）+ Node 22 前端检查 + Python `uv` AI/Edge 测试。
  - [`.github/workflows/security-supply-chain.yml`](../../.github/workflows/security-supply-chain.yml)：五域 CycloneDX 1.5 SBOM 生成、`npm audit --omit=dev --audit-level=high` 与 Trivy SARIF 扫描（配合 `.trivyignore.yaml`）。
  - [`.github/workflows/release.yml`](../../.github/workflows/release.yml)：仅限 `workflow_dispatch` 人工触发，默认不自动公开正式 Release，支持 Provenance Attestation 与可选 Cosign 签名。
- **供应链工具链与例外台账**：
  - 新增 [`scripts/supply_chain_guard.py`](../../scripts/supply_chain_guard.py) 与 CLI 子命令 `sbom` / `release-bundle`：生成 5 份 CycloneDX 1.5 SBOM（Backend 149 组件 / Frontend 528 / AI 116 / Edge 87 / Container+Model 16）并输出标准 `SHA256SUMS`，硬性阻断 `.onnx`/`.pt`/`.gguf` 权重及 `.pem`/`.key`/`.env` 私钥误打包。
  - 建立 [`security/vulnerability-exceptions.json`](../../security/vulnerability-exceptions.json) 与 [`.trivyignore.yaml`](../../.trivyignore.yaml) 记录 4 项无法跨主版本强升的 moderate 漏洞（含负责人、缓解手段与 `2027-03-31` 到期复核日）。

### 1.5 `P2-05` 技术债务清理与文档工程
- **删除确认废弃/冗余的 10 个 Java 文件**：`PropertyPreExcludeFilter.java`、`Md5Utils.java`、`Base64.java`、`TreeEntity.java`、`BusinessStatus.java`、`GlobalException.java`、`Arith.java`、`ExceptionUtil.java`、`BeanUtils.java`、`FastJson2JsonRedisSerializer.java`。
- **历史 SQL 归档标注**：为 `sql/glihub.sql`、`sql/glihub_v2_upgrade.sql`、`sql/glihub_v3_upgrade.sql` 顶部补充 `[历史归档/已过时 — HISTORICAL ARCHIVE]` 提示，明确 Flyway `V1~V5` 为唯一权威 Schema。
- **ADR 与文档同步**：新增 5 篇 ADR（[`docs/architecture/adr/`](../architecture/adr/README.md)）、[`performance-tuning.md`](../operations/performance-tuning.md)、更新 [`release-process.md`](../release-process.md)、[`CHANGELOG.md`](../../CHANGELOG.md)、[`AGENTS.md`](../../AGENTS.md)、[`README.md`](../../README.md) 及 4 份核心技术文档，并输出 P2 与三阶段终期报告。

---

## 2. 数据库、API 兼容性与回滚方案

1. **数据库向后兼容**：P2 未修改 `V1__*.sql` ~ `V5__*.sql` 迁移结构；历史只读参考脚本仅新增顶部注释，不改动任何 DDL。
2. **Valkey 缓存与契约兼容**：`RedisCache.getCacheObject` 对历史 `fastjson2` 格式无法反序列化的数据执行**单 Key 受控失效并记录 WARN**，允许业务无缝重签/重建缓存，无需粗暴 `FLUSHDB` 清空生产会话；`X-Contract-Version: 3.0` 与 `SafeJsLongSerializer` 仅针对超过 53-bit 的大整数输出字符串，常规 ID 与四大评价 `BigDecimal` 数值保持精确一致。
3. **回滚方案**：
   - 如需在高并发服务器切回 ZGC：执行 `python3 scripts/glihub_cli.py resource-profile --tier performance --apply` 或设置 `JVM_GC_OPTS=-XX:+UseZGC`。
   - 如需回滚代码级重构：基于 Git 分支回退 P2 提交即可，数据库 `V1~V5` 与既有 `./data/` 卷无需结构降级。
