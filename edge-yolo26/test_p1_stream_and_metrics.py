#!/usr/bin/env python3
"""P1-02 / P1-03 / P1-05 Automated Verification for `edge-yolo26`."""
from __future__ import annotations

from pathlib import Path
import sys
import tempfile
import time
import unittest

import numpy as np
from fastapi.testclient import TestClient

EDGE_DIR = Path(__file__).resolve().parent
ROOT_DIR = EDGE_DIR.parent
if str(EDGE_DIR) not in sys.path:
    sys.path.insert(0, str(EDGE_DIR))

from core.precision_runtime import inspect_edge_onnx_file  # noqa: E402
from core.stream_reader import ResilientStreamWorker  # noqa: E402
from web.app import create_edge_app  # noqa: E402


class _HealthyCapture:
    def __init__(self) -> None:
        self._n = 0

    def isOpened(self) -> bool:
        return True

    def read(self):
        self._n += 1
        time.sleep(0.01)
        return True, np.zeros((32, 32, 3), dtype=np.uint8)

    def release(self) -> None:
        pass


class _FailingCapture:
    def isOpened(self) -> bool:
        return False

    def read(self):
        return False, None

    def release(self) -> None:
        pass


class P1EdgeStreamAndMetricsTest(unittest.TestCase):
    def test_edge_onnx_preflight(self) -> None:
        m = ROOT_DIR / "data" / "models" / "yolo26n.int8.onnx"
        info = inspect_edge_onnx_file(m)
        self.assertEqual(info["ir_version"], 8)
        self.assertEqual(info["default_opset"], 17)
        self.assertEqual(len(info["sha256"]), 64)

        with tempfile.NamedTemporaryFile(suffix=".onnx") as tf:
            tf.write(b"bad")
            tf.flush()
            with self.assertRaises(ValueError):
                inspect_edge_onnx_file(Path(tf.name))

    def test_rtsp_bounded_queue_and_fault_isolation(self) -> None:
        healthy = ResilientStreamWorker(
            "cam-healthy", "rtsp://mock-ok", queue_size=2, capture_factory=lambda _src: _HealthyCapture()
        )
        broken = ResilientStreamWorker(
            "cam-broken", "rtsp://mock-fail", queue_size=2, capture_factory=lambda _src: _FailingCapture()
        )
        try:
            healthy.start()
            broken.start()
            time.sleep(0.35)

            item = healthy.get_latest_frame(timeout=0.5)
            self.assertIsNotNone(item, "Healthy camera must continue producing frames when sibling camera fails")
            st_ok = healthy.status()
            st_fail = broken.status()
            self.assertEqual(st_ok["state"], "STREAMING")
            self.assertLessEqual(st_ok["queue_depth"], 2)
            self.assertGreaterEqual(st_ok["frames_dropped_backpressure"], 1)
            self.assertIn(st_fail["state"], ("RECONNECTING", "FAULTED", "CONNECTING"))
            self.assertGreaterEqual(st_fail["reconnect_count"], 1)
        finally:
            healthy.stop()
            broken.stop()

    def test_edge_ready_metrics_and_trace_id(self) -> None:
        with tempfile.TemporaryDirectory(prefix="glihub_edge_p1_") as td:
            tmp = Path(td)
            cfg = tmp / "config.yaml"
            cfg.write_text(
                "\n".join(
                    [
                        "node_code: edge-p1-test",
                        f"sqlite_path: {(tmp / 'edge.db').as_posix()}",
                        f"models_dir: {(ROOT_DIR / 'data' / 'models').as_posix()}",
                        f"primary_model_path: {(ROOT_DIR / 'data' / 'models' / 'yolo26n.int8.onnx').as_posix()}",
                        f"ppe_helmet_model_path: {(ROOT_DIR / 'data' / 'models' / 'yolov5_helmet.int8.onnx').as_posix()}",
                    ]
                ),
                encoding="utf-8",
            )
            app = create_edge_app(cfg, start_loops=False)
            client = TestClient(app)

            r_ready = client.get("/api/ready", headers={"X-Request-Id": "trace-p1-edge-001"})
            self.assertEqual(r_ready.status_code, 200)
            self.assertEqual(r_ready.headers.get("X-Request-Id"), "trace-p1-edge-001")
            self.assertTrue(r_ready.json()["model_loaded"])

            r_met = client.get("/api/metrics")
            self.assertEqual(r_met.status_code, 200)
            txt = r_met.text
            self.assertIn("glihub_edge_outbox_pending", txt)
            self.assertIn("glihub_edge_outbox_oldest_unacked_age_seconds", txt)
            self.assertIn("glihub_edge_ota_rollbacks_total", txt)


if __name__ == "__main__":
    unittest.main(verbosity=2)
