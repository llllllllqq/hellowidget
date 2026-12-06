#!/usr/bin/env python3
"""Build-time Markdown -> self-contained HTML for the in-app About page.

Why a tiny hand-written converter instead of a Markdown dependency:
  * the APK must stay dependency-free and offline; this script is only run on the
    build machine, never on the phone;
  * the input is a small, controlled set of repository documents, and the build
    must fail if the converter silently drops a section/table/code block.

Supported syntax: headings, paragraphs, bold, inline code, links, blockquotes,
ordered/unordered lists, fenced code blocks, tables, horizontal rules.
All text is HTML-escaped. Images are removed entirely (README may contain remote
badges; the About page is offline, and INTERNET is declared only for WebDAV). Relative links to LICENSE,
THIRD_PARTY_NOTICES.md and PRIVACY.md become in-page anchors; other repository
relative links become absolute GitHub URLs.

Output contains {{THEME}}/{{BG}}/{{FG}}/{{MUTED}}/{{LINK}}/{{CODE_BG}}/{{BORDER}}
placeholders; AboutActivity replaces them with the current theme colors.
"""
from __future__ import annotations

import argparse
import html
import re
import sys
from pathlib import Path

REPO_URL = "https://github.com/llllllllqq/hellowidget/blob/main/"
ANCHORS = {
    "LICENSE": "#license",
    "license": "#license",
    "THIRD_PARTY_NOTICES.md": "#third-party",
    "PRIVACY.md": "#privacy",
}
HEADING_RE = re.compile(r"^(#{1,6})\s+(.*)$")
UL_RE = re.compile(r"^\s*[-*+]\s+(.*)$")
OL_RE = re.compile(r"^\s*\d+\.\s+(.*)$")
TABLE_SEP_RE = re.compile(r"^\s*\|?[\s:|-]*-[\s:|-]*\|?\s*$")
HR_RE = re.compile(r"^\s*(?:---+|\*\*\*+|___+)\s*$")


class Stats:
    def __init__(self) -> None:
        self.h2 = 0
        self.code = 0
        self.table_rows = 0


def escape_text(value: str) -> str:
    return html.escape(value, quote=False)


def resolve_url(url: str) -> str:
    url = url.strip()
    if not url:
        return url
    if url.startswith("#"):
        return url
    if url in ANCHORS:
        return ANCHORS[url]
    if re.match(r"^(?:https?://|mailto:)", url, re.IGNORECASE):
        return url
    if re.match(r"^[a-zA-Z][a-zA-Z0-9+.-]*:", url):
        return url
    # Repository-relative path. Keep the fragment if present.
    return REPO_URL + url.lstrip("./")


def inline(text: str) -> str:
    """Escape + inline Markdown. Code/links are stashed so later regexes can't
    mutate generated HTML."""
    stash: list[str] = []

    def put(fragment: str) -> str:
        stash.append(fragment)
        return f"\x00{len(stash) - 1}\x00"

    # Images are deliberately removed, not rendered.
    text = re.sub(r"!\[[^\]]*\]\([^)]*\)", "", text)
    text = re.sub(r"<img\b[^>]*>", "", text, flags=re.IGNORECASE)

    # <https://...> / <mailto:...> autolinks (before escaping).
    def auto(match: re.Match[str]) -> str:
        url = match.group(1)
        return put(f'<a href="{html.escape(url, quote=True)}">{escape_text(url)}</a>')

    text = re.sub(r"<((?:https?://|mailto:)[^ >]+)>", auto, text)
    text = escape_text(text)

    def code(match: re.Match[str]) -> str:
        return put(f"<code>{escape_text(match.group(1))}</code>")

    text = re.sub(r"`([^`]+)`", code, text)

    def link(match: re.Match[str]) -> str:
        label = match.group(1)
        href = html.unescape(match.group(2)).strip()
        return f'<a href="{html.escape(resolve_url(href), quote=True)}">{label}</a>'

    text = re.sub(r"\[([^\]]+)\]\(([^)]+)\)", link, text)
    text = re.sub(r"\*\*([^*]+)\*\*", r"<strong>\1</strong>", text)

    # Restore in reverse so nested placeholders (a code span inside a link label)
    # are expanded correctly.
    for index in range(len(stash) - 1, -1, -1):
        text = text.replace(f"\x00{index}\x00", stash[index])
    return text


def split_row(line: str) -> list[str]:
    line = line.strip()
    if line.startswith("|"):
        line = line[1:]
    if line.endswith("|"):
        line = line[:-1]
    return [cell.strip() for cell in line.split("|")]


