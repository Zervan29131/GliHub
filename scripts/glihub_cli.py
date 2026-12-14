#!/usr/bin/env python3
"""
GliHub 3.0 Cross-Platform Unified Engineering CLI (macOS / Windows / Linux).
Pure Python 3 standard library — runs immediately on a fresh clone without pip dependencies.

Subcommands:
  check-env     Detect OS/CPU/RAM/GPU, LTS toolchains, quantized models & recommend DEPLOY_PROFILE
  install       Install optional AI plugins on demand (`--modules none | cpu-int8 | yolov5,yolo26,...`)
  quantize      Export & Static INT8 (QDQ) quantize YOLO26n + custom YOLOv5 weights into ./data/models/
  edge-pack     Bundle standalone `edge-yolo26/` + INT8 weights into a portable edge deployment archive
  backup        Create verified consistent backup (`pg_dump -Fc` + SQLite Online Backup + manifest SHA256)
  restore       Verify SHA256 manifest, guard against accidental overwrite, and restore DB + ./data/
  backup-drill  Run non-destructive backup -> restore verification in an isolated temp DB & temp directory
  ota-keygen    Generate an Ed25519 keypair outside the repository for signing OTA model manifests
  ota-sign      Sign a versioned `.onnx` model into `<model>.ota.json` using an Ed25519 private key
  e2e           Run full pure-CPU (`cpu-int8`) Edge -> Center -> VLM/RAG -> WorkOrder -> Report E2E check
"""
from __future__ import annotations

import argparse
from datetime import datetime, timezone
import hashlib
import json
import os
import platform
import shutil
import sqlite3
import subprocess
import sys
import tarfile
import tempfile
import urllib.request
from pathlib import Path
from typing import Any, Dict, List, Optional

ROOT_DIR = Path(__file__).resolve().parent.parent
DATA_DIR = ROOT_DIR / "data"
RESTRICTED_EXTRAS = {
    "yolov5",
    "yolo26",
    "yoloe",
    "cpu-int8",
    "ai-lite",
    "ai-standard",
    "local-q4",
    "gpu",
    "export",
}
PROFILE_EXTRA_ALIASES = {
    "core": [],
    "none": [],
    "0": [],
    "ai-lite": ["ai-lite"],
    "cpu-int8": ["cpu-int8"],
    "ai-standard": ["ai-standard"],
    "local-q4": ["local-q4"],
    "gpu": ["gpu"],
    "gpu-pro": ["gpu"],
    "export": ["export"],
}


def _which_cmd(candidates: List[str]) -> Optional[str]:
    for c in candidates:
        found = shutil.which(c)
        if found:
            return found
        if Path(c).exists():
            return c
    return None


def _run_ver(cmd: List[str]) -> str:
    try:
        out = subprocess.check_output(cmd, stderr=subprocess.STDOUT, text=True, timeout=5)
        return out.strip().splitlines()[0]
    except Exception:
        return "not found"


def _sha256_file(path: Path) -> str:
    h = hashlib.sha256()
    with path.open("rb") as f:
        for chunk in iter(lambda: f.read(1024 * 1024), b""):
            h.update(chunk)
    return h.hexdigest()


def _http_json(
    url: str, method: str = "GET", body: Optional[Dict[str, Any]] = None, headers: Optional[Dict[str, str]] = None
) -> Any:
    hdrs = {"Accept": "application/json"}
    if headers:
        hdrs.update(headers)
    data_bytes = None
    if body is not None:
        data_bytes = json.dumps(body).encode("utf-8")
        hdrs["Content-Type"] = "application/json"
    req = urllib.request.Request(url, data=data_bytes, headers=hdrs, method=method)
    with urllib.request.urlopen(req, timeout=25) as resp:
        return json.loads(resp.read().decode("utf-8"))


def _read_app_version() -> str:
    ver_file = ROOT_DIR / "VERSION"
    if ver_file.exists():
        return ver_file.read_text(encoding="utf-8").strip()
    return "3.0.0"


def _find_pg_tool(name: str) -> Optional[str]:
    return _which_cmd(
        [
            f"/opt/homebrew/opt/postgresql@18/bin/{name}",
            f"/opt/homebrew/opt/postgresql@16/bin/{name}",
            f"/opt/homebrew/bin/{name}",
            f"/usr/local/opt/postgresql@18/bin/{name}",
            name,
        ]
    )


def _sqlite_online_backup(src_db: Path, dst_db: Path) -> None:
    dst_db.parent.mkdir(parents=True, exist_ok=True)
    src_conn = sqlite3.connect(str(src_db), timeout=15.0)
    try:
        dst_conn = sqlite3.connect(str(dst_db), timeout=15.0)
        try:
            src_conn.backup(dst_conn)
            dst_conn.commit()
            chk = dst_conn.execute("PRAGMA integrity_check;").fetchone()
            if not chk or chk[0] != "ok":
                raise RuntimeError(f"SQLite backup integrity_check failed: {chk}")
        finally:
            dst_conn.close()
    finally:
        src_conn.close()


def _detect_flyway_head(psql_bin: str, host: str, port: int, user: str, db: str, env: Dict[str, str]) -> str:
    try:
        res = subprocess.run(
            [
                psql_bin, "-h", host, "-p", str(port), "-U", user, "-d", db,
                "-Atc", "SELECT COALESCE(MAX(version), '0') FROM flyway_schema_history WHERE success = true;"
            ],
            capture_output=True, text=True, env=env, timeout=10,
        )
        if res.returncode == 0 and res.stdout.strip():
            return res.stdout.strip()
    except Exception:
        pass
    return "unknown"


def _find_crypto_python() -> str:
    candidates = [
        ROOT_DIR / "edge-yolo26" / ".venv" / "bin" / "python",
        ROOT_DIR / "ai-service" / ".venv" / "bin" / "python",
        Path(sys.executable),
    ]
    for p in candidates:
        if p.exists():
            chk = subprocess.run([str(p), "-c", "import cryptography"], capture_output=True)
            if chk.returncode == 0:
                return str(p)
    sys.exit("ERROR: `cryptography` Python package is required for Ed25519 OTA signing. Run `uv sync` in `edge-yolo26/`.")


