#!/usr/bin/env python3
"""结构自检：模块注册表 / 地图 / 决策 / 技能 / 文档链接 / 双语资源键。

只依赖标准库，不访问网络、不读构建产物。退出码：error 为 1，只有 warning 为 0。

用法：
    python3 tools/check_knowledge.py [--summary-file PATH]
"""

from __future__ import annotations

import argparse
import glob
import re
import sys
import xml.etree.ElementTree as ET
from dataclasses import dataclass, field
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
MODULES_FILE = ROOT / ".agents" / "MODULES.md"
MAPS = ROOT / ".agents" / "maps"
DECISIONS = ROOT / ".agents" / "decisions"
SKILLS = ROOT / ".agents" / "skills"
AGENTS = ROOT / "AGENTS.md"
DOCS = ROOT / "docs"

MAP_MAX_BYTES = 40 * 1024
MAP_MAX_LINES = 500
DECISION_MAX_BYTES = 20 * 1024
AGENTS_MAX_LINES = 260

REQUIRED_SKILLS = ("commit-context", "map-module", "distill-module")
REQUIRED_MAP_HEADINGS = (
    "职责",
    "关键类型",
    "入口",
    "数据流",
    "依赖",
    "不变量与坑",
    "已知问题",
)
DECISION_FIELDS = ("What", "Why", "Alternatives", "Chosen", "Tradeoffs", "Source")
MAP_OPTIONAL = {"app/shell", "docs", "agents"}
REQUIRED_DOCS = ("docs/README.md", "docs/agent-environment.md")
STRINGS_ZH = ROOT / "app" / "src" / "main" / "res" / "values" / "strings.xml"
STRINGS_EN = ROOT / "app" / "src" / "main" / "res" / "values-en" / "strings.xml"
STRING_TAGS = {"string", "plurals", "string-array"}
COVERAGE_ROOTS = (
    "app/src/main/java",
    "app/src/main/res",
    "app/src/test",
    "app/src/androidTest",
    "tools",
    ".github/scripts",
)
COVERAGE_FILES = ("app/src/main/AndroidManifest.xml",)
MODULE_RE = re.compile(r"^###\s+`([a-z0-9][a-z0-9/-]*)`\s*$", re.MULTILINE)
MODULE_BLOCK_RE = re.compile(r"^### `([a-z0-9][a-z0-9/-]*)`\s*\n(.*?)(?=^### `|\Z)", re.MULTILINE | re.DOTALL)
PATH_LINE_RE = re.compile(r"^- \*\*路径\*\*：(.+)$", re.MULTILINE)
PATH_TOKEN_RE = re.compile(r"`([^`]+)`")
VERIFIED_RE = re.compile(r"^> Verified: \d{4}-\d{2}-\d{2}", re.MULTILINE)
MAINTAINED_RE = re.compile(r"^> Maintained: \d{4}-\d{2}-\d{2}", re.MULTILINE)
DISTILLED_RE = re.compile(r"^> Last distilled: \d{4}-\d{2}-\d{2}", re.MULTILINE)
DECISION_HEADING_RE = re.compile(r"^### D(\d+):", re.MULTILINE)
LINE_REF_RE = re.compile(
    r"(?<![\w/.-])[\w./-]+\.(?:kt|kts|java|py|sh|xml|yml|yaml|gradle|md|properties|toml):\d+\b"
)
LINK_RE = re.compile(r"\[[^\]]*\]\(([^)\s]+)\)")


@dataclass
class Report:
    errors: list[str] = field(default_factory=list)
    warnings: list[str] = field(default_factory=list)
    modules: int = 0
    maps: int = 0
    decisions: int = 0
    strings: int = 0

    def error(self, message: str) -> None:
        self.errors.append(message)

    def warn(self, message: str) -> None:
        self.warnings.append(message)


def read(path: Path) -> str:
    return path.read_text(encoding="utf-8")


