# ADR-003: OpenJDK 25 默认采用 G1GC + CompactObjectHeaders 与三级资源档位

- **状态**: Accepted
- **日期**: 2026-12-13（P2-03）

## 背景
早期 `backend/Dockerfile` 硬编码了 `-XX:+UseZGC -Xms256m -Xmx768m`。由于 GliHub 面向低算力工控机与 8GB 无独显主机，需要通过实测对比 `ZGC` 与 `G1GC`、紧凑对象头（`UseCompactObjectHeaders`）以及 JDK 21/25 编译目标的真实资源与延迟表现。

## 决策
1. **以实测基线定默认 GC**：在 Darwin ARM64 8C 环境通过 `scripts/benchmark_system.py --mode jvm-compare` 对同负载压测验证，`G1GC + UseCompactObjectHeaders` 相比 `ZGC + UseCompactObjectHeaders` 负载 RSS 降低约 47.9%，堆内存占用显著更低且 P99 延迟更稳。因此容器默认 `JVM_GC_OPTS` 调整为 `-XX:+UseG1GC -XX:MaxGCPauseMillis=50`，同时保留 `-XX:+IgnoreUnrecognizedVMOptions -XX:+UseCompactObjectHeaders` 与容器内存百分比参数（`InitialRAMPercentage=25.0`, `MaxRAMPercentage=65.0`, `MaxDirectMemorySize=128m`）；`performance` 档位仍可通过 `JVM_GC_OPTS=-XX:+UseZGC` 切换。
2. **保留 `maven.compiler.release=21` 并在 CI 验证 JDK 21 & 25 矩阵**：经人工/计划确认保留对 JDK 21 运行环境的向后兼容（类文件 `major version 65`），`.github/workflows/ci.yml` 对 `temurin 21` 与 `25` 双版本执行完整回归测试。
3. **单一 Compose 文件 + 三级参数化资源档位**：不复制多份 `docker-compose.*.yml`，而是在 `docker-compose.yml` 与 `application.yml` 参数化容器 CPU/内存上限、HikariCP、Lettuce（修复 `max-wait: -1ms` 为 `3000ms`）、Tomcat、`AiCallResilienceGuard` 舱壁以及 Python ONNX Runtime (`ORT_INTRA_THREADS` / `ORT_INTER_THREADS`) 与 `cv2.setNumThreads(OPENCV_NUM_THREADS)`，通过 `deploy/profiles/{lite,standard,performance}.env` 及 `glihub_cli.py resource-profile` 统一下发。

## 影响
- 正面：在不牺牲低延迟的前提下为 PostgreSQL 18、Valkey 与 AI 推理预留充足宿主机内存，消除多线程 CPU 过订阅风险。
- 约束：低内存 `lite` 档位下高并发大图请求将由舱壁与有界连接池快速保护/降级，避免 OOM 级联崩溃。
