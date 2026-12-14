from __future__ import annotations

import base64
import hashlib
import json
import os
import re
import shutil
import uuid
from pathlib import Path
from typing import Any, Dict, Optional, Tuple
from urllib.parse import urlparse

from cryptography.exceptions import InvalidSignature
from cryptography.hazmat.primitives import serialization
from cryptography.hazmat.primitives.asymmetric.ed25519 import Ed25519PublicKey
import httpx
import numpy as np

from core.config_loader import EdgeConfig
from core.precision_runtime import OnnxYoloEngine
from sync.cloud_client import build_httpx_tls_kwargs, sign_edge_request

EDGE_RUNTIME_VERSION = "3.0.0"
SAFE_ONNX_NAME_RE = re.compile(r"^[a-zA-Z0-9._-]+\.onnx$")


def _parse_semver(v: str) -> Tuple[int, ...]:
    nums = []
    for part in str(v or "0.0.0").split("-")[0].split("."):
        try:
            nums.append(int(part))
        except ValueError:
            nums.append(0)
    return tuple(nums)


def load_ed25519_public_key(raw_key: str) -> Ed25519PublicKey:
    text = (raw_key or "").strip()
    if not text:
        raise ValueError("Missing Ed25519 OTA public key (`EDGE_OTA_PUBLIC_KEY`)")
    if "BEGIN PUBLIC KEY" in text:
        loaded = serialization.load_pem_public_key(text.encode("utf-8"))
        if not isinstance(loaded, Ed25519PublicKey):
            raise ValueError("Configured OTA public key is not Ed25519")
        return loaded
    der = base64.b64decode(re.sub(r"\s+", "", text))
    if len(der) == 32:
        return Ed25519PublicKey.from_public_bytes(der)
    loaded = serialization.load_der_public_key(der)
    if not isinstance(loaded, Ed25519PublicKey):
        raise ValueError("Configured OTA DER key is not Ed25519")
    return loaded


def verify_ota_manifest_signature(manifest: Dict[str, Any], public_key_str: str) -> None:
    if not isinstance(manifest, dict):
        raise ValueError("OTA manifest must be a JSON object")
    alg = str(manifest.get("signature_alg") or "").strip()
    if alg != "Ed25519":
        raise ValueError(f"Unsupported OTA signature_alg: {alg!r} (only Ed25519 is allowed)")
    sig_b64 = str(manifest.get("signature_b64") or "").strip()
    if not sig_b64:
        raise ValueError("Unsigned OTA manifest rejected: signature_b64 is required")

    pub = load_ed25519_public_key(public_key_str)
    unsigned_view = {k: manifest[k] for k in sorted(manifest.keys()) if k != "signature_b64"}
    canonical = json.dumps(unsigned_view, sort_keys=True, separators=(",", ":"), ensure_ascii=False).encode("utf-8")
    try:
        sig_bytes = base64.b64decode(sig_b64, validate=True)
        pub.verify(sig_bytes, canonical)
    except (InvalidSignature, Exception) as exc:
        raise ValueError(f"Ed25519 OTA signature verification failed: {exc}") from exc


