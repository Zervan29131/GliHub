#!/usr/bin/env python3
"""
GliHub 3.0 P0-01 / P0-02 / P0-03 AI-Service Compliance, Provenance & Upload Guard Tests.
"""
from __future__ import annotations

import asyncio
import unittest

from fastapi.testclient import TestClient

from config import settings
from core.plugin_registry import plugin_registry
from agents.eval_agent import recommend_eval_params, generate_eval_report
from agents.emergency_agent import generate_emergency_action_card
from main import app


class P0AiComplianceTest(unittest.TestCase):
    def setUp(self) -> None:
        self._orig_mode = settings.compliance_mode
        self._orig_ack = settings.restricted_model_license_ack

    def tearDown(self) -> None:
        settings.compliance_mode = self._orig_mode
        settings.restricted_model_license_ack = self._orig_ack

    def test_commercial_strict_blocks_restricted_plugins_without_ack(self) -> None:
        settings.compliance_mode = "commercial-strict"
        settings.restricted_model_license_ack = False

        for pid in ("mod-yolov5", "mod-yolo26", "mod-yoloe"):
            st = plugin_registry.get_plugin_status(pid)
            self.assertEqual("LICENSE_RESTRICTED", st["status"], f"Expected LICENSE_RESTRICTED for {pid}")
            self.assertFalse(st["enabled"])
            self.assertTrue(st["requires_commercial_ack"])
            with self.assertRaises(PermissionError):
                plugin_registry.configure_plugin(pid, enabled=True)

        # Permissive plugins carry explicit license metadata and remain inspectable
        rf = plugin_registry.get_plugin_status("mod-rfdetr")
        self.assertIn("Apache-2.0", rf["software_license"])
        self.assertFalse(rf["requires_commercial_ack"])

        # HTTP endpoint must reject enabling restricted plugin with 403
        client = TestClient(app)
        resp = client.post("/api/v1/plugins/mod-yolo26/toggle", json={"enabled": True})
        self.assertEqual(403, resp.status_code)

    def test_agent_provenance_and_upload_size_limit(self) -> None:
        async def check_agents() -> None:
            assist = await recommend_eval_params("LEC", "production", "采油作业区", open_orders_count=2)
            self.assertTrue(assist["requires_human_confirm"])
            self.assertEqual("AI_SUGGESTION_UNCONFIRMED", assist["human_review_status"])
            self.assertIn("SIS", assist["safety_boundary_notice"])

            rep = await generate_eval_report("production", "采油作业区", {"lec": {"d": 252}})
            self.assertTrue(rep["human_review_required"])
            self.assertIn("SIS", rep["safety_boundary_notice"])

            card = await generate_emergency_action_card(
                {"hazard_name": "甲醇储罐", "chemical_name": "甲醇"},
                "泄漏爆炸", 5000.0, "东南风", 3.5,
                {"wtnt": 881.86, "r1": 13.0, "r2": 32.58, "r3": 60.37, "r4": 29.15},
                [], 12,
            )
            self.assertTrue(card["human_review_required"])
            self.assertIn("SIS", card["safety_boundary_notice"])

        asyncio.run(check_agents())

        client = TestClient(app)
        # Disallowed file extension rejected with 400
        bad_ext = client.post(
            "/api/v1/vision/analyze-upload",
            files={"file": ("payload.html", b"<script>alert(1)</script>", "text/html")},
        )
        self.assertEqual(400, bad_ext.status_code)

        # Oversized upload (>20MB) rejected with 413
        big_bytes = b"A" * (20 * 1024 * 1024 + 64)
        too_big = client.post(
            "/api/v1/vision/analyze-upload",
            files={"file": ("huge.jpg", big_bytes, "image/jpeg")},
        )
        self.assertEqual(413, too_big.status_code)


if __name__ == "__main__":
    unittest.main(verbosity=2)
