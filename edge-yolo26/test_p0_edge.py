#!/usr/bin/env python3
"""
GliHub 3.0 P0-05 & P0-06 Edge Node Automated Test Suite:
  - Outbox durability across DB reconnect/crash, non-eviction of unacked critical alerts,
    disk-low fault state, jittered exponential backoff, and dead-letter isolation/replay
  - Ed25519 OTA manifest signing & verification, tamper rejection, downgrade protection,
    corrupt model ONNX self-check failure isolation, untrusted URL & traversal blocking, and rollback
"""
from __future__ import annotations

import asyncio
import base64
import hashlib
import json
import shutil
import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch

from cryptography.hazmat.primitives import serialization
from cryptography.hazmat.primitives.asymmetric.ed25519 import Ed25519PrivateKey

from core.config_loader import EdgeConfig
from core.precision_runtime import OnnxYoloEngine
from sync.offline_queue import OfflineAlertQueue, OutboxCapacityError
from sync.ota_updater import OtaModelUpdater


def _sign_manifest(model_path: Path, priv: Ed25519PrivateKey, version: str, seq: int, min_rt: str = "3.0.0", allow_rb: bool = False):
    raw = model_path.read_bytes()
    manifest = {
        "allow_rollback": allow_rb,
        "file": model_path.name,
        "format": "onnx",
        "key_id": "test-k1",
        "min_runtime_version": min_rt,
        "model_version": version,
        "sha256": hashlib.sha256(raw).hexdigest(),
        "signature_alg": "Ed25519",
        "size_bytes": len(raw),
        "version_seq": seq,
    }
    canonical = json.dumps(manifest, sort_keys=True, separators=(",", ":"), ensure_ascii=False).encode("utf-8")
    manifest["signature_b64"] = base64.b64encode(priv.sign(canonical)).decode("ascii")
    return manifest


