#!/usr/bin/env python3
"""Packs the English scenario text used by the seamless (built-in) translation mode.

Source: branch English of https://github.com/x1bViolet/Limbus-Localization-Files (the
reference the RU packs are built from; kept current with game updates). The app also downloads
this branch at runtime, so new Cantos arrive without an app update. The game's own English text is used only
to recognise which line is on screen; it is never shown to the player.

Usage: build_en_reference.py <path-to-EN> <output.zip>
Every JSON file under EN/ (UI, battle, story, voice lines) is minified into EN/<relative path>.
Numbers and booleans are dropped except ids/levels, which identify list items.
"""
import json
import sys
import zipfile
from pathlib import Path

IDS = ("id", "level")


def strip(node):
    if isinstance(node, dict):
        out = {}
        for k, v in node.items():
            if k in IDS and not isinstance(v, (dict, list)):
                out[k] = v
            elif isinstance(v, (dict, list)):
                sv = strip(v)
                if sv:
                    out[k] = sv
            elif isinstance(v, str) and v.strip():
                out[k] = v
        return out
    if isinstance(node, list):
        return [strip(x) if isinstance(x, (dict, list)) else x for x in node]
    return node


def main() -> None:
    src, out = Path(sys.argv[1]), Path(sys.argv[2])
    files = sorted(src.rglob("*.json"))
    out.parent.mkdir(parents=True, exist_ok=True)
    with zipfile.ZipFile(out, "w", zipfile.ZIP_DEFLATED, compresslevel=9) as zf:
        for path in files:
            data = json.loads(path.read_text(encoding="utf-8-sig"))
            payload = json.dumps(strip(data), ensure_ascii=False, separators=(",", ":"))
            zf.writestr(f"EN/{path.relative_to(src).as_posix()}", payload)
    print(f"{len(files)} files -> {out} ({out.stat().st_size // 1024} KiB)")


if __name__ == "__main__":
    main()