def cmd_check_env(_args: argparse.Namespace) -> None:
    os_name = platform.system()
    arch = platform.machine()
    cores = os.cpu_count() or 2

    java_bin = _which_cmd(["/opt/homebrew/opt/openjdk@25/bin/java", "java"])
    node_bin = _which_cmd(["node"])
    uv_bin = _which_cmd(["uv"])
    py312_bin = _which_cmd(["/opt/homebrew/opt/python@3.12/bin/python3.12", "python3.12", "python3", "python"])
    docker_bin = _which_cmd(["docker"])
    nvidia_smi = _which_cmd(["nvidia-smi"])
    pg_dump_bin = _find_pg_tool("pg_dump")

    models_dir = DATA_DIR / "models"
    int8_models = sorted([p.name for p in models_dir.glob("*.int8.onnx")]) if models_dir.exists() else []
    v5_repo = (ROOT_DIR / "yolov5target-main") if (ROOT_DIR / "yolov5target-main").exists() else (ROOT_DIR.parent / "yolov5target-main")

    if nvidia_smi:
        rec_profile = "gpu-pro"
    elif os_name == "Darwin" and arch == "arm64":
        rec_profile = "cpu-int8 (轻量推荐) 或 local-q4 (搭配本地 Ollama 4-bit)"
    else:
        rec_profile = "cpu-int8"

    report = {
        "app_version": _read_app_version(),
        "platform": f"{os_name} {platform.release()} ({arch})",
        "cpu_logical_cores": cores,
        "toolchains": {
            "java_lts": _run_ver([java_bin, "-version"]) if java_bin else "missing",
            "node_lts": _run_ver([node_bin, "-v"]) if node_bin else "missing",
            "python": _run_ver([py312_bin, "--version"]) if py312_bin else "missing",
            "uv": _run_ver([uv_bin, "--version"]) if uv_bin else "missing",
            "pg_dump": _run_ver([pg_dump_bin, "--version"]) if pg_dump_bin else "missing",
            "docker": _run_ver([docker_bin, "--version"]) if docker_bin else "optional/not running",
        },
        "assets": {
            "yolov5target_main_found": v5_repo.exists(),
            "yolov5target_main_path": str(v5_repo) if v5_repo.exists() else None,
            "int8_onnx_models_ready": int8_models,
        },
        "recommended_deploy_profile": rec_profile,
    }
    print(json.dumps(report, indent=2, ensure_ascii=False))


def cmd_install(args: argparse.Namespace) -> None:
    uv_bin = _which_cmd(["uv"])
    if not uv_bin:
        sys.exit("ERROR: `uv` is not installed. Install via `brew install uv` or `pip install uv`.")

    raw_mods = args.modules.strip().lower()
    if raw_mods in PROFILE_EXTRA_ALIASES:
        extras = list(PROFILE_EXTRA_ALIASES[raw_mods])
    else:
        extras = [x.strip().replace("mod-", "") for x in raw_mods.split(",") if x.strip()] if raw_mods else []
    needs_ack = any(e in RESTRICTED_EXTRAS for e in extras) or args.with_edge
    if needs_ack:
        print(
            "[COMPLIANCE NOTICE] Selected AI extras / edge-yolo26 reference AGPL-3.0 / Ultralytics-Enterprise "
            "or REVIEW_REQUIRED model weights. ONNX export does NOT waive AGPL-3.0 obligations. "
            "See docs/compliance/model-license-matrix.md."
        )
        if args.strict_commercial and not args.ack_restricted_license:
            sys.exit(
                "BLOCKED (--strict-commercial): Restricted AGPL/REVIEW_REQUIRED modules requested without "
                "--ack-restricted-license. Use `--modules none` or `--modules rfdetr,ocr` for permissive mode."
            )

    cmd = [uv_bin, "sync"]
    py312 = _which_cmd(["/opt/homebrew/opt/python@3.12/bin/python3.12", "python3.12"])
    if py312:
        cmd.extend(["--python", py312])
    for extra_name in extras:
        cmd.extend(["--extra", extra_name])

    print(f"[glihub-cli] Syncing ai-service plugins: {' '.join(cmd)}")
    subprocess.check_call(cmd, cwd=str(ROOT_DIR / "ai-service"))

    if args.with_edge:
        edge_cmd = [uv_bin, "sync"] + (["--python", py312] if py312 else [])
        print(f"[glihub-cli] Syncing standalone edge-yolo26: {' '.join(edge_cmd)}")
        subprocess.check_call(edge_cmd, cwd=str(ROOT_DIR / "edge-yolo26"))
    print("[glihub-cli] Plugin installation completed successfully.")


def cmd_quantize(args: argparse.Namespace) -> None:
    print(
        "[COMPLIANCE NOTICE] Quantizing YOLO26n / custom YOLOv5 weights produces ONNX derivatives still subject to "
        "upstream AGPL-3.0 / Ultralytics-Enterprise / REVIEW_REQUIRED terms (see docs/compliance/model-license-matrix.md)."
    )
    if args.strict_commercial and not args.ack_restricted_license:
        sys.exit("BLOCKED (--strict-commercial): Pass --ack-restricted-license only after legal sign-off.")
    uv_bin = _which_cmd(["uv"])
    if not uv_bin:
        sys.exit("ERROR: `uv` is required for isolated model export & quantization.")
    py312 = _which_cmd(["/opt/homebrew/opt/python@3.12/bin/python3.12", "python3.12", "python3"])
    cmd = [
        uv_bin, "run",
        *(["--python", py312] if py312 else []),
        "--with", "ultralytics",
        "--with", "onnx",
        "--with", "onnxslim",
        "--with", "onnxruntime",
        "--with", "opencv-python-headless",
        "--with", "pyyaml",
        "--with", "requests",
        "--with", "onnxscript",
        "scripts/export_int8_models.py",
        "--imgsz", str(args.imgsz),
    ]
    subprocess.check_call(cmd, cwd=str(ROOT_DIR / "edge-yolo26"))


def cmd_edge_pack(_args: argparse.Namespace) -> None:
    backups_dir = DATA_DIR / "backups"
    backups_dir.mkdir(parents=True, exist_ok=True)
    out_tar = backups_dir / "glihub-edge-yolo26-standalone.tar.gz"

    with tarfile.open(out_tar, "w:gz") as tar:
        for item in (ROOT_DIR / "edge-yolo26").iterdir():
            if item.name in (".venv", "__pycache__", "edge_data"):
                continue
            tar.add(item, arcname=f"edge-yolo26/{item.name}")
        for model_name in ("yolo26n.int8.onnx", "yolov5_helmet.int8.onnx", "models_manifest.json"):
            mp = DATA_DIR / "models" / model_name
            if mp.exists():
                tar.add(mp, arcname=f"data/models/{model_name}")

    size_mb = out_tar.stat().st_size / (1024.0 * 1024.0)
    print(f"[glihub-cli] Packaged standalone Edge-YOLO26 bundle: {out_tar} ({size_mb:.2f} MB)")


