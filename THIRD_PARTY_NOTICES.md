# THIRD-PARTY NOTICES — GliHub 3.0

GliHub 3.0 itself is licensed under the MIT License (see `LICENSE`), excluding third-party dependencies, container base images, and external AI model weights, which remain subject to their respective upstream licenses.

---

## 1. Permissive Software Dependencies (MIT / BSD / Apache-2.0 / PostgreSQL)
- **Spring Boot / Spring Framework / Spring Security / SpringDoc OpenAPI / MyBatis / HikariCP / Flyway Community / Apache POI 5.4.1 / Fastjson2 2.0.66 / JJWT 0.13.0 / Kaptcha**: Apache License 2.0
- **PostgreSQL JDBC (`org.postgresql:postgresql`)**: BSD 2-Clause License
- **Valkey**: BSD 3-Clause License
- **PostgreSQL 18 & pgvector**: PostgreSQL License
- **Vue 3 / Vite / Element Plus / Pinia / Vue Router / Axios / FastAPI / Uvicorn / Pydantic / ONNX Runtime / NumPy**: MIT / BSD-3-Clause
- **Apache ECharts / Fuse.js / OpenCV (`opencv-python-headless`) / RF-DETR (`rfdetr`)**: Apache License 2.0
- **pypdf**: BSD 3-Clause License
- **cryptography**: Apache License 2.0 OR BSD 3-Clause License

## 2. Weak Copyleft Notice (LGPL / EPL / Classpath Exception)
- **psycopg / psycopg-binary** (`ai-service`): GNU Lesser General Public License v3.0 (`LGPL-3.0-only`). Dynamically imported in Python; users remain free to inspect, modify, or replace the `psycopg` package in the runtime environment.
- **Logback**: Dual-licensed under Eclipse Public License v1.0 (`EPL-1.0`) and `LGPL-2.1-only`.
- **Eclipse Temurin OpenJDK 25**: `GPL-2.0-only WITH Classpath-exception-2.0`.

## 3. Strong Copyleft & Dual-Licensed AI Toolchains / Weights (REVIEW & ACK REQUIRED)
- **Ultralytics (`yolo26n`, `yolov5`, `yoloe` code & weights)**: Dual-licensed under **`AGPL-3.0-only` OR Ultralytics Enterprise Commercial License**. Exporting to ONNX/INT8 or invoking over HTTP/IPC does not automatically remove AGPL-3.0 source-disclosure / network-use obligations. Do NOT distribute or deploy in closed-source commercial production without acquiring an Ultralytics commercial license or switching to Apache-2.0 alternatives (`RF-DETR`).
- **Custom Helmet Model (`yolov5_helmet*.onnx`) & Calibration Samples (`BikesHelmets*`)**: Marked as `REVIEW_REQUIRED` / `UNKNOWN` provenance pending maintainer & legal verification.

For full package inventories and legal review checklists, see:
- `docs/compliance/third-party-licenses.md`
- `docs/compliance/model-license-matrix.md`
