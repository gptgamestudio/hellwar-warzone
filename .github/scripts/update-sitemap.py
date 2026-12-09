#!/usr/bin/env python3
"""Auto-generates, updates, and validates XML sitemaps and robots.txt for Google Search & GitHub Pages / Firebase Hosting."""
from __future__ import annotations

import argparse
import os
import re
import subprocess
import sys
import urllib.error
import urllib.request
import xml.etree.ElementTree as ET
from dataclasses import dataclass
from datetime import datetime, timezone
from pathlib import Path
from typing import Iterable
from xml.sax.saxutils import escape

SITEMAP_NS = "http://www.sitemaps.org/schemas/sitemap/0.9"
IMAGE_NS = "http://www.google.com/schemas/sitemap-image/1.1"
VALID_CHANGEFREQS = {"always", "hourly", "daily", "weekly", "monthly", "yearly", "never"}
IMAGE_EXTENSIONS = {".jpg", ".jpeg", ".png", ".webp"}
NOINDEX_RE = re.compile(
    r'<meta[^>]+name=["\']robots["\'][^>]+content=["\'][^"\']*noindex',
    re.IGNORECASE,
)
GOOGLE_VERIFY_RE = re.compile(r"^google[0-9a-f]+\.html$", re.IGNORECASE)

IMAGE_METADATA: dict[str, tuple[str, str]] = {
    "hero-gunship.jpg": (
        "Helicopter War Gunship Action",
        "Helicopter War: Empire Endless Battle vertical 3D gunship combat showcase",
    ),
    "app-icon.jpg": (
        "Helicopter War App Icon",
        "Official launcher emblem for Helicopter War (com.hellwar.game)",
    ),
    "screenshot-sortie.jpg": (
        "Helicopter War Endless Battle Sortie",
        "Portrait aerial combat wave across left and right battle corridors",
    ),
    "screenshot-boss.jpg": (
        "Helicopter War 100-Kill Big Boss Encounter",
        "Flagship boss battle triggered every 100 regular enemy kills",
    ),
    "screenshot-hangar.jpg": (
        "Helicopter War Hangar Upgrades",
        "Gunship hangar, weapon upgrades, and Cloud Firestore loadout sync",
    ),
    "empire-dragon.jpg": (
        "Dragon Empire Endless Warfront",
        "Dragon Empire Endless Battle squadron and flagship boss threat",
    ),
    "empire-alien.jpg": (
        "Alien Empire Endless Warfront",
        "Alien Empire Endless Battle plasma squadron and mothership boss",
    ),
    "empire-orc.jpg": (
        "Orc Empire Endless Warfront",
        "Orc Empire Endless Battle heavy ironclad gunship and dreadnought boss",
    ),
    "empire-human.jpg": (
        "Human Empire Endless Warfront",
        "Human Empire Endless Battle tactical squadron and carrier flagship",
    ),
}


@dataclass(frozen=True)
class SiteTarget:
    name: str
    root_dir: Path
    base_url: str
    sitemap_path: Path
    robots_path: Path
    assets_rel_dir: Path


def read_existing_lastmods(sitemap_path: Path) -> dict[str, str]:
    """Read existing <loc> -> <lastmod> dates so non-git runs preserve unchanged pages."""
    if not sitemap_path.is_file():
        return {}
    try:
        root = ET.fromstring(sitemap_path.read_text(encoding="utf-8"))
    except (OSError, ET.ParseError):
        return {}

    existing: dict[str, str] = {}
    for url_el in root.findall(f"{{{SITEMAP_NS}}}url"):
        loc_el = url_el.find(f"{{{SITEMAP_NS}}}loc")
        lastmod_el = url_el.find(f"{{{SITEMAP_NS}}}lastmod")
        loc = (loc_el.text or "").strip() if loc_el is not None else ""
        lastmod = (lastmod_el.text or "").strip() if lastmod_el is not None else ""
        if loc and re.fullmatch(r"\d{4}-\d{2}-\d{2}", lastmod):
            existing[loc] = lastmod
    return existing


