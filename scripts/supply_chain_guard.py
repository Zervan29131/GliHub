#!/usr/bin/env python3
"""
GliHub 3.0 P2-04 Supply Chain, CycloneDX 1.5 SBOM Generator & Release Guard.

Generates 5-domain CycloneDX 1.5 SBOMs:
  1. backend-maven.cdx.json (Maven CycloneDX plugin via ./mvnw -P sbom)
  2. frontend-npm.cdx.json (frontend/package-lock.json)
  3. ai-service-uv.cdx.json (ai-service/uv.lock)
  4. edge-yolo26-uv.cdx.json (edge-yolo26/uv.lock)
  5. containers-and-models.cdx.json (Dockerfiles + docker-compose.yml + data/models/models_manifest.json)

Runs 5 automated verification gates when invoked with --verify.
"""
from __future__ import annotations

import argparse
from datetime import date, datetime, timezone
import hashlib
import json
import os
from pathlib import Path
import platform
import re
import shutil
import subprocess
import sys
try:
    import tomllib  # type: ignore
except ImportError:
    tomllib = None  # Python < 3.11 fallback parser used below
import uuid

ROOT_DIR = Path(__file__).resolve().parent.parent


def sha256_file(path: Path) -> str:
    h = hashlib.sha256()
    with path.open("rb") as f:
        for chunk in iter(lambda: f.read(1024 * 1024), b""):
            h.update(chunk)
    return h.hexdigest()


def read_version() -> str:
    vfile = ROOT_DIR / "VERSION"
    return vfile.read_text(encoding="utf-8").strip() if vfile.exists() else "3.0.1-dev"