def parse_modules(report: Report) -> list[str]:
    if not MODULES_FILE.is_file():
        report.error("缺少 .agents/MODULES.md")
        return []
    ids: list[str] = []
    seen: set[str] = set()
    for match in MODULE_RE.finditer(read(MODULES_FILE)):
        module_id = match.group(1)
        if module_id in seen:
            report.error(f"MODULES.md 模块 ID 重复: {module_id}")
            continue
        seen.add(module_id)
        ids.append(module_id)
    if not ids:
        report.error("MODULES.md 没有解析到任何模块（格式应为 ### `id`）")
    elif not 10 <= len(ids) <= 25:
        report.warn(f"模块数 {len(ids)} 不在建议的 10–25 范围内")
    return ids


def check_map(module_id: str, report: Report) -> None:
    path = MAPS / f"{module_id}.md"
    rel = path.relative_to(ROOT).as_posix()
    if not path.is_file():
        if module_id not in MAP_OPTIONAL:
            report.error(f"模块 {module_id} 缺少地图: {rel}")
        return
    report.maps += 1
    text = read(path)
    size = len(text.encode("utf-8"))
    if size > MAP_MAX_BYTES:
        report.error(f"{rel} 超过 {MAP_MAX_BYTES} B（当前 {size} B），拆模块或精简")
    lines = len(text.splitlines())
    if lines > MAP_MAX_LINES:
        report.error(f"{rel} 超过 {MAP_MAX_LINES} 行（当前 {lines} 行）")
    if not re.search(rf"^#\s+{re.escape(module_id)}\s+Map\s*$", text, re.MULTILINE):
        report.error(f"{rel} 首行应为 `# {module_id} Map`")
    has_verified = VERIFIED_RE.search(text) is not None
    has_maintained = MAINTAINED_RE.search(text) is not None
    if not (has_verified or has_maintained):
        report.error(f"{rel} 缺少 `> Verified: YYYY-MM-DD` 或 `> Maintained: YYYY-MM-DD`")
    elif has_maintained and "未全量复核" not in text:
        report.error(f"{rel} 有 `Maintained` 但未注明「未全量复核」")
    if not re.search(r"\.agents/decisions/[a-z0-9/-]+\.md", text):
        report.warn(f"{rel} 没有指向 `.agents/decisions/<module>.md`")
    headings = [line[3:].strip() for line in text.splitlines() if line.startswith("## ")]
    for required in REQUIRED_MAP_HEADINGS:
        if not any(h == required or h.startswith(required) for h in headings):
            report.error(f"{rel} 缺少二级标题 `## {required}...`")
    hit = LINE_REF_RE.search(text)
    if hit:
        report.error(f"{rel} 含行号引用（会漂移）: {hit.group(0)}")


def check_decision(module_id: str, report: Report) -> None:
    path = DECISIONS / f"{module_id}.md"
    if not path.is_file():
        return
    report.decisions += 1
    rel = path.relative_to(ROOT).as_posix()
    text = read(path)
    size = len(text.encode("utf-8"))
    if size > DECISION_MAX_BYTES:
        report.warn(f"{rel} 超过 {DECISION_MAX_BYTES} B（当前 {size} B），考虑压缩")
    if not re.search(rf"^#\s+{re.escape(module_id)}\s+Decisions\s*$", text, re.MULTILINE):
        report.error(f"{rel} 首行应为 `# {module_id} Decisions`")
    if not DISTILLED_RE.search(text):
        report.error(f"{rel} 缺少 `> Last distilled: YYYY-MM-DD`")
    ids = DECISION_HEADING_RE.findall(text)
    if not ids:
        report.error(f"{rel} 没有 `### D<n>:` 决策条目")
    duplicates = {d for d in ids if ids.count(d) > 1}
    for d in sorted(duplicates):
        report.error(f"{rel} 决策编号重复: D{d}")
    for field_name in DECISION_FIELDS:
        if f"**{field_name}**" not in text:
            report.error(f"{rel} 缺少字段 `**{field_name}**`")
    hit = LINE_REF_RE.search(text)
    if hit:
        report.error(f"{rel} 含行号引用（会漂移）: {hit.group(0)}")


