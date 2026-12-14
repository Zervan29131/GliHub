# GliHub 3.0 P1 生产可观测性设计文档

## 1. 分层可观测架构原则

在不违背 GliHub 低算力、CPU 优先与 0-AI 可独立启动定位的前提下，P1-05 采用分层可观测模型：

| 层级 | 启用条件 | 包含组件与能力 | 资源占用边界 |
| --- | --- | --- | --- |
| **基础模式（默认内置）** | 随核心/AI/边缘进程自动启动 | `X-Request-Id` 跨服务链路追踪、结构化 MDC 日志、磁盘容量上限滚动（Logback `SizeAndTimeBasedRollingPolicy` / Python `RotatingFileHandler`）、敏感凭据正则脱敏、健康与就绪探针 | 无额外中间件容器 |
| **标准指标暴露** | 内置暴露（Prometheus 按需抓取） | Spring Boot Actuator `/actuator/health`、`/actuator/health/readiness`、`/actuator/prometheus`（Micrometer 低基数指标）；AI `/api/v1/ready` + `/api/v1/metrics`；Edge `/api/ready` + `/api/metrics` | 仅低基数状态指标，禁止高基数用户/图像/事件 ID 标签 |
| **增强监控栈（可选 Profile）** | `docker compose --profile observability up -d` | `prom/prometheus:v3.2.1` + `grafana/grafana-oss:11.5.2`，配置文件位于 [`deploy/observability/prometheus.yml`](../../deploy/observability/prometheus.yml)，仅绑定 `127.0.0.1` | 独立可选 Profile，不作为基础系统强依赖 |

---

## 2. 全链路追踪与日志治理

1. **端云统一请求关联 ID (`X-Request-Id`)**：
   - Backend [`TraceIdFilter`](../../backend/src/main/java/com/glihub/framework/filter/TraceIdFilter.java) 注入 SLF4J `MDC("traceId")` 并回写响应头 `X-Request-Id`。
   - `AiServiceClient` 向下游 `ai-service` HTTP/SSE 请求自动透传 `X-Request-Id`；`ai-service` 与 `edge-yolo26` HTTP 中间件均支持透传或补全 `X-Request-Id`。
2. **日志轮转与容量控制**：
   - Backend [`logback.xml`](../../backend/src/main/resources/logback.xml)：`[trace=%X{traceId:-}]`；`sys-info` / `sys-error` / `sys-user` 均启用 `SizeAndTimeBasedRollingPolicy`（单文件 `50MB`、保留 30 天、总量上限 `1GB~2GB`）。
   - AI Service [`ai-service/main.py`](../../ai-service/main.py)：`RotatingFileHandler`（`20MB x 5`）。
   - Edge Node [`edge-yolo26/web/app.py`](../../edge-yolo26/web/app.py)：`RotatingFileHandler`（`10MB x 3`）。
3. **敏感信息脱敏**：
   - Backend [`LogAspect.redactSensitiveText`](../../backend/src/main/java/com/glihub/framework/aspectj/LogAspect.java)、AI `_SecretRedactingFilter` / `prompt_guard.redact_sensitive_egress`、Edge `_EdgeSecretRedactor` 对 `password`、`secret`、`token`、`credential`、`signature`、`authorization`、`apiKey`、`bootstrapToken` 统一替换 `[REDACTED]`。

---

## 3. 安全暴露边界与关键指标目录

### 3.1 端点访问控制
- **匿名允许**：`/actuator/health`、`/actuator/health/**`（含 `liveness` / `readiness`）、`/actuator/info`；AI `/api/v1/health`、`/api/v1/ready`；Edge `/api/health`、`/api/ready`。
- **严格受控**：
  - Backend `/actuator/prometheus` 等管理端点要求已认证且为系统管理员（[`SecurityConfig`](../../backend/src/main/java/com/glihub/framework/config/SecurityConfig.java)）。
  - Nginx 外网入口（[`frontend/nginx.conf`](../../frontend/nginx.conf)）对 `/actuator/prometheus` 与 `/prod-api/actuator/prometheus` 显式配置 `deny all; return 403;` 阻断公网暴露。

### 3.2 低基数关键指标清单

| 服务来源 | 指标名 | 类型与语义 |
| --- | --- | --- |
| **Backend (`/actuator/prometheus`)** | `http_server_requests_seconds_*` / `hikaricp_connections_*` | 核心 API 延迟/错误率、HikariCP 数据库连接池使用率 |
| **Backend** | `glihub_ai_breaker_state` (`0/1/2`)、`glihub_ai_bulkhead_available_permits{pool}`、`glihub_ai_rejected_requests{reason}` | AI 熔断器状态、舱壁剩余信号量与限流/熔断/舱壁拒绝计数 |
| **Backend** | `glihub_async_tasks{status="pending\|running\|dead_letter"}` | 有界异步任务队列长度与死信数量 |
| **Backend** | `glihub_edge_nodes{status="online\|offline"}`、`glihub_edge_dlq_pending`、`glihub_edge_ota_failures` | 边缘节点在线状态、待补偿死信事件、OTA 失败/回滚次数 |
| **Backend** | `glihub_alerts_unacked_count`、`glihub_alerts_oldest_unacked_age_seconds`、`glihub_data_disk_free_bytes` | 未确认告警数量、最早未确认告警滞留时长与 `./data` 磁盘剩余空间 |
| **AI Service (`/api/v1/metrics`)** | `glihub_ai_loaded_models`、`glihub_ai_pool_memory_mb`、`glihub_ai_inferences_total`、`glihub_ai_inference_failures_total`、`glihub_ai_latency_p50_ms`、`glihub_ai_latency_p95_ms`、`glihub_ai_process_rss_bytes`、`glihub_ai_cpu_percent` | 模型池内存预算、推理总量/失败率、P50/P95 延迟与主机资源 |
| **Edge Node (`/api/metrics`)** | `glihub_edge_center_online`、`glihub_edge_outbox_pending`、`glihub_edge_outbox_dead_letter`、`glihub_edge_outbox_oldest_unacked_age_seconds`、`glihub_edge_streams_faulty`、`glihub_edge_stream_reconnects_total`、`glihub_edge_ota_failures_total`、`glihub_edge_ota_rollbacks_total` | 边缘离线队列滞留年龄、多路 RTSP 异常流重连/背压丢帧、OTA 回滚计数 |
