"""
GliHub 3.0 P1-02 Unified AI Inference Runtime Abstraction Layer.

Provides:
1. Pure-Python ONNX protobuf preflight inspector (IR version, opset 11..22, custom domains, SHA-256).
2. Verified Execution Provider probing that distinguishes OS hardware presence from usable ORT EP
   and documents Linux container vs host native acceleration boundaries.
3. Shared thread-safe session registry (avoids mod-yolov5 / mod-yolo26 loading duplicate sessions)
   with explicit unload-on-disable and LRU memory budget eviction.
4. Bounded concurrency (`BoundedSemaphore`) + `ThreadPoolExecutor` isolation off the asyncio event loop.
"""
from __future__ import annotations

import asyncio
from collections import OrderedDict, deque
from concurrent.futures import ThreadPoolExecutor
import gc
import hashlib
import os
from pathlib import Path
import platform
import threading
import time
from typing import Any, Callable, Dict, List, Optional, Set, Tuple, TypeVar

from config import settings

T = TypeVar("T")

MIN_SUPPORTED_OPSET = 11
MAX_SUPPORTED_OPSET = 22
MAX_SUPPORTED_IR = 11


def is_running_in_container() -> bool:
    if Path("/.dockerenv").exists():
        return True
    cgroup = Path("/proc/1/cgroup")
    if cgroup.exists():
        txt = cgroup.read_text(encoding="utf-8", errors="ignore")
        if any(tok in txt for tok in ("docker", "containerd", "kubepods", "podman")):
            return True
    return False


def _read_varint(buf: bytes, pos: int) -> Tuple[int, int]:
    val = 0
    shift = 0
    while pos < len(buf):
        b = buf[pos]
        pos += 1
        val |= (b & 0x7F) << shift
        if not (b & 0x80):
            return val, pos
        shift += 7
    raise ValueError("Truncated protobuf varint in ONNX model")


def inspect_onnx_file(model_path: Path) -> Dict[str, Any]:
    """Pure-Python ONNX protobuf preflight check without requiring heavy `onnx` package at runtime."""
    p = Path(model_path).resolve()
    if not p.exists() or not p.is_file():
        raise FileNotFoundError(f"ONNX model not found: {p}")
    size_bytes = p.stat().st_size
    if size_bytes < 64:
        raise ValueError(f"Invalid/truncated ONNX model (<64 bytes): {p.name}")

    raw = p.read_bytes()
    sha256 = hashlib.sha256(raw).hexdigest()

    idx = 0
    ir_version: Optional[int] = None
    opsets: Dict[str, int] = {}
    has_graph = False
    producer_name = ""

    while idx < len(raw):
        tag, idx = _read_varint(raw, idx)
        fn = tag >> 3
        wt = tag & 7
        if wt == 0:
            val, idx = _read_varint(raw, idx)
            if fn == 1:
                ir_version = val
        elif wt == 1:
            idx += 8
        elif wt == 2:
            ln, idx = _read_varint(raw, idx)
            if idx + ln > len(raw):
                raise ValueError(f"Corrupted ONNX protobuf payload in {p.name}")
            if fn == 2:
                producer_name = raw[idx : idx + ln].decode("utf-8", "replace")
            elif fn == 7:
                has_graph = True
            elif fn == 8:
                sub = raw[idx : idx + ln]
                si = 0
                dom = ""
                ver = 0
                while si < len(sub):
                    stag, si = _read_varint(sub, si)
                    sfn = stag >> 3
                    swt = stag & 7
                    if swt == 2:
                        sln, si = _read_varint(sub, si)
                        if sfn == 1:
                            dom = sub[si : si + sln].decode("utf-8", "replace")
                        si += sln
                    elif swt == 0:
                        sv, si = _read_varint(sub, si)
                        if sfn == 2:
                            ver = sv
                    elif swt == 1:
                        si += 8
                    elif swt == 5:
                        si += 4
                    else:
                        break
                opsets[dom or "ai.onnx"] = ver
            idx += ln
        elif wt == 5:
            idx += 4
        else:
            raise ValueError(f"Unsupported protobuf wire type {wt} in {p.name}")

    default_opset = opsets.get("ai.onnx", 0)
    warnings: List[str] = []
    compatible = True
    if not has_graph or ir_version is None or ir_version <= 0:
        compatible = False
        warnings.append("Missing ONNX GraphProto or IR version")
    elif ir_version > MAX_SUPPORTED_IR:
        compatible = False
        warnings.append(f"ONNX IR version {ir_version} exceeds max supported {MAX_SUPPORTED_IR}")
    if default_opset and not (MIN_SUPPORTED_OPSET <= default_opset <= MAX_SUPPORTED_OPSET):
        compatible = False
        warnings.append(f"Default ONNX opset {default_opset} outside [{MIN_SUPPORTED_OPSET}, {MAX_SUPPORTED_OPSET}]")

    prec = "INT8_QDQ" if ".int8." in p.name.lower() else ("FP16" if ".fp16." in p.name.lower() else "FP32")
    return {
        "file": p.name,
        "path": str(p),
        "size_bytes": size_bytes,
        "size_mb": round(size_bytes / (1024.0 * 1024.0), 3),
        "sha256": sha256,
        "ir_version": ir_version,
        "default_opset": default_opset,
        "opsets": opsets,
        "producer": producer_name,
        "quantization_type": prec,
        "compatible": compatible,
        "warnings": warnings,
    }


