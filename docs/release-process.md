# GliHub 标准 Release 发布流程（SOP）

本文档为 GliHub 项目正式版本的标准作业程序（Standard Operating Procedure），确保后续任意维护者均可独立、安全、可追溯地完成版本归档、Git Tag 标记与 GitHub Release 发布。

规范参考：
- 版本号判定标准：[version-policy.md](./version-policy.md)
- Release 正文格式模板：[release-template.md](./release-template.md)
- 变更日志：[CHANGELOG.md](../CHANGELOG.md)
- 自动分类规则：[.github/release.yml](../.github/release.yml)

---

## 1. 开发阶段

1. 在 `dev` 分支（或由 `dev` 切出的特性/修复分支）开展功能开发或缺陷修复。
2. 在提交有意义的 Git Commit 时保持提交信息清晰（建议采用 `feat:`、`fix:`、`docs:`、`refactor:`、`chore:` 前缀）。
3. 每次有效变更合入 `dev` 前后，同步将变更条目按分类写入 [CHANGELOG.md](../CHANGELOG.md) 顶部的 `## [Unreleased]` 区块：
   - `Added` / `Changed` / `Fixed` / `Removed` / `Security` / `Known Issues`
   - 仅记录已实际实现并经过验证的内容，禁止提前写入未完成的计划功能或虚构记录。
4. 确认根目录 [VERSION](../VERSION) 为当前周期的 `-dev` 开发版本号（例如 `3.0.1-dev`），相关流程详见 [release-and-status.md](./release-and-status.md) · [p2-report.md](./remediation/p2-report.md) · [ADR-005](./architecture/adr/ADR-005-progressive-typescript-and-supply-chain.md)。

---

## 2. 发布前检查（Pre-release Checklist）

在准备封版发布前，依次完成以下检查：

1. **检查 Git 工作区与分支状态**：
   ```bash
   git status -sb
   git fetch origin
   git log --oneline -n 10
   ```
   确认工作区无未提交的临时改动或调试文件，分支基于最新 `dev` / `main`。
2. **检查项目构建与测试结果**：
   - 前端检查、单元测试与构建：
     ```bash
     cd frontend && npm run typecheck && npm run lint && npm run test:unit && npm run build:prod
     ```
   - 后端单元测试与打包（JDK 25 & JDK 21 兼容，且产出 `META-INF/build-info.properties`）：
     ```bash
     cd backend && ./mvnw -B test -Dtest=DeterministicSafetyEngineGoldenTest,BackendDependencyInjectionTest,OfficeUploadSecurityTest,EdgeSecurityAndReliabilityTest,P1ProductionEngineeringTest,ContractAndJsonUnificationTest && ./mvnw -B clean package -DskipTests
     ```
   - 五域 CycloneDX 1.5 SBOM 与供应链安全校验：
     ```bash
     python3 scripts/glihub_cli.py sbom --verify
     ```
   - 受控发布产物包生成与 SHA-256 校验（自动阻断 `.onnx`/`.pt`/`.gguf` 权重与 `.env`/`.pem`/`.key` 密钥）：
     ```bash
     python3 scripts/glihub_cli.py release-bundle
     (cd data/releases/glihub-$(tr -d '[:space:]' < VERSION) && shasum -a 256 -c SHA256SUMS)
     ```
   - 端云全链路自动化验收（如环境已启动后端、AI 与边缘服务）：
     ```bash
     python3 scripts/glihub_cli.py e2e
     ```
3. **检查 `CHANGELOG.md` 与 `VERSION`**：确认 `[Unreleased]` 已覆盖本次全部待发布变更，无遗漏或重复条目。
4. **确认发布版本号**：根据本周期实际变更性质确认拟发布版本（见第 3 步）。
5. **确认是否存在未解决的重大问题**：排查是否存在阻断启动、数据损坏或安全漏洞类 P0/P1 问题；若存在已知非阻断性问题，必须在 `Known Issues` 中如实声明。

---

## 3. 版本号确定

对照 [version-policy.md](./version-policy.md) 与 [CHANGELOG.md](../CHANGELOG.md) 中 `[Unreleased]` 的全部条目，确定本次正式版本号：

