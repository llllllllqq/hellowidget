#!/usr/bin/env python3
"""检查新提交是否带有结构化决策块。

用法：
    python3 tools/check_commits.py <base-sha> [head-sha]

豁免：merge、纯文档、subject 含 [trivial]、净变更 ≤ 5 行。
其余提交必须包含 MODULE 与 WHY / ALTERNATIVES / CHOSEN / TRADEOFFS / RISKS。
旧历史不追溯，只检查 base..head。
"""

from __future__ import annotations

import re
import subprocess
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
MODULES_FILE = ROOT / ".agents" / "MODULES.md"
MODULE_RE = re.compile(r"^###\s+`([a-z0-9][a-z0-9/-]*)`\s*$", re.MULTILINE)
FIELDS = ("WHY:", "ALTERNATIVES:", "CHOSEN:", "TRADEOFFS:", "RISKS:")
SECRET_PATTERNS = (
    re.compile(r"BEGIN (?:RSA |EC |OPENSSH )?PRIVATE KEY"),
    re.compile(r"(?i)\b(password|passwd|token|secret)\s*=\s*\S+"),
)


def git(*args: str) -> str:
    result = subprocess.run(
        ["git", *args], check=True, capture_output=True, text=True
    )
    return result.stdout


def module_ids() -> set[str]:
    if not MODULES_FILE.is_file():
        return set()
    return set(MODULE_RE.findall(MODULES_FILE.read_text(encoding="utf-8")))


def is_docs_only(files: list[str]) -> bool:
    for name in files:
        if name.startswith(("docs/", ".agents/")):
            continue
        if name.endswith((".md", ".txt")):
            continue
        return False
    return True


def changed_lines(sha: str) -> int:
    total = 0
    for line in git("show", "--format=", "--numstat", sha).splitlines():
        parts = line.split("\t")
        if len(parts) != 3:
            continue
        if parts[0].isdigit():
            total += int(parts[0])
        if parts[1].isdigit():
            total += int(parts[1])
    return total


def main() -> int:
    if len(sys.argv) < 2:
        print("usage: check_commits.py <base-sha> [head-sha]", file=sys.stderr)
        return 2
    base = sys.argv[1]
    head = sys.argv[2] if len(sys.argv) > 2 else "HEAD"
    if not base or set(base) == {"0"}:
        print("no base commit; skipping commit check")
        return 0

    try:
        shas = git("rev-list", "--reverse", f"{base}..{head}").split()
    except subprocess.CalledProcessError:
        print(f"cannot resolve range {base}..{head}; skipping", file=sys.stderr)
        return 0

    known_modules = module_ids()
    problems: list[str] = []
    checked = 0
    for sha in shas:
        subject = git("show", "-s", "--format=%s", sha).strip()
        body = git("show", "-s", "--format=%B", sha)
        parents = git("show", "-s", "--format=%P", sha).split()
        if len(parents) > 1:
            continue
        if "[trivial]" in subject.lower():
            continue
        files = [
            line
            for line in git("show", "--format=", "--name-only", sha).splitlines()
            if line
        ]
        if is_docs_only(files):
            continue
        if changed_lines(sha) <= 5:
            continue
        checked += 1

        modules = []
        for line in body.splitlines():
            match = re.match(r"\s*#*\s*MODULE:\s*(.+)$", line)
            if match:
                modules.extend(
                    part.strip() for part in match.group(1).split(",") if part.strip()
                )
        if not modules:
            problems.append(f"{sha[:8]} {subject}: missing MODULE:")
        for module_id in modules:
            if known_modules and module_id not in known_modules:
                problems.append(
                    f"{sha[:8]} {subject}: unknown MODULE {module_id!r}（不在 .agents/MODULES.md）"
                )
        for field_name in FIELDS:
            if field_name not in body:
                problems.append(f"{sha[:8]} {subject}: missing {field_name}")
        for pattern in SECRET_PATTERNS:
            if pattern.search(body):
                problems.append(f"{sha[:8]} {subject}: possible secret in commit message")

    if problems:
        print("commit check failed:", file=sys.stderr)
        for item in problems:
            print(f"  - {item}", file=sys.stderr)
        print(
            "\nAdd the decision block, or use [trivial] for a genuinely trivial change.",
            file=sys.stderr,
        )
        return 1
    print(f"commit check passed ({checked} non-trivial commit(s), {len(shas)} total)")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
