#!/usr/bin/env python3
"""
GliHub 3.0 P2-02 & P2-03 Tests:
- Unified X-Contract-Version: 3.0 & unified HTTPException error envelope across AI Service & Edge Node
- Explicit ONNX Runtime / OpenCV thread caps & resource governance exposure
"""
from __future__ import annotations

import os
from pathlib import Path
import sys
import unittest

AI_DIR = Path(__file__).resolve().parent
EDGE_DIR = AI_DIR.parent / "edge-yolo26"
sys.path.insert(0, str(AI_DIR))

from fastapi.testclient import TestClient  # noqa: E402
from main import app as ai_app  # noqa: E402
from core.precision import precision_manager  # noqa: E402
from core.unified_runtime import unified_runtime  # noqa: E402


class P2ResourceAndContractTests(unittest.TestCase):
    def test_ai_service_contract_headers_and_unified_error_envelope(self) -> None:
        client = TestClient(ai_app)
        res = client.get("/api/v1/health", headers={"X-Request-Id": "p2-test-req-1"})
        self.assertEqual(res.status_code, 200)
        self.assertEqual(res.headers.get("X-Contract-Version"), "3.0")
        self.assertEqual(res.headers.get("X-Request-Id"), "p2-test-req-1")

        body = res.json()
        hw = body["hardware"]
        rt = body["runtime"]
        self.assertIn("ort_intra_threads", hw)
        self.assertIn("ort_inter_threads", hw)
        self.assertIn("opencv_num_threads", hw)
        self.assertGreaterEqual(hw["ort_intra_threads"], 1)
        self.assertGreaterEqual(hw["ort_inter_threads"], 1)
        self.assertGreaterEqual(hw["opencv_num_threads"], 1)
        self.assertEqual(rt["ort_intra_threads"], precision_manager.ort_intra_threads)
        self.assertEqual(rt["ort_inter_threads"], precision_manager.ort_inter_threads)
        self.assertEqual(rt["opencv_num_threads"], precision_manager.opencv_num_threads)

        # Trigger HTTPException via nonexistent plugin toggle
        err_res = client.post("/api/v1/plugins/nonexistent-plugin-p2/toggle", json={"enabled": True})
        self.assertEqual(err_res.status_code, 404)
        self.assertEqual(err_res.headers.get("X-Contract-Version"), "3.0")
        err_body = err_res.json()
        for key in ("detail", "code", "msg", "traceId"):
            self.assertIn(key, err_body)
        self.assertEqual(err_body["code"], 404)

    def test_edge_node_contract_headers_and_thread_bounds(self) -> None:
        import json
        import subprocess

        edge_py = EDGE_DIR / ".venv" / "bin" / "python"
        py_bin = str(edge_py) if edge_py.exists() else sys.executable
        env = dict(os.environ)
        env["ORT_INTRA_THREADS"] = "2"
        env["ORT_INTER_THREADS"] = "1"
        env["OPENCV_NUM_THREADS"] = "2"
        script = (
            "import json\n"
            "from fastapi.testclient import TestClient\n"
            "from web.app import create_edge_app\n"
            "app = create_edge_app(start_loops=False)\n"
            "c = TestClient(app)\n"
            "r1 = c.get('/api/health', headers={'X-Request-Id': 'p2-edge-req-1'})\n"
            "r2 = c.post('/api/infer/test', data={'sample_name': '__missing_p2__.jpg'})\n"
            "print(json.dumps({'h_status': r1.status_code, 'h_hdrs': dict(r1.headers), 'rt': r1.json()['runtime'], 'e_status': r2.status_code, 'e_hdrs': dict(r2.headers), 'e_body': r2.json()}))\n"
        )
        proc = subprocess.run([py_bin, "-c", script], cwd=str(EDGE_DIR), env=env, capture_output=True, text=True, check=True)
        out = json.loads(proc.stdout.strip().splitlines()[-1])
        self.assertEqual(out["h_status"], 200)
        self.assertEqual(out["h_hdrs"].get("x-contract-version"), "3.0")
        self.assertEqual(out["h_hdrs"].get("x-request-id"), "p2-edge-req-1")
        rt = out["rt"]
        self.assertEqual(rt["ort_intra_threads"], 2)
        self.assertEqual(rt["ort_inter_threads"], 1)
        self.assertEqual(rt["opencv_num_threads"], 2)

        self.assertEqual(out["e_status"], 400)
        self.assertEqual(out["e_hdrs"].get("x-contract-version"), "3.0")
        bad_body = out["e_body"]
        for key in ("detail", "code", "msg", "traceId"):
            self.assertIn(key, bad_body)
        self.assertEqual(bad_body["code"], 400)

    def test_runtime_status_snapshot_exposes_thread_budget(self) -> None:
        snap = unified_runtime.status_snapshot()
        self.assertGreaterEqual(snap["inference_concurrency_limit"], 1)
        self.assertGreaterEqual(snap["max_model_memory_mb"], 128)
        self.assertIn("ort_intra_threads", snap)
        self.assertIn("ort_inter_threads", snap)
        self.assertIn("opencv_num_threads", snap)


if __name__ == "__main__":
    unittest.main()