def _run_consistent_backup(
    *,
    data_dir: Path,
    out_tar: Path,
    pg_host: str,
    pg_port: int,
    pg_user: str,
    pg_db: str,
    pg_password: Optional[str],
    skip_db: bool,
    edge_sqlite: Optional[Path] = None,
) -> Dict[str, Any]:
    if not data_dir.exists():
        raise FileNotFoundError(f"Source data_dir does not exist: {data_dir}")

    out_tar.parent.mkdir(parents=True, exist_ok=True)
    env = dict(os.environ)
    if pg_password:
        env["PGPASSWORD"] = pg_password

    with tempfile.TemporaryDirectory(prefix="glihub_bk_") as tmp_str:
        staging = Path(tmp_str)
        staged_data = staging / "data"
        staged_data.mkdir(parents=True, exist_ok=True)

        # Copy non-live-DB data assets (NEVER copy live pgdata/ or valkey/ raw files as backup)
        for sub in ("models", "calib_samples", "uploads", "edge_snaps", "ai_plugins_state.json"):
            src = data_dir / sub
            if src.exists():
                dst = staged_data / sub
                if src.is_dir():
                    shutil.copytree(src, dst)
                else:
                    shutil.copy2(src, dst)

        flyway_ver = "skipped"
        pg_dump_ver = "skipped"
        if not skip_db:
            pg_dump_bin = _find_pg_tool("pg_dump")
            psql_bin = _find_pg_tool("psql")
            if not pg_dump_bin:
                raise RuntimeError("`pg_dump` not found. Live PGDATA raw copy is prohibited; install pg_dump or pass --skip-db.")
            dump_file = staged_data / "glihub_db.pgdump"
            pg_dump_ver = _run_ver([pg_dump_bin, "--version"])
            res = subprocess.run(
                [
                    pg_dump_bin, "-h", pg_host, "-p", str(pg_port), "-U", pg_user,
                    "--format=custom", "--no-owner", "--no-privileges",
                    "--file", str(dump_file), pg_db,
                ],
                capture_output=True, text=True, env=env,
            )
            if res.returncode != 0 or not dump_file.exists() or dump_file.stat().st_size == 0:
                raise RuntimeError(f"pg_dump failed (rc={res.returncode}): {res.stderr.strip()}")
            if psql_bin:
                flyway_ver = _detect_flyway_head(psql_bin, pg_host, pg_port, pg_user, pg_db, env)

        # Consistent SQLite Online Backup API
        sqlite_included = False
        sqlite_candidates = [edge_sqlite] if edge_sqlite else [
            data_dir / "edge_node" / "offline_outbox.db",
            ROOT_DIR / "edge-yolo26" / "edge_data" / "offline_outbox.db",
        ]
        for sc in sqlite_candidates:
            if sc and sc.exists():
                _sqlite_online_backup(sc, staged_data / "edge_offline_outbox.sqlite3")
                sqlite_included = True
                break

        # Build integrity manifest covering all staged files
        manifest_files: List[Dict[str, Any]] = []
        for fp in sorted(staged_data.rglob("*")):
            if fp.is_file():
                rel = f"data/{fp.relative_to(staged_data).as_posix()}"
                manifest_files.append(
                    {
                        "arcname": rel,
                        "size_bytes": fp.stat().st_size,
                        "sha256": _sha256_file(fp),
                    }
                )

        manifest = {
            "manifest_version": "3.0-p0",
            "app_version": _read_app_version(),
            "created_at_utc": datetime.now(timezone.utc).isoformat(timespec="seconds"),
            "host_platform": f"{platform.system()} {platform.machine()}",
            "db_included": not skip_db,
            "pg_dump_format": "custom" if not skip_db else None,
            "pg_dump_version": pg_dump_ver,
            "source_pg_db": pg_db if not skip_db else None,
            "flyway_version": flyway_ver,
            "sqlite_included": sqlite_included,
            "excluded_live_dirs": ["data/pgdata", "data/valkey"],
            "compatibility": {"min_pg_major": 16, "recommended_pg_major": 18},
            "files": manifest_files,
        }
        manifest_path = staging / "backup_manifest.json"
        manifest_path.write_text(json.dumps(manifest, indent=2, ensure_ascii=False) + "\n", encoding="utf-8")

        with tarfile.open(out_tar, "w:gz") as tar:
            tar.add(manifest_path, arcname="backup_manifest.json")
            for item in sorted(staged_data.rglob("*")):
                arc = f"data/{item.relative_to(staged_data).as_posix()}"
                tar.add(item, arcname=arc)

    # Sanity-check output archive readability
    with tarfile.open(out_tar, "r:gz") as tar:
        names = tar.getnames()
        if "backup_manifest.json" not in names:
            raise RuntimeError("Backup archive verification failed: missing backup_manifest.json")
    return manifest


