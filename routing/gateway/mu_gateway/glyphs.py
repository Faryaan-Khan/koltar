"""Map label glyphs: GET /fonts/{fontstack}/{range}.pbf from the folder in GLYPHS_DIR.

The folder holds one sub-folder per font stack with 256-code-point range files, as written by
tiles/fonts/build_glyphs.sh (``<out>/fonts``). MapLibre asks for a comma-separated stack
("Atkinson Hyperlegible Next Bold,Atkinson Hyperlegible Next Regular"); the first name that has
the range wins.

Only names made of letters, digits, spaces, '-' and '_' and ranges like ``0-255`` are looked
up, and the file found must sit inside the folder, so no other file can be read.
"""

from __future__ import annotations

import hashlib
import re
import urllib.parse
from dataclasses import dataclass
from pathlib import Path

STACK_NAME = re.compile(r"[A-Za-z0-9][A-Za-z0-9 _-]{0,99}")
RANGE_FILE = re.compile(r"(\d{1,5})-(\d{1,5})\.pbf")
MAX_NAMES = 8
MAX_FILE_BYTES = 4 * 1024 * 1024
PREFIX = "/fonts/"

# A month: the same URL keeps its glyphs until the fonts change, and ETags make revalidation cheap.
CACHE_CONTROL = "public, max-age=2592000, stale-while-revalidate=86400"


class BadGlyphRequest(ValueError):
    pass


@dataclass(frozen=True)
class Glyphs:
    body: bytes
    etag: str
    stack: str


def parse(path: str) -> tuple[list[str], str]:
    """Font names and range file from a request path (still percent-encoded)."""
    if not path.startswith(PREFIX):
        raise BadGlyphRequest("not a glyph path")
    parts = path[len(PREFIX):].split("/")
    if len(parts) != 2:
        raise BadGlyphRequest("expected /fonts/{fontstack}/{range}.pbf")
    raw_stack, range_file = parts
    try:
        stack = urllib.parse.unquote(raw_stack, errors="strict")
    except UnicodeDecodeError as exc:
        raise BadGlyphRequest("font stack is not UTF-8") from exc
    names = [name.strip() for name in stack.split(",")]
    if not 1 <= len(names) <= MAX_NAMES:
        raise BadGlyphRequest(f"font stack must list 1 to {MAX_NAMES} names")
    for name in names:
        if not STACK_NAME.fullmatch(name):
            raise BadGlyphRequest("font names may hold letters, digits, spaces, '-' and '_' only")
    match = RANGE_FILE.fullmatch(range_file)
    if not match:
        raise BadGlyphRequest("range must look like 0-255.pbf")
    start, end = int(match.group(1)), int(match.group(2))
    if start % 256 or end != start + 255 or end > 65535:
        raise BadGlyphRequest("range must be 256 code points starting at a multiple of 256")
    return names, range_file


class GlyphStore:
    def __init__(self, root: str | None):
        self.root = Path(root).resolve() if root else None
        self._etags: dict[tuple[str, int, int], str] = {}

    def find(self, names: list[str], range_file: str) -> Glyphs | None:
        if self.root is None:
            return None
        for name in names:
            candidate = self.root / name / range_file
            try:
                real = candidate.resolve(strict=True)
            except (FileNotFoundError, NotADirectoryError, RuntimeError, OSError):
                continue
            # A symlink pointing out of the folder is treated as missing.
            if not real.is_relative_to(self.root) or not real.is_file():
                continue
            stat = real.stat()
            if stat.st_size > MAX_FILE_BYTES:
                continue
            body = real.read_bytes()
            key = (str(real), stat.st_mtime_ns, stat.st_size)
            etag = self._etags.get(key)
            if etag is None:
                etag = '"' + hashlib.sha256(body).hexdigest()[:32] + '"'
                if len(self._etags) > 4096:
                    self._etags.clear()
                self._etags[key] = etag
            return Glyphs(body, etag, name)
        return None
