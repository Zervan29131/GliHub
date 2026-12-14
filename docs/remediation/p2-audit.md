# GliHub 3.0 P2 架构优化审计基线（p2-audit）

- **审计基线版本**：`3.0.1-dev`（基于 P0 与 P1 已完成源码及 `8b434cb0` 基线）
- **审计目的**：识别全栈代码、JSON 契约、JVM/硬件资源配置、CI/CD 供应链及文档体系中的结构性技术债务，并建立可量化基线。

---

## 1. P0/P1 前置成果核验结论

1. P0 安全与可靠性（POI 5.4.1 / Nginx 1.28 / 四大确定性算法 Golden Master / PG18 一致性备份 / Edge SQLite Outbox & Ed25519 OTA）均在源码与宿主机单测中验证有效，未被绕过或削弱。
2. P1 生产工程化（Enforcer + `uv.lock` / 统一推理运行时 / 舱壁与异步任务 / V5 追溯与 `ehs_audit_log` 触发器 / Actuator Prometheus / 最小权限脚本与租户隔离）已落地。
3. **沿袭阻塞项**（诚实记录，不在 P2 中伪装消除）：
   - 宿主机 Docker Daemon 未启动（容器运行时构建/运行态验证阻塞）。
   - 无真实工业场景标注数据集，视觉模型精度保持 `PENDING_LABELED_DATASET`。

---

## 2. P2 审计发现的技术债务清单

| 编号 | 领域 | 审计发现的现状与代码位置 | 风险 / 影响 |
| --- | --- | --- | --- |
| **TD-01** | `P2-01` 前端工程 | `frontend/src/` 全量使用无类型 `.js` 及无 `<script setup lang="ts">` 的 Vue SFC；无 `tsconfig.json`、`vue-tsc`、ESLint、Vitest 或 Playwright E2E；`package.json` 中的 `zod`/`vitest`/`eslint`/`jsdom` 存在旧版依赖；无 OpenAPI -> TS 契约生成 | 接口字段重构易出现静默运行时报错；超 53-bit Long ID 存在 JSON 精度丢失风险；前端回归依赖人工测试 |
| **TD-02** | `P2-02` JSON 与契约 | `backend/pom.xml` 引入了 `com.alibaba.fastjson2:2.0.66`，与 Spring Boot 4.2 默认 Jackson 3（`tools.jackson.databind`）形成双 JSON 栈；自建 `FastJson2JsonRedisSerializer`；`TokenService` / `LoginUser` / `AiServiceClient` / `EhsEdgeService` 等大量调用 `JSON` / `JSONObject` / `JSONArray`；OpenJDK 25 运行期触发 `sun.misc.Unsafe::arrayBaseOffset` 弃用告警；Java/Python/TS 之间无统一 `X-Contract-Version` 与错误信封 | 扩大依赖攻击面（历史多态反序列化历史包袱），触发 JDK 25 Unsafe 弃用预警；前后端与 Python 异常字段格式不统一（`code/msg` vs `detail`） |
| **TD-03** | `P2-05` 废弃/冗余代码 | `backend/` 残留多处未被业务路由或内部模块调用的经典脚手架废弃/重复类：`PropertyPreExcludeFilter`、`Md5Utils`、`Base64`（仅 1 处验证码编码可直调 JDK `java.util.Base64`）、`TreeEntity`、`BusinessStatus`、`GlobalException`、`Arith`、`ExceptionUtil`、`BeanUtils`、`FastJson2JsonRedisSerializer` | 增加维护理解成本与潜在静态检查噪声 |
| **TD-04** | `P2-03` JVM 与资源 | `backend/Dockerfile` 硬编码 `-XX:+UseZGC -Xms256m -Xmx768m` 而缺少实测对比依据与容器百分比参数；`application.yml` 中 `lettuce.pool.max-wait: -1ms`（无限等待），HikariCP `20` 与 Tomcat/Bulkhead 未参数化；`ai-service` 与 `edge-yolo26` 未显式调用 `cv2.setNumThreads(...)` 或透出 ORT intra/inter 线程预算；`docker-compose.yml` 无 CPU/内存限额与低/中/高档位配置 | ZGC 在 ARM64 低内存基准测试中 RSS 占用达 `793.8 MB`（几乎是 G1GC `413.86 MB` 的两倍）；无界 `max-wait` 与隐式线程池在多流并发下易导致 CPU 过订阅与内存挤占 |
| **TD-05** | `P2-04` CI/CD 与供应链 | 仓库无 `.github/workflows/` 自动化流水线；无 CycloneDX SBOM；无漏洞例外到期治理台账；`scripts/glihub_cli.py` 无受控发布资产核验与打包指令 | 构建、JDK 21/25 兼容、OpenAPI TS 同步及供应链漏洞扫描缺乏自动化门禁；存在手工发版误打包 `.onnx`/`.env` 的合规风险 |
| **TD-06** | `P2-05` 架构与文档 | `sql/glihub*.sql` 手工历史脚本缺少显式过时归档提示；缺乏正式 ADR 目录与性能调优参数指南 | 新协作者易误改历史 SQL 而绕过 Flyway V1~V5 规范 |

---

## 3. Pre-P2 实测性能与构建基准（`data/eval/p2_baseline_benchmark.json`）

实测宿主机：`Darwin 27.2.0 arm64`（8 CPU 核）、`OpenJDK 25.0.5.1`、PostgreSQL 临时演练库 `glihub_p2_test` + Redis DB `14`（12 并发，240 请求）。

| 度量项 / Profile | `zgc_compact` (原 Dockerfile) | `g1gc_compact` | `g1gc_nocompact` |
| --- | ---: | ---: | ---: |
| 启动就绪耗时 (`startup_ready_ms`) | `5051.9 ms` | `5029.1 ms` | `4866.1 ms` |
| 空闲常驻内存 (`idle_rss_mb`) | `775.56 MB` | `394.22 MB` | `402.92 MB` |
| 负载常驻内存 (`load_rss_mb`) | `793.80 MB` | `413.86 MB` | `423.00 MB` |
| 负载 CPU 占用 (`load_cpu_pct`) | `398.6%` | `420.8%` | `399.7%` |
|吞吐量 (`throughput_rps`) | `665.82 RPS` | `704.94 RPS` | `709.22 RPS` |
| API 延迟 P50 / P95 / P99 (`ms`) | `15.25 / 35.77 / 51.08` | `14.00 / 35.76 / 46.07` | `14.04 / 38.79 / 52.19` |
| JVM Heap 已用 (`jvm_heap_used_mb`) | `262.00 MB` | `76.06 MB` | `80.14 MB` |
| GC 暂停次数 / 总耗时 (`ms`) | `0 次 / 0.0 ms` | `3 次 / 11.0 ms`（最大 `6.0 ms`） | `2 次 / 12.0 ms`（最大 `7.0 ms`） |

- **Python 子系统基线**：`ai-service`（`yolo26n.int8.onnx` CPU）：冷启动推理 `318.1 ms`，热推理 P50 `81.78 ms` / P95 `182.01 ms`，RSS `349.81 MB`；`edge-yolo26`（`yolo26n.int8.onnx` CPU）：冷推理 `55.08 ms`，热推理 P50 `40.03 ms` / P95 `41.56 ms`，SQLite Outbox 入队 P95 `0.814 ms`，RSS `197.84 MB`。
- **构建产物体积基线**：`backend/target/glihub-backend.jar = 75.62 MB`，`frontend/dist = 3.99 MB`。