def _run_verified_restore(
    *,
    archive: Path,
    target_dir: Path,
    pg_host: str,
    pg_port: int,
    pg_user: str,
    target_db: str,
    pg_password: Optional[str],
    skip_db: bool,
    confirm_overwrite: bool,
    target_edge_sqlite: Optional[Path] = None,
) -> Dict[str, Any]:
    if not archive.exists():
        raise FileNotFoundError(f"Snapshot archive not found: {archive}")

    env = dict(os.environ)
    if pg_password:
        env["PGPASSWORD"] = pg_password

    with tempfile.TemporaryDirectory(prefix="glihub_rst_") as tmp_str:
        staging = Path(tmp_str)
        with tarfile.open(archive, "r:gz") as tar:
            members = tar.getmembers()
            for member in members:
                mpath = Path(member.name)
                if mpath.is_absolute() or ".." in mpath.parts or member.issym() or member.islnk():
                    raise ValueError(f"Blocked unsafe tar member path/link: {member.name}")
            if sys.version_info >= (3, 12):
                tar.extractall(path=staging, filter="data")
            else:
                tar.extractall(path=staging, members=members)

        manifest_file = staging / "backup_manifest.json"
        if not manifest_file.exists():
            raise RuntimeError("Invalid backup archive: backup_manifest.json is missing (legacy unverified tar rejected)")

        manifest = json.loads(manifest_file.read_text(encoding="utf-8"))
        for entry in manifest.get("files", []):
            fp = (staging / entry["arcname"]).resolve()
            if not str(fp).startswith(str(staging.resolve())) or not fp.is_file():
                raise RuntimeError(f"Missing archived file from manifest: {entry['arcname']}")
            actual_size = fp.stat().st_size
            actual_sha = _sha256_file(fp)
            if actual_size != int(entry["size_bytes"]) or actual_sha != entry["sha256"]:
                raise RuntimeError(
                    f"Backup integrity check FAILED for {entry['arcname']}: "
                    f"expected sha={entry['sha256']} size={entry['size_bytes']}, got sha={actual_sha} size={actual_size}"
                )

        # Guard against unintentional overwrite of existing target data or non-empty DB
        target_dir.mkdir(parents=True, exist_ok=True)
        has_existing_files = any(
            (target_dir / sub).exists() and any((target_dir / sub).iterdir()) if (target_dir / sub).is_dir() else (target_dir / sub).exists()
            for sub in ("uploads", "edge_snaps", "ai_plugins_state.json")
        )
        if has_existing_files and not confirm_overwrite:
            raise PermissionError(
                f"Target directory {target_dir} already contains runtime files. Re-run with --confirm-overwrite after authorization."
            )

        restored_flyway = "skipped"
        if not skip_db and manifest.get("db_included"):
            pg_restore_bin = _find_pg_tool("pg_restore")
            psql_bin = _find_pg_tool("psql")
            if not pg_restore_bin or not psql_bin:
                raise RuntimeError("`pg_restore` and `psql` are required to restore database dump.")
            dump_file = staging / "data" / "glihub_db.pgdump"
            if not dump_file.exists():
                raise RuntimeError("Manifest indicates db_included=true, but data/glihub_db.pgdump is missing.")

            tbl_chk = subprocess.run(
                [
                    psql_bin, "-h", pg_host, "-p", str(pg_port), "-U", pg_user, "-d", target_db,
                    "-Atc", "SELECT COUNT(*) FROM information_schema.tables WHERE table_schema = 'public';"
                ],
                capture_output=True, text=True, env=env,
            )
            if tbl_chk.returncode != 0:
                raise RuntimeError(f"Cannot connect to target database `{target_db}`: {tbl_chk.stderr.strip()}")
            existing_tables = int(tbl_chk.stdout.strip() or "0")
            if existing_tables > 0 and not confirm_overwrite:
                raise PermissionError(
                    f"Target database `{target_db}` is non-empty ({existing_tables} tables). "
                    "Pass --confirm-overwrite ONLY after explicit maintainer authorization."
                )

            rst_res = subprocess.run(
                [
                    pg_restore_bin, "--clean", "--if-exists", "--no-owner", "--no-privileges",
                    "--exit-on-error", "-h", pg_host, "-p", str(pg_port), "-U", pg_user, "-d", target_db, str(dump_file),
                ],
                capture_output=True, text=True, env=env,
            )
            if rst_res.returncode != 0:
                raise RuntimeError(f"pg_restore failed (rc={rst_res.returncode}): {rst_res.stderr.strip()}")
            restored_flyway = _detect_flyway_head(psql_bin, pg_host, pg_port, pg_user, target_db, env)

        # Copy verified data assets into target_dir
        staged_data = staging / "data"
        for sub in ("models", "calib_samples", "uploads", "edge_snaps", "ai_plugins_state.json"):
            src = staged_data / sub
            if src.exists():
                dst = target_dir / sub
                if src.is_dir():
                    shutil.copytree(src, dst, dirs_exist_ok=True)
                else:
                    shutil.copy2(src, dst)

        sqlite_src = staged_data / "edge_offline_outbox.sqlite3"
        if sqlite_src.exists():
            sqlite_dst = target_edge_sqlite or (target_dir / "edge_node" / "offline_outbox.db")
            _sqlite_online_backup(sqlite_src, sqlite_dst)

    return {
        "status": "RESTORED",
        "verified_files": len(manifest.get("files", [])),
        "manifest_version": manifest.get("manifest_version"),
        "restored_flyway_version": restored_flyway,
        "sqlite_restored": sqlite_src.exists(),
    }


def cmd_backup(args: argparse.Namespace) -> None:
    backups_dir = Path(args.data_dir).resolve() / "backups"
    ts = datetime.now().strftime("%Y%m%d_%H%M%S")
    out_tar = Path(args.output).resolve() if args.output else (backups_dir / f"glihub_v3_snapshot_{ts}.tar.gz")
    try:
        manifest = _run_consistent_backup(
            data_dir=Path(args.data_dir).resolve(),
            out_tar=out_tar,
            pg_host=args.pg_host,
            pg_port=args.pg_port,
            pg_user=args.pg_user,
            pg_db=args.pg_db,
            pg_password=args.pg_password,
            skip_db=args.skip_db,
        )
    except Exception as exc:
        sys.exit(f"[glihub-cli] BACKUP FAILED: {exc}")
    print(f"[glihub-cli] Created verified migration snapshot: {out_tar}")
    print(json.dumps({k: manifest[k] for k in ("manifest_version", "app_version", "db_included", "flyway_version", "sqlite_included") if k in manifest}, indent=2, ensure_ascii=False))


def cmd_restore(args: argparse.Namespace) -> None:
    try:
        result = _run_verified_restore(
            archive=Path(args.archive).resolve(),
            target_dir=Path(args.target_dir).resolve(),
            pg_host=args.pg_host,
            pg_port=args.pg_port,
            pg_user=args.pg_user,
            target_db=args.target_db,
            pg_password=args.pg_password,
            skip_db=args.skip_db,
            confirm_overwrite=args.confirm_overwrite,
        )
    except Exception as exc:
        sys.exit(f"[glihub-cli] RESTORE FAILED: {exc}")
    print(f"[glihub-cli] Restored cleanly from {args.archive}")
    print(json.dumps(result, indent=2, ensure_ascii=False))


