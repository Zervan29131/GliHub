# ADR-005: 前端 TypeScript 渐进迁移与五域 CycloneDX 软件供应链治理

- **状态**: Accepted
- **日期**: 2026-12-13（P2-01 & P2-04）

## 背景
原前端全部使用无类型 `.js` 与 `<script setup>`，核心 API 与确定性计算器缺乏编译期类型约束与运行时 Schema 防护；同时多语言仓库缺少全栈统一 SBOM、Action SHA 锁定、例外漏洞台账与阻断模型/密钥误打包的发布门禁。

## 决策
1. **前端 TypeScript 渐进迁移与零妥协规范**：引入 TypeScript 5.8 + `vue-tsc` + ESLint 10 + Prettier + Vitest + Playwright，采用 `allowJs: true` 共存策略，优先迁移 API 客户端（`request.ts` / `api/ehs/index.ts`）、认证/权限 Store、`ehsCalc.ts` 及 6 个核心业务 Vue 组件至 `<script setup lang="ts">`，对高风险响应应用 Zod v4 运行时校验；禁止通过大规模 `any` 或 `@ts-ignore` 掩盖类型问题。
2. **五域 CycloneDX 1.5 SBOM 与门禁脚本**：通过 `scripts/supply_chain_guard.py` 生成 Java Maven（`cyclonedx-maven-plugin`）、npm `package-lock.json`、`ai-service/uv.lock`、`edge-yolo26/uv.lock` 及容器/模型清单 5 份 `.cdx.json`，并在 `--verify` 中强制检查锁文件、模型 SHA-256、密钥/本机绝对路径卫生、GitHub Actions 全量 40 位 Commit SHA 固定与不过期例外台账（`security/vulnerability-exceptions.json` + `.trivyignore.yaml`）。
3. **人工门禁受控发布**：`release.yml` 仅通过 `workflow_dispatch` 触发，默认不自动公开 Release；`glihub_cli.py release-bundle` 自动生成 `SHA256SUMS` 并硬性阻断受限 `.onnx`/`.pt`/`.gguf` 权重及 `.env`/`.pem`/`.key` 私钥打入公开归档。

## 影响
- 正面：可审计、可复现的多语言 CI/CD；避免 AGPL/商业权重或个人本机信息误发布。
- 约束：新增或升级存在暂缓漏洞的依赖时，必须在 `vulnerability-exceptions.json` 登记负责人、缓解措施与到期日。
