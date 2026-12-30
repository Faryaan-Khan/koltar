"""Pick the Photon JSON dump for Mauritius from the export server's listings.

The export server (download1.graphhopper.com/public) lists its files per
continent and per country in ``index.html`` pages. ``build.sh discover``
downloads the Mauritius page and the Africa page, then runs this script on the
saved files:

    python3 -I mu_search/photon_export.py --photon-version 1.3.0 \\
        --export-base https://download1.graphhopper.com/public \\
        --country build/listing/country.html=<url of africa/mauritius/index.html> \\
        --continent build/listing/continent.html=<url of africa/index.html> \\
        --out build/dump-url

It prints every link found, then picks:

1. the Mauritius dump when the country page has one, otherwise the Africa dump;
2. among those, for Photon 1.x, the newest dated release dump
   (``photon-dump-<area>-release-<YYMMDD>.jsonl.zst``, made by the current
   Photon release), unless ``--prefer versioned``;
3. otherwise the dump for the same major.minor as Photon, otherwise the
   newest one with the same major version.

Only https links on the export host are accepted. When nothing fits, it exits
with status 1 and prints the listings.

The script reads untrusted HTML, so it uses the standard library only and has
no imports from this package: run it with ``python3 -I`` by file path.
"""

from __future__ import annotations

import argparse
import re
import sys
from dataclasses import dataclass
from html.parser import HTMLParser
from pathlib import Path
from urllib.parse import unquote, urljoin, urlsplit

COUNTRY_AREAS = ("mauritius", "mu")
CONTINENT_AREAS = ("africa",)

# photon-dump-<area>-<major>.<minor>[.<patch>]-latest.jsonl.zst
_DUMP_NAME = re.compile(
    r"^photon-dump-(?P<area>[a-z0-9][a-z0-9_-]*?)-(?P<major>\d+)\.(?P<minor>\d+)(?:\.\d+)?-latest\.jsonl\.zst$"
)
# photon-dump-<area>-release-<YYMMDD>.jsonl.zst: dated dumps from the current Photon release
_RELEASE_NAME = re.compile(
    r"^photon-dump-(?P<area>[a-z0-9][a-z0-9_-]*?)-release-(?P<stamp>\d{6})\.jsonl\.zst$"
)
# Plain printable URL characters only: the chosen link is handed to curl.
_SAFE_URL = re.compile(r"[A-Za-z0-9._~:/?#\[\]@!$&'()*+,;=%-]+")
_VERSION = re.compile(r"^(?P<major>\d+)\.(?P<minor>\d+)(?:\.\d+)?$")


class _Links(HTMLParser):
    def __init__(self) -> None:
        super().__init__(convert_charrefs=True)
        self.hrefs: list[str] = []

    def handle_starttag(self, tag: str, attrs: list[tuple[str, str | None]]) -> None:
        if tag.lower() == "a":
            for name, value in attrs:
                if name.lower() == "href" and value:
                    self.hrefs.append(value.strip())


def links(html: str, page_url: str) -> list[str]:
    """Every link on a listing page, made absolute against the page's address."""
    parser = _Links()
    parser.feed(html)
    parser.close()
    out: list[str] = []
    for href in parser.hrefs:
        absolute = urljoin(page_url, href)
        if absolute not in out:
            out.append(absolute)
    return out


@dataclass(frozen=True)
class Dump:
    url: str
    area: str
    major: int
    minor: int
    stamp: int = 0  # YYMMDD for a dated release dump, 0 for a versioned one


def parse_version(text: str) -> tuple[int, int]:
    match = _VERSION.match(text.strip())
    if not match:
        raise ValueError(f"Photon version must look like 1.3.0, got {text!r}")
    return int(match["major"]), int(match["minor"])


def on_export_host(url: str, export_base: str) -> bool:
    """True for an https link on the export server's host, inside its base path."""
    if not _SAFE_URL.fullmatch(url):
        return False
    link, base = urlsplit(url), urlsplit(export_base)
    if link.scheme != "https" or base.scheme != "https":
        return False
    if link.hostname is None or link.hostname != base.hostname or link.port != base.port:
        return False
    if link.username or link.password:
        return False
    base_path = base.path.rstrip("/") + "/"
    path = unquote(link.path)
    return path.startswith(base_path) and "/../" not in path and not path.endswith("/..")