def get_git_lastmod(file_path: Path, fallback_date: str) -> str:
    """Resolve the last commit date (YYYY-MM-DD) for a tracked file, or fallback_date."""
    try:
        proc = subprocess.run(
            ["git", "log", "-1", "--format=%cs", "--", str(file_path)],
            capture_output=True,
            text=True,
            timeout=5,
            check=False,
        )
        candidate = proc.stdout.strip()
        if re.fullmatch(r"\d{4}-\d{2}-\d{2}", candidate):
            return candidate
    except (OSError, subprocess.SubprocessError):
        pass
    return fallback_date


def should_index_html(html_file: Path) -> bool:
    name = html_file.name.lower()
    if name in {"404.html", "403.html", "500.html"}:
        return False
    if GOOGLE_VERIFY_RE.match(name):
        return False
    try:
        head_snippet = html_file.read_text(encoding="utf-8", errors="ignore")[:8192]
        if NOINDEX_RE.search(head_snippet):
            return False
    except OSError:
        return False
    return True


def discover_html_pages(root_dir: Path) -> list[Path]:
    """Discover indexable top-level and nested public .html pages for a site root."""
    excluded_top_dirs = {
        ".git",
        ".github",
        ".gradle",
        ".aistudio",
        ".build-outputs",
        "app",
        "build",
        "functions",
        "godot",
        "gradle",
        "hosting",
        "node_modules",
        "public",
    }
    pages: list[Path] = []
    for entry in sorted(root_dir.iterdir()):
        if entry.is_file() and entry.suffix.lower() == ".html":
            if should_index_html(entry):
                pages.append(entry)
        elif entry.is_dir() and entry.name not in excluded_top_dirs and not entry.name.startswith("."):
            if entry.name == "assets":
                continue
            for nested in sorted(entry.rglob("*.html")):
                if should_index_html(nested):
                    pages.append(nested)

    # Sort cleanly: index.html first, then alphabetical relative path
    pages.sort(key=lambda p: ("" if p.name == "index.html" and p.parent == root_dir else p.relative_to(root_dir).as_posix()))
    return pages


def discover_site_images(target: SiteTarget) -> list[tuple[str, str, str]]:
    assets_dir = target.root_dir / target.assets_rel_dir
    if not assets_dir.is_dir():
        return []
    images: list[tuple[str, str, str]] = []
    for img in sorted(assets_dir.iterdir()):
        if img.is_file() and img.suffix.lower() in IMAGE_EXTENSIONS:
            rel_url = img.relative_to(target.root_dir).as_posix()
            loc = f"{target.base_url.rstrip('/')}/{rel_url}"
            default_title = img.stem.replace("-", " ").replace("_", " ").title()
            title, caption = IMAGE_METADATA.get(
                img.name,
                (default_title, f"Helicopter War: Empire Endless Battle — {default_title}"),
            )
            images.append((loc, title, caption))
    return images


def page_rule(rel_posix: str) -> tuple[str, str]:
    if rel_posix == "index.html":
        return ("weekly", "1.0")
    if rel_posix == "privacy.html":
        return ("monthly", "0.5")
    return ("weekly", "0.7")


def build_url_loc(base_url: str, rel_posix: str) -> str:
    clean_base = base_url.rstrip("/")
    if rel_posix == "index.html":
        return f"{clean_base}/"
    if rel_posix.endswith("/index.html"):
        sub = rel_posix[: -len("index.html")]
        return f"{clean_base}/{sub}"
    return f"{clean_base}/{rel_posix}"


def build_sitemap_xml(target: SiteTarget, fallback_date: str, force_date: str | None) -> str:
    pages = discover_html_pages(target.root_dir)
    if not pages:
        raise ValueError(f"No indexable HTML pages discovered for {target.name} in {target.root_dir}")

    existing_lastmods = read_existing_lastmods(target.sitemap_path)
    images = discover_site_images(target)
    lines: list[str] = [
        '<?xml version="1.0" encoding="UTF-8"?>',
        f'<urlset xmlns="{SITEMAP_NS}" xmlns:image="{IMAGE_NS}">',
    ]

    for page in pages:
        rel_posix = page.relative_to(target.root_dir).as_posix()
        loc = build_url_loc(target.base_url, rel_posix)
        page_fallback = existing_lastmods.get(loc, fallback_date)
        lastmod = (
            force_date
            if (force_date and rel_posix == "index.html")
            else get_git_lastmod(page, page_fallback)
        )
        changefreq, priority = page_rule(rel_posix)

        lines.append("  <url>")
        lines.append(f"    <loc>{escape(loc)}</loc>")
        lines.append(f"    <lastmod>{escape(lastmod)}</lastmod>")
        lines.append(f"    <changefreq>{changefreq}</changefreq>")
        lines.append(f"    <priority>{priority}</priority>")
        if rel_posix == "index.html" and images:
            for img_loc, img_title, img_caption in images:
                lines.append("    <image:image>")
                lines.append(f"      <image:loc>{escape(img_loc)}</image:loc>")
                lines.append(f"      <image:title>{escape(img_title)}</image:title>")
                lines.append(f"      <image:caption>{escape(img_caption)}</image:caption>")
                lines.append("    </image:image>")
        lines.append("  </url>")

    lines.append("</urlset>")
    return "\n".join(lines) + "\n"


