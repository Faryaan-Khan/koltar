"""Small corrections to Valhalla's guidance text before it reaches the app.

Valhalla's French roundabout ordinals read "1er", "2e", "3ème", ... in front of
"sortie", which is feminine: the text should read "1re sortie", "3e sortie".
Text-to-speech says "premier sortie" otherwise. Only ordinals directly before
"sortie" change, so street names such as "Rue du 1er Mai" are left alone.
"""
from __future__ import annotations

import re
from typing import Any

_FIRST = re.compile(r"\b1er(\s+sortie)")
_NTH = re.compile(r"\b(\d+)(?:ème|eme)(\s+sortie)")


def fix_french_text(text: str) -> str:
    text = _FIRST.sub(r"1re\1", text)
    return _NTH.sub(r"\1e\2", text)


def localize(response: Any, language: str | None) -> Any:
    """Return the route response with language fixes applied to every string."""
    if not language or not language.lower().startswith("fr"):
        return response
    return _walk(response)


def _walk(value: Any) -> Any:
    if isinstance(value, str):
        return fix_french_text(value)
    if isinstance(value, list):
        return [_walk(v) for v in value]
    if isinstance(value, dict):
        return {k: _walk(v) for k, v in value.items()}
    return value
