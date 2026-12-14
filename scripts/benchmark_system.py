#!/usr/bin/env python3
"""
GliHub 3.0 Empirical System Benchmark Tool (P2-03 & Final Regression).

Measures real host metrics without synthetic extrapolation:
- JVM profiles (`zgc_compact` vs `g1gc_compact` vs `g1gc_nocompact`) against temp PG DB + Redis DB 14:
  startup_ready_ms, idle_rss_mb, load_rss_mb, load_cpu_pct, API P50/P95/P99 latency, RPS, error_rate,
  Actuator Prometheus heap used, GC pause count/sum/max, and HikariCP active/max usage.
- Optional AI Service ONNX inference latency & RSS (via `ai-service/.venv/bin/python`).
- Optional Edge YOLO26 SQLite WAL outbox + ONNX inference latency & RSS (via `edge-yolo26/.venv/bin/python`).
- Artifact footprint sizes (`backend/target/glihub-backend.jar`, `frontend/dist`).
"""
from __future__ import annotations

import argparse
from concurrent.futures import ThreadPoolExecutor, as_completed
from datetime import datetime, timezone
import json
import os
from pathlib import Path
import platform
import re
import shlex
import socket
import statistics
import subprocess
import sys
import time
import urllib.error
import urllib.request
from typing import Any, Dict, List, Optional, Tuple

ROOT_DIR = Path(__file__).resolve().parent.parent


def _percentile(sorted_vals: List[float], p: float) -> float:
    if not sorted_vals:
        return 0.0
    if len(sorted_vals) == 1:
        return round(sorted_vals[0], 3)
    k = (len(sorted_vals) - 1) * (p / 100.0)
    f = int(k)
    c = min(f + 1, len(sorted_vals) - 1)
    if f == c:
        return round(sorted_vals[f], 3)
    return round(sorted_vals[f] + (sorted_vals[c] - sorted_vals[f]) * (k - f), 3)


def _find_free_port() -> int:
    with socket.socket(socket.AF_INET, socket.SOCK_STREAM) as s:
        s.bind(("127.0.0.1", 0))
        return int(s.getsockname()[1])


def _find_java_bin() -> str:
    candidates = [
        "/opt/homebrew/opt/openjdk@25/bin/java",
        os.path.join(os.getenv("JAVA_HOME", ""), "bin", "java") if os.getenv("JAVA_HOME") else "",
        "java",
    ]
    for c in candidates:
        if c and Path(c).exists():
            return c
    return "java"


def _find_pg_tool(name: str) -> str:
    for c in (
        f"/opt/homebrew/opt/postgresql@18/bin/{name}",
        f"/opt/homebrew/opt/postgresql@16/bin/{name}",
        f"/opt/homebrew/bin/{name}",
        name,
    ):
        if Path(c).exists():
            return c
    return name


def _http_call(
    url: str,
    method: str = "GET",
    payload: Optional[Dict[str, Any]] = None,
    headers: Optional[Dict[str, str]] = None,
    timeout: float = 10.0,
) -> Tuple[int, str, float]:
    hdrs = {"Accept": "application/json"}
    if headers:
        hdrs.update(headers)
    body_bytes = None
    if payload is not None:
        body_bytes = json.dumps(payload).encode("utf-8")
        hdrs["Content-Type"] = "application/json"
    req = urllib.request.Request(url, data=body_bytes, headers=hdrs, method=method)
    t0 = time.perf_counter()
    try:
        with urllib.request.urlopen(req, timeout=timeout) as resp:
            raw = resp.read().decode("utf-8", errors="replace")
            return resp.status, raw, (time.perf_counter() - t0) * 1000.0
    except urllib.error.HTTPError as he:
        raw = he.read().decode("utf-8", errors="replace")
        return he.code, raw, (time.perf_counter() - t0) * 1000.0
    except Exception as ex:
        return 0, str(ex), (time.perf_counter() - t0) * 1000.0


def _sample_proc(pid: int) -> Tuple[float, float]:
    try:
        out = subprocess.check_output(["ps", "-o", "rss=,%cpu=", "-p", str(pid)], text=True).strip()
        parts = out.split()
        rss_mb = round(int(parts[0]) / 1024.0, 2) if parts else 0.0
        cpu_pct = round(float(parts[1]), 2) if len(parts) > 1 else 0.0
        return rss_mb, cpu_pct
    except Exception:
        return 0.0, 0.0