def _cdx_envelope(component_name: str, component_version: str, components: list[dict]) -> dict:
    return {
        "bomFormat": "CycloneDX",
        "specVersion": "1.5",
        "serialNumber": f"urn:uuid:{uuid.uuid4()}",
        "version": 1,
        "metadata": {
            "timestamp": datetime.now(timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ"),
            "tools": [
                {
                    "vendor": "GliHub",
                    "name": "glihub-supply-chain-guard",
                    "version": component_version,
                }
            ],
            "component": {
                "type": "application",
                "name": component_name,
                "version": component_version,
            },
        },
        "components": components,
    }


def generate_backend_maven_sbom(out_dir: Path, refresh: bool = True) -> dict:
    target_bom = ROOT_DIR / "backend" / "target" / "bom.json"
    out_file = out_dir / "backend-maven.cdx.json"

    if refresh or not target_bom.exists():
        env = dict(os.environ)
        if not env.get("JAVA_HOME") and Path("/opt/homebrew/opt/openjdk@25").exists():
            env["JAVA_HOME"] = "/opt/homebrew/opt/openjdk@25"
            env["PATH"] = f"{env['JAVA_HOME']}/bin:{env.get('PATH', '')}"
        mvnw = "./mvnw.cmd" if platform.system() == "Windows" else "./mvnw"
        subprocess.run(
            [mvnw, "-B", "-P", "sbom", "org.cyclonedx:cyclonedx-maven-plugin:makeAggregateBom", "-DskipTests", "-q"],
            cwd=str(ROOT_DIR / "backend"),
            env=env,
            check=True,
        )

    if not target_bom.exists():
        raise FileNotFoundError(f"Expected Maven CycloneDX output not found: {target_bom}")

    shutil.copyfile(target_bom, out_file)
    data = json.loads(out_file.read_text(encoding="utf-8"))
    comps = data.get("components", [])
    return {
        "file": out_file.name,
        "domain": "backend-java",
        "components_count": len(comps),
        "sha256": sha256_file(out_file),
    }


def generate_frontend_npm_sbom(out_dir: Path) -> dict:
    lock_path = ROOT_DIR / "frontend" / "package-lock.json"
    if not lock_path.exists():
        raise FileNotFoundError(f"Missing frontend lockfile: {lock_path}")
    raw = json.loads(lock_path.read_text(encoding="utf-8"))
    packages = raw.get("packages", {})
    seen: set[tuple[str, str]] = set()
    components: list[dict] = []

    for pkg_key, meta in sorted(packages.items()):
        if not pkg_key or not isinstance(meta, dict):
            continue
        name = meta.get("name")
        if not name:
            # Strip nested node_modules/ prefixes from package-lock v3 path key
            parts = pkg_key.split("node_modules/")
            name = parts[-1]
        version = str(meta.get("version", ""))
        if not name or not version:
            continue
        ident = (name, version)
        if ident in seen:
            continue
        seen.add(ident)
        comp: dict = {
            "type": "library",
            "name": name,
            "version": version,
            "purl": f"pkg:npm/{name.replace('@', '%40')}@{version}",
            "scope": "optional" if meta.get("dev") else "required",
        }
        lic = meta.get("license")
        if isinstance(lic, str) and lic.strip():
            comp["licenses"] = [{"license": {"id": lic.strip()}}]
        integrity = meta.get("integrity")
        if isinstance(integrity, str) and integrity.startswith("sha512-"):
            comp["properties"] = [{"name": "npm:integrity", "value": integrity}]
        components.append(comp)

    out_file = out_dir / "frontend-npm.cdx.json"
    doc = _cdx_envelope("glihub-frontend", str(raw.get("version", read_version())), components)
    out_file.write_text(json.dumps(doc, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    return {
        "file": out_file.name,
        "domain": "frontend-npm",
        "components_count": len(components),
        "sha256": sha256_file(out_file),
    }


def _parse_uv_lock_packages(text: str) -> list[dict]:
    if tomllib is not None:
        return tomllib.loads(text).get("package", [])
    pkgs: list[dict] = []
    cur: dict | None = None
    in_pkg = False
    for raw in text.splitlines():
        line = raw.strip()
        if line == "[[package]]":
            if cur and cur.get("name") and cur.get("version"):
                pkgs.append(cur)
            cur = {}
            in_pkg = True
        elif line.startswith("[") and line != "[[package]]":
            if cur and cur.get("name") and cur.get("version"):
                pkgs.append(cur)
                cur = None
            in_pkg = False
        elif in_pkg and cur is not None and "=" in line:
            k, v = [p.strip() for p in line.split("=", 1)]
            if k in ("name", "version") and v.startswith('"') and v.endswith('"'):
                cur[k] = v[1:-1]
    if cur and cur.get("name") and cur.get("version"):
        pkgs.append(cur)
    return pkgs


def generate_uv_sbom(lock_path: Path, app_name: str, out_file: Path) -> dict:
    if not lock_path.exists():
        raise FileNotFoundError(f"Missing Python uv.lock: {lock_path}")
    components: list[dict] = []
    for pkg in _parse_uv_lock_packages(lock_path.read_text(encoding="utf-8")):
        name = str(pkg.get("name", ""))
        version = str(pkg.get("version", ""))
        if not name or not version:
            continue
        components.append(
            {
                "type": "library",
                "name": name,
                "version": version,
                "purl": f"pkg:pypi/{name.lower()}@{version}",
            }
        )

    doc = _cdx_envelope(app_name, read_version(), components)
    out_file.write_text(json.dumps(doc, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    return {
        "file": out_file.name,
        "domain": app_name,
        "components_count": len(components),
        "sha256": sha256_file(out_file),
    }


def generate_containers_and_models_sbom(out_dir: Path) -> dict:
    components: list[dict] = []
    seen_images: set[str] = set()

    for df in [
        ROOT_DIR / "backend" / "Dockerfile",
        ROOT_DIR / "frontend" / "Dockerfile",
        ROOT_DIR / "ai-service" / "Dockerfile",
        ROOT_DIR / "edge-yolo26" / "Dockerfile.edge",
    ]:
        if not df.exists():
            continue
        for line in df.read_text(encoding="utf-8").splitlines():
            m = re.match(r"^\s*FROM\s+([^\s]+)", line, flags=re.IGNORECASE)
            if m:
                img = m.group(1)
                if img not in seen_images:
                    seen_images.add(img)
                    components.append(
                        {
                            "type": "container",
                            "name": img.split(":")[0],
                            "version": img.split(":", 1)[1] if ":" in img else "latest",
                            "purl": f"pkg:oci/{img.replace('/', '%2F').replace(':', '@')}",
                            "properties": [{"name": "source_file", "value": str(df.relative_to(ROOT_DIR))}],
                        }
                    )

    compose_path = ROOT_DIR / "docker-compose.yml"
    if compose_path.exists():
        for line in compose_path.read_text(encoding="utf-8").splitlines():
            m = re.search(r"image:\s*\$\{[^:}]+:-([^}]+)\}|^\s*image:\s*([^\s#]+)", line)
            if m:
                img = (m.group(1) or m.group(2) or "").strip().strip("'\"")
                if img and img not in seen_images:
                    seen_images.add(img)
                    components.append(
                        {
                            "type": "container",
                            "name": img.split(":")[0],
                            "version": img.split(":", 1)[1] if ":" in img else "latest",
                            "purl": f"pkg:oci/{img.replace('/', '%2F').replace(':', '@')}",
                            "properties": [{"name": "source_file", "value": "docker-compose.yml"}],
                        }
                    )

    manifest_path = ROOT_DIR / "data" / "models" / "models_manifest.json"
    if manifest_path.exists():
        mf = json.loads(manifest_path.read_text(encoding="utf-8"))
        for entry in mf.get("models", []):
            mc: dict = {
                "type": "machine-learning-model",
                "name": str(entry.get("model_code") or entry.get("file", "unknown-model")),
                "version": str(entry.get("model_version", "unknown")),
                "hashes": [{"alg": "SHA-256", "content": str(entry.get("sha256", ""))}] if entry.get("sha256") else [],
                "properties": [
                    {"name": "file", "value": str(entry.get("file", ""))},
                    {"name": "quantization_type", "value": str(entry.get("quantization_type", ""))},
                    {"name": "onnx_opset", "value": str(entry.get("onnx_opset", ""))},
                    {"name": "software_license", "value": str(entry.get("software_license", "REVIEW_REQUIRED"))},
                    {"name": "weights_license", "value": str(entry.get("weights_license", "REVIEW_REQUIRED"))},
                    {"name": "commercial_status", "value": str(entry.get("commercial_status", "REVIEW_REQUIRED"))},
                ],
            }
            components.append(mc)

    out_file = out_dir / "containers-and-models.cdx.json"
    doc = _cdx_envelope("glihub-containers-and-models", read_version(), components)
    out_file.write_text(json.dumps(doc, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    return {
        "file": out_file.name,
        "domain": "containers-and-models",
        "components_count": len(components),
        "sha256": sha256_file(out_file),
    }


def generate_all_sboms(out_dir: Path, refresh_maven: bool = True) -> dict:
    out_dir.mkdir(parents=True, exist_ok=True)
    results = [
        generate_backend_maven_sbom(out_dir, refresh=refresh_maven),
        generate_frontend_npm_sbom(out_dir),
        generate_uv_sbom(ROOT_DIR / "ai-service" / "uv.lock", "glihub-ai-service", out_dir / "ai-service-uv.cdx.json"),
        generate_uv_sbom(ROOT_DIR / "edge-yolo26" / "uv.lock", "glihub-edge-yolo26", out_dir / "edge-yolo26-uv.cdx.json"),
        generate_containers_and_models_sbom(out_dir),
    ]
    index_doc = {
        "generated_at": datetime.now(timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ"),
        "version": read_version(),
        "sboms": results,
    }
    (out_dir / "sbom-index.json").write_text(json.dumps(index_doc, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    return index_doc


def _collect_repo_text_files() -> list[Path]:
    ignore_dirs = {
        ".git",
        ".venv",
        "node_modules",
        "target",
        "dist",
        "data",
        "test-results",
        "playwright-report",
        "__pycache__",
        ".pytest_cache",
    }
    scan_exts = {
        ".java", ".xml", ".yml", ".yaml", ".properties", ".sql",
        ".ts", ".js", ".vue", ".json", ".mjs",
        ".py", ".toml", ".sh", ".md",
    }
    out: list[Path] = []
    for root, dirs, files in os.walk(ROOT_DIR):
        dirs[:] = [d for d in dirs if d not in ignore_dirs]
        rpath = Path(root)
        for name in files:
            p = rpath / name
            if p.suffix.lower() in scan_exts or name in ("Dockerfile", "Dockerfile.edge", ".env.example"):
                out.append(p)
    return out


def verify_supply_chain() -> list[str]:
    failures: list[str] = []

    # 1. Lockfiles & OpenAPI TS sync
    required_locks = [
        ROOT_DIR / "backend" / "pom.xml",
        ROOT_DIR / "frontend" / "package-lock.json",
        ROOT_DIR / "ai-service" / "uv.lock",
        ROOT_DIR / "edge-yolo26" / "uv.lock",
    ]
    for lf in required_locks:
        if not lf.exists() or lf.stat().st_size < 64:
            failures.append(f"Missing or empty dependency lockfile/manifest: {lf.relative_to(ROOT_DIR)}")

    openapi_json = ROOT_DIR / "docs" / "contracts" / "openapi-v3.json"
    openapi_ts = ROOT_DIR / "frontend" / "src" / "types" / "openapi.generated.ts"
    if openapi_json.exists() and openapi_ts.exists():
        proc = subprocess.run(
            [
                sys.executable,
                str(ROOT_DIR / "scripts" / "generate_openapi_types.py"),
                "--input",
                str(openapi_json),
                "--output",
                str(openapi_ts),
                "--check",
            ],
            capture_output=True,
            text=True,
        )
        if proc.returncode != 0:
            failures.append(f"OpenAPI TS sync check failed: {proc.stderr or proc.stdout}")

    # 2. Model manifest SHA256 check
    models_dir = ROOT_DIR / "data" / "models"
    manifest_path = models_dir / "models_manifest.json"
    if manifest_path.exists():
        mf = json.loads(manifest_path.read_text(encoding="utf-8"))
        for entry in mf.get("models", []):
            fname = entry.get("file", "")
            expected_sha = entry.get("sha256", "")
            fpath = models_dir / fname
            if fname and fpath.exists():
                actual_sha = sha256_file(fpath)
                if expected_sha and actual_sha != expected_sha:
                    failures.append(f"Model SHA256 mismatch for {fname}: expected {expected_sha}, got {actual_sha}")
            if not entry.get("software_license") or not entry.get("commercial_status"):
                failures.append(f"Model manifest entry missing license metadata: {fname}")

    # 3. Secret & personal path hygiene
    # Construct regex patterns dynamically so this file does not match itself if scanned elsewhere
    pem_re = re.compile(r"-----BEGIN (?:RSA |EC |OPENSSH )?PRIVATE KEY-----")
    token_re = re.compile(r"(?:\bsk-(?:proj-)?[A-Za-z0-9]{24,}\b|\bghp_[A-Za-z0-9]{30,}\b|\bAKIA[0-9A-Z]{16}\b)")
    personal_home_re = re.compile(r"(?:/Users/[A-Za-z0-9._-]+/|C:\\\\Users\\\\[A-Za-z0-9._-]+)")
    self_path = Path(__file__).resolve()

    tracked_env = subprocess.run(["git", "ls-files", ".env"], cwd=str(ROOT_DIR), capture_output=True, text=True)
    if tracked_env.stdout.strip():
        failures.append("Tracked .env file detected in Git index!")

    for p in _collect_repo_text_files():
        if p.resolve() == self_path:
            continue
        try:
            txt = p.read_text(encoding="utf-8", errors="ignore")
        except Exception:
            continue
        rel = p.relative_to(ROOT_DIR)
        if pem_re.search(txt):
            failures.append(f"Private key material detected in {rel}")
        if token_re.search(txt):
            failures.append(f"Potential plaintext API token detected in {rel}")
        if personal_home_re.search(txt):
            failures.append(f"Hardcoded machine user path detected in {rel}")

    # 4. GitHub Actions full 40-char commit SHA pinning
    wf_dir = ROOT_DIR / ".github" / "workflows"
    if not wf_dir.exists() or not list(wf_dir.glob("*.yml")):
        failures.append("No GitHub Actions workflows found under .github/workflows/")
    else:
        uses_re = re.compile(r"^\s*(?:-\s*)?uses:\s*([^\s#]+)")
        sha_re = re.compile(r"^[A-Za-z0-9_.-]+/[A-Za-z0-9_./-]+@[0-9a-f]{40}$")
        for wf in sorted(wf_dir.glob("*.yml")):
            for idx, line in enumerate(wf.read_text(encoding="utf-8").splitlines(), start=1):
                m = uses_re.match(line)
                if m:
                    target = m.group(1).strip("'\"")
                    if target.startswith("./"):
                        continue
                    if not sha_re.match(target):
                        failures.append(f"Unpinned GitHub Action in {wf.name}:{idx}: {target}")

    # 5. Vulnerability exception registry check
    exc_file = ROOT_DIR / "security" / "vulnerability-exceptions.json"
    if not exc_file.exists():
        failures.append("Missing security/vulnerability-exceptions.json")
    else:
        exc_data = json.loads(exc_file.read_text(encoding="utf-8"))
        today = date.today()
        trivy_txt = (ROOT_DIR / ".trivyignore.yaml").read_text(encoding="utf-8") if (ROOT_DIR / ".trivyignore.yaml").exists() else ""
        for item in exc_data.get("exceptions", []):
            for req_key in ("id", "ecosystem", "package", "severity", "reason", "impact", "mitigation", "owner", "expires_on"):
                if not str(item.get(req_key, "")).strip():
                    failures.append(f"Vulnerability exception missing '{req_key}': {item.get('id')}")
            exp_str = str(item.get("expires_on", ""))
            try:
                exp_date = date.fromisoformat(exp_str)
                if exp_date <= today:
                    failures.append(f"Expired vulnerability exception {item.get('id')}: {exp_str}")
            except ValueError:
                failures.append(f"Invalid expires_on date in exception {item.get('id')}: {exp_str}")
            if trivy_txt and item.get("id") not in trivy_txt:
                failures.append(f"Exception {item.get('id')} not mirrored in .trivyignore.yaml")

    return failures


def main() -> None:
    parser = argparse.ArgumentParser(description="GliHub 3.0 Supply Chain & CycloneDX SBOM Guard")
    parser.add_argument("--out-dir", type=str, default=str(ROOT_DIR / "data" / "sbom"))
    parser.add_argument("--no-maven-refresh", action="store_true", help="Reuse existing backend/target/bom.json if present")
    parser.add_argument("--verify", action="store_true", help="Run supply-chain, SHA pinning, secret hygiene & exception gates")
    parser.add_argument("--verify-only", action="store_true", help="Run verification gates without regenerating SBOMs")
    args = parser.parse_args()

    if not args.verify_only:
        idx = generate_all_sboms(Path(args.out_dir).resolve(), refresh_maven=not args.no_maven_refresh)
        print(f"[SBOM] Generated {len(idx['sboms'])} CycloneDX 1.5 SBOMs -> {args.out_dir}")
        for item in idx["sboms"]:
            print(f"  - {item['file']} ({item['components_count']} components, sha256={item['sha256'][:12]}...)")

    if args.verify or args.verify_only:
        errs = verify_supply_chain()
        if errs:
            print("[SUPPLY-CHAIN GUARD FAILED]", file=sys.stderr)
            for e in errs:
                print(f"  x {e}", file=sys.stderr)
            raise SystemExit(1)
        print("[SUPPLY-CHAIN GUARD PASSED] Lockfiles, OpenAPI-TS, Model SHA256, Secret Hygiene, Action SHA Pinning & Exceptions OK.")


if __name__ == "__main__":
    main()