def parse_markdown(markdown: str, stats: Stats) -> str:
    lines = markdown.replace("\r\n", "\n").replace("\r", "\n").split("\n")
    out: list[str] = []
    paragraph: list[str] = []

    def flush_paragraph() -> None:
        if paragraph:
            merged = " ".join(part.strip() for part in paragraph if part.strip())
            if merged:
                out.append(f"<p>{inline(merged)}</p>")
            paragraph.clear()

    i = 0
    while i < len(lines):
        line = lines[i]

        if line.strip().startswith("```"):
            flush_paragraph()
            language = line.strip()[3:].strip()
            i += 1
            body: list[str] = []
            while i < len(lines) and not lines[i].strip().startswith("```"):
                body.append(lines[i])
                i += 1
            if i < len(lines):
                i += 1  # consume closing fence
            stats.code += 1
            language_attr = f' class="language-{html.escape(language, quote=True)}"' if language else ""
            out.append(f"<pre><code{language_attr}>{escape_text(chr(10).join(body))}</code></pre>")
            continue

        heading = HEADING_RE.match(line)
        if heading:
            flush_paragraph()
            level = len(heading.group(1))
            if level == 2:
                stats.h2 += 1
            out.append(f"<h{level}>{inline(heading.group(2).strip())}</h{level}>")
            i += 1
            continue

        if "|" in line and i + 1 < len(lines) and TABLE_SEP_RE.match(lines[i + 1]):
            flush_paragraph()
            header = split_row(line)
            i += 2
            rows: list[list[str]] = []
            while i < len(lines) and lines[i].strip() and "|" in lines[i]:
                rows.append(split_row(lines[i]))
                i += 1
            stats.table_rows += 1 + len(rows)
            out.append("<table><thead><tr>")
            out.extend(f"<th>{inline(cell)}</th>" for cell in header)
            out.append("</tr></thead><tbody>")
            for row in rows:
                out.append("<tr>")
                out.extend(f"<td>{inline(cell)}</td>" for cell in row)
                out.append("</tr>")
            out.append("</tbody></table>")
            continue

        if HR_RE.match(line):
            flush_paragraph()
            out.append("<hr>")
            i += 1
            continue

        if UL_RE.match(line):
            flush_paragraph()
            items: list[str] = []
            while i < len(lines) and UL_RE.match(lines[i]):
                items.append(UL_RE.match(lines[i]).group(1))  # type: ignore[union-attr]
                i += 1
            out.append("<ul>" + "".join(f"<li>{inline(item)}</li>" for item in items) + "</ul>")
            continue

        if OL_RE.match(line):
            flush_paragraph()
            items = []
            while i < len(lines) and OL_RE.match(lines[i]):
                items.append(OL_RE.match(lines[i]).group(1))  # type: ignore[union-attr]
                i += 1
            out.append("<ol>" + "".join(f"<li>{inline(item)}</li>" for item in items) + "</ol>")
            continue

        if line.lstrip().startswith(">"):
            flush_paragraph()
            quote: list[str] = []
            while i < len(lines) and lines[i].lstrip().startswith(">"):
                quote.append(lines[i].lstrip()[1:].lstrip())
                i += 1
            out.append(f"<blockquote><p>{inline(' '.join(quote))}</p></blockquote>")
            continue

        if not line.strip():
            flush_paragraph()
            i += 1
            continue

        paragraph.append(line)
        i += 1

    flush_paragraph()
    return "\n".join(out)