def _parse_prometheus_text(prom_text: str) -> Dict[str, Any]:
    heap_used = 0.0
    nonheap_used = 0.0
    gc_count = 0.0
    gc_sum_sec = 0.0
    gc_max_sec = 0.0
    hikari_active = 0.0
    hikari_max = 0.0
    threads_live = 0.0

    for line in prom_text.splitlines():
        if not line or line.startswith("#"):
            continue
        parts = line.rsplit(" ", 1)
        if len(parts) != 2:
            continue
        metric, raw_val = parts
        try:
            val = float(raw_val)
        except ValueError:
            continue
        if metric.startswith("jvm_memory_used_bytes{") and 'area="heap"' in metric:
            heap_used += val
        elif metric.startswith("jvm_memory_used_bytes{") and 'area="nonheap"' in metric:
            nonheap_used += val
        elif metric.startswith("jvm_gc_pause_seconds_count"):
            gc_count += val
        elif metric.startswith("jvm_gc_pause_seconds_sum"):
            gc_sum_sec += val
        elif metric.startswith("jvm_gc_pause_seconds_max"):
            gc_max_sec = max(gc_max_sec, val)
        elif metric.startswith("hikaricp_connections_active"):
            hikari_active = max(hikari_active, val)
        elif metric.startswith("hikaricp_connections_max"):
            hikari_max = max(hikari_max, val)
        elif metric.startswith("jvm_threads_live_threads"):
            threads_live = val

    return {
        "jvm_heap_used_mb": round(heap_used / (1024.0 * 1024.0), 2),
        "jvm_nonheap_used_mb": round(nonheap_used / (1024.0 * 1024.0), 2),
        "jvm_threads_live": round(threads_live, 0),
        "gc_pause_count": int(round(gc_count)),
        "gc_pause_sum_ms": round(gc_sum_sec * 1000.0, 3),
        "gc_pause_max_ms": round(gc_max_sec * 1000.0, 3),
        "hikari_active": round(hikari_active, 2),
        "hikari_max": round(hikari_max, 0),
        "hikari_utilization_pct": round((hikari_active / hikari_max) * 100.0, 2) if hikari_max > 0 else 0.0,
    }


def _ensure_temp_pg_and_redis(db_name: str, pg_host: str, pg_port: int, pg_user: str, redis_db: int) -> None:
    psql = _find_pg_tool("psql")
    exists_cmd = [psql, "-h", pg_host, "-p", str(pg_port), "-U", pg_user, "-d", "postgres", "-tAc", f"SELECT 1 FROM pg_database WHERE datname='{db_name}';"]
    out = subprocess.check_output(exists_cmd, text=True).strip()
    if out != "1":
        subprocess.check_call([psql, "-h", pg_host, "-p", str(pg_port), "-U", pg_user, "-d", "postgres", "-c", f"CREATE DATABASE {db_name};"])
    if subprocess.run(["redis-cli", "-n", str(redis_db), "FLUSHDB"], stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL).returncode != 0:
        pass


def _disable_captcha_in_temp_db(db_name: str, pg_host: str, pg_port: int, pg_user: str, redis_db: int) -> None:
    psql = _find_pg_tool("psql")
    subprocess.run(
        [
            psql, "-h", pg_host, "-p", str(pg_port), "-U", pg_user, "-d", db_name,
            "-c", "UPDATE sys_config SET config_value = 'false' WHERE config_key = 'sys.account.captchaEnabled';",
        ],
        stdout=subprocess.DEVNULL,
        stderr=subprocess.DEVNULL,
    )
    subprocess.run(["redis-cli", "-n", str(redis_db), "DEL", "sys_config:sys.account.captchaEnabled"], stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)