def probe_execution_providers(
    precision_mode: str = "int8",
    model_path: Optional[Path] = None,
    preferred_backend: str = "auto",
) -> Dict[str, Any]:
    """
    Determine usable ONNX Runtime Execution Providers without conflating host OS hardware with ORT EP readiness.
    """
    in_container = is_running_in_container()
    ort_installed = False
    ort_version = "not-installed"
    available: List[str] = []
    try:
        import onnxruntime as ort  # type: ignore

        ort_installed = True
        ort_version = getattr(ort, "__version__", "unknown")
        available = list(ort.get_available_providers())
    except ImportError:
        available = []

    is_int8 = (model_path is not None and ".int8." in model_path.name.lower()) or precision_mode.lower() == "int8"
    selected: List[str] = []
    fallback_triggered = False
    fallback_reason = ""

    pref = (preferred_backend or settings.default_device or "auto").lower()
    if pref in ("cuda", "gpu", "gpu-pro"):
        if "TensorrtExecutionProvider" in available:
            selected.append("TensorrtExecutionProvider")
        if "CUDAExecutionProvider" in available:
            selected.append("CUDAExecutionProvider")
        else:
            fallback_triggered = True
            fallback_reason = (
                "Requested GPU/CUDA backend, but CUDAExecutionProvider is unavailable in current ONNX Runtime / container; falling back to CPUExecutionProvider."
            )
    elif pref == "coreml":
        if in_container:
            fallback_triggered = True
            fallback_reason = "CoreMLExecutionProvider is unavailable inside Linux containers; falling back to CPUExecutionProvider."
        elif "CoreMLExecutionProvider" in available and not is_int8:
            selected.append("CoreMLExecutionProvider")
        else:
            fallback_triggered = True
            fallback_reason = (
                "INT8 QDQ uses native ARM64 CPUExecutionProvider (avoids CoreML subgraph fallback)."
                if is_int8
                else "CoreMLExecutionProvider not present; falling back to CPUExecutionProvider."
            )
    elif pref == "directml":
        if "DmlExecutionProvider" in available and not is_int8:
            selected.append("DmlExecutionProvider")
        else:
            fallback_triggered = True
            fallback_reason = "DmlExecutionProvider unavailable or bypassed for INT8 QDQ; using CPUExecutionProvider."
    elif pref == "openvino":
        if "OpenVINOExecutionProvider" in available:
            selected.append("OpenVINOExecutionProvider")
        else:
            fallback_triggered = True
            fallback_reason = "OpenVINOExecutionProvider unavailable; falling back to CPUExecutionProvider."
    else:
        if "TensorrtExecutionProvider" in available:
            selected.append("TensorrtExecutionProvider")
        if "CUDAExecutionProvider" in available:
            selected.append("CUDAExecutionProvider")
        if "OpenVINOExecutionProvider" in available:
            selected.append("OpenVINOExecutionProvider")
        if "DmlExecutionProvider" in available and not is_int8:
            selected.append("DmlExecutionProvider")
        if "CoreMLExecutionProvider" in available and not is_int8 and not in_container:
            selected.append("CoreMLExecutionProvider")

    if "CPUExecutionProvider" not in selected and "CPUExecutionProvider" in available:
        selected.append("CPUExecutionProvider")
    elif not selected:
        selected.append("CPUExecutionProvider")

    boundary_note = (
        "Linux Docker container: CoreML/DirectML host GPUs are unreachable; NVIDIA GPU requires onnxruntime-gpu + nvidia-container-toolkit."
        if in_container
        else f"Native host runtime ({platform.system()} {platform.machine()})."
    )
    return {
        "ort_installed": ort_installed,
        "ort_version": ort_version,
        "running_in_container": in_container,
        "available_providers": available,
        "selected_providers": selected,
        "primary_provider": selected[0],
        "fallback_triggered": fallback_triggered,
        "fallback_reason": fallback_reason,
        "boundary_note": boundary_note,
    }


