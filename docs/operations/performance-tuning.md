# GliHub 3.0 JVM 与全系统资源调优指南

本文档记录 P2-03 基于真实基准测量的 JVM GC 对比、紧凑对象头验证、数据库/AI 并发与线程上限配置，以及 `lite` / `standard` / `performance` 三级资源档位。

---

## 1. 实测硬件与基准条件

- **测试平台**：`Darwin 27.2.0 arm64`（8 CPU 核）
- **JDK**：`OpenJDK 25.0.5.1`（编译目标 `--release 21`，字节码 `major version 65`）
- **依赖服务**：本地 PostgreSQL `16.16` 临时演练库（`glihub_p2_test`）+ Valkey/Redis DB `14`
- **压测负载**：并发 `c = 12`，每轮 `240` 次请求；指标采集自进程 RSS/CPU 与 `/actuator/prometheus`
- **基准工具**：[`scripts/benchmark_system.py`](../../scripts/benchmark_system.py)

---

## 2. Pre-P2 vs Post-P2 实测对比

### 2.1 JVM GC 与紧凑对象头对比（`--mode jvm-compare`）

| 阶段 & Profile | 启动耗时 (`ms`) | 空闲 RSS (`MB`) | 负载 RSS (`MB`) | Heap (`MB`) | Non-Heap (`MB`) | 吞吐 (`RPS`) | 延迟 P50 / P95 / P99 (`ms`) | GC 暂停 (`次/总ms/最大ms`) |
| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| **Pre-P2 `zgc_compact`** | `5051.9` | `775.56` | `793.80` | `262.00` | `141.61` | `665.82` | `15.25 / 35.772 / 51.078` | `0 / 0.0 / 0.0` |
| **Pre-P2 `g1gc_compact`** | `5029.1` | `394.22` | `413.86` | `76.06` | `141.90` | `704.94` | `13.998 / 35.758 / 46.065` | `3 / 11.0 / 6.0` |
| **Pre-P2 `g1gc_nocompact`** | `4866.1` | `402.92` | `423.00` | `80.14` | `135.50` | `709.22` | `14.042 / 38.794 / 52.187` | `2 / 12.0 / 7.0` |
| **Post-P2 `zgc_compact`** | `4557.1` | `745.53` | `763.03` | `264.00` | `137.89` | `746.96` | `14.255 / 28.978 / 36.619` | `1 / 0.0 / 0.0` |
| **Post-P2 `g1gc_compact` (默认)** | `4706.4` | `387.61` | `409.75` | `65.04` | `139.12` | `541.63` | `13.912 / 77.741 / 149.013` | `3 / 14.0 / 7.0` |
| **Post-P2 `g1gc_nocompact`** | `4440.9` | `524.05` | `553.52` | `62.45` | `134.41` | `647.82` | `15.839 / 39.915 / 56.062` | `1 / 8.0 / 8.0` |

> **关键结论**：
> 1. **内存占用**：`g1gc_compact`（`409.75 MB`）相比 `zgc_compact`（`763.03 MB`）节省约 **353.3 MB（46.3%）** 常驻内存；在开启 `-XX:+UseCompactObjectHeaders` 时相比 `g1gc_nocompact`（`553.52 MB`）节省约 **143.8 MB** 常驻内存。
> 2. **尾延迟与吞吐权衡**：`zgc_compact` 在 Post-P2 压测中获得最高吞吐（`746.96 RPS`）与最低尾延迟（P99 `36.619 ms`，GC 停顿 `0.0 ms`）；而 `g1gc_compact` P50 保持 `13.912 ms`，适合低算力与内存受限环境，高并发大内存节点可通过 `JVM_GC_OPTS=-XX:+UseZGC` 切换（已内置于 `performance` 档位）。
> 3. **产物体积**：移除 `fastjson2` 与 10 个冗余 Java 类后，`backend/target/glihub-backend.jar` 由 `75.62 MB` 降至 `73.47 MB`（`-2.15 MB`）；前端加入 Zod v4 运行时校验后 `frontend/dist` 为 `4.10 MB`（基线 `3.99 MB`）。

### 2.2 Python AI 与边缘子系统对比

| 子系统（`yolo26n.int8.onnx` CPU） | Pre-P2 实测 | Post-P2 实测 |
| --- | --- | --- |
| **`ai-service`** | 冷推理 `318.1 ms` · 热 P50 `81.78 ms` / P95 `182.01 ms` · RSS `349.81 MB` | 冷推理 `271.21 ms` · 热 P50 `85.93 ms` / P95 `213.48 ms` · RSS `350.97 MB` |
| **`edge-yolo26`** | 冷推理 `55.08 ms` · 热 P50 `40.03 ms` / P95 `41.56 ms` · Outbox P95 `0.814 ms` · RSS `197.84 MB` | 冷推理 `48.21 ms` · 热 P50 `36.75 ms` / P95 `39.02 ms` · Outbox P95 `0.403 ms` · RSS `196.83 MB` |