def build_robots_txt(target: SiteTarget) -> str:
    sitemap_url = f"{target.base_url.rstrip('/')}/sitemap.xml"
    return (
        "User-agent: *\n"
        "Allow: /\n"
        "\n"
        f"Sitemap: {sitemap_url}\n"
    )


def validate_sitemap_xml(xml_text: str, expected_base_url: str, label: str) -> int:
    root = ET.fromstring(xml_text)
    expected_root_tag = f"{{{SITEMAP_NS}}}urlset"
    if root.tag != expected_root_tag:
        raise ValueError(f"{label}: expected root <urlset>, got {root.tag}")

    urls = root.findall(f"{{{SITEMAP_NS}}}url")
    if not urls:
        raise ValueError(f"{label}: sitemap contains 0 <url> entries")
    if len(urls) > 50000:
        raise ValueError(f"{label}: sitemap exceeds 50,000 URL limit ({len(urls)})")

    seen_locs: set[str] = set()
    clean_base = expected_base_url.rstrip("/")
    for url_el in urls:
        loc_el = url_el.find(f"{{{SITEMAP_NS}}}loc")
        lastmod_el = url_el.find(f"{{{SITEMAP_NS}}}lastmod")
        changefreq_el = url_el.find(f"{{{SITEMAP_NS}}}changefreq")
        priority_el = url_el.find(f"{{{SITEMAP_NS}}}priority")

        if loc_el is None or not (loc_el.text or "").startswith(clean_base):
            raise ValueError(f"{label}: invalid <loc> outside {clean_base}: {loc_el.text if loc_el is not None else None}")
        loc = loc_el.text or ""
        if loc in seen_locs:
            raise ValueError(f"{label}: duplicate <loc> entry: {loc}")
        seen_locs.add(loc)

        if lastmod_el is None or not re.fullmatch(r"\d{4}-\d{2}-\d{2}", (lastmod_el.text or "").strip()):
            raise ValueError(f"{label}: invalid <lastmod> for {loc}")

        if changefreq_el is not None and (changefreq_el.text or "") not in VALID_CHANGEFREQS:
            raise ValueError(f"{label}: invalid <changefreq> for {loc}: {changefreq_el.text}")

        if priority_el is not None:
            prio = float(priority_el.text or "-1")
            if not (0.0 <= prio <= 1.0):
                raise ValueError(f"{label}: priority out of bounds for {loc}: {prio}")

        for img_el in url_el.findall(f"{{{IMAGE_NS}}}image"):
            img_loc_el = img_el.find(f"{{{IMAGE_NS}}}loc")
            if img_loc_el is None or not (img_loc_el.text or "").startswith(clean_base):
                raise ValueError(f"{label}: invalid <image:loc> outside {clean_base}")

    return len(urls)


def submit_indexnow_if_configured(urls: Iterable[str], host: str, key: str) -> None:
    endpoint = "https://api.indexnow.org/indexnow"
    payload = (
        '{"host":"' + host + '","key":"' + key + '","urlList":[' +
        ",".join(f'"{u}"' for u in urls) + "]}"
    ).encode("utf-8")
    req = urllib.request.Request(
        endpoint,
        data=payload,
        headers={"Content-Type": "application/json; charset=utf-8"},
        method="POST",
    )
    try:
        with urllib.request.urlopen(req, timeout=10) as resp:
            print(f"IndexNow ({host}): HTTP {resp.status}")
    except (urllib.error.URLError, TimeoutError) as exc:
        print(f"IndexNow ({host}) skipped/failed: {exc}")