JVM_PROFILES: Dict[str, List[str]] = {
    "zgc_compact": [
        "-XX:+IgnoreUnrecognizedVMOptions",
        "-XX:+UseCompactObjectHeaders",
        "-XX:+UseZGC",
        "-Xms256m",
        "-Xmx768m",
    ],
    "g1gc_compact": [
        "--enable-native-access=ALL-UNNAMED",
        "-XX:+IgnoreUnrecognizedVMOptions",
        "-XX:+UseContainerSupport",
        "-XX:+UseCompactObjectHeaders",
        "-XX:+UseG1GC",
        "-XX:MaxGCPauseMillis=50",
        "-XX:InitialRAMPercentage=25.0",
        "-XX:MaxRAMPercentage=65.0",
        "-Xmx512m",
        "-XX:MaxDirectMemorySize=128m",
    ],
    "g1gc_nocompact": [
        "--enable-native-access=ALL-UNNAMED",
        "-XX:+IgnoreUnrecognizedVMOptions",
        "-XX:+UseContainerSupport",
        "-XX:-UseCompactObjectHeaders",
        "-XX:+UseG1GC",
        "-XX:MaxGCPauseMillis=50",
        "-XX:InitialRAMPercentage=25.0",
        "-XX:MaxRAMPercentage=65.0",
        "-Xmx512m",
        "-XX:MaxDirectMemorySize=128m",
    ],
}


