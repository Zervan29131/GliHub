# ADR-004: 零中心依赖边缘自治节点、SQLite WAL Outbox 与 Ed25519 OTA

- **状态**: Accepted
- **日期**: 2026-12-06（P0确立，P1/P2增强）

## 背景
工业现场网络常出现瞬断或长期隔离，若视觉推理节点强依赖中心数据库或缓存，一旦断网将导致区域入侵、安全帽等高危告警丢失；同时边缘节点静态共享 Token 与未签名模型下载存在横向越权与模型投毒风险。

## 决策
1. **独立零中心依赖运行**：`edge-yolo26/` 严禁引入 PostgreSQL、Valkey、Spring Boot 或 PyTorch，仅依赖 ONNX Runtime、OpenCV 与本地 SQLite WAL，可单目录独立运行与打包。
2. **持久化 Outbox 与端云幂等**：每条重大告警分配全局唯一 `event_id` 写入本地 SQLite WAL（状态机 `PENDING / RETRYING / ACKED / DEAD_LETTER`），断网期间循环缓冲区不静默覆盖未确认高危告警，联网后带指数退避+抖动续传，中心端 `ehs_edge_alert_receipt` 对同 `event_id` 幂等落库后返回 ACK。
3. **单设备独立凭据 + Ed25519 签名 OTA**：禁止跨设备共用长期静态密钥；边缘节点使用独立 `credential_id + device_secret` 对时间戳与 Nonce 生成 HMAC-SHA256 签名认证。模型更新必须通过临时目录校验 Ed25519 签名、SHA-256、ONNX Opset 兼容性与版本单调性后原子切换，自检失败自动回滚至上一有效模型。

## 影响
- 诚实边界：有限本地磁盘与极长时间断网下受 `max_queue_records` 与最小可用磁盘阈值保护，触发 `DEGRADED / OUTBOX_CAPACITY_EXCEEDED` 状态并在 `/api/metrics` 暴露，不虚假承诺“任意断网零丢失”。
