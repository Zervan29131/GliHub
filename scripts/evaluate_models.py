#!/usr/bin/env python3
"""
GliHub 3.0 P1-02 Model Runtime & Quantization Validation Runner.
Measures real ONNX FP32/FP16/INT8 performance and parity on local images, and evaluates
optional labeled datasets without ever fabricating industrial accuracy metrics.
"""
from __future__ import annotations

import argparse
import json
from pathlib import Path
import sys

ROOT = Path(__file__).resolve().parent.parent
AI_DIR = ROOT / "ai-service"
if str(AI_DIR) not in sys.path:
    sys.path.insert(0, str(AI_DIR))

from eval.model_validator import benchmark_model_variants, evaluate_detection_dataset  # noqa: E402
from core.unified_runtime import unified_runtime  # noqa: E402
from core.precision import precision_manager  # noqa: E402


def main() -> None:
    parser = argparse.ArgumentParser(description="GliHub 3.0 ONNX Model Benchmark & Validation Runner")
    parser.add_argument("--models-dir", type=str, default=str(ROOT / "data" / "models"))
    parser.add_argument("--images-dir", type=str, default=str(ROOT / "data" / "calib_samples"))
    parser.add_argument("--max-images", type=int, default=16)
    parser.add_argument("--labels-json", type=str, default="", help="Optional labeled ground-truth dataset JSON")
    parser.add_argument("--out-json", type=str, default=str(ROOT / "data" / "eval" / "model_validation_report.json"))
    args = parser.parse_args()

    models_dir = Path(args.models_dir).resolve()
    images_dir = Path(args.images_dir).resolve()
    sample_images = sorted(
        [p for p in images_dir.iterdir() if p.suffix.lower() in (".jpg", ".jpeg", ".png")]
    )[: args.max_images]

    report = benchmark_model_variants(models_dir, sample_images)

    if args.labels_json and Path(args.labels_json).exists():
        gt = json.loads(Path(args.labels_json).read_text(encoding="utf-8"))
        # Expect {"predictions": {...}, "ground_truth": {...}}
        report["dataset_evaluation"] = evaluate_detection_dataset(
            gt.get("predictions", {}), gt.get("ground_truth", {})
        )
    else:
        report["dataset_evaluation"] = {
            "status": "PENDING_LABELED_DATASET",
            "note": "No labeled industrial ground-truth JSON passed via --labels-json; only runtime/parity telemetry measured on calib_samples.",
        }

    out_path = Path(args.out_json).resolve()
    out_path.parent.mkdir(parents=True, exist_ok=True)
    out_path.write_text(json.dumps(report, indent=2, ensure_ascii=False) + "\n", encoding="utf-8")

    print(f"Hardware: {report['environment']['os']} {report['environment']['arch']} | ORT {report['environment']['ort_version']} | Providers={report['environment']['available_providers']}")
    print(f"Samples evaluated: {report['environment']['input_images_count']} images | Output: {out_path}")
    for m in report["models"]:
        par = m["quantization_parity_vs_fp32"]
        print(
            f"  - {m['file']:25s} | {m['quantization_type']:8s} | EP={m['active_provider']:22s} | "
            f"P50={m['latency_p50_ms']:6.2f}ms | P95={m['latency_p95_ms']:6.2f}ms | FPS={m['throughput_fps']:6.2f} | "
            f"FP32-Parity={par.get('matched_rate_vs_fp32')}"
        )


if __name__ == "__main__":
    main()
