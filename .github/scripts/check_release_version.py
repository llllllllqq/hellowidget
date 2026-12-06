#!/usr/bin/env python3
"""Release 版本门禁：versionCode 必须递增，tag 不能指向另一条提交。

为什么需要它（2026-12-06 审计）
--------------------------------
release job 直接从 `gradle.properties` 派生 tag，却从不与上一版 Release 比对：
版本号回退、versionCode 重复、tag 被另一条提交占用，都只能靠人工发现。
本脚本在发布 job 里跑，输入只有当前工作区的 `gradle.properties` 与本地 git 历史/tag。

规则
----
1. 当前 `hellowidget.versionCode` 必须大于所有历史 `v*` tag 里的最大值；
   唯一例外是「当前 tag 已存在且指向 HEAD」——这是同版本重发/重跑（D6 允许的显式操作）。
2. 若当前 tag 已存在，它必须指向 HEAD；指向旧提交说明版本号被复用，直接失败。
3. 历史 tag 没有 `gradle.properties` / 版本字段时跳过并打印 warning（v7 之前的老 tag
   没有统一版本源）；当前版本本身解析失败仍然直接失败。

用法：
    python3 .github/scripts/check_release_version.py [--root PATH]

退出码：0 = 通过；1 = 失败。
"""
from __future__ import annotations

import argparse
import re
import subprocess
import sys
from pathlib import Path

VERSION_NAME_RE = re.compile(r"^hellowidget\.versionName=(.+?)\s*$", re.MULTILINE)
VERSION_CODE_RE = re.compile(r"^hellowidget\.versionCode=(\d+)\s*$", re.MULTILINE)


def git(*args: str, cwd: Path) -> str:
    """调用 git 并返回 stdout；失败时抛出带 stderr 的 RuntimeError。"""
    result = subprocess.run(
        ["git", *args],
        cwd=cwd,
        text=True,
        stdout=subprocess.PIPE,
        stderr=subprocess.PIPE,
    )
    if result.returncode != 0:
        raise RuntimeError(
            "git {} 失败（exit={}）：{}".format(
                " ".join(args), result.returncode, result.stderr.strip()
            )
        )
    return result.stdout.strip()


def parse_version(text: str) -> tuple[str, int]:
    name_match = VERSION_NAME_RE.search(text)
    code_match = VERSION_CODE_RE.search(text)
    if not name_match or not code_match:
        raise ValueError("缺少 hellowidget.versionName 或 hellowidget.versionCode")
    return name_match.group(1).strip(), int(code_match.group(1))


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--root", default=".", help="仓库根目录（默认当前目录）")
    args = parser.parse_args()
    root = Path(args.root).resolve()

    try:
        head = git("rev-parse", "HEAD", cwd=root)
        current_name, current_code = parse_version(
            (root / "gradle.properties").read_text(encoding="utf-8")
        )
        current_tag = "v" + current_name
        tags = git("tag", "--list", "v*", cwd=root).splitlines()
    except (OSError, RuntimeError, ValueError) as exc:
        print("::error::读取版本/历史失败：{}".format(exc))
        return 1

    max_code = -1
    max_tag = "<none>"
    errors: list[str] = []

    for tag in tags:
        try:
            text = git("show", "{}:gradle.properties".format(tag), cwd=root)
            _, code = parse_version(text)
        except (RuntimeError, ValueError) as exc:
            # v7 之前的老 tag 没有统一的 gradle.properties 版本源；跳过但留下 warning，
            # 不能因为它把今天所有发布都卡死。
            print("::warning::历史 tag {} 无版本字段，已跳过：{}".format(tag, exc))
            continue
        if code > max_code:
            max_code = code
            max_tag = tag

    if current_code < max_code:
        errors.append(
            "versionCode 回退：当前 {} < 历史最大 {}（{}）".format(
                current_code, max_code, max_tag
            )
        )
    elif current_code == max_code and current_tag not in tags:
        errors.append(
            "versionCode 重复：当前 {} 已等于 {} 的 {}，但当前 tag {} 不存在".format(
                current_code, max_tag, max_code, current_tag
            )
        )

    if current_tag in tags:
        try:
            tagged_commit = git("rev-list", "-n", "1", current_tag, cwd=root)
        except RuntimeError as exc:
            errors.append("无法解析 tag {}：{}".format(current_tag, exc))
        else:
            if tagged_commit != head:
                errors.append(
                    "tag {} 已存在且指向 {}，不是当前 HEAD {}；"
                    "版本号已被占用，请先提升 versionName/versionCode".format(
                        current_tag, tagged_commit[:12], head[:12]
                    )
                )

    if errors:
        for message in errors:
            print("::error::{}".format(message))
        return 1

    print(
        "release 版本门禁通过：versionName={} versionCode={}（历史最大 {} / {}）".format(
            current_name, current_code, max_code, max_tag
        )
    )
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
