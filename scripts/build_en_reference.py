#!/usr/bin/env python3
"""Packs the English scenario text used by the seamless (built-in) translation mode.

Source: EN/StoryData of https://github.com/LocalizeLimbusCompany/LocalizeLimbusCompany
(CC BY-NC-SA 4.0, (c) Localize Limbus Company). The game's own English text is used only
to recognise which line is on screen; it is never shown to the player.

Usage: build_en_reference.py <path-to-EN/StoryData> <output.zip>
The archive keeps the pack layout (EN/StoryData/*.json) so PackContentParser can read it.
"""
import json
import sys
import zipfile
from pathlib import Path

KEEP = ("id", "content", "teller", "title", "model", "place")


def main() -> None:
    src, out = Path(sys.argv[1]), Path(sys.argv[2])
    files = sorted(p for p in src.glob("*.json"))
    out.parent.mkdir(parents=True, exist_ok=True)
    with zipfile.ZipFile(out, "w", zipfile.ZIP_DEFLATED, compresslevel=9) as zf:
        for path in files:
            data = json.loads(path.read_text(encoding="utf-8-sig"))
            rows = [{k: row[k] for k in KEEP if k in row} for row in data.get("dataList", [])]
            payload = json.dumps({"dataList": rows}, ensure_ascii=False, separators=(",", ":"))
            zf.writestr(f"EN/StoryData/{path.name}", payload)
    print(f"{len(files)} scenarios -> {out} ({out.stat().st_size // 1024} KiB)")


if __name__ == "__main__":
    main()