def dumps(urls: list[str], export_base: str, areas: tuple[str, ...]) -> list[Dump]:
    found = []
    for url in urls:
        if not on_export_host(url, export_base):
            continue
        parts = urlsplit(url)
        if parts.query or parts.fragment:
            continue
        name = unquote(parts.path.rsplit("/", 1)[-1])
        match = _DUMP_NAME.match(name)
        if match and match["area"] in areas:
            found.append(Dump(url, match["area"], int(match["major"]), int(match["minor"])))
            continue
        release = _RELEASE_NAME.match(name)
        if release and release["area"] in areas:
            found.append(Dump(url, release["area"], -1, -1, int(release["stamp"])))
    return found


def pick_version(candidates: list[Dump], version: tuple[int, int]) -> Dump | None:
    """Same major.minor as Photon, otherwise the newest dump with the same major."""
    major, minor = version
    candidates = [d for d in candidates if not d.stamp]
    same_major = [d for d in candidates if d.major == major]
    exact = [d for d in same_major if d.minor == minor]
    if exact:
        return exact[0]
    if same_major:
        return max(same_major, key=lambda d: d.minor)
    return None


def pick_release(candidates: list[Dump], version: tuple[int, int]) -> Dump | None:
    """The newest dated release dump; only for Photon 1.x and later, which reads them."""
    if version[0] < 1:
        return None
    dated = [d for d in candidates if d.stamp]
    return max(dated, key=lambda d: d.stamp) if dated else None


def choose(country: list[str], continent: list[str], export_base: str, version: tuple[int, int],
           prefer: str = "release") -> Dump | None:
    """The country dump if one fits, otherwise the continent dump.

    Within an area, ``prefer="release"`` takes the newest dated release dump first and falls
    back to the versioned ``-<major.minor>-latest`` one; ``prefer="versioned"`` skips dated dumps.
    """
    for urls, areas in ((country, COUNTRY_AREAS), (continent, CONTINENT_AREAS)):
        found = dumps(urls, export_base, areas)
        chosen = (pick_release(found, version) if prefer == "release" else None) or pick_version(found, version)
        if chosen:
            return chosen
    return None


def _read_listing(spec: str) -> tuple[str, list[str]]:
    path, sep, url = spec.partition("=")
    if not sep or not url:
        raise SystemExit(f"listing must be FILE=URL, got {spec!r}")
    file = Path(path)
    if not file.is_file():
        return url, []
    html = file.read_text(encoding="utf-8", errors="replace")
    return url, links(html, url)


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--photon-version", required=True)
    parser.add_argument("--export-base", required=True)
    parser.add_argument("--country", required=True, help="FILE=URL of the Mauritius listing (FILE may be missing)")
    parser.add_argument("--continent", required=True, help="FILE=URL of the Africa listing (FILE may be missing)")
    parser.add_argument("--out", type=Path, help="write the chosen URL here")
    parser.add_argument("--prefer", choices=("release", "versioned"), default="release",
                        help="dated release dumps first (default) or versioned -latest dumps only")
    args = parser.parse_args(argv)

    try:
        version = parse_version(args.photon_version)
    except ValueError as exc:
        print(f"error: {exc}", file=sys.stderr)
        return 1

    listings = [_read_listing(args.country), _read_listing(args.continent)]
    for url, found in listings:
        print(f"-- {url}: {len(found)} links")
        for link in found:
            print(f"   {link}")

    chosen = choose(listings[0][1], listings[1][1], args.export_base, version, args.prefer)
    if chosen is None:
        print(
            f"error: no Photon {version[0]}.x JSON dump for Mauritius or Africa among the links above "
            f"(https on {urlsplit(args.export_base).hostname}, named photon-dump-<area>-<major.minor>-latest.jsonl.zst). "
            "Set PHOTON_DUMP_URL to pick one by hand.",
            file=sys.stderr,
        )
        return 1

    kind = "country" if chosen.area in COUNTRY_AREAS else "continent"
    label = f"release {chosen.stamp:06d}" if chosen.stamp else f"version {chosen.major}.{chosen.minor}"
    print(f"chosen ({kind} dump, {label}): {chosen.url}")
    if args.out:
        args.out.write_text(chosen.url + "\n", encoding="utf-8")
    return 0


if __name__ == "__main__":
    sys.exit(main())