def benchmark_jvm_profile(
    profile_name: str,
    jvm_flags: List[str],
    jar_path: Path,
    db_name: str,
    pg_host: str,
    pg_port: int,
    pg_user: str,
    pg_password: str,
    redis_db: int,
    total_requests: int,
    concurrency: int,
) -> Dict[str, Any]:
    java_bin = _find_java_bin()
    port = _find_free_port()
    base_url = f"http://127.0.0.1:{port}"
    log_path = ROOT_DIR / "data" / "eval" / f"bench_{profile_name}.log"
    log_path.parent.mkdir(parents=True, exist_ok=True)

    env = dict(os.environ)
    env.update(
        {
            "SERVER_PORT": str(port),
            "DB_URL": f"jdbc:postgresql://{pg_host}:{pg_port}/{db_name}",
            "DB_USERNAME": pg_user,
            "DB_PASSWORD": pg_password,
            "REDIS_DB": str(redis_db),
            "AI_SERVICE_URL": "http://127.0.0.1:19999",
            "EDGE_MASTER_KEY": "p2-bench-master-key-32bytes-minimum",
            "JWT_SECRET": "p2-bench-jwt-secret-key-32bytes-minimum!!",
            "FLYWAY_ENABLED": "true",
        }
    )

    _disable_captcha_in_temp_db(db_name, pg_host, pg_port, pg_user, redis_db)

    cmd = [java_bin, *jvm_flags, "-jar", str(jar_path)]
    with log_path.open("w", encoding="utf-8") as logf:
        t_start = time.perf_counter()
        proc = subprocess.Popen(cmd, cwd=str(ROOT_DIR / "backend"), env=env, stdout=logf, stderr=subprocess.STDOUT)
        try:
            ready = False
            startup_ms = 0.0
            deadline = time.perf_counter() + 45.0
            while time.perf_counter() < deadline:
                if proc.poll() is not None:
                    raise RuntimeError(f"Backend exited early ({proc.returncode}) for profile {profile_name}; see {log_path}")
                code, _, _ = _http_call(f"{base_url}/actuator/health/readiness", timeout=1.5)
                if code == 200:
                    startup_ms = round((time.perf_counter() - t_start) * 1000.0, 1)
                    ready = True
                    break
                time.sleep(0.15)
            if not ready:
                raise TimeoutError(f"Backend readiness timeout (>45s) for profile {profile_name}")

            # Ensure captcha disabled on freshly migrated DB and clean DB 14 key
            _disable_captcha_in_temp_db(db_name, pg_host, pg_port, pg_user, redis_db)

            time.sleep(1.5)
            idle_rss_mb, idle_cpu_pct = _sample_proc(proc.pid)

            code, login_body, _ = _http_call(
                f"{base_url}/login",
                method="POST",
                payload={"username": "admin", "password": "admin123"},
                timeout=5.0,
            )
            token = ""
            if code == 200:
                try:
                    token = str(json.loads(login_body).get("token", ""))
                except Exception:
                    token = ""
            if not token:
                raise RuntimeError(f"Benchmark admin login failed on {profile_name}: HTTP {code} -> {login_body[:300]}")

            auth_hdr = {"Authorization": f"Bearer {token}"}
            workloads = [
                ("GET", f"{base_url}/actuator/health", None, None),
                ("POST", f"{base_url}/ehs/evaluate/compute", {"evalMethod": "DOW", "inputs": {"mf": 21, "f1": 1.65, "f2": 1.45, "cFactor": 0.82}}, auth_hdr),
                ("POST", f"{base_url}/ehs/evaluate/compute", {"evalMethod": "LEC", "inputs": {"l": 3, "e": 6, "c": 15}}, auth_hdr),
                ("POST", f"{base_url}/ehs/evaluate/compute", {"evalMethod": "TNT", "inputs": {"wf": 1200, "qf": 46000, "alpha": 0.04, "qtnt": 4520}}, auth_hdr),
                ("GET", f"{base_url}/ehs/vision/alerts", None, auth_hdr),
                ("GET", f"{base_url}/ehs/hazard/profiles", None, auth_hdr),
            ]

            # Warm-up 18 requests before measurement
            for i in range(18):
                m, u, p, h = workloads[i % len(workloads)]
                _http_call(u, method=m, payload=p, headers=h, timeout=5.0)

            latencies: List[float] = []
            errors = 0
            t_load_start = time.perf_counter()
            with ThreadPoolExecutor(max_workers=concurrency) as pool:
                futs = []
                for i in range(total_requests):
                    m, u, p, h = workloads[i % len(workloads)]
                    futs.append(pool.submit(_http_call, u, m, p, h, 8.0))
                for f in as_completed(futs):
                    status_code, _, lat_ms = f.result()
                    latencies.append(lat_ms)
                    if status_code < 200 or status_code >= 300:
                        errors += 1
            load_elapsed = max(0.001, time.perf_counter() - t_load_start)
            load_rss_mb, load_cpu_pct = _sample_proc(proc.pid)

            prom_headers = dict(auth_hdr)
            prom_headers["Accept"] = "text/plain"
            prom_code, prom_text, _ = _http_call(f"{base_url}/actuator/prometheus", headers=prom_headers, timeout=5.0)
            prom_metrics = _parse_prometheus_text(prom_text) if prom_code == 200 else {"prometheus_http": prom_code}

            latencies.sort()
            return {
                "profile": profile_name,
                "jvm_flags": " ".join(jvm_flags),
                "startup_ready_ms": startup_ms,
                "idle_rss_mb": idle_rss_mb,
                "idle_cpu_pct": idle_cpu_pct,
                "load_rss_mb": load_rss_mb,
                "load_cpu_pct": load_cpu_pct,
                "requests_total": total_requests,
                "concurrency": concurrency,
                "errors": errors,
                "error_rate_pct": round((errors / total_requests) * 100.0, 2),
                "throughput_rps": round(total_requests / load_elapsed, 2),
                "api_latency_ms": {
                    "mean": round(statistics.mean(latencies), 3),
                    "p50": _percentile(latencies, 50.0),
                    "p95": _percentile(latencies, 95.0),
                    "p99": _percentile(latencies, 99.0),
                    "max": round(max(latencies), 3),
                },
                "actuator_metrics": prom_metrics,
            }
        finally:
            if proc.poll() is None:
                proc.terminate()
                try:
                    proc.wait(timeout=10)
                except subprocess.TimeoutExpired:
                    proc.kill()
                    proc.wait(timeout=5)


