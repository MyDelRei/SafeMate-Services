"""Run OCR on every image in a folder and report text, confidence, timing and CER.

Usage:
    python scripts/eval_ocr.py [FOLDER] [--out results/ocr_results.json] [--no-prepare]

- Images go through `prepare_image` (validation + upscale) exactly like the API,
  unless --no-prepare is given.
- CER is computed when `<image name>.txt` (same name, .txt extension) exists next to the
  image, holding the correct text. Both texts are NFC-normalized and whitespace is
  collapsed before comparing. CER counts Unicode code points.
- The terminal may not render Khmer (P15). Check the JSON file for Khmer text.
- The output contains text from real screenshots (P14). Don't commit it.
"""

import argparse
import base64
import json
import re
import sys
import time
import unicodedata
from datetime import UTC, datetime
from pathlib import Path
from typing import Any

PROJECT_ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(PROJECT_ROOT))

from app.core.config import get_settings
from app.core.exceptions import AppError
from app.modules.ocr.engine import OcrEngine
from app.utils.image import prepare_image

IMAGE_SUFFIXES = {".png", ".jpg", ".jpeg", ".webp"}


def normalize_for_cer(text: str) -> str:
    return re.sub(r"\s+", " ", unicodedata.normalize("NFC", text)).strip()


def levenshtein(a: str, b: str) -> int:
    if len(a) < len(b):
        a, b = b, a
    prev = list(range(len(b) + 1))
    for i, ca in enumerate(a, 1):
        cur = [i]
        for j, cb in enumerate(b, 1):
            cur.append(min(prev[j] + 1, cur[j - 1] + 1, prev[j - 1] + (ca != cb)))
        prev = cur
    return prev[-1]


def cer(reference: str, hypothesis: str) -> float:
    """Character error rate = edit distance / reference length. Can be > 1."""
    ref, hyp = normalize_for_cer(reference), normalize_for_cer(hypothesis)
    if not ref:
        return 0.0 if not hyp else 1.0
    return levenshtein(ref, hyp) / len(ref)


def evaluate_image(path: Path, engine: OcrEngine, prepare: bool, low_confidence: float) -> dict[str, Any]:
    raw = path.read_bytes()
    entry: dict[str, Any] = {"file": path.name, "sizeBytes": len(raw)}

    t0 = time.perf_counter()
    if prepare:
        try:
            img = prepare_image(base64.b64encode(raw).decode())
        except AppError as e:
            entry["error"] = {"code": str(e.code), "message": e.message}
            return entry
        data = img.data
        entry["image"] = {
            "format": img.format,
            "width": img.width,
            "height": img.height,
            "processedWidth": img.processed_width,
            "processedHeight": img.processed_height,
            "upscaled": img.upscaled,
        }
    else:
        data = raw
    prepare_ms = (time.perf_counter() - t0) * 1000

    t1 = time.perf_counter()
    try:
        result = engine.run(data)
    except AppError as e:
        entry["error"] = {"code": str(e.code), "message": e.message}
        return entry
    ocr_ms = (time.perf_counter() - t1) * 1000

    scores = [ln["rec_score"] for ln in result["lines"]]
    entry["timing"] = {
        "prepareMs": round(prepare_ms, 1),
        "ocrMs": round(ocr_ms, 1),
        "anaksor": result["time"],  # seconds: det / rec / total
    }
    entry["quality"] = {
        "lines": len(scores),
        "blocks": len(result["blocks"]),
        "avgConfidence": round(sum(scores) / len(scores), 3) if scores else None,
        "minConfidence": round(min(scores), 3) if scores else None,
        "lowConfidenceLines": sum(s < low_confidence for s in scores),
    }

    gt_path = path.with_suffix(".txt")
    if gt_path.is_file():
        reference = gt_path.read_text(encoding="utf-8")
        entry["cer"] = round(cer(reference, result["text"]), 4)
        entry["groundTruth"] = gt_path.name
    else:
        entry["cer"] = None

    entry["text"] = result["text"]
    entry["lines"] = [
        {
            "text": ln["text"],
            "recScore": ln["rec_score"],
            "detScore": ln["det_score"],
            "box": ln["box"],
            "block": ln["block"],
        }
        for ln in result["lines"]
    ]
    return entry


