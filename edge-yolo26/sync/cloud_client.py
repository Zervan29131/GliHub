from __future__ import annotations

import hashlib
import hmac
import json
import ssl
import time
from typing import Any, Dict, List, Optional, Tuple
from urllib.parse import urlparse
import uuid
import httpx

from core.config_loader import ConfigManager, EdgeConfig


def sign_edge_request(
    cfg: EdgeConfig,
    method: str,
    url_path: str,
    body_bytes: bytes = b"",
    ts: Optional[int] = None,
    nonce: Optional[str] = None,
) -> Dict[str, str]:
    if not cfg.credential_id or not cfg.device_secret:
        raise RuntimeError(
            "Edge device lacks per-device HMAC credentials (EDGE_CREDENTIAL_ID / EDGE_DEVICE_SECRET)."
        )
    req_ts = str(int(ts if ts is not None else time.time()))
    req_nonce = nonce or uuid.uuid4().hex[:24]
    body_sha = hashlib.sha256(body_bytes).hexdigest()
    canonical = "\n".join(
        [cfg.node_code, cfg.credential_id, req_ts, req_nonce, method.upper(), url_path, body_sha]
    )
    sig_hex = hmac.new(
        cfg.device_secret.encode("utf-8"),
        canonical.encode("utf-8"),
        hashlib.sha256,
    ).hexdigest()
    return {
        "X-Edge-Node": cfg.node_code,
        "X-Edge-Credential-Id": cfg.credential_id,
        "X-Edge-Timestamp": req_ts,
        "X-Edge-Nonce": req_nonce,
        "X-Edge-Signature": sig_hex,
        "Content-Type": "application/json",
    }


def build_httpx_tls_kwargs(cfg: EdgeConfig, target_url: str) -> Dict[str, Any]:
    parsed = urlparse(target_url)
    if cfg.require_tls and parsed.scheme != "https":
        raise ValueError(f"EDGE_REQUIRE_TLS=true blocks non-HTTPS center URL: {target_url}")
    if parsed.scheme != "https":
        return {}
    verify: Any = cfg.tls_verify
    if cfg.tls_verify and cfg.ca_cert_path:
        ctx = ssl.create_default_context(cafile=cfg.ca_cert_path)
        if cfg.client_cert_path and cfg.client_key_path:
            ctx.load_cert_chain(certfile=cfg.client_cert_path, keyfile=cfg.client_key_path)
        verify = ctx
        return {"verify": verify}
    kwargs: Dict[str, Any] = {"verify": verify}
    if cfg.client_cert_path and cfg.client_key_path:
        kwargs["cert"] = (cfg.client_cert_path, cfg.client_key_path)
    return kwargs


