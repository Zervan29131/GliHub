from __future__ import annotations

import queue
import random
import threading
import time
from pathlib import Path
from typing import Any, Callable, Dict, Generator, List, Optional, Tuple

import cv2
import numpy as np

IMAGE_EXTS = {".jpg", ".jpeg", ".png", ".bmp", ".webp"}


class DynamicFpsController:
    """
    Motion-aware dynamic frame rate controller for low-power edge boxes.
    Downscales frame to 96x96 grayscale to measure inter-frame motion ratio:
    - Static scene -> throttles to `idle_fps` (e.g. 0.5 FPS)
    - Motion detected -> boosts immediately to `active_fps` (e.g. 8~15 FPS) for a 3-second hold window.
    """

    def __init__(
        self,
        enabled: bool = True,
        idle_fps: float = 0.5,
        active_fps: float = 8.0,
        motion_pixel_threshold: float = 0.015,
    ) -> None:
        self.enabled = enabled
        self.idle_fps = max(0.1, idle_fps)
        self.active_fps = max(self.idle_fps, active_fps)
        self.motion_pixel_threshold = motion_pixel_threshold
        self._prev_small: Optional[np.ndarray] = None
        self._last_infer_ts: float = 0.0
        self._active_until_ts: float = 0.0
        self.total_frames_seen: int = 0
        self.frames_inferred: int = 0
        self.frames_skipped: int = 0

    def should_process(self, frame_bgr: np.ndarray, now_ts: Optional[float] = None) -> Tuple[bool, float, float]:
        """Returns (should_infer, target_fps, motion_ratio)."""
        now = now_ts if now_ts is not None else time.monotonic()
        self.total_frames_seen += 1

        if not self.enabled:
            self.frames_inferred += 1
            self._last_infer_ts = now
            return True, self.active_fps, 1.0

        gray = cv2.cvtColor(cv2.resize(frame_bgr, (96, 96)), cv2.COLOR_BGR2GRAY)
        motion_ratio = 1.0
        if self._prev_small is not None:
            diff = cv2.absdiff(gray, self._prev_small)
            motion_ratio = float(np.count_nonzero(diff > 18)) / float(96 * 96)
            if motion_ratio >= self.motion_pixel_threshold:
                self._active_until_ts = now + 3.0
        else:
            self._active_until_ts = now + 1.0

        self._prev_small = gray
        target_fps = self.active_fps if now <= self._active_until_ts else self.idle_fps
        min_interval = 1.0 / max(0.1, target_fps)

        if (now - self._last_infer_ts) >= min_interval or self.frames_inferred == 0:
            self._last_infer_ts = now
            self.frames_inferred += 1
            return True, target_fps, round(motion_ratio, 4)

        self.frames_skipped += 1
        return False, target_fps, round(motion_ratio, 4)


def iter_frames_from_source(
    source: str, base_dir: Path, max_frames: Optional[int] = None
) -> Generator[Tuple[str, np.ndarray], None, None]:
    """
    Unified frame iterator supporting:
      - Local image file or directory of snapshots
      - USB webcam index ("0", "1")
      - RTSP / RTMP / HTTP stream or local MP4 video file
    """
    if not source:
        return

    resolved = Path(source)
    if not resolved.is_absolute() and not source.startswith(("rtsp://", "rtmp://", "http://", "https://")) and not source.isdigit():
        resolved = (base_dir / source).resolve()

    count = 0
    if resolved.exists() and resolved.is_file() and resolved.suffix.lower() in IMAGE_EXTS:
        img = cv2.imread(str(resolved))
        if img is not None:
            yield resolved.name, img
        return

    if resolved.exists() and resolved.is_dir():
        files: List[Path] = sorted(
            [p for p in resolved.rglob("*") if p.is_file() and p.suffix.lower() in IMAGE_EXTS]
        )
        for p in files:
            img = cv2.imread(str(p))
            if img is None:
                continue
            yield p.name, img
            count += 1
            if max_frames and count >= max_frames:
                return
        return

    cap_arg = int(source) if source.isdigit() else (str(resolved) if resolved.exists() else source)
    cap = cv2.VideoCapture(cap_arg)
    try:
        while cap.isOpened():
            ok, frame = cap.read()
            if not ok or frame is None:
                break
            count += 1
            yield f"frame_{count:06d}", frame
            if max_frames and count >= max_frames:
                break
    finally:
        cap.release()


