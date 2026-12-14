# 第三方软件与组件开源许可证清单（GliHub 3.0）

> 审计范围：基于仓库真实构建清单（`backend/pom.xml`、`frontend/package.json` / `package-lock.json`、`ai-service/pyproject.toml`、`edge-yolo26/pyproject.toml`、`docker-compose.yml` 与各级 `Dockerfile`）统计直接及关键传递依赖。
> 本项目自身根目录 [`LICENSE`](../../LICENSE) 为 `MIT`；**严禁未经维护者授权变更项目自身许可证或代为接受商业协议**。

---

## 1. 后端中台（`backend/` — Maven）

| 组件 / Artifact | 版本 | 许可证 | 使用方式 / 义务摘要 |
| --- | --- | --- | --- |
| Spring Boot / Spring Framework / Spring Security / SpringDoc | `4.2.0` / `7.1.0` / `7.2.0` / `3.2.1` | `Apache-2.0` | 允许商用与再分发；保留版权与 NOTICE |
| MyBatis / `mybatis-spring-boot-starter` | `3.5.19` / `4.1.0` | `Apache-2.0` | 允许商用；保留 NOTICE |
| PageHelper (`pagehelper-spring-boot-starter` + `jsqlparser`) | `4.1.1` / `4.7` | `MIT` / `LGPL-2.1 OR Apache-2.0` | 双授权可选 Apache-2.0 |
| Flyway (`flyway-core`, `flyway-database-postgresql`) | `12.11.0` | `Apache-2.0` (Community Edition) | 允许商用；避免误引入商业版专有特性 |
| HikariCP / PostgreSQL JDBC (`postgresql`) | `7.1.0` / `42.7.14` | `Apache-2.0` / `BSD-2-Clause` | 宽松许可，保留版权声明 |
| Apache POI (`poi-ooxml`, `poi`, `xmlbeans`) | **`5.4.1`** (已由 `4.1.2` 升级) | `Apache-2.0` | 需保留 `NOTICE`；修复 `CVE-2025-31672` 等已知漏洞 |
| Fastjson2 (`com.alibaba.fastjson2`) | **`2.0.66`** (已由 `2.0.53` 升级) | `Apache-2.0` | 允许商用 |
| JJWT (`jjwt-api`, `jjwt-impl`) | `0.13.0` | `Apache-2.0` | 允许商用 |
| Kaptcha (`pro.fessional:kaptcha`) & `com.jhlabs:filters` | `2.3.3` / `2.0.235-1` | `Apache-2.0` | 允许商用 |
| Logback / SLF4J / Commons-Lang3 / Commons-IO / SnakeYAML | 见 `pom.xml` 依赖树 | `EPL-1.0 OR LGPL-2.1` (Logback)、`MIT` (SLF4J)、`Apache-2.0` | Logback 遵循 Eclipse 1.0 / LGPL 双授权，未修改源码直接使用安全 |
| Tomcat Embed (`tomcat-embed-core`) | `11.0.27` | `Apache-2.0` | 允许商用 |

---

## 2. 前端工作台（`frontend/` — npm）

| 组件 | 版本 | 许可证 | 说明 |
| --- | --- | --- | --- |
| `vue` / `vue-router` / `pinia` / `@vueuse/core` / `axios` / `js-cookie` / `jsencrypt` / `file-saver` | 见 `package.json` | `MIT` | 宽松开源许可 |
| `element-plus` / `@element-plus/icons-vue` | `^2.9.4` / `^2.3.1` | `MIT` | 宽松开源许可 |
| `echarts` | `^5.5.1` | `Apache-2.0` | 保留 NOTICE 声明 |
| `fuse.js` | `^7.0.0` | `Apache-2.0` | 保留 NOTICE 声明 |
| `vue-cropper` / `nprogress` / `vite` / `sass` | 构建及前端运行时 | `MIT` | 宽松开源许可 |
| Nginx 基础镜像 (`frontend/Dockerfile`) | `nginx:1.28-alpine` (原 `1.27-alpine`) | `2-clause BSD` (Nginx) + Alpine 组件 (`MIT`/`BSD`/`GPL` 系统包) | 容器镜像整体再分发需遵守上游基础系统包义务 |

---

## 3. 中心 AI 与独立边缘 Python 依赖（`ai-service/` & `edge-yolo26/`）

| 包名 | 版本范围 / 锁版本 | 许可证 | 风险分级与合规要点 |
| --- | --- | --- | --- |
| `fastapi` / `uvicorn` / `pydantic` / `pydantic-settings` | `>=0.115` / `>=0.32` / `>=2.9` | `MIT` / `BSD-3-Clause` | 宽松 |
| `httpx` / `httpcore` / `psutil` / `pypdf` / `pyyaml` / `numpy` / `pillow` | 见 `uv.lock` | `BSD-3-Clause` / `MIT` / `MIT-CMU` | 宽松 |
| `onnxruntime` | `>=1.19` (`1.32.0`) | `MIT` | 宽松 |
| `opencv-python-headless` | `>=4.10` (`5.1.0.95`) | `Apache-2.0` | 宽松（已使用 headless 版避免 GUI/Qt 依赖） |
| `psycopg` / `psycopg-binary` | `>=3.2` (`3.3.9`) | **`LGPL-3.0-only`** | **重点关注**：`psycopg` 采用 LGPL-3.0；保持通过 Python 动态导入且不静态链接篡改时满足动态链接例外，但分发构建镜像时须附带 LGPL-3.0 声明并保留用户替换库能力 |
| `rfdetr`（可选 GPU 插件 `mod-rfdetr`） | `>=1.0.0` | `Apache-2.0` | 宽松开源（DINOv2 主干同为 Apache-2.0） |
| `ultralytics`（可选 `yolov5`/`yolo26`/`yoloe`/`export`） | `>=8.3` / `>=8.4` | **`AGPL-3.0-only OR Ultralytics-Enterprise`** | **高风险 Copyleft / 双重授权**：详见 [model-license-matrix.md](./model-license-matrix.md) |
| `openvino`（可选 `edge-yolo26`） | `>=2024.4.0` | `Apache-2.0` | 宽松 |

---

## 4. 基础设施镜像

| 组件 | 镜像 / 版本 | 许可证 | 说明 |
| --- | --- | --- | --- |
| PostgreSQL 18 + pgvector | `pgvector/pgvector:pg18` | `PostgreSQL License` | 宽松类 BSD/MIT 许可 |
| Valkey 9 | `valkey/valkey:9-alpine` | `BSD-3-Clause` | Linux Foundation 托管，替代 RSALv2/SSPLv1 Redis，商用友好 |
| OpenJDK 25 | `eclipse-temurin:25-jdk-noble` / `25-jre-noble` | `GPL-2.0 WITH Classpath-exception-2.0` | 应用程序代码不受 GPL 传染 |
| Ollama（可选 `--profile local-q4`） | `ollama/ollama:latest` | `MIT`（服务本体）；具体拉取的模型权重各自独立授权 | 本地服务为 MIT；模型许可按单个 Model Card 核对 |
