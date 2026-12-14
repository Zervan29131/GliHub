"""
GliHub 3.0 P1-02 Model Evaluation & Quantization Parity Validator.

Supports:
- Detection metrics (Precision, Recall, F1, mAP@0.5, Miss Rate, False Positive Rate)
- Electronic Fence / Polygon ROI violation evaluation
- Pose Estimation OKS, Segmentation mask IoU, Oriented Bounding Box (OBB) IoU
- Five industrial stress buckets (`low_light`, `occlusion`, `far_distance`, `complex_background`, `camera_angle`)
- Real ONNX Runtime FP32 vs FP16 vs INT8 output parity, P50/P95 latency, RSS memory delta, CPU%, throughput
- Honest reporting: if labeled ground-truth dataset is absent, accuracy fields remain `PENDING_LABELED_DATASET`.
"""
from __future__ import annotations

import math
import os
from pathlib import Path
import platform
import time
from typing import Any, Dict, List, Optional, Sequence, Tuple

import cv2
import numpy as np
import psutil

from core.precision import LowPrecisionOnnxRunner
from core.unified_runtime import inspect_onnx_file, probe_execution_providers

SCENARIO_CATEGORIES = (
    "low_light",
    "occlusion",
    "far_distance",
    "complex_background",
    "camera_angle",
)

SIGMA_COCO_17 = np.array(
    [0.026, 0.025, 0.025, 0.035, 0.035, 0.079, 0.079, 0.072, 0.072, 0.062, 0.062, 0.107, 0.107, 0.087, 0.087, 0.089, 0.089],
    dtype=np.float32,
)


def box_iou_xyxy(a: Sequence[float], b: Sequence[float]) -> float:
    x1 = max(float(a[0]), float(b[0]))
    y1 = max(float(a[1]), float(b[1]))
    x2 = min(float(a[2]), float(b[2]))
    y2 = min(float(a[3]), float(b[3]))
    inter = max(0.0, x2 - x1) * max(0.0, y2 - y1)
    area_a = max(0.0, float(a[2]) - float(a[0])) * max(0.0, float(a[3]) - float(a[1]))
    area_b = max(0.0, float(b[2]) - float(b[0])) * max(0.0, float(b[3]) - float(b[1]))
    union = area_a + area_b - inter
    return inter / union if union > 1e-9 else 0.0


def compute_mask_iou(pred_mask: np.ndarray, gt_mask: np.ndarray) -> float:
    p = pred_mask.astype(bool)
    g = gt_mask.astype(bool)
    inter = float(np.logical_and(p, g).sum())
    union = float(np.logical_or(p, g).sum())
    return inter / union if union > 1e-9 else 1.0


def compute_pose_oks(pred_kpts: np.ndarray, gt_kpts: np.ndarray, bbox_area: float) -> float:
    """Compute COCO Object Keypoint Similarity for pose models (`kpts`: N x 3 with x,y,vis)."""
    if len(gt_kpts) == 0 or bbox_area <= 0:
        return 0.0
    sigmas = SIGMA_COCO_17[: len(gt_kpts)]
    dx = pred_kpts[:, 0] - gt_kpts[:, 0]
    dy = pred_kpts[:, 1] - gt_kpts[:, 1]
    vis = gt_kpts[:, 2] > 0 if gt_kpts.shape[1] >= 3 else np.ones(len(gt_kpts), dtype=bool)
    if not np.any(vis):
        return 0.0
    vars_ = (sigmas * 2.0) ** 2
    e = (dx ** 2 + dy ** 2) / (2.0 * bbox_area * vars_ + 1e-9)
    return float(np.mean(np.exp(-e[vis])))


def compute_rotated_obb_iou(poly_a: Sequence[Sequence[float]], poly_b: Sequence[Sequence[float]]) -> float:
    """Compute polygon IoU for 4-corner oriented bounding boxes."""
    pts_a = np.asarray(poly_a, dtype=np.float32)
    pts_b = np.asarray(poly_b, dtype=np.float32)
    area_a = abs(float(cv2.contourArea(pts_a)))
    area_b = abs(float(cv2.contourArea(pts_b)))
    ret, inter_poly = cv2.intersectConvexConvex(pts_a, pts_b)
    inter = abs(float(ret)) if ret > 0 else 0.0
    union = area_a + area_b - inter
    return inter / union if union > 1e-9 else 0.0


def point_in_polygon(pt: Tuple[float, float], polygon: Sequence[Sequence[float]]) -> bool:
    if len(polygon) < 3:
        return True
    cnt = np.asarray(polygon, dtype=np.float32)
    return cv2.pointPolygonTest(cnt, (float(pt[0]), float(pt[1])), False) >= 0