---

## 3. 容器感知 JVM 参数与服务资源边界

[`backend/Dockerfile`](../../backend/Dockerfile) 采用容器内存百分比而非硬编码 `-Xmx`，避免挤占同机 PostgreSQL 与 AI 推理内存：

- `JAVA_OPTS` 默认值：`-XX:+UseContainerSupport -XX:InitialRAMPercentage=25.0 -XX:MaxRAMPercentage=65.0 -XX:MaxDirectMemorySize=128m -XX:+IgnoreUnrecognizedVMOptions -XX:+UseCompactObjectHeaders -XX:+ExitOnOutOfMemoryError`
- `JVM_GC_OPTS` 默认值：`-XX:+UseG1GC -XX:MaxGCPauseMillis=50`
- 后端连接池与线程上限（[`backend/src/main/resources/application.yml`](../../backend/src/main/resources/application.yml)）：
  - HikariCP：`HIKARI_MIN_IDLE=4`、`HIKARI_MAX_POOL_SIZE=15`、`HIKARI_CONN_TIMEOUT_MS=20000`
  - Valkey Lettuce：`REDIS_POOL_MAX_ACTIVE=12`、`REDIS_POOL_MAX_WAIT=3000ms`（替换原 `-1ms` 无限等待）
  - Tomcat：`TOMCAT_MAX_THREADS=200`、`TOMCAT_MAX_CONNECTIONS=4096`、`TOMCAT_ACCEPT_COUNT=500`
  - AI 舱壁（[`AiCallResilienceGuard`](../../backend/src/main/java/com/glihub/ehs/resilience/AiCallResilienceGuard.java)）：`EHS_AI_BULKHEAD_INTERACTIVE=8`、`EHS_AI_BULKHEAD_BACKGROUND=4`
- Python 推理线程上限（`ai-service` 与 `edge-yolo26`）：
  - 显式读取 `ORT_INTRA_THREADS`、`ORT_INTER_THREADS` 注入 ONNX Runtime `SessionOptions`，并调用 `cv2.setNumThreads(OPENCV_NUM_THREADS)`，通过 `/api/v1/health` 与 `/api/health` 透出；`UVICORN_WORKERS=1` 避免多进程重复加载模型权重。

---

## 4. 三级参数化资源档位（单一 `docker-compose.yml`）

通过 [`deploy/profiles/`](../../deploy/profiles/standard.env) 统一下发参数，无需维护多份重复 Compose 文件：

| 档位 | `lite`（低算力/CPU 优先） | `standard`（标准企业默认） | `performance`（高并发/可选 GPU） |
| --- | --- | --- | --- |
| 环境模板 | [`deploy/profiles/lite.env`](../../deploy/profiles/lite.env) | [`deploy/profiles/standard.env`](../../deploy/profiles/standard.env) | [`deploy/profiles/performance.env`](../../deploy/profiles/performance.env) |
| **JVM GC & Heap%** | `G1GC` · `MaxRAMPercentage=60.0` · Direct `96m` | `G1GC` · `MaxRAMPercentage=65.0` · Direct `128m` | `ZGC` · `MaxRAMPercentage=70.0` · Direct `256m` |
| **Container CPU / Mem** | PG `1.0/512m` · Valkey `0.5/256m` · BE `1.5/640m` · FE `0.5/128m` · AI `2.0/1024m` · Edge `1.5/512m` | PG `2.0/1024m` · Valkey `0.5/384m` · BE `2.0/1024m` · FE `0.5/192m` · AI `3.0/2048m` · Edge `2.0/1024m` | PG `4.0/2048m` · Valkey `1.0/768m` · BE `4.0/2048m` · FE `1.0/256m` · AI `6.0/4096m` · Edge `4.0/2048m` |
| **Hikari / Redis / Bulkhead** | `10` / `8` / `4+2` | `15` / `12` / `8+4` | `25` / `24` / `12+6` |
| **ORT Intra/Inter & OpenCV** | `2` / `1` & `1`（并发 `1`，模型池 `384 MB`） | `4` / `1` & `2`（并发 `2`，模型池 `512 MB`） | `6` / `2` & `4`（并发 `4`，模型池 `1024 MB`） |

### 4.1 快速切换与基准复现命令

```bash
# 查看档位配置或一键写入本地 .env（不改动其他密钥）
python3 scripts/glihub_cli.py resource-profile --tier lite
python3 scripts/glihub_cli.py resource-profile --tier standard --apply
python3 scripts/glihub_cli.py resource-profile --tier performance --apply

# 本地无阻塞复现三套 JVM + AI/Edge 基准测试（需本地 PG 与 Redis DB 14 就绪）
python3 scripts/benchmark_system.py --mode jvm-compare --out data/eval/p2_post_benchmark.json
```