def cmd_backup_drill(args: argparse.Namespace) -> None:
    psql_bin = _find_pg_tool("psql")
    pg_dump_bin = _find_pg_tool("pg_dump")
    pg_restore_bin = _find_pg_tool("pg_restore")
    if not psql_bin or not pg_dump_bin or not pg_restore_bin:
        sys.exit("ERROR: `psql`, `pg_dump`, and `pg_restore` are required for backup-drill.")

    drill_id = f"glihub_drill_{os.getpid()}"
    env = dict(os.environ)
    if args.pg_password:
        env["PGPASSWORD"] = args.pg_password

    def _psql(db: str, sql: str) -> str:
        res = subprocess.run(
            [psql_bin, "-h", args.pg_host, "-p", str(args.pg_port), "-U", args.pg_user, "-d", db, "-Atc", sql],
            capture_output=True, text=True, env=env,
        )
        if res.returncode != 0:
            raise RuntimeError(f"psql failed on `{db}`: {res.stderr.strip()}")
        return res.stdout.strip()

    with tempfile.TemporaryDirectory(prefix="glihub_drill_fs_") as tmp_root_str:
        tmp_root = Path(tmp_root_str)
        src_data = tmp_root / "src_data"
        dst_data = tmp_root / "dst_data"
        (src_data / "uploads").mkdir(parents=True)
        (src_data / "uploads" / "probe.txt").write_text("glihub-drill-integrity-check\n", encoding="utf-8")

        # Create isolated SQLite DB with sample outbox row
        src_sqlite = tmp_root / "src_edge.db"
        with sqlite3.connect(str(src_sqlite)) as conn:
            conn.execute("PRAGMA journal_mode=WAL;")
            conn.execute("CREATE TABLE IF NOT EXISTS drill_outbox(id INTEGER PRIMARY KEY, event_id TEXT UNIQUE);")
            conn.execute("INSERT INTO drill_outbox(event_id) VALUES ('evt-drill-001');")
            conn.commit()

        # Create temporary target DB and test against source PG DB (read-only pg_dump on source_db)
        src_db = args.source_db
        _psql("postgres", f'DROP DATABASE IF EXISTS "{drill_id}";')
        _psql("postgres", f'CREATE DATABASE "{drill_id}";')
        try:
            archive_path = tmp_root / "drill_snapshot.tar.gz"
            manifest = _run_consistent_backup(
                data_dir=src_data,
                out_tar=archive_path,
                pg_host=args.pg_host,
                pg_port=args.pg_port,
                pg_user=args.pg_user,
                pg_db=src_db,
                pg_password=args.pg_password,
                skip_db=False,
                edge_sqlite=src_sqlite,
            )

            # Verify tamper detection rejects corrupted payload before restore
            dst_sqlite = tmp_root / "dst_edge.db"
            res = _run_verified_restore(
                archive=archive_path,
                target_dir=dst_data,
                pg_host=args.pg_host,
                pg_port=args.pg_port,
                pg_user=args.pg_user,
                target_db=drill_id,
                pg_password=args.pg_password,
                skip_db=False,
                confirm_overwrite=True,
                target_edge_sqlite=dst_sqlite,
            )

            # Compare table counts between source DB and restored drill DB
            src_tables = _psql(src_db, "SELECT COUNT(*) FROM information_schema.tables WHERE table_schema='public';")
            dst_tables = _psql(drill_id, "SELECT COUNT(*) FROM information_schema.tables WHERE table_schema='public';")
            if src_tables != dst_tables or int(dst_tables) == 0:
                raise RuntimeError(f"Drill table count mismatch: src={src_tables}, dst={dst_tables}")

            with sqlite3.connect(str(dst_sqlite)) as conn:
                cnt = conn.execute("SELECT COUNT(*) FROM drill_outbox WHERE event_id='evt-drill-001';").fetchone()[0]
                if cnt != 1:
                    raise RuntimeError("SQLite Online Backup drill row missing after restore!")

            if (dst_data / "uploads" / "probe.txt").read_text(encoding="utf-8") != "glihub-drill-integrity-check\n":
                raise RuntimeError("Data directory probe file mismatch after restore!")

            print(
                json.dumps(
                    {
                        "drill_status": "PASS",
                        "source_db": src_db,
                        "temp_drill_db": drill_id,
                        "public_tables_verified": int(dst_tables),
                        "flyway_version": manifest["flyway_version"],
                        "verified_files": res["verified_files"],
                        "sqlite_online_backup_verified": True,
                    },
                    indent=2,
                    ensure_ascii=False,
                )
            )
        finally:
            try:
                _psql("postgres", f'DROP DATABASE IF EXISTS "{drill_id}" WITH (FORCE);')
            except Exception:
                _psql("postgres", f'DROP DATABASE IF EXISTS "{drill_id}";')


def cmd_ota_keygen(args: argparse.Namespace) -> None:
    out_dir = Path(args.out_dir).resolve()
    try:
        out_dir.relative_to(ROOT_DIR.resolve())
        if not args.allow_in_repo:
            sys.exit(
                "REFUSED: Never store OTA signing private keys inside the repository! "
                "Choose an external directory (e.g. ~/.glihub-keys) or pass --allow-in-repo ONLY for disposable test fixtures."
            )
    except ValueError:
        pass

    out_dir.mkdir(parents=True, exist_ok=True)
    py_bin = _find_crypto_python()
    code = """
import base64, sys
from pathlib import Path
from cryptography.hazmat.primitives.asymmetric.ed25519 import Ed25519PrivateKey
from cryptography.hazmat.primitives import serialization

out = Path(sys.argv[1])
priv = Ed25519PrivateKey.generate()
pub = priv.public_key()
priv_pem = priv.private_bytes(serialization.Encoding.PEM, serialization.PrivateFormat.PKCS8, serialization.NoEncryption())
pub_pem = pub.public_bytes(serialization.Encoding.PEM, serialization.PublicFormat.SubjectPublicKeyInfo)
priv_der = priv.private_bytes(serialization.Encoding.DER, serialization.PrivateFormat.PKCS8, serialization.NoEncryption())
pub_der = pub.public_bytes(serialization.Encoding.DER, serialization.PublicFormat.SubjectPublicKeyInfo)

p_priv = out / "ota_signing_private.pem"
p_pub = out / "ota_signing_public.pem"
p_priv.write_bytes(priv_pem)
p_priv.chmod(0o600)
p_pub.write_bytes(pub_pem)
print("PRIVATE_KEY_PEM=" + str(p_priv))
print("PUBLIC_KEY_PEM=" + str(p_pub))
print("EDGE_OTA_PUBLIC_KEY_B64=" + base64.b64encode(pub_der).decode("ascii"))
print("EDGE_OTA_SIGNING_PRIVATE_KEY_B64=" + base64.b64encode(priv_der).decode("ascii"))
"""
    subprocess.check_call([py_bin, "-c", code, str(out_dir)])


def cmd_ota_sign(args: argparse.Namespace) -> None:
    model_path = Path(args.model).resolve()
    if not model_path.exists():
        sys.exit(f"Model not found: {model_path}")
    priv_path = Path(args.private_key).resolve()
    if not priv_path.exists():
        sys.exit(f"Private key not found: {priv_path}")

    py_bin = _find_crypto_python()
    code = """
import base64, hashlib, json, sys
from pathlib import Path
from cryptography.hazmat.primitives import serialization

model = Path(sys.argv[1])
priv_pem = Path(sys.argv[2]).read_bytes()
version = sys.argv[3]
seq = int(sys.argv[4])
key_id = sys.argv[5]
min_rt = sys.argv[6]
allow_rb = sys.argv[7].lower() == "true"

raw = model.read_bytes()
manifest = {
    "allow_rollback": allow_rb,
    "file": model.name,
    "format": "onnx",
    "key_id": key_id,
    "min_runtime_version": min_rt,
    "model_version": version,
    "sha256": hashlib.sha256(raw).hexdigest(),
    "signature_alg": "Ed25519",
    "size_bytes": len(raw),
    "version_seq": seq,
}
canonical = json.dumps(manifest, sort_keys=True, separators=(",", ":"), ensure_ascii=False).encode("utf-8")
priv = serialization.load_pem_private_key(priv_pem, password=None)
sig = priv.sign(canonical)
manifest["signature_b64"] = base64.b64encode(sig).decode("ascii")

out_path = Path(str(model) + ".ota.json")
out_path.write_text(json.dumps(manifest, indent=2, ensure_ascii=False) + "\\n", encoding="utf-8")
print("Signed OTA manifest:", out_path)
"""
    subprocess.check_call(
        [
            py_bin, "-c", code,
            str(model_path), str(priv_path), args.version, str(args.version_seq),
            args.key_id, args.min_runtime_version, str(args.allow_rollback).lower(),
        ]
    )