def print_entry(entry: dict[str, Any], low_confidence: float) -> None:
    print(f"\n=== {entry['file']} ===")
    if "error" in entry:
        print(f"ERROR {entry['error']['code']}: {entry['error']['message']}")
        return
    if img := entry.get("image"):
        up = f" -> {img['processedWidth']}x{img['processedHeight']} (upscaled)" if img["upscaled"] else ""
        print(f"image: {img['format']} {img['width']}x{img['height']}{up}")
    q, t = entry["quality"], entry["timing"]
    print(
        f"lines: {q['lines']}  blocks: {q['blocks']}  avg conf: {q['avgConfidence']}  "
        f"min conf: {q['minConfidence']}  low (<{low_confidence}): {q['lowConfidenceLines']}"
    )
    print(f"time: prepare {t['prepareMs']} ms, ocr {t['ocrMs']} ms")
    print(f"CER: {entry['cer'] if entry['cer'] is not None else '- (no .txt)'}")
    print("--- text ---")
    print(entry["text"])
    print("--- lines (confidence  text) ---")
    for ln in entry["lines"]:
        flag = " !" if ln["recScore"] < low_confidence else "  "
        print(f"{ln['recScore']:.2f}{flag} {ln['text']}")


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("folder", nargs="?", default="tests/fixtures/images", type=Path)
    parser.add_argument("--out", default=PROJECT_ROOT / "results" / "ocr_results.json", type=Path)
    parser.add_argument("--no-prepare", action="store_true", help="send file bytes to OCR as-is (no upscale)")
    args = parser.parse_args(argv)

    if not args.folder.is_dir():
        print(f"Not a folder: {args.folder}", file=sys.stderr)
        return 2
    images = sorted(p for p in args.folder.iterdir() if p.suffix.lower() in IMAGE_SUFFIXES)
    if not images:
        print(f"No images in {args.folder}", file=sys.stderr)
        return 2

    settings = get_settings()
    t0 = time.perf_counter()
    engine = OcrEngine(settings)
    load_ms = (time.perf_counter() - t0) * 1000
    print(f"Model: {engine.info} (loaded in {load_ms:.0f} ms)")

    entries = [evaluate_image(p, engine, not args.no_prepare, settings.low_confidence) for p in images]
    for entry in entries:
        print_entry(entry, settings.low_confidence)

    ok = [e for e in entries if "error" not in e]
    cers = [e["cer"] for e in ok if e["cer"] is not None]
    summary = {
        "images": len(entries),
        "errors": len(entries) - len(ok),
        "withGroundTruth": len(cers),
        "meanCer": round(sum(cers) / len(cers), 4) if cers else None,
        "meanOcrMs": round(sum(e["timing"]["ocrMs"] for e in ok) / len(ok), 1) if ok else None,
    }

    print("\n=== summary ===")
    print(f"{'file':<28}{'conf':>6}{'low':>5}{'ocr ms':>9}{'CER':>8}")
    for e in entries:
        if "error" in e:
            print(f"{e['file']:<28}  ERROR {e['error']['code']}")
            continue
        c = f"{e['cer']:.3f}" if e["cer"] is not None else "-"
        q = e["quality"]
        print(
            f"{e['file']:<28}{q['avgConfidence'] or 0:>6.2f}{q['lowConfidenceLines']:>5}{e['timing']['ocrMs']:>9.0f}{c:>8}"
        )
    print(summary)

    report = {
        "createdAt": datetime.now(UTC).isoformat(timespec="seconds"),
        "folder": str(args.folder),
        "prepared": not args.no_prepare,
        "model": {**engine.info, "loadMs": round(load_ms)},
        "settings": {
            "lowConfidence": settings.low_confidence,
            "minRecScore": settings.ocr_min_rec_score,
            "minImageWidth": settings.min_image_width,
            "upscaleBelowWidth": settings.upscale_below_width,
        },
        "summary": summary,
        "results": entries,
    }
    args.out.parent.mkdir(parents=True, exist_ok=True)
    args.out.write_text(json.dumps(report, ensure_ascii=False, indent=2, default=float), encoding="utf-8")
    print(f"\nSaved: {args.out}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
