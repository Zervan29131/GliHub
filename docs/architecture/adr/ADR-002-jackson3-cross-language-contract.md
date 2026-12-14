# ADR-002: 移除 Fastjson2 并统一 Jackson 3 与跨语言数据契约

- **状态**: Accepted
- **日期**: 2026-12-13（P2-02）

## 背景
Spring Boot `4.2.0` 原生基于 Jackson 3（`tools.jackson.databind`），而历史代码中并存 `fastjson2`（2.0.66）与 Jackson，不仅增加依赖体积与多态反序列化风险，还在 JDK 25 上触发 `sun.misc.Unsafe::arrayBaseOffset` 弃用告警；同时 Java `Long`/`BigDecimal`、Python FastAPI 与前端 JavaScript 在大整数（>53 bit）、`BigDecimal` 精度与错误响应信封上缺少统一契约。

## 决策
1. **彻底移除 `fastjson2`**：从 `backend/pom.xml` 删除 `fastjson2`，删除自建 `FastJson2JsonRedisSerializer`，统一使用 `tools.jackson.databind`（Jackson 3）及封装工具 `JsonUtils`、`JsonMap`、`JsonList`。
2. **跨语言数值与契约规范化**：
   - 注册 `SafeJsLongSerializer` 与全局 Jackson 配置（`JacksonContractConfig`），`BigDecimal` 使用 `WRITE_BIGDECIMAL_AS_PLAIN`；超过 JS `Number.MAX_SAFE_INTEGER`（`9007199254740991`）的 `Long` 序列化为字符串，并在前端 `protectLargeIntegersInJson` 对原始响应文本做预保护。
   - 三端（Java `TraceIdFilter` / `GlobalExceptionHandler`、Python `ai-service` 与 `edge-yolo26`）统一输出响应头 `X-Contract-Version: 3.0` 与结构化错误信封（`code`, `msg`, `traceId` 及 Python 兼容字段 `detail`）。
   - 关闭任何基于类名的多态反序列化（`@class` / `enableDefaultTyping`），Valkey 缓存对历史未知格式执行安全兜底失效而非清空全库。
3. **OpenAPI -> TypeScript 自动同步**：导出 `docs/contracts/openapi-v3.json`，通过 `scripts/generate_openapi_types.py` 生成并在 CI 中 `--check` 校验 `frontend/src/types/openapi.generated.ts`。

## 影响
- 正面：消除了 JDK 25 `fastjson2` Unsafe 警告与双 JSON 栈维护成本；前后端与 Python 微服务契约可机检。
- 约束：新接口变更后须重新导出 `openapi-v3.json` 并执行 `npm run gen:api-types`。
