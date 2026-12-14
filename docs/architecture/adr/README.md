# GliHub Architecture Decision Records (ADR)

本目录记录 GliHub 3.0 在 P0/P1/P2 架构演进中的关键架构决策、备选方案评估、取舍依据及兼容性影响。

| ADR | 标题 | 状态 | 阶段 |
| --- | --- | --- | --- |
| [ADR-001](./ADR-001-deterministic-safety-ai-isolation.md) | 四大确定性安全评价算法与可选 AI 引擎严格隔离 | Accepted | P0/P1 |
| [ADR-002](./ADR-002-jackson3-cross-language-contract.md) | 移除 Fastjson2 并统一 Jackson 3 与跨语言数据契约 | Accepted | P2-02 |
| [ADR-003](./ADR-003-jdk25-g1gc-compact-headers-and-jdk21-target.md) | OpenJDK 25 默认采用 G1GC + CompactObjectHeaders 与三级资源档位 | Accepted | P2-03 |
| [ADR-004](./ADR-004-standalone-edge-outbox-and-ed25519-ota.md) | 零中心依赖边缘自治节点、SQLite WAL Outbox 与 Ed25519 OTA | Accepted | P0/P1 |
| [ADR-005](./ADR-005-progressive-typescript-and-supply-chain.md) | 前端 TypeScript 渐进迁移与五域 CycloneDX 软件供应链治理 | Accepted | P2-01/P2-04 |