class CloudSyncClient:
    """
    Authenticated Edge-to-Center HTTP/TLS client using per-device HMAC-SHA256 + timestamp + nonce.
    """

    def __init__(self, cfg_mgr: ConfigManager) -> None:
        self.cfg_mgr = cfg_mgr
        self.center_online: bool = False
        self.last_sync_error: Optional[str] = None
        self.registered_node_id: Optional[int] = None

    async def ensure_enrolled(self) -> bool:
        cfg = self.cfg_mgr.config
        if cfg.credential_id and cfg.device_secret:
            return True
        if not cfg.center_enabled or not cfg.bootstrap_token:
            return False
        url = f"{cfg.center_base_url.rstrip('/')}/ehs/edge/enroll"
        try:
            tls_kw = build_httpx_tls_kwargs(cfg, url)
            async with httpx.AsyncClient(timeout=cfg.request_timeout_sec, **tls_kw) as client:
                resp = await client.post(
                    url,
                    json={"nodeCode": cfg.node_code, "bootstrapToken": cfg.bootstrap_token},
                    headers={"X-Edge-Bootstrap-Token": cfg.bootstrap_token, "Content-Type": "application/json"},
                )
                resp.raise_for_status()
                body = resp.json()
                data = body.get("data", body) if isinstance(body, dict) else {}
                if data.get("credentialId") and data.get("deviceSecret"):
                    cfg.credential_id = str(data["credentialId"])
                    cfg.device_secret = str(data["deviceSecret"])
                    cfg.bootstrap_token = ""
                    return True
        except Exception as exc:
            self.last_sync_error = f"Bootstrap enroll failed: {exc}"
        return False

    async def register(self, runtime_info: Dict[str, Any]) -> Optional[Dict[str, Any]]:
        cfg = self.cfg_mgr.config
        if not cfg.center_enabled:
            return None
        if not await self.ensure_enrolled():
            self.center_online = False
            self.last_sync_error = "Missing per-device HMAC credentials (EDGE_CREDENTIAL_ID / EDGE_DEVICE_SECRET)"
            return None

        path = "/ehs/edge/register"
        url = f"{cfg.center_base_url.rstrip('/')}{path}"
        payload = {
            "nodeCode": cfg.node_code,
            "nodeName": cfg.node_name,
            "osArch": runtime_info.get("os_arch", ""),
            "chipModel": runtime_info.get("chip_model", ""),
            "precisionMode": runtime_info.get("precision_mode", cfg.precision_mode),
            "activeModelCode": runtime_info.get("model_file", ""),
            "activeModelSha256": runtime_info.get("model_sha256", ""),
            "localDebugUrl": f"http://127.0.0.1:{cfg.local_port}",
            "configVersion": cfg.config_version,
            "channels": [
                {
                    "channelCode": c.channel_code,
                    "channelName": c.channel_name,
                    "deptId": c.dept_id,
                    "placeType": c.place_type,
                    "hazardId": c.hazard_id,
                    "streamSource": c.stream_source,
                    "taskType": c.task_type,
                    "roiPolygon": c.roi_polygon,
                    "confThreshold": c.conf_threshold,
                }
                for c in cfg.channels
            ],
        }
        body_bytes = json.dumps(payload, separators=(",", ":"), ensure_ascii=False).encode("utf-8")
        try:
            tls_kw = build_httpx_tls_kwargs(cfg, url)
            headers = sign_edge_request(cfg, "POST", path, body_bytes)
            async with httpx.AsyncClient(timeout=cfg.request_timeout_sec, **tls_kw) as client:
                resp = await client.post(url, content=body_bytes, headers=headers)
                resp.raise_for_status()
                body = resp.json()
                data = body.get("data", body) if isinstance(body, dict) else {}
                self.center_online = True
                self.last_sync_error = None
                if isinstance(data, dict) and data.get("nodeId"):
                    self.registered_node_id = int(data["nodeId"])
                return data if isinstance(data, dict) else {}
        except Exception as exc:
            self.center_online = False
            self.last_sync_error = str(exc)
            return None

    async def heartbeat(self, metrics: Dict[str, Any]) -> Optional[Dict[str, Any]]:
        cfg = self.cfg_mgr.config
        if not cfg.center_enabled or not await self.ensure_enrolled():
            return None
        path = "/ehs/edge/heartbeat"
        url = f"{cfg.center_base_url.rstrip('/')}{path}"
        body_bytes = json.dumps(metrics, separators=(",", ":"), ensure_ascii=False).encode("utf-8")
        try:
            tls_kw = build_httpx_tls_kwargs(cfg, url)
            headers = sign_edge_request(cfg, "POST", path, body_bytes)
            async with httpx.AsyncClient(timeout=cfg.request_timeout_sec, **tls_kw) as client:
                resp = await client.post(url, content=body_bytes, headers=headers)
                resp.raise_for_status()
                body = resp.json()
                self.center_online = True
                self.last_sync_error = None
                return body.get("data", body) if isinstance(body, dict) else {}
        except Exception as exc:
            self.center_online = False
            self.last_sync_error = str(exc)
            return None

    async def upload_alerts_batch(
        self, events: List[Dict[str, Any]]
    ) -> Tuple[bool, List[str], str, List[str], Optional[str]]:
        cfg = self.cfg_mgr.config
        if not cfg.center_enabled or not events:
            return False, [], "Center sync disabled or empty batch", [], None
        if not await self.ensure_enrolled():
            return False, [], "Missing per-device HMAC credentials", [], None

        path = "/ehs/edge/alerts/batch"
        url = f"{cfg.center_base_url.rstrip('/')}{path}"
        payload = {
            "nodeCode": cfg.node_code,
            "nodeName": cfg.node_name,
            "events": events,
        }
        body_bytes = json.dumps(payload, separators=(",", ":"), ensure_ascii=False).encode("utf-8")
        try:
            tls_kw = build_httpx_tls_kwargs(cfg, url)
            headers = sign_edge_request(cfg, "POST", path, body_bytes)
            async with httpx.AsyncClient(timeout=cfg.request_timeout_sec, **tls_kw) as client:
                resp = await client.post(url, content=body_bytes, headers=headers)
                if 400 <= resp.status_code < 500 and resp.status_code not in (401, 403, 408, 409, 429):
                    perm_ids = [str(ev.get("eventId") or ev.get("alertUuid")) for ev in events]
                    return True, [], f"HTTP {resp.status_code}: {resp.text[:200]}", perm_ids, None
                resp.raise_for_status()
                body = resp.json()
                data = body.get("data", body) if isinstance(body, dict) else {}
                accepted: List[str] = []
                perm_rejected: List[str] = []
                ack_time: Optional[str] = None
                if isinstance(data, dict):
                    accepted = list(data.get("acceptedEventIds") or data.get("acceptedUuids") or [])
                    ack_time = data.get("serverAckTime")
                    for rj in data.get("rejectedEvents", []):
                        if rj.get("errorCode") == "INVALID_PAYLOAD" and rj.get("eventId"):
                            perm_rejected.append(str(rj["eventId"]))
                self.center_online = True
                self.last_sync_error = None
                return True, accepted, "", perm_rejected, ack_time
        except Exception as exc:
            self.center_online = False
            self.last_sync_error = str(exc)
            return False, [], str(exc), [], None

    async def fetch_remote_config(self) -> Optional[Dict[str, Any]]:
        cfg = self.cfg_mgr.config
        if not cfg.center_enabled or not await self.ensure_enrolled():
            return None
        path = f"/ehs/edge/config/{cfg.node_code}"
        url = f"{cfg.center_base_url.rstrip('/')}{path}"
        try:
            tls_kw = build_httpx_tls_kwargs(cfg, url)
            headers = sign_edge_request(cfg, "GET", path, b"")
            async with httpx.AsyncClient(timeout=cfg.request_timeout_sec, **tls_kw) as client:
                resp = await client.get(url, headers=headers)
                resp.raise_for_status()
                body = resp.json()
                return body.get("data", body) if isinstance(body, dict) else None
        except Exception:
            return None