def evaluate_detection_dataset(
    predictions_by_image: Dict[str, List[Dict[str, Any]]],
    ground_truth_by_image: Dict[str, Dict[str, Any]],
    iou_threshold: float = 0.5,
) -> Dict[str, Any]:
    """Compute Precision, Recall, F1, AP@0.5 proxy, Miss Rate, False Positive Rate, plus per-scenario slices."""
    if not ground_truth_by_image:
        return {"status": "PENDING_LABELED_DATASET", "reason": "No labeled industrial ground-truth dataset supplied."}

    tp_total = fp_total = fn_total = 0
    matched_scores: List[Tuple[float, int]] = []
    scenario_stats: Dict[str, Dict[str, int]] = {s: {"tp": 0, "fp": 0, "fn": 0} for s in SCENARIO_CATEGORIES}

    for img_id, gt_info in ground_truth_by_image.items():
        gt_boxes = list(gt_info.get("boxes", []))
        tags = [t for t in gt_info.get("scenarios", []) if t in scenario_stats]
        preds = sorted(predictions_by_image.get(img_id, []), key=lambda x: float(x.get("confidence", 0.0)), reverse=True)
        matched_gt = set()
        img_tp = img_fp = 0

        for pr in preds:
            best_iou = 0.0
            best_idx = -1
            for idx, gt in enumerate(gt_boxes):
                if idx in matched_gt:
                    continue
                if gt.get("label") and pr.get("label") and gt["label"] != pr["label"]:
                    continue
                iou = box_iou_xyxy(pr["bbox_xyxy"], gt["bbox_xyxy"])
                if iou > best_iou:
                    best_iou = iou
                    best_idx = idx
            if best_idx >= 0 and best_iou >= iou_threshold:
                matched_gt.add(best_idx)
                tp_total += 1
                img_tp += 1
                matched_scores.append((float(pr.get("confidence", 0.0)), 1))
            else:
                fp_total += 1
                img_fp += 1
                matched_scores.append((float(pr.get("confidence", 0.0)), 0))

        img_fn = max(0, len(gt_boxes) - len(matched_gt))
        fn_total += img_fn
        for t in tags:
            scenario_stats[t]["tp"] += img_tp
            scenario_stats[t]["fp"] += img_fp
            scenario_stats[t]["fn"] += img_fn

    precision = tp_total / (tp_total + fp_total) if (tp_total + fp_total) > 0 else 0.0
    recall = tp_total / (tp_total + fn_total) if (tp_total + fn_total) > 0 else 0.0
    f1 = (2 * precision * recall / (precision + recall)) if (precision + recall) > 0 else 0.0
    miss_rate = 1.0 - recall if (tp_total + fn_total) > 0 else 0.0
    fpr = fp_total / (tp_total + fp_total) if (tp_total + fp_total) > 0 else 0.0

    # Interpolated AP@0.5 across sorted confidence thresholds
    matched_scores.sort(key=lambda x: x[0], reverse=True)
    total_pos = max(1, tp_total + fn_total)
    ap = 0.0
    cum_tp = cum_fp = 0
    prev_rec = 0.0
    for _, is_tp in matched_scores:
        if is_tp:
            cum_tp += 1
        else:
            cum_fp += 1
        rec = cum_tp / total_pos
        prec = cum_tp / max(1, cum_tp + cum_fp)
        ap += prec * max(0.0, rec - prev_rec)
        prev_rec = rec

    scenario_summary = {}
    for s, st in scenario_stats.items():
        if st["tp"] + st["fp"] + st["fn"] == 0:
            scenario_summary[s] = {"status": "PENDING_LABELED_DATASET"}
        else:
            sp = st["tp"] / max(1, st["tp"] + st["fp"])
            sr = st["tp"] / max(1, st["tp"] + st["fn"])
            scenario_summary[s] = {"status": "MEASURED", "precision": round(sp, 4), "recall": round(sr, 4), **st}

    return {
        "status": "MEASURED",
        "images_evaluated": len(ground_truth_by_image),
        "tp": tp_total,
        "fp": fp_total,
        "fn": fn_total,
        "precision": round(precision, 4),
        "recall": round(recall, 4),
        "f1": round(f1, 4),
        "map50": round(ap, 4),
        "miss_rate": round(miss_rate, 4),
        "false_positive_rate": round(fpr, 4),
        "scenarios": scenario_summary,
    }


