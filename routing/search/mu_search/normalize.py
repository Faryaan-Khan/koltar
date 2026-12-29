"""Text folding used for every name comparison.

"Ebène", "ebene" and "EBENE" fold to the same string, as do
"Rivière-du-Rempart" and "riviere du rempart", and "St Pierre" and "Saint-Pierre".
"""

from __future__ import annotations

import re
import unicodedata

# Letters that Unicode decomposition does not split into base letter + accent.
_LIGATURES = str.maketrans({"œ": "oe", "Œ": "oe", "æ": "ae", "Æ": "ae", "ø": "o", "Ø": "o"})

# Abbreviations common on Mauritian signs and in how people type place names.
_ABBREVIATIONS = {
    "st": "saint",
    "ste": "sainte",
    "mt": "mont",
}

_NON_ALNUM = re.compile(r"[^0-9a-z]+")


def fold(text: str | None) -> str:
    """Lower-case, strip accents, turn punctuation into spaces and collapse spaces."""
    if not text:
        return ""
    text = text.translate(_LIGATURES)
    text = unicodedata.normalize("NFKD", text)
    text = "".join(ch for ch in text if not unicodedata.combining(ch))
    text = text.casefold()
    return _NON_ALNUM.sub(" ", text).strip()


def tokens(text: str | None) -> list[str]:
    """Folded words with common abbreviations expanded."""
    return [_ABBREVIATIONS.get(word, word) for word in fold(text).split()]


def normalize(text: str | None) -> str:
    """Folded text with abbreviations expanded, as one string."""
    return " ".join(tokens(text))
