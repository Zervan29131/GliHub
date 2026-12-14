from __future__ import annotations

from datetime import datetime, timezone
import json
import random
import shutil
import sqlite3
import threading
import time
import uuid
from pathlib import Path
from typing import Any, Dict, List, Optional


class OutboxCapacityError(RuntimeError):
    """Raised when unacknowledged critical alerts hit queue/disk capacity limits."""

    def __init__(self, fault_state: str, message: str, event_id: str = "") -> None:
        super().__init__(message)
        self.fault_state = fault_state
        self.event_id = event_id


class OfflineAlertQueue:
    """
    Zero-dependency SQLite WAL durable outbox for store-and-forward edge alerts.
    - Guarantees unacknowledged critical alerts (`PENDING` / `RETRYING` / `DEAD_LETTER`)
      are NEVER silently evicted to make room for new events.
    - Only acknowledged (`ACKED` / `SYNCED`) records are evicted when queue approaches cap.
    - Enforces bounded local emergency fallback log when queue or disk capacity is exhausted.
    """

    def __init__(
        self,
        db_path: Path,
        max_records: int = 5000,
        min_free_disk_mb: int = 64,
        max_emergency_lines: int = 200,
    ) -> None:
        self.db_path = Path(db_path).resolve()
        self.db_path.parent.mkdir(parents=True, exist_ok=True)
        self.emergency_log_path = self.db_path.parent / "local_emergency_alerts.jsonl"
        self.max_records = max(10, int(max_records))
        self.min_free_disk_bytes = max(1, int(min_free_disk_mb)) * 1024 * 1024
        self.max_emergency_lines = max(20, int(max_emergency_lines))
        self.fault_state = "NORMAL"
        self.fault_detail = ""
        self.emergency_overflow_count = 0
        self._lock = threading.RLock()
        self._init_db()

    def _connect(self) -> sqlite3.Connection:
        conn = sqlite3.connect(str(self.db_path), timeout=15.0, check_same_thread=False)
        conn.row_factory = sqlite3.Row
        conn.execute("PRAGMA journal_mode=WAL;")
        conn.execute("PRAGMA synchronous=FULL;")
        conn.execute("PRAGMA busy_timeout=10000;")
        return conn

    def _init_db(self) -> None:
        with self._lock, self._connect() as conn:
            conn.execute(
                """
                CREATE TABLE IF NOT EXISTS edge_alert_outbox (
                    id INTEGER PRIMARY KEY AUTOINCREMENT,
                    alert_uuid TEXT NOT NULL UNIQUE,
                    event_id TEXT,
                    channel_code TEXT NOT NULL,
                    dept_id INTEGER NOT NULL DEFAULT 103,
                    place_type TEXT NOT NULL DEFAULT 'PRODUCTION',
                    hazard_id INTEGER,
                    task_type TEXT NOT NULL DEFAULT 'detect',
                    model_name TEXT NOT NULL,
                    severity TEXT NOT NULL DEFAULT 'HIGH',
                    captured_at TEXT NOT NULL,
                    occurred_at TEXT,
                    detections_json TEXT NOT NULL,
                    crop_b64 TEXT,
                    thumb_b64 TEXT,
                    status TEXT NOT NULL DEFAULT 'PENDING',
                    retry_count INTEGER NOT NULL DEFAULT 0,
                    next_retry_ts REAL NOT NULL DEFAULT 0,
                    last_attempt_ts REAL NOT NULL DEFAULT 0,
                    acked_at TEXT,
                    ack_server_time TEXT,
                    last_error TEXT,
                    created_ts REAL NOT NULL
                );
                """
            )
            existing_cols = {
                str(r["name"]) for r in conn.execute("PRAGMA table_info(edge_alert_outbox);").fetchall()
            }
            migrations = {
                "event_id": "TEXT",
                "severity": "TEXT NOT NULL DEFAULT 'HIGH'",
                "occurred_at": "TEXT",
                "last_attempt_ts": "REAL NOT NULL DEFAULT 0",
                "acked_at": "TEXT",
                "ack_server_time": "TEXT",
            }
            for col, col_def in migrations.items():
                if col not in existing_cols:
                    conn.execute(f"ALTER TABLE edge_alert_outbox ADD COLUMN {col} {col_def};")

            conn.execute("UPDATE edge_alert_outbox SET event_id = alert_uuid WHERE event_id IS NULL;")
            conn.execute("UPDATE edge_alert_outbox SET occurred_at = captured_at WHERE occurred_at IS NULL;")
            conn.execute(
                "CREATE INDEX IF NOT EXISTS idx_outbox_status_retry ON edge_alert_outbox(status, next_retry_ts, id);"
            )
            conn.execute(
                "CREATE UNIQUE INDEX IF NOT EXISTS uk_outbox_event_id ON edge_alert_outbox(event_id) WHERE event_id IS NOT NULL;"
            )
            conn.commit()

    def _free_disk_bytes(self) -> int:
        return int(shutil.disk_usage(self.db_path.parent).free)

    def _append_emergency_fallback(self, record: Dict[str, Any]) -> None:
        self.emergency_overflow_count += 1
        lines: List[str] = []
        if self.emergency_log_path.exists():
            lines = self.emergency_log_path.read_text(encoding="utf-8", errors="ignore").splitlines()
        lines.append(json.dumps(record, ensure_ascii=False))
        if len(lines) > self.max_emergency_lines:
            lines = lines[-self.max_emergency_lines :]
        self.emergency_log_path.write_text("\n".join(lines) + "\n", encoding="utf-8")

    def enqueue(
        self,
        *,
        channel_code: str,
        dept_id: int,
        place_type: str,
        hazard_id: Optional[int],
        task_type: str,
        model_name: str,
        captured_at: str,
        detections: List[Dict[str, Any]],
        crop_b64: str = "",
        thumb_b64: str = "",
        alert_uuid: Optional[str] = None,
        event_id: Optional[str] = None,
        severity: str = "HIGH",
        occurred_at: Optional[str] = None,
    ) -> str:
        eid = event_id or alert_uuid or f"evt-{uuid.uuid4().hex[:20]}"
        uid = alert_uuid or eid
        occ = occurred_at or captured_at
        now = time.time()

        with self._lock, self._connect() as conn:
            # First prune acknowledged historical rows if near capacity
            self._prune_acknowledged(conn)

            # Check remaining disk space and unacknowledged critical queue depth
            free_bytes = self._free_disk_bytes()
            if free_bytes < self.min_free_disk_bytes:
                self.fault_state = "DISK_SPACE_CRITICAL"
                self.fault_detail = f"Free disk {free_bytes // (1024 * 1024)} MB < min {self.min_free_disk_bytes // (1024 * 1024)} MB"
                self._append_emergency_fallback(
                    {"event_id": eid, "channel_code": channel_code, "occurred_at": occ, "severity": severity, "fault": self.fault_state}
                )
                raise OutboxCapacityError(self.fault_state, self.fault_detail, eid)

            unacked = int(
                conn.execute(
                    "SELECT COUNT(*) AS cnt FROM edge_alert_outbox WHERE status IN ('PENDING', 'RETRYING', 'DEAD_LETTER')"
                ).fetchone()["cnt"]
            )
            if unacked >= self.max_records:
                self.fault_state = "OUTBOX_CAPACITY_FULL"
                self.fault_detail = f"Unacknowledged critical queue reached cap ({unacked}/{self.max_records})"
                self._append_emergency_fallback(
                    {"event_id": eid, "channel_code": channel_code, "occurred_at": occ, "severity": severity, "fault": self.fault_state}
                )
                raise OutboxCapacityError(self.fault_state, self.fault_detail, eid)

            self.fault_state = "NORMAL"
            self.fault_detail = ""
            conn.execute(
                """
                INSERT OR IGNORE INTO edge_alert_outbox (
                    alert_uuid, event_id, channel_code, dept_id, place_type, hazard_id,
                    task_type, model_name, severity, captured_at, occurred_at, detections_json,
                    crop_b64, thumb_b64, status, retry_count, next_retry_ts, created_ts
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 'PENDING', 0, 0, ?)
                """,
                (
                    uid,
                    eid,
                    channel_code,
                    dept_id,
                    place_type,
                    hazard_id,
                    task_type,
                    model_name,
                    severity,
                    captured_at,
                    occ,
                    json.dumps(
                        detections,
                        ensure_ascii=False,
                        default=lambda o: float(o) if hasattr(o, "__float__") else str(o),
                    ),
                    crop_b64,
                    thumb_b64,
                    now,
                ),
            )
            conn.commit()
        return eid

    def _prune_acknowledged(self, conn: sqlite3.Connection) -> None:
        row = conn.execute("SELECT COUNT(*) AS cnt FROM edge_alert_outbox").fetchone()
        total = int(row["cnt"]) if row else 0
        overflow = total - (self.max_records - 1)
        if overflow <= 0:
            return
        # NEVER evict unacknowledged critical alerts (`PENDING` / `RETRYING` / `DEAD_LETTER`)
        conn.execute(
            """
            DELETE FROM edge_alert_outbox WHERE id IN (
                SELECT id FROM edge_alert_outbox
                WHERE status IN ('ACKED', 'SYNCED')
                ORDER BY id ASC
                LIMIT ?
            )
            """,
            (overflow,),
        )

    def fetch_ready_batch(self, limit: int = 10, ignore_backoff: bool = False) -> List[Dict[str, Any]]:
        now = time.time()
        with self._lock, self._connect() as conn:
            if ignore_backoff:
                rows = conn.execute(
                    """
                    SELECT * FROM edge_alert_outbox
                    WHERE status IN ('PENDING', 'RETRYING')
                    ORDER BY id ASC LIMIT ?
                    """,
                    (limit,),
                ).fetchall()
            else:
                rows = conn.execute(
                    """
                    SELECT * FROM edge_alert_outbox
                    WHERE status IN ('PENDING', 'RETRYING') AND next_retry_ts <= ?
                    ORDER BY id ASC LIMIT ?
                    """,
                    (now, limit),
                ).fetchall()

        batch: List[Dict[str, Any]] = []
        for r in rows:
            eid = r["event_id"] or r["alert_uuid"]
            batch.append(
                {
                    "id": r["id"],
                    "eventId": eid,
                    "alertUuid": r["alert_uuid"],
                    "channelCode": r["channel_code"],
                    "deptId": r["dept_id"],
                    "placeType": r["place_type"],
                    "hazardId": r["hazard_id"],
                    "taskType": r["task_type"],
                    "modelName": r["model_name"],
                    "severity": r["severity"] or "HIGH",
                    "capturedAt": r["captured_at"],
                    "occurredAt": r["occurred_at"] or r["captured_at"],
                    "detections": json.loads(r["detections_json"] or "[]"),
                    "cropImageB64": r["crop_b64"] or "",
                    "annotatedThumbB64": r["thumb_b64"] or "",
                    "retryCount": r["retry_count"],
                }
            )
        return batch

    def mark_acked(self, event_or_alert_ids: List[str], ack_server_time: Optional[str] = None) -> int:
        if not event_or_alert_ids:
            return 0
        acked_iso = datetime.now(timezone.utc).astimezone().isoformat(timespec="seconds")
        placeholders = ",".join("?" for _ in event_or_alert_ids)
        params = [acked_iso, ack_server_time or acked_iso] + list(event_or_alert_ids) + list(event_or_alert_ids)
        with self._lock, self._connect() as conn:
            cur = conn.execute(
                f"""
                UPDATE edge_alert_outbox
                SET status = 'ACKED', acked_at = ?, ack_server_time = ?, last_error = NULL
                WHERE event_id IN ({placeholders}) OR alert_uuid IN ({placeholders})
                """,
                params,
            )
            self._prune_acknowledged(conn)
            unacked = int(
                conn.execute(
                    "SELECT COUNT(*) AS cnt FROM edge_alert_outbox WHERE status IN ('PENDING', 'RETRYING', 'DEAD_LETTER')"
                ).fetchone()["cnt"]
            )
            if unacked < self.max_records and self._free_disk_bytes() >= self.min_free_disk_bytes:
                self.fault_state = "NORMAL"
                self.fault_detail = ""
            conn.commit()
            return cur.rowcount

    def mark_synced(self, alert_uuids: List[str]) -> int:
        return self.mark_acked(alert_uuids)

    def mark_retry(self, event_or_alert_ids: List[str], error_msg: str) -> None:
        if not event_or_alert_ids:
            return
        now = time.time()
        with self._lock, self._connect() as conn:
            for key_id in event_or_alert_ids:
                row = conn.execute(
                    "SELECT retry_count FROM edge_alert_outbox WHERE event_id = ? OR alert_uuid = ?",
                    (key_id, key_id),
                ).fetchone()
                rc = (int(row["retry_count"]) + 1) if row else 1
                base_backoff = min(120.0, 2.0 ** min(rc, 7))
                # Equal-jitter backoff avoids synchronized thundering-herd retries on recovery
                jittered = round(base_backoff * random.uniform(0.5, 1.0), 3)
                conn.execute(
                    """
                    UPDATE edge_alert_outbox
                    SET status = 'RETRYING', retry_count = ?, next_retry_ts = ?, last_attempt_ts = ?, last_error = ?
                    WHERE event_id = ? OR alert_uuid = ?
                    """,
                    (rc, now + jittered, now, error_msg[:300], key_id, key_id),
                )
            conn.commit()

    def mark_dead_letter(self, event_or_alert_ids: List[str], error_msg: str) -> int:
        if not event_or_alert_ids:
            return 0
        now = time.time()
        placeholders = ",".join("?" for _ in event_or_alert_ids)
        params = [now, error_msg[:300]] + list(event_or_alert_ids) + list(event_or_alert_ids)
        with self._lock, self._connect() as conn:
            cur = conn.execute(
                f"""
                UPDATE edge_alert_outbox
                SET status = 'DEAD_LETTER', retry_count = retry_count + 1, last_attempt_ts = ?, last_error = ?
                WHERE event_id IN ({placeholders}) OR alert_uuid IN ({placeholders})
                """,
                params,
            )
            conn.commit()
            return cur.rowcount

    def list_dead_letters(self, limit: int = 50) -> List[Dict[str, Any]]:
        with self._lock, self._connect() as conn:
            rows = conn.execute(
                """
                SELECT id, alert_uuid, event_id, channel_code, severity, occurred_at, status, retry_count, last_error
                FROM edge_alert_outbox
                WHERE status = 'DEAD_LETTER' OR retry_count >= 5
                ORDER BY id DESC LIMIT ?
                """,
                (limit,),
            ).fetchall()
        return [dict(r) for r in rows]

    def replay_dead_letters(self, event_ids: Optional[List[str]] = None) -> int:
        with self._lock, self._connect() as conn:
            if event_ids:
                placeholders = ",".join("?" for _ in event_ids)
                cur = conn.execute(
                    f"""
                    UPDATE edge_alert_outbox
                    SET status = 'PENDING', retry_count = 0, next_retry_ts = 0, last_error = NULL
                    WHERE event_id IN ({placeholders}) OR alert_uuid IN ({placeholders})
                    """,
                    list(event_ids) + list(event_ids),
                )
            else:
                cur = conn.execute(
                    """
                    UPDATE edge_alert_outbox
                    SET status = 'PENDING', retry_count = 0, next_retry_ts = 0, last_error = NULL
                    WHERE status = 'DEAD_LETTER'
                    """
                )
            conn.commit()
            return cur.rowcount

    def stats(self) -> Dict[str, Any]:
        with self._lock, self._connect() as conn:
            rows = conn.execute(
                "SELECT status, COUNT(*) AS cnt FROM edge_alert_outbox GROUP BY status"
            ).fetchall()
            counts = {"PENDING": 0, "RETRYING": 0, "ACKED": 0, "SYNCED": 0, "DEAD_LETTER": 0}
            for r in rows:
                counts[str(r["status"])] = int(r["cnt"])
            recent = conn.execute(
                """
                SELECT alert_uuid, COALESCE(event_id, alert_uuid) AS event_id, channel_code, task_type,
                       model_name, severity, captured_at, COALESCE(occurred_at, captured_at) AS occurred_at,
                       acked_at, status, retry_count, last_error
                FROM edge_alert_outbox ORDER BY id DESC LIMIT 15
                """
            ).fetchall()
            oldest_row = conn.execute(
                "SELECT MIN(created_ts) AS min_ts FROM edge_alert_outbox WHERE status IN ('PENDING', 'RETRYING')"
            ).fetchone()
        pending_total = counts["PENDING"] + counts["RETRYING"]
        acked_total = counts["ACKED"] + counts["SYNCED"]
        oldest_age_sec = (
            round(max(0.0, time.time() - float(oldest_row["min_ts"])), 2)
            if (oldest_row and oldest_row["min_ts"] is not None)
            else 0.0
        )
        return {
            "pending": pending_total,
            "retrying": counts["RETRYING"],
            "synced": acked_total,
            "acked": acked_total,
            "dead_letter": counts["DEAD_LETTER"],
            "failed": counts["DEAD_LETTER"],
            "total": sum(counts.values()),
            "oldest_unacked_age_seconds": oldest_age_sec,
            "max_records": self.max_records,
            "min_free_disk_mb": self.min_free_disk_bytes // (1024 * 1024),
            "free_disk_mb": self._free_disk_bytes() // (1024 * 1024),
            "fault_state": self.fault_state,
            "fault_detail": self.fault_detail,
            "emergency_overflow_count": self.emergency_overflow_count,
            "db_path": str(self.db_path),
            "recent": [dict(r) for r in recent],
        }
