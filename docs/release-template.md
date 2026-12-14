# Release 发布说明模板

本模板用于规范 GitHub Releases 的版本发布说明。使用要求：
- 所有正式 Release 统一采用以下 Markdown 结构，标题保持 `Release vX.Y.Z`。
- 描述必须简洁、准确、可追溯，与 [CHANGELOG.md](../CHANGELOG.md) 对应版本保持一致。
- 严禁填写空泛套话，严禁虚构本次版本未实际发生的修改或未经验证的测试结论。
- 若本次发布在某一分类（例如 `Removed` 或 `Known Issues`）下确实没有内容，可直接省略该章节（`Overview` 与 `Compatibility` 建议保留）。

---

```markdown
# Release vX.Y.Z

发布日期：YYYY-MM-DD

## Overview

简要说明本次版本的定位、核心变化范围与适用对象（1~3 句话）。

## Added

- 新增功能与特性说明（附对应模块名或 PR 编号）。

## Changed

- 现有功能修改、依赖升级或性能优化说明。

## Fixed

- 修复的 Bug 及其根因/影响范围说明。

## Removed

- 移除的废弃文件、配置或旧接口说明（无则省略此节）。

## Known Issues

- 当前版本已知但未阻断发布的限制、兼容注意事项或临时规避方案（无则省略此节）。

## Compatibility

- 与上一版本的数据库（Flyway 脚本）、API 契约、`./data/` 迁移目录及边缘节点的兼容性说明。
- 运行环境与版本要求（如 OpenJDK 21/25、Node.js 24/26、Python 3.11+ 等）。

## Assets

- `Source code (zip / tar.gz)`：GitHub 自动归档的当前版本完整源码。
- `<artifact-filename>`：随本版本分发的独立部署包/构建产物说明（无额外附件可只保留源码包说明）。

## Notes

- 升级步骤提示、致谢或其他需要补充说明的事项。
```
