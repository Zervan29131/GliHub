# GliHub 3.0 测试、发布与项目现状

本文档集中维护 GliHub 3.0 的验证测试基线、发布流程索引、已确认的已知问题与技术债务（含依赖注入专项审查结论）以及后续演进与文档拆分信号。

---

## 1. 测试与验证现状

### 1.1 仓库现有自动化测试与验证脚本

| 模块 | 测试 / 验证入口 | 验证覆盖范围 | 状态说明 |
| --- | --- | --- | --- |
| **后端闭环集成测试** | `backend/src/test/java/com/glihub/ehs/GliHubV2ClosedLoopE2ETest.java` | 中心视觉样本检测 → VLM 复核 → 法规匹配 → 自动转工单 → 动态风险联动 → 整改闭环 → 评价报告与每设备 HMAC 端云链路 | 3.0.1-dev P1 全量整改后于 JDK 25 + PG + `:18090` `ai-service` 复测通过（1/1 PASS） |
| **P0/P1/P2 核心单测组合** | `P1ProductionEngineeringTest`、`ContractAndJsonUnificationTest`、`BackendDependencyInjectionTest`、`DeterministicSafetyEngineGoldenTest`、`OfficeUploadSecurityTest`、`EdgeSecurityAndReliabilityTest` | AI 舱壁熔断与降级、`ehs_audit_log` 防篡改、租户隔离、Jackson 3 与 `SafeJsLongSerializer` 契约、零 `@Autowired`、四大评价 Golden Master、POI 5.4.1 防护、每设备 HMAC | 见 [`docs/remediation/p2-acceptance.md`](./remediation/p2-acceptance.md) 与 [`final-report.md`](./remediation/final-report.md) 最新回归记录 |
| **AI 运行时、资源治理与合规** | `verify_v3_plugins.py`、`test_p0_ai_compliance.py`、`test_p1_runtime_and_rag.py`、`test_p2_resource_and_contract.py`、`scripts/evaluate_models.py` | 7/0 插件、upload 413、许可证拦截、LRU/Prompt 防护、`X-Contract-Version: 3.0` 与 ORT/OpenCV 线程上限、真实 ONNX 基准 | P2 脚本全通过；工业标注数据集精度保持 `PENDING_LABELED_DATASET` |
| **边缘可靠性、多流与 OTA 单测** | `edge-yolo26/test_p0_edge.py`、`edge-yolo26/test_p1_stream_and_metrics.py`、`edge-yolo26/benchmark_cpu.py` | 关键告警不淘汰、低磁盘 JSONL 兜底、Ed25519 验签/回滚、多路 RTSP 异常隔离与 `/api/{ready,metrics}` | `test_p0_edge.py`（2/2 OK）与 `test_p1_stream_and_metrics.py`（3/3 OK）实测通过；`benchmark_cpu.py` 因本地无 `:8081` 在线后端返回非零（仅在线 flush 断言触发） |
| **一致性备份与恢复演练** | `python3 scripts/glihub_cli.py backup-drill` | `pg_dump -Fc` + SQLite Online Backup + SHA256 清单 + 临时库还原验证 | P0 含 V4 迁移库实测 PASS（28 表、`flyway_version="4"`）；V5（30 表）通过 Flyway 运行态迁移单测验证 |
| **前端 TypeScript 与端到端验证** | `vue-tsc --noEmit`、`eslint`、`vitest run`、`vite build`、`playwright test`、`generate_openapi_types.py --check` | TS 类型检查、零警告 Lint、确定性算法/Zod 单元测试、生产打包、Playwright 浏览器核心流及 OpenAPI TS 同步 | P2-01 全 6 项门禁实测通过；`npm audit --omit=dev` 仅剩 `echarts <6.1.0` 1 项已登记 moderate |

### 1.2 尚未具备的自动化验证缺口
- **CI/CD 流水线**：已完成 `.github/workflows/{ci,security-supply-chain,release}.yml`（含 JDK 21/25 矩阵、Trivy/SBOM 与人工门禁 Release），待推送远端 GitHub Runner 首次触发实战验证。
- **容器与外部硬件环境阻塞项**：本机 Docker Daemon 未启动导致镜像构建、Compose 8 Profile 运行态启动与 `--profile observability`（Prometheus/Grafana）实时抓取验证保持 `BLOCKED`；`trivy`/`osv-scanner`/`cosign` CLI 未在本机安装；真实工业标注数据集、CUDA/DirectML/OpenVINO 与 Windows/Linux ARM64 实机回归尚未验证（详见 [`docs/remediation/p2-acceptance.md`](./remediation/p2-acceptance.md) 与 [`docs/ai/model-validation.md`](./ai/model-validation.md)）。
- **跨平台真机验证**：`[待确认：Windows WSL2 及 ARM64 Linux 工控机真机的端到端回归目前尚未纳入常规自动化验证]`。

