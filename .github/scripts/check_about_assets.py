#!/usr/bin/env python3
"""CI gate for the v8.6.0 About page.

Checks the **actual built APK**:
  * AboutActivity is declared exported="false" and has no intent-filter;
  * assets/readme.html is >= 8 KB, contains the required sections/anchors and no
    <img>/<script> (offline build-time snapshot);
  * assets/readme.md exists as the no-WebView fallback.

Usage: python3 .github/scripts/check_about_assets.py path/to/app-release.apk
"""
from __future__ import annotations

import os
import re
import shutil
import subprocess
import sys
import zipfile
from pathlib import Path


def _version_key(path: Path) -> tuple[int, ...]:
    """按版本号（数字段）排序，不能用字符串排序："9.0.0" > "36.0.0" 是错的。"""
    numbers = re.findall(r"\d+", path.parent.name)
    return tuple(int(part) for part in numbers) if numbers else (0,)


def find_aapt2() -> str:
    for key in ("ANDROID_HOME", "ANDROID_SDK_ROOT"):
        root = os.environ.get(key)
        if not root:
            continue
        candidates = sorted(Path(root).glob("build-tools/*/aapt2"), key=_version_key)
        if candidates:
            return str(candidates[-1])
    found = shutil.which("aapt2")
    if found:
        return found
    raise SystemExit("aapt2 not found (set ANDROID_HOME or PATH)")


def check_manifest(apk: Path, aapt2: str) -> None:
    text = subprocess.check_output(
        [aapt2, "dump", "xmltree", str(apk), "--file", "AndroidManifest.xml"],
        text=True,
        errors="replace",
    )
    lines = text.splitlines()
    start = None
    for index, line in enumerate(lines):
        if "moe.hellowidget.AboutActivity" in line and "android:name" in line:
            start = index
            break
    if start is None:
        raise SystemExit("AboutActivity is not declared in AndroidManifest.xml")

    block: list[str] = []
    for line in lines[start:]:
        if block and line.lstrip().startswith("E: ") and not line.lstrip().startswith("E: intent-filter"):
            # A new element at the same/lower level: stop at the next component.
            if any(tag in line for tag in ("E: activity", "E: service", "E: receiver", "E: provider")):
                break
        block.append(line)
        if "E: intent-filter" in line:
            break

    joined = "\n".join(block)
    if "android:exported" not in joined or "false" not in joined:
        raise SystemExit("AboutActivity must be exported=false:\n" + joined)
    if "E: intent-filter" in joined:
        raise SystemExit("AboutActivity must not have an intent-filter:\n" + joined)
    print("AboutActivity: exported=false, no intent-filter")


def check_assets(apk: Path) -> None:
    with zipfile.ZipFile(apk) as archive:
        names = set(archive.namelist())
        if "assets/readme.html" not in names:
            raise SystemExit("APK missing assets/readme.html")
        if "assets/readme.md" not in names:
            raise SystemExit("APK missing assets/readme.md")
        html = archive.read("assets/readme.html")
        md = archive.read("assets/readme.md")

    if len(html) < 8192:
        raise SystemExit(f"assets/readme.html too small: {len(html)} bytes (< 8192)")
    lowered = html.lower()
    required = (b"<h2", b"mit license", b"apache license", b'id="privacy"', b'href="#license"')
    for needle in required:
        if needle not in lowered:
            raise SystemExit(f"assets/readme.html missing {needle!r}")
    for forbidden in (b"<img", b"<script"):
        if forbidden in lowered:
            raise SystemExit(f"assets/readme.html contains forbidden {forbidden!r}")
    if not md.strip():
        raise SystemExit("assets/readme.md is empty")
    print(f"About assets: readme.html={len(html)} bytes, readme.md={len(md)} bytes, offline-safe")


def main() -> int:
    if len(sys.argv) != 2:
        raise SystemExit("usage: check_about_assets.py <apk>")
    apk = Path(sys.argv[1])
    if not apk.is_file():
        raise SystemExit(f"APK not found: {apk}")
    check_manifest(apk, find_aapt2())
    check_assets(apk)
    print("About page APK gate passed")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