def benchmark_python_ai_and_edge() -> Dict[str, Any]:
    out: Dict[str, Any] = {}
    ai_py = ROOT_DIR / "ai-service" / ".venv" / "bin" / "python"
    edge_py = ROOT_DIR / "edge-yolo26" / ".venv" / "bin" / "python"
    calib = sorted((ROOT_DIR / "data" / "calib_samples").glob("*.jpg"))
    sample_img = str(calib[0]) if calib else ""
    onnx_model = ROOT_DIR / "data" / "models" / "yolo26n.int8.onnx"

    if ai_py.exists() and sample_img and onnx_model.exists():
        script = f"""
import json, time, os, psutil
from pathlib import Path
from plugins.mod_yolo26.plugin import Yolo26Plugin
manifest = json.loads(Path("plugins/mod_yolo26/manifest.json").read_text(encoding="utf-8"))
p = Yolo26Plugin(manifest)
t0 = time.perf_counter()
res_warm = p.predict(Path({json.dumps(sample_img)}), conf_thres=0.25)
cold_ms = (time.perf_counter() - t0) * 1000.0
lats = []
for _ in range(10):
    t1 = time.perf_counter()
    p.predict(Path({json.dumps(sample_img)}), conf_thres=0.25)
    lats.append((time.perf_counter() - t1) * 1000.0)
lats.sort()
rss_mb = psutil.Process(os.getpid()).memory_info().rss / (1024 * 1024)
print(json.dumps({{
    "model": "yolo26n.int8.onnx",
    "cold_infer_ms": round(cold_ms, 2),
    "warm_p50_ms": round(lats[len(lats)//2], 2),
    "warm_p95_ms": round(lats[int(len(lats)*0.95)], 2),
    "rss_mb": round(rss_mb, 2),
}}))
"""
        try:
            raw = subprocess.check_output([str(ai_py), "-c", script], cwd=str(ROOT_DIR / "ai-service"), text=True, timeout=60)
            out["ai_service_ort_cpu"] = json.loads(raw.strip().splitlines()[-1])
        except Exception as ex:
            out["ai_service_ort_cpu"] = {"error": str(ex)}

    if edge_py.exists() and sample_img and onnx_model.exists():
        script = f"""
import json, tempfile, time, os, cv2, psutil
from pathlib import Path
from core.precision_runtime import OnnxYoloEngine
from sync.offline_queue import OfflineAlertQueue

img = cv2.imread({json.dumps(sample_img)})
eng = OnnxYoloEngine(model_path=Path({json.dumps(str(onnx_model))}), precision_mode="int8", cpu_threads=2)
t0 = time.perf_counter()
eng.infer(img, task_type="detect", conf_thres=0.25)
cold_ms = (time.perf_counter() - t0) * 1000.0
lats = []
for _ in range(10):
    t1 = time.perf_counter()
    eng.infer(img, task_type="detect", conf_thres=0.25)
    lats.append((time.perf_counter() - t1) * 1000.0)
lats.sort()
rss_mb = psutil.Process(os.getpid()).memory_info().rss / (1024 * 1024)
with tempfile.TemporaryDirectory() as td:
    ob = OfflineAlertQueue(db_path=Path(td)/"ob.db")
    ev_lats = []
    for i in range(25):
        te = time.perf_counter()
        ob.enqueue(
            channel_code="ch-01",
            dept_id=103,
            place_type="PRODUCTION",
            hazard_id=1,
            task_type="detect",
            model_name="yolo26n.int8.onnx",
            captured_at="2026-12-13 19:55:00",
            detections=[{{"label": "person", "score": 0.91}}],
            alert_uuid=f"bench-{{i}}",
            event_id=f"bench-{{i}}",
            severity="HIGH",
        )
        ev_lats.append((time.perf_counter() - te) * 1000.0)
    ev_lats.sort()
print(json.dumps({{
    "model": "yolo26n.int8.onnx",
    "cold_infer_ms": round(cold_ms, 2),
    "warm_p50_ms": round(lats[len(lats)//2], 2),
    "warm_p95_ms": round(lats[int(len(lats)*0.95)], 2),
    "outbox_enqueue_p95_ms": round(ev_lats[int(len(ev_lats)*0.95)], 3),
    "rss_mb": round(rss_mb, 2),
}}))
"""
        try:
            raw = subprocess.check_output([str(edge_py), "-c", script], cwd=str(ROOT_DIR / "edge-yolo26"), text=True, timeout=60)
            out["edge_yolo26"] = json.loads(raw.strip().splitlines()[-1])
        except Exception as ex:
            out["edge_yolo26"] = {"error": str(ex)}

    return out