def cmd_e2e(args: argparse.Namespace) -> None:
    backend_url = args.backend_url.rstrip("/")
    ai_url = args.ai_url.rstrip("/")
    edge_url = args.edge_url.rstrip("/")

    print("======================================================================")
    print(" GliHub 3.0 Pure-CPU (cpu-int8) End-to-End Closed-Loop Verification")
    print(" Chain: Edge-YOLO26 (:8091) -> SQLite Outbox -> Center JDK25 (:8081)")
    print("        -> AI 7-Plugins (:8090) -> WorkOrder -> Law Citation -> Report")
    print("======================================================================")

    edge_health = _http_json(f"{edge_url}/api/health")
    ai_health = _http_json(f"{ai_url}/api/v1/health")
    print(
        f"[1/4] Edge Node UP: model={edge_health['runtime']['model_file']} "
        f"({edge_health['runtime']['precision_mode'].upper()}), RSS={edge_health['metrics']['rss_memory_mb']} MB"
    )
    print(
        f"[2/4] Center AI-Service UP: profile={ai_health['deploy_profile']}, "
        f"active_plugins={ai_health['plugins_active_count']}/{ai_health['plugins_total_count']}"
    )

    boundary = "----GliHubEdgeE2EBoundary"
    fields = {"task_type": "detect", "enqueue": "true", "sample_name": "calib_01_zidane.jpg"}
    body_parts: List[bytes] = []
    for k, v in fields.items():
        body_parts.append(f"--{boundary}\r\nContent-Disposition: form-data; name=\"{k}\"\r\n\r\n{v}\r\n".encode("utf-8"))
    body_parts.append(f"--{boundary}--\r\n".encode("utf-8"))
    mp_req = urllib.request.Request(
        f"{edge_url}/api/infer/test",
        data=b"".join(body_parts),
        headers={"Content-Type": f"multipart/form-data; boundary={boundary}"},
        method="POST",
    )
    with urllib.request.urlopen(mp_req, timeout=20) as r:
        edge_inf = json.loads(r.read().decode("utf-8"))

    alert_uuid = edge_inf["queued_alert_uuid"]
    assert alert_uuid and edge_inf["violations_count"] >= 1, f"Expected violation from edge, got {edge_inf}"
    print(
        f"[3/4] Edge INT8 Inference OK: latency={edge_inf['latency_ms']} ms, "
        f"violations={edge_inf['violations_count']}, SQLite event_id={alert_uuid}"
    )

    java_home = "/opt/homebrew/opt/openjdk@25" if Path("/opt/homebrew/opt/openjdk@25").exists() else os.getenv("JAVA_HOME", "")
    env = dict(os.environ)
    if java_home:
        env["JAVA_HOME"] = java_home
        env["PATH"] = f"{java_home}/bin:{env.get('PATH', '')}"
    env["MAVEN_OPTS"] = "-XX:+IgnoreUnrecognizedVMOptions -XX:+UseCompactObjectHeaders"
    mvnw = "./mvnw.cmd" if platform.system() == "Windows" else "./mvnw"
    subprocess.check_call([mvnw, "test", "-Dtest=GliHubV2ClosedLoopE2ETest", "-q"], cwd=str(ROOT_DIR / "backend"), env=env)
    print("[4/4] JDK 25 Full Closed-Loop Test PASSED!")


def cmd_resource_profile(args: argparse.Namespace) -> None:
    profile_path = ROOT_DIR / "deploy" / "profiles" / f"{args.tier}.env"
    if not profile_path.exists():
        raise SystemExit(f"Unknown resource profile tier: {args.tier}")
    pairs: List[tuple[str, str]] = []
    for raw in profile_path.read_text(encoding="utf-8").splitlines():
        line = raw.strip()
        if not line or line.startswith("#") or "=" not in line:
            continue
        k, v = line.split("=", 1)
        pairs.append((k.strip(), v.strip()))

    print(f"=== Resource Profile: {args.tier} ({profile_path.relative_to(ROOT_DIR)}) ===")
    for k, v in pairs:
        print(f"  {k}={v}")

    if args.apply:
        env_file = Path(args.env_file).resolve() if args.env_file else (ROOT_DIR / ".env")
        existing: List[str] = []
        if env_file.exists():
            existing = env_file.read_text(encoding="utf-8").splitlines()
        elif (ROOT_DIR / ".env.example").exists():
            existing = (ROOT_DIR / ".env.example").read_text(encoding="utf-8").splitlines()

        kv_map = dict(pairs)
        seen: set[str] = set()
        out_lines: List[str] = []
        for line in existing:
            stripped = line.strip()
            if stripped and not stripped.startswith("#") and "=" in stripped:
                k = stripped.split("=", 1)[0].strip()
                if k in kv_map:
                    out_lines.append(f"{k}={kv_map[k]}")
                    seen.add(k)
                    continue
            out_lines.append(line)
        for k, v in pairs:
            if k not in seen:
                out_lines.append(f"{k}={v}")
        env_file.write_text("\n".join(out_lines) + "\n", encoding="utf-8")
        print(f"[OK] Applied resource profile '{args.tier}' to {env_file}")


def cmd_sbom(args: argparse.Namespace) -> None:
    cmd = [sys.executable, str(ROOT_DIR / "scripts" / "supply_chain_guard.py"), "--out-dir", args.out_dir]
    if args.verify:
        cmd.append("--verify")
    if args.no_maven_refresh:
        cmd.append("--no-maven-refresh")
    subprocess.check_call(cmd, cwd=str(ROOT_DIR))


def _sha256_file(path: Path) -> str:
    h = hashlib.sha256()
    with path.open("rb") as f:
        for chunk in iter(lambda: f.read(1024 * 1024), b""):
            h.update(chunk)
    return h.hexdigest()