def read(path: Path) -> str:
    return path.read_text(encoding="utf-8")


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--readme", required=True)
    parser.add_argument("--license", required=True)
    parser.add_argument("--third-party", required=True)
    parser.add_argument("--privacy", required=True)
    parser.add_argument("--out", required=True)
    args = parser.parse_args()

    readme_path = Path(args.readme)
    license_path = Path(args.license)
    third_party_path = Path(args.third_party)
    privacy_path = Path(args.privacy)
    out_dir = Path(args.out)
    out_dir.mkdir(parents=True, exist_ok=True)

    stats = Stats()
    readme_html = parse_markdown(read(readme_path), stats)
    third_party_html = parse_markdown(read(third_party_path), stats)
    privacy_html = parse_markdown(read(privacy_path), stats)

    license_lines = read(license_path).replace("\r\n", "\n").split("\n")
    if license_lines and license_lines[0].strip().lower() == "mit license":
        license_body = "\n".join(license_lines[1:]).strip("\n")
    else:
        license_body = "\n".join(license_lines).strip("\n")

    body = f"""<main>
<nav class="doc-links">
  <a href="#readme">README</a>
  <a href="#license">MIT License</a>
  <a href="#third-party">Third-Party Notices</a>
  <a href="#privacy">Privacy</a>
</nav>
<section id="readme">
{readme_html}
</section>
<section id="license">
<h2>MIT License</h2>
<pre class="license">{escape_text(license_body)}</pre>
</section>
<section id="third-party">
{third_party_html}
</section>
<section id="privacy">
{privacy_html}
</section>
</main>"""

    html_doc = """<!DOCTYPE html>
<html lang="zh-CN" data-theme="{{THEME}}">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<title>HelloWidget</title>
<style>
  :root { color-scheme: {{THEME}}; }
  html, body { margin: 0; padding: 0; background: {{BG}}; color: {{FG}}; }
  body { font-family: -apple-system, BlinkMacSystemFont, "Segoe UI", Roboto, sans-serif;
          font-size: 15px; line-height: 1.65; padding: 16px 18px 28px; }
  h1 { font-size: 1.45em; margin: 0.8em 0 0.45em; }
  h2 { font-size: 1.22em; margin: 1.25em 0 0.45em; }
  h3, h4, h5, h6 { font-size: 1.08em; margin: 1.05em 0 0.4em; }
  p { margin: 0.55em 0; }
  a { color: {{LINK}}; text-decoration: underline; }
  ul, ol { padding-left: 1.45em; margin: 0.5em 0; }
  li { margin: 0.2em 0; }
  blockquote { margin: 0.7em 0; padding: 0.1em 0.8em;
                border-left: 3px solid {{BORDER}}; color: {{MUTED}}; }
  code { font-family: ui-monospace, SFMono-Regular, Menlo, Consolas, monospace;
          background: {{CODE_BG}}; border: 1px solid {{BORDER}}; border-radius: 4px;
          padding: 0.08em 0.28em; font-size: 0.92em; }
  pre { background: {{CODE_BG}}; border: 1px solid {{BORDER}}; border-radius: 6px;
         padding: 10px 12px; overflow-x: auto; }
  pre code { background: transparent; border: 0; padding: 0; font-size: 0.9em; }
  pre, code { white-space: pre-wrap; overflow-wrap: anywhere; word-break: break-word; }
  table { width: 100%; table-layout: fixed; border-collapse: collapse; margin: 0.7em 0; }
  th, td { border: 1px solid {{BORDER}}; padding: 5px 6px; vertical-align: top;
            overflow-wrap: anywhere; word-break: break-word; font-size: 0.94em; }
  th { background: {{CODE_BG}}; text-align: left; }
  hr { border: 0; border-top: 1px solid {{BORDER}}; margin: 1.2em 0; }
  .doc-links { display: flex; flex-wrap: wrap; gap: 0.55em 1em; padding: 0.6em 0 0.2em;
                border-bottom: 1px solid {{BORDER}}; margin-bottom: 0.4em; }
  .doc-links a { font-size: 0.92em; }
  .license { white-space: pre-wrap; }
  img { display: none !important; }
</style>
</head>
<body>
{{BODY}}
</body>
</html>
"""
    html_doc = html_doc.replace("{{BODY}}", body)

    # ---- self checks -------------------------------------------------------
    output_h2 = html_doc.lower().count("<h2")
    output_code = html_doc.lower().count("<pre><code")
    output_rows = html_doc.lower().count("<tr>")
    expected_h2 = stats.h2 + 1  # the fixed MIT License <h2>
    problems: list[str] = []
    if output_h2 != expected_h2:
        problems.append(f"h2 mismatch: source={stats.h2} +1 expected={expected_h2}, output={output_h2}")
    if output_code != stats.code:
        problems.append(f"code block mismatch: source={stats.code}, output={output_code}")
    if output_rows != stats.table_rows:
        problems.append(f"table row mismatch: source={stats.table_rows}, output={output_rows}")
    lowered = html_doc.lower()
    if "<img" in lowered or "<script" in lowered:
        problems.append("output contains <img> or <script>")
    if 'href="#license"' not in html_doc:
        problems.append('missing href="#license"')
    if 'id="privacy"' not in html_doc:
        problems.append('missing id="privacy"')

    if problems:
        print("md2html self-check failed:", file=sys.stderr)
        for problem in problems:
            print(" - " + problem, file=sys.stderr)
        return 1

    (out_dir / "readme.html").write_text(html_doc, encoding="utf-8")
    (out_dir / "readme.md").write_text(read(readme_path), encoding="utf-8")
    print(
        f"generated readme.html ({len(html_doc.encode('utf-8'))} bytes), "
        f"readme.md; h2={output_h2}, code={output_code}, table_rows={output_rows}"
    )
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
