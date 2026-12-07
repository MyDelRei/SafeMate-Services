import sys
from pathlib import Path

import anaksor

image_path = sys.argv[1] if len(sys.argv) > 1 else "tests/fixtures/images/tg_message.png"

ocr = anaksor.OCR()
result = ocr(image_path)

print("=== TEXT ===")
print(result["text"])

print("=== LINES ===")
for line in result["lines"]:
    print(round(line["rec_score"], 2), line["text"])

print("=== TIME ===")
print(result["time"])


out = Path("results/smoke_output.txt")
out.parent.mkdir(parents=True, exist_ok=True)
out.write_text(result["text"], encoding="utf-8")
print(f"Saved: {out}")