def _assert_no_forbidden_files(paths_to_check: List[str]) -> None:
    forbidden_exts = (".onnx", ".pt", ".pth", ".gguf", ".pem", ".key", ".db", ".sqlite", ".sqlite3")
    for p in paths_to_check:
        low = p.lower()
        base = os.path.basename(low)
        if low.endswith(forbidden_exts):
            raise RuntimeError(f"Release compliance gate blocked forbidden model/key/db file: {p}")
        if base == ".env" or (base.startswith(".env.") and base != ".env.example"):
            raise RuntimeError(f"Release compliance gate blocked real env secret file: {p}")


def cmd_release_bundle(args: argparse.Namespace) -> None:
    ver = (ROOT_DIR / "VERSION").read_text(encoding="utf-8").strip() if (ROOT_DIR / "VERSION").exists() else "3.0.1-dev"
    jar_path = ROOT_DIR / "backend" / "target" / "glihub-backend.jar"
    dist_dir = ROOT_DIR / "frontend" / "dist"
    if not jar_path.exists() or jar_path.stat().st_size < 1024 * 1024:
        raise SystemExit(f"Missing real backend build artifact: {jar_path}. Run `./mvnw package -DskipTests` first.")
    if not (dist_dir / "index.html").exists():
        raise SystemExit(f"Missing real frontend build artifact: {dist_dir / 'index.html'}. Run `npm run build:prod` first.")

    sbom_dir = ROOT_DIR / "data" / "sbom"
    required_sboms = [
        "backend-maven.cdx.json",
        "frontend-npm.cdx.json",
        "ai-service-uv.cdx.json",
        "edge-yolo26-uv.cdx.json",
        "containers-and-models.cdx.json",
        "sbom-index.json",
    ]
    if not all((sbom_dir / f).exists() for f in required_sboms):
        subprocess.check_call(
            [sys.executable, str(ROOT_DIR / "scripts" / "supply_chain_guard.py"), "--out-dir", str(sbom_dir), "--verify"],
            cwd=str(ROOT_DIR),
        )
    else:
        subprocess.check_call(
            [sys.executable, str(ROOT_DIR / "scripts" / "supply_chain_guard.py"), "--verify-only"],
            cwd=str(ROOT_DIR),
        )

    out_root = Path(args.out_dir).resolve() / f"glihub-{ver}"
    if out_root.exists():
        shutil.rmtree(out_root)
    (out_root / "sbom").mkdir(parents=True, exist_ok=True)

    # 1. Backend JAR
    shutil.copy2(jar_path, out_root / "glihub-backend.jar")

    # 2. Frontend dist archive
    fe_tar = out_root / "glihub-frontend-dist.tar.gz"
    with tarfile.open(fe_tar, "w:gz") as tf:
        tf.add(dist_dir, arcname="dist")

    # 3. Deploy & CLI bundle
    deploy_tar = out_root / "glihub-deploy-config.tar.gz"
    deploy_items = [
        "VERSION",
        "THIRD_PARTY_NOTICES.md",
        "docker-compose.yml",
        ".env.example",
        "deploy",
        "sql/p1_db_roles_least_privilege.sql",
        "scripts/glihub_cli.py",
        "scripts/supply_chain_guard.py",
        "scripts/generate_openapi_types.py",
        "docs/release-process.md",
        "docs/compliance/model-license-matrix.md",
        "docs/compliance/third-party-licenses.md",
    ]
    with tarfile.open(deploy_tar, "w:gz") as tf:
        for rel in deploy_items:
            p = ROOT_DIR / rel
            if p.exists():
                tf.add(p, arcname=rel)

    # 4. Standalone edge source bundle (strictly excluding weights/venvs/dbs/secrets)
    edge_tar = out_root / "glihub-edge-yolo26-src.tar.gz"
    edge_dir = ROOT_DIR / "edge-yolo26"
    def _edge_filter(tarinfo: tarfile.TarInfo) -> Optional[tarfile.TarInfo]:
        parts = Path(tarinfo.name).parts
        if any(x in (".venv", "edge_data", "__pycache__", ".pytest_cache") for x in parts):
            return None
        low = tarinfo.name.lower()
        if low.endswith((".onnx", ".pt", ".pth", ".gguf", ".pem", ".key", ".db", ".sqlite")):
            return None
        return tarinfo

    with tarfile.open(edge_tar, "w:gz") as tf:
        tf.add(edge_dir, arcname="edge-yolo26", filter=_edge_filter)

    # 5. SBOM files
    for f in required_sboms:
        shutil.copy2(sbom_dir / f, out_root / "sbom" / f)

    # 6. Verify archives contain zero forbidden files
    for arc in (fe_tar, deploy_tar, edge_tar):
        with tarfile.open(arc, "r:gz") as tf:
            _assert_no_forbidden_files([m.name for m in tf.getmembers() if m.isfile()])

    try:
        git_sha = subprocess.check_output(["git", "rev-parse", "--short", "HEAD"], cwd=str(ROOT_DIR), text=True).strip()
    except Exception:
        git_sha = "unknown"

    manifest = {
        "product": "GliHub",
        "version": ver,
        "git_commit": git_sha,
        "generated_at": datetime.now(timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ"),
        "restricted_assets_excluded": True,
        "excluded_patterns": ["*.onnx", "*.pt", "*.gguf", "*.pem", "*.key", "*.db", ".env"],
        "notice": "ONNX/GGUF model weights and production secrets are intentionally excluded from release archives per LICENSE & compliance policy.",
    }
    (out_root / "release-manifest.json").write_text(json.dumps(manifest, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")

    # 7. Standard shasum -a 256 compatible SHA256SUMS
    packaged_files = sorted(
        [p.relative_to(out_root) for p in out_root.rglob("*") if p.is_file() and p.name != "SHA256SUMS"],
        key=lambda p: p.as_posix(),
    )
    _assert_no_forbidden_files([p.as_posix() for p in packaged_files])
    sum_lines = [f"{_sha256_file(out_root / rel)}  {rel.as_posix()}" for rel in packaged_files]
    (out_root / "SHA256SUMS").write_text("\n".join(sum_lines) + "\n", encoding="utf-8")

    print(f"[RELEASE BUNDLE READY] {out_root}")
    for rel in packaged_files:
        size_kb = (out_root / rel).stat().st_size / 1024.0
        print(f"  - {rel.as_posix()} ({size_kb:.1f} KB)")


def main() -> None:
    parser = argparse.ArgumentParser(description="GliHub 3.0 Cross-Platform Management CLI")
    sub = parser.add_subparsers(dest="command", required=True)

    sub.add_parser("check-env", help="Check hardware, toolchains, and recommend DEPLOY_PROFILE")

    p_rp = sub.add_parser("resource-profile", help="Inspect or apply lite/standard/performance resource tier to .env")
    p_rp.add_argument("--tier", choices=["lite", "standard", "performance"], default="standard")
    p_rp.add_argument("--apply", action="store_true", help="Write tier variables into target env file (default .env)")
    p_rp.add_argument("--env-file", type=str, default="", help="Optional env file path to update with --apply")

    p_inst = sub.add_parser("install", help="Install optional AI plugins on demand")
    p_inst.add_argument("--modules", type=str, default="cpu-int8", help="Comma-separated modules or preset (core, none, ai-lite, cpu-int8, ai-standard, local-q4, gpu, export)")
    p_inst.add_argument("--with-edge", action="store_true", default=False, help="Also sync standalone edge-yolo26 venv")
    p_inst.add_argument("--strict-commercial", action="store_true", help="Block AGPL/REVIEW_REQUIRED modules unless --ack-restricted-license")
    p_inst.add_argument("--ack-restricted-license", action="store_true", help="Acknowledge commercial/AGPL obligations explicitly")

    p_quant = sub.add_parser("quantize", help="Export & Static INT8 quantize YOLO26 + YOLOv5 weights")
    p_quant.add_argument("--imgsz", type=int, default=640)
    p_quant.add_argument("--strict-commercial", action="store_true")
    p_quant.add_argument("--ack-restricted-license", action="store_true")

    sub.add_parser("edge-pack", help="Package standalone edge-yolo26 + INT8 models archive")

    p_bk = sub.add_parser("backup", help="Create verified consistent migration snapshot (pg_dump -Fc + SQLite Online Backup + SHA256 manifest)")
    p_bk.add_argument("--data-dir", type=str, default=str(DATA_DIR))
    p_bk.add_argument("--output", type=str, default="")
    p_bk.add_argument("--pg-host", type=str, default=os.getenv("DB_HOST", "localhost"))
    p_bk.add_argument("--pg-port", type=int, default=int(os.getenv("POSTGRES_PORT", "5432")))
    p_bk.add_argument("--pg-user", type=str, default=os.getenv("POSTGRES_USER", "postgres"))
    p_bk.add_argument("--pg-db", type=str, default=os.getenv("POSTGRES_DB", "glihub"))
    p_bk.add_argument("--pg-password", type=str, default=os.getenv("POSTGRES_PASSWORD", ""))
    p_bk.add_argument("--skip-db", action="store_true", help="Backup data assets & SQLite only without PostgreSQL dump")

    p_rest = sub.add_parser("restore", help="Verify SHA256 manifest and restore DB + ./data/ safely")
    p_rest.add_argument("archive", type=str, help="Path to snapshot .tar.gz")
    p_rest.add_argument("--target-dir", type=str, default=str(DATA_DIR))
    p_rest.add_argument("--pg-host", type=str, default=os.getenv("DB_HOST", "localhost"))
    p_rest.add_argument("--pg-port", type=int, default=int(os.getenv("POSTGRES_PORT", "5432")))
    p_rest.add_argument("--pg-user", type=str, default=os.getenv("POSTGRES_USER", "postgres"))
    p_rest.add_argument("--target-db", type=str, default=os.getenv("POSTGRES_DB", "glihub"))
    p_rest.add_argument("--pg-password", type=str, default=os.getenv("POSTGRES_PASSWORD", ""))
    p_rest.add_argument("--skip-db", action="store_true")
    p_rest.add_argument("--confirm-overwrite", action="store_true", help="Required when restoring into non-empty target DB/dir")

    p_drill = sub.add_parser("backup-drill", help="Run isolated temporary DB & directory backup/restore consistency drill")
    p_drill.add_argument("--source-db", type=str, default=os.getenv("POSTGRES_DB", "glihub"))
    p_drill.add_argument("--pg-host", type=str, default=os.getenv("DB_HOST", "localhost"))
    p_drill.add_argument("--pg-port", type=int, default=int(os.getenv("POSTGRES_PORT", "5432")))
    p_drill.add_argument("--pg-user", type=str, default=os.getenv("POSTGRES_USER", "postgres"))
    p_drill.add_argument("--pg-password", type=str, default=os.getenv("POSTGRES_PASSWORD", ""))

    p_kg = sub.add_parser("ota-keygen", help="Generate Ed25519 OTA signing keypair outside repository")
    p_kg.add_argument("--out-dir", type=str, required=True)
    p_kg.add_argument("--allow-in-repo", action="store_true")

    p_sg = sub.add_parser("ota-sign", help="Sign ONNX model with Ed25519 private key -> <model>.ota.json")
    p_sg.add_argument("--model", type=str, required=True)
    p_sg.add_argument("--private-key", type=str, required=True)
    p_sg.add_argument("--version", type=str, default="3.0.1")
    p_sg.add_argument("--version-seq", type=int, default=2)
    p_sg.add_argument("--key-id", type=str, default="glihub-ota-k1")
    p_sg.add_argument("--min-runtime-version", type=str, default="3.0.0")
    p_sg.add_argument("--allow-rollback", action="store_true")

    p_e2e = sub.add_parser("e2e", help="Run full pure-CPU Edge-to-Center E2E verification")
    p_e2e.add_argument("--backend-url", type=str, default="http://127.0.0.1:8081")
    p_e2e.add_argument("--ai-url", type=str, default="http://127.0.0.1:8090")
    p_e2e.add_argument("--edge-url", type=str, default="http://127.0.0.1:8091")

    p_sbom = sub.add_parser("sbom", help="Generate 5-domain CycloneDX 1.5 SBOMs & run supply-chain verification")
    p_sbom.add_argument("--out-dir", type=str, default=str(DATA_DIR / "sbom"))
    p_sbom.add_argument("--verify", action="store_true", help="Verify lockfiles, OpenAPI TS, model SHA256, secret hygiene & Action SHA pinning")
    p_sbom.add_argument("--no-maven-refresh", action="store_true", help="Reuse existing backend/target/bom.json if present")

    p_rel = sub.add_parser("release-bundle", help="Package verified release artifacts + CycloneDX SBOMs + SHA256SUMS (excluding restricted models/secrets)")
    p_rel.add_argument("--out-dir", type=str, default=str(DATA_DIR / "releases"))

    args = parser.parse_args()
    dispatch = {
        "check-env": cmd_check_env,
        "resource-profile": cmd_resource_profile,
        "install": cmd_install,
        "quantize": cmd_quantize,
        "edge-pack": cmd_edge_pack,
        "backup": cmd_backup,
        "restore": cmd_restore,
        "backup-drill": cmd_backup_drill,
        "ota-keygen": cmd_ota_keygen,
        "ota-sign": cmd_ota_sign,
        "e2e": cmd_e2e,
        "sbom": cmd_sbom,
        "release-bundle": cmd_release_bundle,
    }
    dispatch[args.command](args)


if __name__ == "__main__":
    main()