---

## 2. 版本与发布管理索引（Single Source of Truth）

本项目已建立完整的 Semantic Versioning 与 GitHub Releases 治理体系，详细规则、操作步骤与模板分别维护在以下专用文档中（本文档不重复拷贝正文）：

- **当前开发版本**：见根目录 [`VERSION`](../VERSION)（`3.0.1-dev`）
- **最新正式版本**：`v3.0.0`（2026-11-27，Tag `v3.0.0` / Commit `8c3c1fb5`）
- **版本号与兼容性规范**：[`docs/version-policy.md`](./version-policy.md)
- **标准 Release 发布 SOP**：[`docs/release-process.md`](./release-process.md)
- **GitHub Release 发布说明模板**：[`docs/release-template.md`](./release-template.md)
- **全版本变更记录**：[`CHANGELOG.md`](../CHANGELOG.md)
- **全阶段整改总结与 ADR**：见 [`docs/remediation/final-report.md`](./remediation/final-report.md) 与 [`docs/architecture/adr/`](./architecture/adr/README.md)

---

## 3. 已知问题与技术债务（基于代码审查确认）

### 3.1 后端 Spring 依赖注入与生命周期债务（P1 已重构清零，测试验证通过）

对 `backend/` 全部 Java 源码进行依赖注入与生命周期专项重构并经 `BackendDependencyInjectionTest` 验证后，以下 8 项历史债务均已闭环解决：

| 编号 | 类别 | 涉及源码位置 | 整改结论与现状（`RESOLVED`） |
| --- | --- | --- | --- |
| **DI-01** | 静态配置竞态 | `ResourcesConfig`、`GliHubConfig` | **已解决**：`GliHubConfig` 改为实例字段配置绑定 + volatile 单例访问，`ResourcesConfig` 通过构造器注入 `GliHubConfig` 确保在 `addResourceHandlers()` 前完成属性绑定。 |
| **DI-02** | `@PostConstruct` 隐式依赖 | `SysConfigServiceImpl`、`SysDictTypeServiceImpl`、`ApplicationConfig`、`SpringUtils` | **已解决**：移除 `@PostConstruct`，改为 `SmartInitializingSingleton.afterSingletonsInstantiated()` 延迟至全单例及 Flyway 就绪后预热缓存；`SysDictTypeServiceImpl` 显式构造注入 `RedisCache`；`SpringUtils` 静态引用声明 `volatile`。 |
| **DI-03** | 静态单例早期拉取 Bean | `AsyncManager`、`ShutdownManager` | **已解决**：`AsyncManager` 改用懒加载双重检查获取 `scheduledExecutorService` 且停机不主动触发初始化；`ShutdownManager` 通过构造器注入 `@Qualifier("scheduledExecutorService")` 保证销毁顺序。 |
| **DI-04** | 容器初始化期提前实例化 | `PermitAllUrlProperties` | **已解决**：改用 `@Component`，通过 `getBeanNamesForAnnotation(Controller.class)` 与 `getType(beanName, false)` 纯元数据扫描 `@Anonymous`，不再在安全配置阶段提前拉起 `requestMappingHandlerMapping`。 |
| **DI-05** | Servlet Filter 重复注册 | `SecurityConfig`、`ResourcesConfig`、`JwtAuthenticationTokenFilter` | **已解决**：`ResourcesConfig` 改为暴露 `CorsConfigurationSource` 并接入 `.cors(...)`；`SecurityConfig` 注册 `FilterRegistrationBean<JwtAuthenticationTokenFilter>` 且 `setEnabled(false)` 消除双次执行；移除重复 `CorsFilter` 注册。 |
| **DI-06** | `@Transactional` 代理失效与事务边界 | `EhsClosedLoopService`、`EhsEdgeService`、`SysRoleServiceImpl`、`SysUserServiceImpl`、`SysDictTypeServiceImpl` | **已解决**：全部 `@Transactional` 统一显式声明 `rollbackFor = Exception.class`；`EhsClosedLoopService` 外部 HTTP 调用全部移出数据库事务，写操作收拢至 `TransactionTemplate`，告警 WebSocket 推迟至事务提交后广播，消除 `this` 自调用代理失效。 |
| **DI-07** | AOP 代理与注解误用 | `SpringUtils.getAopProxy`、`RepeatSubmitInterceptor`、`LogoutSuccessHandlerImpl`、`SecurityUtils` | **已解决**：`getAopProxy` 捕获 `IllegalStateException` 后安全回退原对象；移除抽象类 `RepeatSubmitInterceptor` 冗余 `@Component`；`LogoutSuccessHandlerImpl` 由 `@Configuration` 改为 `@Component`；复用单一 `SecurityUtils.getPasswordEncoder()` Bean。 |
| **DI-08** | 悬空切面 / 连接管理 / 字段注入 | `DataSourceAspect`、`RedisCache`、`RateLimiterAspect`、`AiServiceClient`、`FilterConfig` 及后端全量 46 个类 | **已解决**：`DataSourceAspect` 增加 `@ConditionalOnBean(DynamicDataSource.class)`；`RedisCache` 改为私有多线程安全 `final RedisTemplate` + `setCacheObjectIfAbsent`；`AiServiceClient` 全面重构为 Spring `RestClient` + 复用 JDK `HttpClient`（`HTTP_1_1`）；8 处 `@Value` 补齐 `:default` 兜底；全项目 100% 改为构造器注入（0 处 `@Autowired`/`@Resource`），所有 EHS Controller 仅注入 Service 层。 |