class OtaModelUpdater:
    """
    Ed25519-signed, SHA256 & size-verified, anti-rollback OTA model updater for edge nodes.
    Downloads into isolated staging dir, validates compatibility & runs ONNX self-check infer(),
    preserves `.rollback/<file>.prev`, atomically switches, and rolls back on reload failure.
    """

    def __init__(
        self,
        models_dir: Path,
        engine: OnnxYoloEngine,
        cfg: EdgeConfig,
    ) -> None:
        self.models_dir = Path(models_dir).resolve()
        self.models_dir.mkdir(parents=True, exist_ok=True)
        self.staging_root = self.models_dir / ".ota_staging"
        self.rollback_root = self.models_dir / ".rollback"
        self.state_file = self.models_dir / ".ota_state.json"
        self.staging_root.mkdir(parents=True, exist_ok=True)
        self.rollback_root.mkdir(parents=True, exist_ok=True)
        self.engine = engine
        self.cfg = cfg
        self.failure_count = 0
        self.rollback_count = 0

    def _read_state(self) -> Dict[str, Any]:
        if self.state_file.exists():
            try:
                return json.loads(self.state_file.read_text(encoding="utf-8"))
            except Exception:
                return {}
        return {}

    def _write_state(self, state: Dict[str, Any]) -> None:
        tmp = self.state_file.with_suffix(".tmp")
        tmp.write_text(json.dumps(state, indent=2, ensure_ascii=False), encoding="utf-8")
        os.replace(tmp, self.state_file)

    def _validate_download_url(self, download_url: str) -> bool:
        if download_url.startswith(("http://", "https://")):
            parsed = urlparse(download_url)
            if self.cfg.require_tls and parsed.scheme != "https":
                raise ValueError("EDGE_REQUIRE_TLS=true requires https:// OTA download URL")
            center_parsed = urlparse(self.cfg.center_base_url)
            if center_parsed.netloc and parsed.netloc != center_parsed.netloc:
                raise ValueError(
                    f"Untrusted OTA download origin `{parsed.netloc}` (expected `{center_parsed.netloc}`)"
                )
            if ".." in parsed.path:
                raise ValueError("Path traversal detected in OTA download URL")
            return True
        if not self.cfg.allow_local_ota_staging:
            raise ValueError("Local non-HTTP OTA sources are disabled unless allow_local_staging=true")
        src = Path(download_url).resolve()
        if ".." in Path(download_url).parts or src.is_symlink():
            raise ValueError("Illegal local OTA path or symlink")
        return False

    async def apply_ota(
        self,
        download_url: str,
        target_filename: str,
        manifest: Dict[str, Any],
    ) -> Dict[str, Any]:
        if not target_filename or not SAFE_ONNX_NAME_RE.match(target_filename):
            raise ValueError(f"Illegal OTA model filename: {target_filename!r}")
        final_path = (self.models_dir / target_filename).resolve()
        if final_path.parent != self.models_dir:
            raise ValueError("OTA target path escapes models_dir")

        # 1. Verify Ed25519 manifest signature BEFORE touching network or disk
        verify_ota_manifest_signature(manifest, self.cfg.ota_public_key)

        if manifest.get("file") != target_filename:
            raise ValueError(f"Manifest filename mismatch: manifest={manifest.get('file')}, target={target_filename}")
        if manifest.get("format", "onnx") != "onnx":
            raise ValueError(f"Incompatible OTA model format: {manifest.get('format')}")
        min_rt = str(manifest.get("min_runtime_version", "3.0.0"))
        if _parse_semver(min_rt) > _parse_semver(EDGE_RUNTIME_VERSION):
            raise ValueError(f"Incompatible runtime version: requires {min_rt}, current {EDGE_RUNTIME_VERSION}")

        expected_size = int(manifest.get("size_bytes") or 0)
        max_bytes = max(1, int(self.cfg.ota_max_model_mb)) * 1024 * 1024
        if expected_size <= 0 or expected_size > max_bytes:
            raise ValueError(f"Invalid OTA size_bytes={expected_size} (limit={max_bytes})")

        expected_sha = str(manifest.get("sha256") or "").strip().lower()
        if not re.match(r"^[0-9a-f]{64}$", expected_sha):
            raise ValueError("Manifest missing valid 64-char SHA-256 hex digest")

        # 2. Anti-rollback check
        state = self._read_state()
        current_seq = int(state.get("current_version_seq", 1))
        target_seq = int(manifest.get("version_seq") or 0)
        allow_rollback = bool(manifest.get("allow_rollback", False))
        if target_seq < current_seq and not allow_rollback:
            raise ValueError(
                f"OTA version_seq downgrade rejected (target={target_seq} < current={current_seq}, allow_rollback=false)"
            )

        is_http = self._validate_download_url(download_url)
        stage_dir = self.staging_root / uuid.uuid4().hex[:12]
        stage_dir.mkdir(parents=True, exist_ok=True)
        staged_path = stage_dir / target_filename

        try:
            # 3. Download to isolated staging directory with strict byte cap & SHA256 hashing
            hasher = hashlib.sha256()
            written = 0
            if is_http:
                parsed = urlparse(download_url)
                headers = {}
                if self.cfg.credential_id and self.cfg.device_secret:
                    headers = sign_edge_request(self.cfg, "GET", parsed.path, b"")
                tls_kw = build_httpx_tls_kwargs(self.cfg, download_url)
                async with httpx.AsyncClient(timeout=60.0, follow_redirects=False, **tls_kw) as client:
                    async with client.stream("GET", download_url, headers=headers) as resp:
                        resp.raise_for_status()
                        with staged_path.open("wb") as f:
                            async for chunk in resp.aiter_bytes(chunk_size=256 * 1024):
                                written += len(chunk)
                                if written > expected_size or written > max_bytes:
                                    raise ValueError("OTA stream exceeded declared manifest size_bytes")
                                f.write(chunk)
                                hasher.update(chunk)
            else:
                src = Path(download_url).resolve()
                if not src.is_file():
                    raise FileNotFoundError(f"Local OTA source not found: {src}")
                with src.open("rb") as rf, staged_path.open("wb") as wf:
                    for chunk in iter(lambda: rf.read(256 * 1024), b""):
                        written += len(chunk)
                        if written > expected_size or written > max_bytes:
                            raise ValueError("Local OTA source exceeded declared manifest size_bytes")
                        wf.write(chunk)
                        hasher.update(chunk)

            if written != expected_size:
                raise ValueError(f"OTA byte length mismatch: expected={expected_size}, actual={written}")
            actual_sha = hasher.hexdigest().lower()
            if actual_sha != expected_sha:
                raise ValueError(f"OTA SHA256 mismatch! expected={expected_sha}, actual={actual_sha}")

            # 4. Pre-switch isolated ONNX self-check + dummy inference
            probe = OnnxYoloEngine(
                model_path=staged_path,
                precision_mode=self.engine.precision_mode,
                imgsz=self.engine.imgsz,
                cpu_threads=self.engine.cpu_threads,
            )
            if probe.session is None or not probe.session.get_inputs() or not probe.session.get_outputs():
                raise ValueError("Staged ONNX failed input/output tensor validation")
            dummy = np.zeros((probe.imgsz, probe.imgsz, 3), dtype=np.uint8)
            probe.infer(dummy, task_type="detect", conf_thres=0.5, iou_thres=0.45)

            # 5. Preserve last-known-good rollback backup BEFORE atomic switch
            prev_path = self.rollback_root / f"{target_filename}.prev"
            had_prev = False
            if final_path.exists():
                shutil.copy2(final_path, prev_path)
                had_prev = True

            try:
                os.replace(staged_path, final_path)
                info = self.engine.reload_model(final_path)
            except Exception as reload_exc:
                self.failure_count += 1
                if had_prev and prev_path.exists():
                    shutil.copy2(prev_path, final_path)
                    self.engine.reload_model(final_path)
                    self.rollback_count += 1
                raise ValueError(f"OTA reload failed and rolled back safely: {reload_exc}") from reload_exc

            # Persist signed manifest sidecar + OTA state
            sidecar = Path(str(final_path) + ".ota.json")
            sidecar.write_text(json.dumps(manifest, indent=2, ensure_ascii=False) + "\n", encoding="utf-8")
            self._write_state(
                {
                    "current_file": target_filename,
                    "current_version": manifest.get("model_version"),
                    "current_version_seq": target_seq,
                    "current_sha256": actual_sha,
                    "previous_backup": str(prev_path) if had_prev else None,
                    "previous_version_seq": current_seq if had_prev else None,
                }
            )
            return {
                "status": "APPLIED",
                "model_file": target_filename,
                "model_version": manifest.get("model_version"),
                "version_seq": target_seq,
                "sha256": actual_sha,
                "runtime": info,
            }
        finally:
            shutil.rmtree(stage_dir, ignore_errors=True)

    def rollback_last_good(self, target_filename: Optional[str] = None) -> Dict[str, Any]:
        state = self._read_state()
        fname = target_filename or state.get("current_file") or self.engine.model_path.name
        if not fname or not SAFE_ONNX_NAME_RE.match(fname):
            raise ValueError(f"Invalid rollback model filename: {fname!r}")
        prev_path = self.rollback_root / f"{fname}.prev"
        if not prev_path.exists():
            raise FileNotFoundError(f"No rollback backup found for {fname}")
        final_path = (self.models_dir / fname).resolve()
        shutil.copy2(prev_path, final_path)
        info = self.engine.reload_model(final_path)
        if state.get("previous_version_seq") is not None:
            state["current_version_seq"] = int(state["previous_version_seq"])
        state["current_sha256"] = info.get("model_sha256", "")
        self._write_state(state)
        self.rollback_count += 1
        return {"status": "ROLLED_BACK", "model_file": fname, "runtime": info}