- 仅包含 Bug 修复、文档修正或小幅优化 → 升级 **PATCH**（例如 `3.0.1-dev` → `v3.0.1`）。
- 包含向后兼容的新增功能、新插件或非破坏性能力扩展 → 升级 **MINOR**（例如 `3.0.1-dev` → `v3.1.0`）。
- 包含破坏性接口/架构不兼容变更 → 升级 **MAJOR**（例如 `v4.0.0`）。
- 若为重大功能正式版前的稳定化验证 → 可采用预发布号（例如 `v3.1.0-rc.1`），并在后续 GitHub Release 中勾选 **Pre-release**。

---

## 4. 版本归档与合入主分支

确定目标版本号 `X.Y.Z` 后，在发布准备分支或 `dev` 上执行版本归档：

1. **归档 `CHANGELOG.md`**：
   - 将 `## [Unreleased]` 下的有效变更归档至新的正式版本区块 `## [vX.Y.Z] - YYYY-MM-DD`（填入真实发布日期）。
   - 重新保留一个空的 `## [Unreleased]`（内含标准六分类，可标注 `- 暂无。`）。
   - 更新文件底部的 Compare 对比链接（例如新增 `[vX.Y.Z]: https://github.com/Zervan29131/GliHub/compare/v3.0.0...vX.Y.Z` 并将 `[Unreleased]` 起点指向 `vX.Y.Z`）。
2. **更新版本号文件与多模块版本同步**：
   - 将根目录 [VERSION](../VERSION) 更新为正式版本号 `X.Y.Z`（去掉 `-dev`）。
   - 按 [version-policy.md](./version-policy.md) 第 5 节清单，同步更新以下 6 处子模块版本号为 `X.Y.Z`：
     - `backend/pom.xml`
     - `backend/src/main/resources/application.yml`
     - `frontend/package.json`
     - `ai-service/pyproject.toml`
     - `ai-service/main.py`
     - `edge-yolo26/pyproject.toml`
3. **更新 `README.md`**：
   - 更新 [README.md](../README.md) 中的「当前开发版本」与「最新正式发布版本」（仅在即将发布对应 Tag 后生效，预发布版不得标注为 Latest/Stable）。
4. **提交发布准备 Commit 并合入 `main`**：
   ```bash
   git add VERSION CHANGELOG.md README.md backend/ frontend/ ai-service/ edge-yolo26/
   git commit -m "chore(release): prepare vX.Y.Z"
   ```
   将已验证的 `dev` 分支通过 Pull Request（推荐）或规范合并至 `main` 分支，再切回本地 `main` 拉取最新代码：
   ```bash
   git checkout main
   git pull origin main
   ```

---

## 5. 创建 Git Tag

在确认 `main` 分支 `HEAD` 已指向目标发布 Commit 后，创建 **Annotated Git Tag**（严禁对未测试或尚未归档的 Commit 打正式 Tag）：

```bash
# 1. 创建带附注的正式版本 Tag（格式严格为 vMAJOR.MINOR.PATCH）
git tag -a vX.Y.Z -m "Release vX.Y.Z"
```

### 检查 Tag 是否正确指向目标 Commit

在推送前必须执行以下本地核验：

```bash
# 查看 Tag 类型（应为 tag 对象而非轻量引用）、附注信息与指向的 Commit 详情
git show vX.Y.Z --stat

# 精确对比 Tag 指向的 Commit SHA 与 main 分支 HEAD 是否完全一致
git rev-parse vX.Y.Z^{commit}
git rev-parse main

# 查看分支图与装饰引用确认位置无误
git log -1 --oneline --decorate main
```

确认无误后再执行推送（推送前须确保已获得团队/仓库管理员确认）：

```bash
git push origin main
git push origin vX.Y.Z
```

---

## 6. 创建 GitHub Release

Tag 推送至远程仓库后，在 GitHub 网页端完成正式 Release 发布：