def measure_artifacts() -> Dict[str, Any]:
    jar = ROOT_DIR / "backend" / "target" / "glihub-backend.jar"
    dist = ROOT_DIR / "frontend" / "dist"
    dist_bytes = sum(p.stat().st_size for p in dist.rglob("*") if p.is_file()) if dist.exists() else 0
    return {
        "backend_jar_mb": round(jar.stat().st_size / (1024.0 * 1024.0), 2) if jar.exists() else 0.0,
        "frontend_dist_mb": round(dist_bytes / (1024.0 * 1024.0), 2),
    }


def main() -> None:
    ap = argparse.ArgumentParser(description="GliHub 3.0 Empirical System Benchmark")
    ap.add_argument("--mode", choices=["jvm-compare", "single"], default="jvm-compare")
    ap.add_argument("--profiles", default="zgc_compact,g1gc_compact,g1gc_nocompact")
    ap.add_argument("--db-name", default="glihub_p2_test")
    ap.add_argument("--pg-host", default="localhost")
    ap.add_argument("--pg-port", type=int, default=5432)
    ap.add_argument("--pg-user", default="postgres")
    ap.add_argument("--pg-password", default="postgres")
    ap.add_argument("--redis-db", type=int, default=14)
    ap.add_argument("--requests", type=int, default=240)
    ap.add_argument("--concurrency", type=int, default=12)
    ap.add_argument("--skip-python", action="store_true")
    ap.add_argument("--out", default="data/eval/p2_benchmark_report.json")
    args = ap.parse_args()

    jar_path = ROOT_DIR / "backend" / "target" / "glihub-backend.jar"
    if not jar_path.exists():
        raise SystemExit(f"Missing {jar_path}; run `./mvnw clean package -DskipTests` first.")

    _ensure_temp_pg_and_redis(args.db_name, args.pg_host, args.pg_port, args.pg_user, args.redis_db)

    selected = [p.strip() for p in args.profiles.split(",") if p.strip()]
    jvm_results: Dict[str, Any] = {}
    for pname in selected:
        if pname not in JVM_PROFILES:
            raise SystemExit(f"Unknown JVM profile: {pname}")
        print(f"[Benchmark] Running JVM profile: {pname} ({args.requests} reqs, c={args.concurrency})...", flush=True)
        res = benchmark_jvm_profile(
            profile_name=pname,
            jvm_flags=JVM_PROFILES[pname],
            jar_path=jar_path,
            db_name=args.db_name,
            pg_host=args.pg_host,
            pg_port=args.pg_port,
            pg_user=args.pg_user,
            pg_password=args.pg_password,
            redis_db=args.redis_db,
            total_requests=args.requests,
            concurrency=args.concurrency,
        )
        jvm_results[pname] = res
        print(
            f"  -> startup={res['startup_ready_ms']}ms, idle_rss={res['idle_rss_mb']}MB, "
            f"load_rss={res['load_rss_mb']}MB, P50={res['api_latency_ms']['p50']}ms, "
            f"P95={res['api_latency_ms']['p95']}ms, P99={res['api_latency_ms']['p99']}ms, "
            f"RPS={res['throughput_rps']}, GC={res['actuator_metrics'].get('gc_pause_count')}x/{res['actuator_metrics'].get('gc_pause_sum_ms')}ms",
            flush=True,
        )

    subprocess.run(["redis-cli", "-n", str(args.redis_db), "FLUSHDB"], stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)

    report: Dict[str, Any] = {
        "generated_at": datetime.now(timezone.utc).isoformat(),
        "host": {
            "system": platform.system(),
            "release": platform.release(),
            "machine": platform.machine(),
            "cpu_count": os.cpu_count(),
            "java_version": subprocess.check_output([_find_java_bin(), "-version"], stderr=subprocess.STDOUT, text=True).splitlines()[0],
        },
        "artifacts": measure_artifacts(),
        "jvm_profiles": jvm_results,
    }
    if not args.skip_python:
        print("[Benchmark] Running AI Service & Edge YOLO26 benchmarks...", flush=True)
        report["python_subsystems"] = benchmark_python_ai_and_edge()

    out_path = ROOT_DIR / args.out
    out_path.parent.mkdir(parents=True, exist_ok=True)
    out_path.write_text(json.dumps(report, indent=2, ensure_ascii=False), encoding="utf-8")
    print(f"[Benchmark] Report saved to {args.out}")


if __name__ == "__main__":
    main()