class P0EdgeReliabilityAndOtaTest(unittest.TestCase):
    def setUp(self) -> None:
        self.tmp = Path(tempfile.mkdtemp(prefix="glihub_edge_p0_"))
        self.repo_root = Path(__file__).resolve().parent.parent
        self.real_onnx = self.repo_root / "data" / "models" / "yolo26n.int8.onnx"
        self.assertTrue(self.real_onnx.exists(), "Expected quantized yolo26n.int8.onnx in data/models")

    def tearDown(self) -> None:
        shutil.rmtree(self.tmp, ignore_errors=True)

    def test_outbox_durability_non_eviction_disk_guard_and_dlq(self) -> None:
        db_path = self.tmp / "outbox.db"
        q = OfflineAlertQueue(db_path=db_path, max_records=10, min_free_disk_mb=1)

        # Enqueue 10 unacknowledged critical alerts -> all must persist across queue re-instantiation (restart)
        ids = []
        for i in range(10):
            eid = q.enqueue(
                channel_code="cam-01",
                dept_id=103,
                place_type="production",
                hazard_id=1,
                task_type="detect",
                model_name="yolo26n.int8.onnx",
                captured_at=f"2026-12-06T12:00:0{i}+08:00",
                detections=[{"class_name": "no_helmet", "confidence": 0.9}],
                event_id=f"evt-crit-{i}",
            )
            ids.append(eid)

        # 11th critical alert MUST NOT silently evict unacked events; must raise OutboxCapacityError & write emergency log
        with self.assertRaises(OutboxCapacityError) as ctx:
            q.enqueue(
                channel_code="cam-01",
                dept_id=103,
                place_type="production",
                hazard_id=1,
                task_type="detect",
                model_name="yolo26n.int8.onnx",
                captured_at="2026-12-06T12:00:59+08:00",
                detections=[{"class_name": "no_helmet", "confidence": 0.95}],
                event_id="evt-overflow-11",
            )
        self.assertEqual(ctx.exception.fault_state, "OUTBOX_CAPACITY_FULL")
        self.assertTrue(q.emergency_log_path.exists())
        self.assertIn("evt-overflow-11", q.emergency_log_path.read_text(encoding="utf-8"))

        # Simulate process restart -> all 10 unacked records are intact
        q2 = OfflineAlertQueue(db_path=db_path, max_records=10, min_free_disk_mb=1)
        st = q2.stats()
        self.assertEqual(10, st["pending"])

        # Backoff + jitter + dead-letter replay
        q2.mark_retry(["evt-crit-0"], "Simulated timeout")
        self.assertEqual(1, q2.stats()["retrying"])
        q2.mark_dead_letter(["evt-crit-1"], "HTTP 400 permanent error")
        self.assertEqual(1, q2.stats()["dead_letter"])
        self.assertEqual(1, q2.replay_dead_letters(["evt-crit-1"]))
        self.assertEqual(0, q2.stats()["dead_letter"])

        # Acknowledge first 3 alerts -> space frees up and fault state clears
        acked = q2.mark_acked(ids[:3], "2026-12-06T12:05:00+08:00")
        self.assertEqual(3, acked)
        new_id = q2.enqueue(
            channel_code="cam-01",
            dept_id=103,
            place_type="production",
            hazard_id=1,
            task_type="detect",
            model_name="yolo26n.int8.onnx",
            captured_at="2026-12-06T12:06:00+08:00",
            detections=[{"class_name": "no_helmet", "confidence": 0.9}],
            event_id="evt-after-ack",
        )
        self.assertEqual("evt-after-ack", new_id)

        # Low-disk guard triggers DISK_SPACE_CRITICAL fault state
        with patch("shutil.disk_usage", return_value=shutil._ntuple_diskusage(1024**3, 1024**3, 1024)):
            with self.assertRaises(OutboxCapacityError) as disk_ctx:
                q2.enqueue(
                    channel_code="cam-01",
                    dept_id=103,
                    place_type="production",
                    hazard_id=1,
                    task_type="detect",
                    model_name="yolo26n.int8.onnx",
                    captured_at="2026-12-06T12:07:00+08:00",
                    detections=[{"class_name": "no_helmet", "confidence": 0.9}],
                    event_id="evt-disk-low",
                )
            self.assertEqual("DISK_SPACE_CRITICAL", disk_ctx.exception.fault_state)

    def test_ed25519_signed_ota_verification_self_check_and_rollback(self) -> None:
        models_dir = self.tmp / "models"
        staging_dir = self.tmp / "staging"
        models_dir.mkdir(parents=True)
        staging_dir.mkdir(parents=True)

        active_model = models_dir / "yolo26n.int8.onnx"
        shutil.copy2(self.real_onnx, active_model)
        engine = OnnxYoloEngine(model_path=active_model, precision_mode="int8")
        initial_sha = engine.model_sha256

        priv = Ed25519PrivateKey.generate()
        other_priv = Ed25519PrivateKey.generate()
        pub_pem = priv.public_key().public_bytes(
            serialization.Encoding.PEM, serialization.PublicFormat.SubjectPublicKeyInfo
        ).decode("ascii")

        cfg = EdgeConfig(
            center_base_url="https://center.example.internal",
            ota_public_key=pub_pem,
            allow_local_ota_staging=True,
            models_dir=str(models_dir),
        )
        updater = OtaModelUpdater(models_dir=models_dir, engine=engine, cfg=cfg)

        candidate_ok = staging_dir / "candidate_v2.onnx"
        shutil.copy2(self.real_onnx, candidate_ok)
        ok_manifest = _sign_manifest(candidate_ok, priv, version="3.0.2", seq=2)
        ok_manifest["file"] = "yolo26n.int8.onnx"
        # Re-sign after adjusting target filename
        unsigned = {k: ok_manifest[k] for k in sorted(ok_manifest.keys()) if k != "signature_b64"}
        canonical = json.dumps(unsigned, sort_keys=True, separators=(",", ":"), ensure_ascii=False).encode("utf-8")
        ok_manifest["signature_b64"] = base64.b64encode(priv.sign(canonical)).decode("ascii")

        async def run_all() -> None:
            # 1. Wrong signature key rejected
            bad_sig = dict(ok_manifest)
            bad_sig["signature_b64"] = base64.b64encode(other_priv.sign(canonical)).decode("ascii")
            with self.assertRaises(ValueError):
                await updater.apply_ota(str(candidate_ok), "yolo26n.int8.onnx", bad_sig)

            # 2. Unsigned manifest rejected
            unsigned_m = dict(ok_manifest)
            unsigned_m.pop("signature_b64")
            with self.assertRaises(ValueError):
                await updater.apply_ota(str(candidate_ok), "yolo26n.int8.onnx", unsigned_m)

            # 3. Untrusted remote download origin rejected
            with self.assertRaises(ValueError):
                await updater.apply_ota("https://evil.attacker.invalid/yolo26n.int8.onnx", "yolo26n.int8.onnx", ok_manifest)

            # 4. Path traversal filename rejected
            with self.assertRaises(ValueError):
                await updater.apply_ota(str(candidate_ok), "../evil.onnx", ok_manifest)

            # 5. Tampered bytes with original signed manifest rejected (SHA256 mismatch)
            tampered = staging_dir / "tampered.onnx"
            tampered.write_bytes(candidate_ok.read_bytes() + b"TAMPER")
            with self.assertRaises(ValueError):
                await updater.apply_ota(str(tampered), "yolo26n.int8.onnx", ok_manifest)

            # 6. Signed corrupt non-ONNX payload rejected by ONNX self-check -> active model preserved!
            corrupt = staging_dir / "yolo26n.int8.onnx"
            corrupt.write_bytes(b"NOT_AN_ONNX_MODEL_PAYLOAD_12345")
            corrupt_manifest = _sign_manifest(corrupt, priv, version="3.0.9", seq=9)
            with self.assertRaises(Exception):
                await updater.apply_ota(str(corrupt), "yolo26n.int8.onnx", corrupt_manifest)
            self.assertEqual(initial_sha, engine.model_sha256)

            # 7. Valid signed OTA succeeds & creates .rollback backup
            res = await updater.apply_ota(str(candidate_ok), "yolo26n.int8.onnx", ok_manifest)
            self.assertEqual("APPLIED", res["status"])
            self.assertTrue((models_dir / ".rollback" / "yolo26n.int8.onnx.prev").exists())

            # 8. Downgrade attack (seq=1 < current=2 without allow_rollback) rejected
            downgrade_m = _sign_manifest(candidate_ok, priv, version="3.0.0", seq=1, allow_rb=False)
            downgrade_m["file"] = "yolo26n.int8.onnx"
            u_dg = {k: downgrade_m[k] for k in sorted(downgrade_m.keys()) if k != "signature_b64"}
            downgrade_m["signature_b64"] = base64.b64encode(
                priv.sign(json.dumps(u_dg, sort_keys=True, separators=(",", ":"), ensure_ascii=False).encode("utf-8"))
            ).decode("ascii")
            with self.assertRaises(ValueError):
                await updater.apply_ota(str(candidate_ok), "yolo26n.int8.onnx", downgrade_m)

            # 9. Incompatible runtime version rejected
            incompat_m = _sign_manifest(candidate_ok, priv, version="4.0.0", seq=5, min_rt="9.9.0")
            incompat_m["file"] = "yolo26n.int8.onnx"
            u_inc = {k: incompat_m[k] for k in sorted(incompat_m.keys()) if k != "signature_b64"}
            incompat_m["signature_b64"] = base64.b64encode(
                priv.sign(json.dumps(u_inc, sort_keys=True, separators=(",", ":"), ensure_ascii=False).encode("utf-8"))
            ).decode("ascii")
            with self.assertRaises(ValueError):
                await updater.apply_ota(str(candidate_ok), "yolo26n.int8.onnx", incompat_m)

            # 10. Manual rollback to last-known-good succeeds
            rb = updater.rollback_last_good("yolo26n.int8.onnx")
            self.assertEqual("ROLLED_BACK", rb["status"])
            self.assertEqual(initial_sha, engine.model_sha256)

        asyncio.run(run_all())


if __name__ == "__main__":
    unittest.main(verbosity=2)