1. **进入 GitHub 仓库**：打开 `https://github.com/Zervan29131/GliHub`。
2. **打开 Releases**：点击右侧栏或顶部导航中的 **Releases**（`https://github.com/Zervan29131/GliHub/releases`）。
3. **创建新 Release**：点击右上角 **Draft a new release** 按钮。
4. **选择对应 Git Tag**：在 **Choose a tag** 下拉框中精准选择刚刚推送的 `vX.Y.Z`（确认 Target 指向对应 Commit）。
5. **填写 Release Title**：统一格式为 `Release vX.Y.Z`（例如 `Release v3.0.1`）。
6. **填写版本说明**：
   - 严格按照 [release-template.md](./release-template.md) 组织正文（包含 `发布日期`、`Overview`、`Added`、`Changed`、`Fixed`、`Removed`、`Known Issues`、`Compatibility`、`Assets`、`Notes`，无对应变更的分类可省略）。
   - 可点击页面上的 **Generate release notes** 按钮辅助抓取 `.github/release.yml` 自动生成的 PR 分类清单作为校验或补充。
   - *标签说明*：当前 [.github/release.yml](../.github/release.yml) 仅启用了 GitHub 默认官方标签（`enhancement`、`bug`、`documentation` 与通配兜底 `*`）。如需后续扩展自定义分类，可在仓库 GitHub Issues Labels 创建对应标签（如 `security`、`dependencies`）后，在 `.github/release.yml` 的 `categories` 下追加对应 `title` + `labels` 块即可。
7. **检查并上传受控 Release 资产（Assets）**：
   - 可通过人工触发工作流 `.github/workflows/release.yml`（`workflow_dispatch`，默认 `publish_draft_release=false` 仅生成并校验工作流产物）或在本地运行 `python3 scripts/glihub_cli.py release-bundle` 生成标准化发布目录：
     - `glihub-backend.jar`、`glihub-frontend-dist.tar.gz`、`glihub-deploy-config.tar.gz`、`glihub-edge-yolo26-src.tar.gz`
     - 五域 CycloneDX 1.5 SBOM（`sbom/*.cdx.json` + `sbom-index.json`）、`release-manifest.json` 与 `SHA256SUMS`
   - **严禁打包的资产**：未获得商业分发确认的模型权重（`.onnx` / `.pt` / `.gguf`）、真实签名私钥（`.pem` / `.key`）、真实 `.env` 或业务数据库快照均由 `release-bundle` 硬性拦截，绝不得随公开 Release 分发。
   - **签名与构建来源证明（Provenance & Cosign）**：`.github/workflows/release.yml` 默认启用 `actions/attest-build-provenance` 为核心产物签发构建溯源证明；若维护者已在仓库 Actions Variables 中配置 `COSIGN_ENABLED=true`，将自动安装 `sigstore/cosign-installer` 并对 `SHA256SUMS` 生成 Keyless OIDC 签名（`SHA256SUMS.sig` / `SHA256SUMS.pem`）。在本地或未配置签名凭据时，**仅输出真实 `SHA256SUMS`，绝不生成伪造签名**。
   - 仅上传真实构建产物与 `SHA256SUMS` 校验清单至 Release 附件区，严禁生成空壳占位附件。
8. **确认是否为 Pre-release**：
   - 若为 `-alpha` / `-beta` / `-rc` 版本：**必须勾选** `Set as a pre-release`，**取消勾选** `Set as the latest release`。
   - 若为正式稳定版：确认不勾选 `Set as a pre-release`，并勾选 `Set as the latest release`。
9. **正式发布**：复核全部内容无误后，点击 **Publish release**（如需二次审阅可先点 `Save draft`）。

---

## 7. 发布后检查（Post-release Verification）

发布完成后逐项核对以下清单：

1. **检查 Git Tag**：确认远端仓库 Tags 列表中存在 `vX.Y.Z` 且指向 `main` 对应 Commit。
2. **检查 Release 页面**：访问 `https://github.com/Zervan29131/GliHub/releases/tag/vX.Y.Z`，确认标题、正文排版及 `Latest` / `Pre-release` 徽标正确。
3. **检查版本号**：确认页面 Tag、标题、`VERSION`、各子模块配置文件版本号一致。
4. **检查更新记录**：确认 Release 页面正文与 `CHANGELOG.md` 中 `[vX.Y.Z]` 内容无实质性偏差。
5. **检查下载文件**：抽检下载附加安装包及源码包，核对 SHA256 校验码与完整性。
6. **确认 README 与 CHANGELOG 一致**：确认 `README.md` 展示的最新正式版本与 Release 页面一致。
7. **开启下一开发周期**：切回 `dev` 分支同步 `main`，将 [VERSION](../VERSION) 更新为下一开发版本（如 `3.0.2-dev` 或 `3.1.0-dev`）并提交，避免后续开发与已发布版本混淆。