def benchmark_model_variants(
    models_dir: Path,
    sample_images: List[Path],
    stems: Sequence[str] = ("yolo26n", "yolov5_helmet"),
    warmup: int = 2,
) -> Dict[str, Any]:
    """
    Measure real runtime latency, RSS delta, CPU%, FPS and FP32 vs FP16/INT8 output agreement on `sample_images`.
    """
    proc = psutil.Process(os.getpid())
    probe = probe_execution_providers()
    results: Dict[str, Any] = {
        "environment": {
            "os": platform.system(),
            "release": platform.release(),
            "arch": platform.machine(),
            "python": platform.python_version(),
            "ort_version": probe["ort_version"],
            "available_providers": probe["available_providers"],
            "running_in_container": probe["running_in_container"],
            "input_images_count": len(sample_images),
            "input_shape": [1, 3, 640, 640],
        },
        "models": [],
    }

    images_bgr = []
    for p in sample_images:
        img = cv2.imread(str(p))
        if img is not None:
            images_bgr.append((p.name, img))
    if not images_bgr:
        raise RuntimeError("No readable sample images available for model runtime benchmark")

    baseline_outputs: Dict[str, Dict[str, List[Dict[str, Any]]]] = {}

    for stem in stems:
        suffixes = [("", "fp32"), (".fp16", "fp16"), (".int8", "int8")]
        for suf, prec_label in suffixes:
            onnx_file = models_dir / f"{stem}{suf}.onnx"
            if not onnx_file.exists():
                continue
            preflight = inspect_onnx_file(onnx_file)
            ep_probe = probe_execution_providers(precision_mode=prec_label, model_path=onnx_file)
            rss_before = proc.memory_info().rss / (1024.0 * 1024.0)
            default_names = {0: "With Helmet"} if "helmet" in stem else None
            runner = LowPrecisionOnnxRunner(
                onnx_file,
                default_names=default_names,
                preferred_providers=ep_probe["selected_providers"],
                preflight_meta=preflight,
                provider_probe=ep_probe,
            )

            # Warmup
            for _ in range(warmup):
                runner.infer_bgr(images_bgr[0][1], conf_thres=0.35, iou_thres=0.45)

            proc.cpu_percent(interval=None)
            t_start = time.perf_counter()
            latencies: List[float] = []
            preds_by_img: Dict[str, List[Dict[str, Any]]] = {}
            total_dets = 0
            for img_name, bgr in images_bgr:
                t0 = time.perf_counter()
                dets, _ = runner.infer_bgr(bgr, conf_thres=0.35, iou_thres=0.45)
                latencies.append((time.perf_counter() - t0) * 1000.0)
                preds_by_img[img_name] = dets
                total_dets += len(dets)

            wall_s = max(1e-6, time.perf_counter() - t_start)
            cpu_pct = round(proc.cpu_percent(interval=None), 2)
            rss_after = proc.memory_info().rss / (1024.0 * 1024.0)
            lats_sorted = sorted(latencies)
            p50 = round(lats_sorted[len(lats_sorted) // 2], 2)
            p95 = round(lats_sorted[min(len(lats_sorted) - 1, int(len(lats_sorted) * 0.95))], 2)

            if prec_label == "fp32":
                baseline_outputs[stem] = preds_by_img
                parity = {"status": "FP32_BASELINE", "mean_top_iou_vs_fp32": 1.0, "matched_rate_vs_fp32": 1.0}
            else:
                fp32_preds = baseline_outputs.get(stem, {})
                ious: List[float] = []
                matched = 0
                total_fp32 = 0
                for img_name, ref_boxes in fp32_preds.items():
                    cand_boxes = preds_by_img.get(img_name, [])
                    for rb in ref_boxes:
                        total_fp32 += 1
                        best = max((box_iou_xyxy(rb["bbox_xyxy"], cb["bbox_xyxy"]) for cb in cand_boxes if cb["label"] == rb["label"]), default=0.0)
                        if best >= 0.5:
                            matched += 1
                        if best > 0.0:
                            ious.append(best)
                parity = {
                    "status": "MEASURED_PARITY_ON_SAMPLES",
                    "fp32_boxes_count": total_fp32,
                    "matched_at_iou50": matched,
                    "matched_rate_vs_fp32": round(matched / max(1, total_fp32), 4) if total_fp32 else None,
                    "mean_matched_iou_vs_fp32": round(sum(ious) / len(ious), 4) if ious else None,
                }

            results["models"].append(
                {
                    "stem": stem,
                    "file": onnx_file.name,
                    "precision": prec_label,
                    "quantization_type": preflight["quantization_type"],
                    "sha256": preflight["sha256"],
                    "size_mb": preflight["size_mb"],
                    "onnx_ir_version": preflight["ir_version"],
                    "onnx_opset": preflight["default_opset"],
                    "active_provider": runner.active_provider,
                    "latency_p50_ms": p50,
                    "latency_p95_ms": p95,
                    "throughput_fps": round(len(images_bgr) / wall_s, 2),
                    "rss_delta_mb": round(max(0.0, rss_after - rss_before), 2),
                    "rss_total_mb": round(rss_after, 2),
                    "cpu_percent_sample": cpu_pct,
                    "total_detections_on_samples": total_dets,
                    "quantization_parity_vs_fp32": parity,
                    "industrial_accuracy": {
                        "status": "PENDING_LABELED_DATASET",
                        "pose_oks": "PENDING_LABELED_DATASET",
                        "seg_miou": "PENDING_LABELED_DATASET",
                        "obb_iou": "PENDING_LABELED_DATASET",
                    },
                }
            )
    return results