### 3.2 其他已知工程与配置债务
- **中心 AI 服务全局单例耦合**：`ai-service/api/routes.py` 直接引用模块级全局单例（`plugin_registry`、`precision_manager`、`rag_engine`、`vlm_reviewer`），未使用 FastAPI `Depends(...)` 注入，不利于并发隔离与单测替身注入（对比 `edge-yolo26/web/app.py` 的 `create_edge_app()` 工厂模式）。
- **本地开发端口默认不一致**：`backend` 默认 `8080`，而 `frontend/vite.config.js` 代理、`edge-yolo26/config.example.yaml` 及 `glihub_cli.py e2e` 默认指向 `8081`（已在 [`docs/guide.md`](./guide.md) 显式提示）。
- **历史 Git Tag 类型**：`v1.0.1`、`v2.0.0`、`v3.0.0` 均为 Lightweight Tag，自下一正式版本起按 [`docs/version-policy.md`](./version-policy.md) 统一使用 Annotated Tag（`git tag -a`）。

---

## 4. 后续演进计划与文档拆分信号

### 4.1 建议演进优先级
1. **P0（安全与可靠性基线，已主体落地）**：Apache POI 5.4.1 / Nginx 1.28-alpine / 许可证合规矩阵 / 确定性计算隔离 / PG18 持久化 / 可靠关键告警队列 / 每设备 HMAC 与 Ed25519 OTA（详情与剩余项见 [`docs/remediation/p0-report.md`](./remediation/p0-report.md)）。
2. **P1（生产工程化，已主体落地）**：`P1-01` ~ `P1-06` 依赖锁（Maven Enforcer / `uv.lock`）、统一 AI 运行时与评估框架、服务熔断舱壁与有界异步任务、版本化追溯与不可变哈希链审计、全链路可观测性与最小权限/租户隔离已全部落地并通过宿主机单测与 E2E 回归（详情与 `BLOCKED` 项见 [`docs/remediation/p1-report.md`](./remediation/p1-report.md) 与 [`docs/remediation/p1-acceptance.md`](./remediation/p1-acceptance.md)）；后续待启动 Docker 补齐容器及 Prometheus/Grafana 实测、建设 `.github/workflows/` CI 并补充真实工业标注数据集精度评测。
3. **P2（架构优化与持续工程化，已主体落地）**：前端 TypeScript + Zod + Vitest/Playwright、Jackson 3 单一 JSON 契约与 `fastjson2` 移除、基于实测的 `G1GC + CompactHeaders` 默认配置与三级资源档位、SHA 固定 GitHub Actions 与五域 CycloneDX SBOM 全部完成并通过本地全量回归；剩余 `BLOCKED` 项为本机 Docker Daemon、外部扫描 CLI 与工业数据集真值评测（详情见 [`docs/remediation/p2-report.md`](./remediation/p2-report.md) 与 [`final-report.md`](./remediation/final-report.md)）。

### 4.2 文档演进与拆分触发信号
当前技术文档体系保持精简（4 份核心技术文档 + 3 份既有 Release 专用文档）。当出现以下信号时，再按二级标题将对应章节拆分为独立文件，避免过早碎片化：
- 任意单份 `docs/*.md` 超过 **600 行** 且内部出现 2 个以上维护频率差异显著的主题；
- 架构重大决策超过 **10 条** 需要追踪背景/备选方案/废弃状态 → 独立建立 `docs/adr/`；
- REST / Edge / AI 契约新增版本化多套协议 → 拆分 `docs/api-center.md` 与 `docs/api-edge.md`；
- 生产部署引入 Kubernetes / Helm / 多机高可用拓扑 → 从 `docs/guide.md` 拆出独立 `docs/deployment.md`。