def module_path_globs() -> tuple[dict[str, list[str]], list[str]]:
    """从 MODULES.md 的「路径」行解析出可展开的 glob。

    裸 `.kt` 会按主源码包名补全（历史格式），但只允许补全到**真实存在的文件**；
    否则一个拼错、或指向非常规目录的裸文件名会静默生成错误的 glob，让路径覆盖看起来
    通过、实际没覆盖。这里把解析失败显式报出来（2026-12-06 审计 A-02 残余）。
    """
    text = read(MODULES_FILE)
    modules: dict[str, list[str]] = {}
    unresolved: list[str] = []
    for block in MODULE_BLOCK_RE.finditer(text):
        module_id, body = block.group(1), block.group(2)
        line = PATH_LINE_RE.search(body)
        if not line:
            continue
        patterns: list[str] = []
        for token in PATH_TOKEN_RE.findall(line.group(1)):
            value = token.strip()
            if not value:
                continue
            if value.startswith(("app/", ".github/", "docs/", "tools/", ".agents/", "gradle/")):
                pattern = value
            elif value.endswith(".kt"):
                pattern = "app/src/main/java/moe/hellowidget/" + value
                if not (ROOT / pattern).is_file():
                    unresolved.append(
                        f"模块 {module_id} 的裸 `.kt` 路径 `{value}` 不存在；"
                        f"请写完整仓库相对路径，或确认文件名"
                    )
            elif value.endswith(".py"):
                pattern = "tools/" + value
            else:
                pattern = value
            if pattern.endswith("/"):
                pattern += "**"
            patterns.append(pattern)
        modules[module_id] = patterns
    return modules, unresolved


def check_paths(report: Report) -> None:
    """源码文件必须至少落在一个模块的路径里；防止新文件静默游离在地图之外。"""
    modules, unresolved = module_path_globs()
    for message in unresolved:
        report.error(message)
    covered: set[Path] = set()
    for patterns in modules.values():
        for pattern in patterns:
            for hit in glob.glob(str(ROOT / pattern), recursive=True):
                path = Path(hit)
                if path.is_file():
                    covered.add(path.resolve().relative_to(ROOT))
    targets: list[Path] = []
    for root in COVERAGE_ROOTS:
        base = ROOT / root
        if base.is_dir():
            targets.extend(
                path
                for path in base.rglob("*")
                if path.is_file() and "__pycache__" not in path.parts and path.suffix != ".pyc"
            )
    targets.extend(ROOT / rel for rel in COVERAGE_FILES)
    for path in targets:
        rel = path.resolve().relative_to(ROOT)
        if rel not in covered:
            report.error(f"{rel.as_posix()} 没有被任何模块的 `路径` 覆盖")


def string_keys(path: Path, report: Report) -> set[str]:
    """读取一份 strings.xml 的资源名；重复/缺 name 直接报错。"""
    rel = path.relative_to(ROOT).as_posix()
    if not path.is_file():
        report.error(f"缺少双语资源: {rel}")
        return set()
    try:
        root = ET.parse(path).getroot()
    except ET.ParseError as exc:
        report.error(f"{rel} 不是合法 XML: {exc}")
        return set()
    names: list[str] = []
    for element in root:
        if element.tag not in STRING_TAGS:
            continue
        name = element.get("name")
        if not name:
            report.error(f"{rel} 有缺少 name 的 <{element.tag}>")
            continue
        names.append(name)
    duplicates = sorted({name for name in names if names.count(name) > 1})
    for name in duplicates:
        report.error(f"{rel} 资源名重复: {name}")
    return set(names)


def check_strings(report: Report) -> None:
    """中英文字符串键必须一一对应；数量相同但键不同也会被抓住。"""
    zh = string_keys(STRINGS_ZH, report)
    en = string_keys(STRINGS_EN, report)
    report.strings = len(zh)
    zh_rel = STRINGS_ZH.relative_to(ROOT).as_posix()
    en_rel = STRINGS_EN.relative_to(ROOT).as_posix()
    for name in sorted(zh - en):
        report.error(f"{en_rel} 缺少键: {name}")
    for name in sorted(en - zh):
        report.error(f"{zh_rel} 缺少键: {name}")