class UnifiedInferenceRuntime:
    """
    Shared model pool, memory budget controller, and async-isolated thread executor for AI plugins.
    """

    def __init__(self) -> None:
        self._lock = threading.RLock()
        self._sessions: "OrderedDict[str, Dict[str, Any]]" = OrderedDict()
        self._plugin_refs: Dict[str, Set[str]] = {}
        self._max_memory_mb = max(128, int(getattr(settings, "max_model_memory_mb", 512)))
        self._max_workers = max(1, int(getattr(settings, "inference_concurrency", 2)))
        self._semaphore = threading.BoundedSemaphore(self._max_workers)
        self._executor = ThreadPoolExecutor(max_workers=self._max_workers, thread_name_prefix="glihub-infer")
        self._latencies_ms: deque[float] = deque(maxlen=256)
        self._total_inferences = 0
        self._total_failures = 0

    def _current_pool_mb(self) -> float:
        # Rough runtime footprint heuristic: quantized ONNX weight size * 3.5x arena overhead
        return sum(float(entry.get("est_ram_mb", 32.0)) for entry in self._sessions.values())

    def _evict_if_needed(self, incoming_mb: float, protect_key: Optional[str] = None) -> List[str]:
        evicted: List[str] = []
        while self._sessions and (self._current_pool_mb() + incoming_mb) > self._max_memory_mb:
            evict_key = None
            for k in self._sessions.keys():
                if k != protect_key:
                    evict_key = k
                    break
            if evict_key is None:
                break
            self._sessions.pop(evict_key, None)
            for refs in self._plugin_refs.values():
                refs.discard(evict_key)
            evicted.append(evict_key)
        if evicted:
            gc.collect()
        return evicted

    def acquire_runner(
        self,
        model_path: Path,
        *,
        plugin_id: str,
        default_names: Optional[Dict[int, str]] = None,
        preferred_backend: str = "auto",
    ):
        from core.precision import LowPrecisionOnnxRunner

        resolved = Path(model_path).resolve()
        meta = inspect_onnx_file(resolved)
        if not meta["compatible"]:
            raise RuntimeError(f"ONNX preflight failed for {resolved.name}: {'; '.join(meta['warnings'])}")

        key = str(resolved)
        with self._lock:
            self._plugin_refs.setdefault(plugin_id, set()).add(key)
            if key in self._sessions:
                self._sessions.move_to_end(key)
                return self._sessions[key]["runner"]

            est_ram_mb = max(24.0, round(meta["size_mb"] * 3.5, 1))
            self._evict_if_needed(est_ram_mb, protect_key=key)

            probe = probe_execution_providers(
                precision_mode=meta["quantization_type"],
                model_path=resolved,
                preferred_backend=preferred_backend,
            )
            runner = LowPrecisionOnnxRunner(
                resolved,
                default_names=default_names,
                preferred_providers=probe["selected_providers"],
                preflight_meta=meta,
                provider_probe=probe,
            )
            self._sessions[key] = {
                "runner": runner,
                "meta": meta,
                "probe": probe,
                "est_ram_mb": est_ram_mb,
                "loaded_at": time.time(),
            }
            return runner

    def unload_plugin(self, plugin_id: str) -> List[str]:
        """Release model sessions only referenced by `plugin_id` when disabled."""
        unloaded: List[str] = []
        with self._lock:
            keys = self._plugin_refs.pop(plugin_id, set())
            for k in list(keys):
                still_used = any(k in refs for refs in self._plugin_refs.values())
                if not still_used and k in self._sessions:
                    self._sessions.pop(k, None)
                    unloaded.append(Path(k).name)
            if unloaded:
                gc.collect()
        return unloaded

    def unload_model(self, model_name_or_path: str) -> bool:
        with self._lock:
            target = next(
                (k for k in list(self._sessions.keys()) if k == model_name_or_path or Path(k).name == model_name_or_path),
                None,
            )
            if target is None:
                return False
            self._sessions.pop(target, None)
            for refs in self._plugin_refs.values():
                refs.discard(target)
            gc.collect()
            return True

    def run_sync_isolated(self, fn: Callable[..., T], *args: Any, **kwargs: Any) -> T:
        t0 = time.perf_counter()
        acquired = self._semaphore.acquire(timeout=30.0)
        if not acquired:
            self._total_failures += 1
            raise TimeoutError("AI inference worker pool saturated; concurrency budget exhausted")
        try:
            res = fn(*args, **kwargs)
            self._total_inferences += 1
            self._latencies_ms.append(round((time.perf_counter() - t0) * 1000.0, 2))
            return res
        except Exception:
            self._total_failures += 1
            raise
        finally:
            self._semaphore.release()

    async def run_in_executor(self, fn: Callable[..., T], *args: Any, **kwargs: Any) -> T:
        loop = asyncio.get_running_loop()
        return await loop.run_in_executor(self._executor, lambda: self.run_sync_isolated(fn, *args, **kwargs))

    def status_snapshot(self) -> Dict[str, Any]:
        with self._lock:
            lats = sorted(self._latencies_ms)
            p50 = lats[len(lats) // 2] if lats else 0.0
            p95 = lats[min(len(lats) - 1, int(len(lats) * 0.95))] if lats else 0.0
            workers = int(os.getenv("UVICORN_WORKERS", str(getattr(settings, "uvicorn_workers", 1))))
            from core.precision import precision_manager

            return {
                "max_model_memory_mb": self._max_memory_mb,
                "estimated_pool_memory_mb": round(self._current_pool_mb(), 2),
                "inference_concurrency_limit": self._max_workers,
                "ort_intra_threads": precision_manager.ort_intra_threads,
                "ort_inter_threads": precision_manager.ort_inter_threads,
                "opencv_num_threads": precision_manager.opencv_num_threads,
                "loaded_model_count": len(self._sessions),
                "loaded_models": [
                    {
                        "file": entry["meta"]["file"],
                        "sha256": entry["meta"]["sha256"],
                        "quantization_type": entry["meta"]["quantization_type"],
                        "onnx_opset": entry["meta"]["default_opset"],
                        "active_provider": entry["runner"].active_provider,
                        "est_ram_mb": entry["est_ram_mb"],
                    }
                    for entry in self._sessions.values()
                ],
                "total_inferences": self._total_inferences,
                "total_failures": self._total_failures,
                "latency_p50_ms": p50,
                "latency_p95_ms": p95,
                "uvicorn_workers": workers,
                "multi_worker_warning": (
                    f"UVICORN_WORKERS={workers} duplicates loaded ONNX models across processes; keep UVICORN_WORKERS=1 on constrained hosts."
                    if workers > 1
                    else None
                ),
            }


unified_runtime = UnifiedInferenceRuntime()