def get_targets() -> list[SiteTarget]:
    return [
        SiteTarget(
            name="GitHub Pages (root)",
            root_dir=Path("."),
            base_url="https://gptgamestudio.github.io/hellwar-warzone/",
            sitemap_path=Path("sitemap.xml"),
            robots_path=Path("robots.txt"),
            assets_rel_dir=Path("assets/site"),
        ),
        SiteTarget(
            name="Firebase Hosting & Pages Artifact (hosting/)",
            root_dir=Path("hosting"),
            base_url="https://hellwar-warzone.web.app/",
            sitemap_path=Path("hosting/sitemap.xml"),
            robots_path=Path("hosting/robots.txt"),
            assets_rel_dir=Path("assets/site"),
        ),
    ]


def sync_sitemaps(
    force_date: str | None = None,
    check_only: bool = False,
    validate: bool = True,
    ping_indexnow: bool = False,
) -> int:
    today = datetime.now(timezone.utc).strftime("%Y-%m-%d")
    out_of_sync: list[str] = []

    for target in get_targets():
        if not target.root_dir.is_dir():
            continue

        new_xml = build_sitemap_xml(target, fallback_date=today, force_date=force_date)
        new_robots = build_robots_txt(target)

        if validate:
            url_count = validate_sitemap_xml(new_xml, target.base_url, target.name)
        else:
            url_count = 0

        existing_xml = target.sitemap_path.read_text(encoding="utf-8") if target.sitemap_path.is_file() else ""
        existing_robots = target.robots_path.read_text(encoding="utf-8") if target.robots_path.is_file() else ""

        if check_only:
            if existing_xml != new_xml:
                out_of_sync.append(str(target.sitemap_path))
            if existing_robots != new_robots:
                out_of_sync.append(str(target.robots_path))
            if existing_xml:
                validate_sitemap_xml(existing_xml, target.base_url, f"existing:{target.sitemap_path}")
        else:
            if existing_xml != new_xml:
                target.sitemap_path.write_text(new_xml, encoding="utf-8")
                print(f"Updated {target.sitemap_path} ({url_count} URLs)")
            else:
                print(f"Verified {target.sitemap_path} is up to date ({url_count} URLs)")

            if existing_robots != new_robots:
                target.robots_path.write_text(new_robots, encoding="utf-8")
                print(f"Updated {target.robots_path}")
            else:
                print(f"Verified {target.robots_path} is up to date")

        if ping_indexnow and not check_only:
            indexnow_key = os.environ.get("INDEXNOW_KEY", "").strip()
            if indexnow_key:
                root = ET.fromstring(new_xml)
                locs = [
                    el.text
                    for el in root.findall(f".//{{{SITEMAP_NS}}}loc")
                    if el.text
                ]
                host = target.base_url.split("/")[2]
                submit_indexnow_if_configured(locs, host, indexnow_key)

    if out_of_sync:
        print(f"Sitemap/robots out of sync: {', '.join(out_of_sync)}", file=sys.stderr)
        return 1
    return 0


def main() -> int:
    parser = argparse.ArgumentParser(
        description="Auto-generate and validate Google Search sitemaps and robots.txt"
    )
    parser.add_argument(
        "--date",
        help="Override <lastmod> date (YYYY-MM-DD) for all entries, e.g. on new releases",
    )
    parser.add_argument(
        "--check",
        action="store_true",
        help="Verify files on disk match generated output without writing",
    )
    parser.add_argument(
        "--validate",
        action="store_true",
        help="Validate generated XML against Sitemap 0.9 + Google Image schema",
    )
    parser.add_argument(
        "--ping-indexnow",
        action="store_true",
        help="Notify IndexNow search engines if INDEXNOW_KEY environment variable is set",
    )
    args = parser.parse_args()

    if args.date and not re.fullmatch(r"\d{4}-\d{2}-\d{2}", args.date):
        print("--date must be formatted as YYYY-MM-DD", file=sys.stderr)
        return 2

    return sync_sitemaps(
        force_date=args.date,
        check_only=args.check,
        validate=True if args.validate or not args.check else args.validate,
        ping_indexnow=args.ping_indexnow,
    )


if __name__ == "__main__":
    raise SystemExit(main())