def check_skills(report: Report) -> None:
    for name in REQUIRED_SKILLS:
        path = SKILLS / name / "SKILL.md"
        rel = path.relative_to(ROOT).as_posix()
        if not path.is_file():
            report.error(f"缺少技能文件: {rel}")
            continue
        text = read(path)
        if not text.startswith("---"):
            report.error(f"{rel} 缺少 YAML frontmatter")
            continue
        front = text.split("---", 2)[1]
        if f"name: {name}" not in front:
            report.error(f"{rel} 的 frontmatter name 应为 `{name}`")
        if "description:" not in front:
            report.error(f"{rel} 的 frontmatter 缺少 description")


def check_docs(report: Report) -> None:
    for rel in REQUIRED_DOCS:
        if not (ROOT / rel).is_file():
            report.error(f"缺少文档: {rel}")
    if not AGENTS.is_file():
        report.error("缺少 AGENTS.md")
        return
    text = read(AGENTS)
    lines = len(text.splitlines())
    if lines > AGENTS_MAX_LINES:
        report.warn(f"AGENTS.md 有 {lines} 行，超过建议的 {AGENTS_MAX_LINES} 行")
    for token in (".agents/MODULES.md", ".agents/maps/", ".agents/decisions/", "docs/agent-environment.md"):
        if token not in text:
            report.error(f"AGENTS.md 缺少知识层入口: {token}")


def check_links(report: Report) -> None:
    skip_roots = {".git", ".qa-tmp", ".android-user", ".gradle"}
    files = []
    for path in ROOT.rglob("*.md"):
        parts = path.relative_to(ROOT).parts
        # 只跳过根 build/ 与 app/build/。不能按“任意层级的 build”跳过，
        # 否则未来 .agents/maps/build/ 这类知识目录会被静默漏检。
        if parts[0] in skip_roots or parts[:1] == ("build",) or parts[:2] == ("app", "build"):
            continue
        files.append(path)
    for path in files:
        text = read(path)
        in_fence = False
        for number, line in enumerate(text.splitlines(), 1):
            if line.strip().startswith("```"):
                in_fence = not in_fence
                continue
            if in_fence:
                continue
            for match in LINK_RE.finditer(line):
                target = match.group(1).strip("<>")
                if target.startswith(("http://", "https://", "mailto:", "#", "tel:")):
                    continue
                target = target.split("#", 1)[0]
                if not target:
                    continue
                resolved = (path.parent / target).resolve()
                if not resolved.exists():
                    rel = path.relative_to(ROOT).as_posix()
                    report.error(f"{rel}:{number} 相对链接不存在: {match.group(1)}")


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--summary-file", help="把结果追加到该文件（GitHub Step Summary）")
    args = parser.parse_args()

    report = Report()
    ids = parse_modules(report)
    report.modules = len(ids)
    for module_id in ids:
        check_map(module_id, report)
        check_decision(module_id, report)

    registered = set(ids)
    for base in (MAPS, DECISIONS):
        if not base.is_dir():
            continue
        for path in sorted(base.rglob("*.md")):
            module_id = path.relative_to(base).with_suffix("").as_posix()
            if module_id not in registered:
                report.error(f"{path.relative_to(ROOT).as_posix()} 对应的模块 {module_id} 未注册")

    check_skills(report)
    check_docs(report)
    check_paths(report)
    check_strings(report)
    check_links(report)

    lines = []
    verdict = "FAIL" if report.errors else "PASS"
    lines.append(
        f"{verdict}: 模块 {report.modules} / 地图 {report.maps} / 决策 {report.decisions}"
        f" / 双语键 {report.strings}"
        f"；{len(report.errors)} error，{len(report.warnings)} warning"
    )
    for message in report.errors:
        lines.append(f"  ERROR {message}")
    for message in report.warnings:
        lines.append(f"  WARN  {message}")
    output = "\n".join(lines)
    print(output)
    if args.summary_file:
        with open(args.summary_file, "a", encoding="utf-8") as handle:
            handle.write("\n### 结构自检\n\n```\n" + output + "\n```\n")
    return 1 if report.errors else 0


if __name__ == "__main__":
    raise SystemExit(main())