class ResilientStreamWorker:
    """
    P1-03 Multi-RTSP Fault-Isolated Camera Stream Worker.
    - Isolated background reader thread per camera channel
    - Open/read timeouts configured on OpenCV VideoCapture where supported
    - Bounded frame queue (`maxsize=2`) with drop-oldest eviction so burst traffic never leaks RAM
    - Exponential backoff with jitter on stream disconnect; one failing camera never blocks healthy cameras
    """

    def __init__(
        self,
        channel_code: str,
        source: str,
        *,
        open_timeout_ms: int = 4000,
        read_timeout_ms: int = 4000,
        queue_size: int = 2,
        capture_factory: Optional[Callable[[Any], Any]] = None,
    ) -> None:
        self.channel_code = channel_code
        self.source = source
        self.open_timeout_ms = open_timeout_ms
        self.read_timeout_ms = read_timeout_ms
        self._capture_factory = capture_factory or self._default_capture_factory
        self._frame_queue: "queue.Queue[Tuple[str, np.ndarray]]" = queue.Queue(maxsize=max(1, queue_size))
        self._stop_event = threading.Event()
        self._thread: Optional[threading.Thread] = None

        self.state = "STOPPED"  # STOPPED | CONNECTING | STREAMING | RECONNECTING | FAULTED
        self.reconnect_count = 0
        self.frames_captured = 0
        self.frames_dropped_backpressure = 0
        self.consecutive_errors = 0
        self.last_error = ""
        self.last_frame_ts: Optional[float] = None

    def _default_capture_factory(self, src: Any) -> Any:
        cap = cv2.VideoCapture(src)
        for prop_name, val in (
            ("CAP_PROP_OPEN_TIMEOUT_MSEC", self.open_timeout_ms),
            ("CAP_PROP_READ_TIMEOUT_MSEC", self.read_timeout_ms),
            ("CAP_PROP_BUFFERSIZE", 1),
        ):
            prop = getattr(cv2, prop_name, None)
            if prop is not None:
                try:
                    cap.set(prop, val)
                except Exception:
                    pass
        return cap

    def start(self) -> None:
        if self._thread and self._thread.is_alive():
            return
        self._stop_event.clear()
        self._thread = threading.Thread(
            target=self._run_loop, name=f"rtsp-{self.channel_code}", daemon=True
        )
        self._thread.start()

    def stop(self, join_timeout: float = 2.0) -> None:
        self._stop_event.set()
        if self._thread and self._thread.is_alive():
            self._thread.join(timeout=join_timeout)
        self.state = "STOPPED"

    def _push_bounded(self, frame_id: str, frame: np.ndarray) -> None:
        if self._frame_queue.full():
            try:
                self._frame_queue.get_nowait()
                self.frames_dropped_backpressure += 1
            except queue.Empty:
                pass
        try:
            self._frame_queue.put_nowait((frame_id, frame))
        except queue.Full:
            self.frames_dropped_backpressure += 1

    def get_latest_frame(self, timeout: float = 0.25) -> Optional[Tuple[str, np.ndarray]]:
        try:
            item = self._frame_queue.get(timeout=timeout)
            # Drain to freshest frame to minimize latency
            while True:
                try:
                    item = self._frame_queue.get_nowait()
                    self.frames_dropped_backpressure += 1
                except queue.Empty:
                    break
            return item
        except queue.Empty:
            return None

    def _run_loop(self) -> None:
        src_arg: Any = int(self.source) if self.source.isdigit() else self.source
        while not self._stop_event.is_set():
            cap = None
            try:
                self.state = "CONNECTING"
                cap = self._capture_factory(src_arg)
                if not cap or not cap.isOpened():
                    raise ConnectionError(f"Failed to open stream source: {self.source}")
                self.state = "STREAMING"
                self.consecutive_errors = 0
                self.last_error = ""
                while not self._stop_event.is_set():
                    ok, frame = cap.read()
                    if not ok or frame is None:
                        raise IOError(f"Stream read EOF/timeout on {self.channel_code}")
                    self.frames_captured += 1
                    self.last_frame_ts = time.time()
                    self._push_bounded(f"{self.channel_code}_{self.frames_captured:06d}", frame)
            except Exception as exc:
                self.consecutive_errors += 1
                self.reconnect_count += 1
                self.last_error = str(exc)
                self.state = "FAULTED" if self.consecutive_errors >= 10 else "RECONNECTING"
                backoff = min(30.0, 0.5 * (2 ** min(6, self.consecutive_errors - 1))) + random.uniform(0.0, 0.5)
                if self._stop_event.wait(backoff):
                    break
            finally:
                if cap is not None:
                    try:
                        cap.release()
                    except Exception:
                        pass

    def status(self) -> Dict[str, Any]:
        return {
            "channel_code": self.channel_code,
            "state": self.state,
            "queue_depth": self._frame_queue.qsize(),
            "queue_capacity": self._frame_queue.maxsize,
            "frames_captured": self.frames_captured,
            "frames_dropped_backpressure": self.frames_dropped_backpressure,
            "reconnect_count": self.reconnect_count,
            "consecutive_errors": self.consecutive_errors,
            "last_error": self.last_error,
            "last_frame_ts": self.last_frame_ts,
        }


class CameraWorkerPool:
    """Isolated registry managing multi-camera RTSP stream workers independently."""

    def __init__(self) -> None:
        self._lock = threading.RLock()
        self._workers: Dict[str, ResilientStreamWorker] = {}

    def sync_channels(self, channels: List[Any]) -> None:
        with self._lock:
            active_codes = set()
            for ch in channels:
                src = getattr(ch, "stream_source", "") or ""
                if src.startswith(("rtsp://", "rtmp://", "http://", "https://")) or src.isdigit():
                    active_codes.add(ch.channel_code)
                    if ch.channel_code not in self._workers:
                        w = ResilientStreamWorker(ch.channel_code, src)
                        self._workers[ch.channel_code] = w
                        w.start()
            for stale in list(self._workers.keys()):
                if stale not in active_codes:
                    self._workers.pop(stale).stop()

    def register_worker(self, worker: ResilientStreamWorker) -> None:
        with self._lock:
            self._workers[worker.channel_code] = worker

    def stop_all(self) -> None:
        with self._lock:
            for w in self._workers.values():
                w.stop()
            self._workers.clear()

    def summary(self) -> List[Dict[str, Any]]:
        with self._lock:
            return [w.status() for w in self._workers.values()]

