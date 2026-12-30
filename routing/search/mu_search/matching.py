"""Scores how well what the user typed matches a name."""

from __future__ import annotations

from .normalize import tokens

EXACT = 100
PREFIX = 90
WORD_PREFIX = 80
SUBSTRING = 50
NONE = 0

# Scores at or above this put a local name ahead of Photon's results.
STRONG = WORD_PREFIX


def score(query: str, name: str | None) -> int:
    """Match score of ``query`` against ``name``; both are folded first.

    - exact: "caudan" vs "Caudan"
    - prefix: "caud" vs "Caudan"
    - word prefix: every typed word starts a word of the name, in any order
      ("phoenix jum" vs "Jumbo Phoenix")
    - substring: "bassin" vs "Beau Bassin" (3 characters or more)
    """
    q_tokens = tokens(query)
    n_tokens = tokens(name)
    if not q_tokens or not n_tokens:
        return NONE
    q = " ".join(q_tokens)
    n = " ".join(n_tokens)
    if q == n:
        return EXACT
    if n.startswith(q):
        return PREFIX
    if _all_words_prefix(q_tokens, n_tokens):
        return WORD_PREFIX
    if len(q) >= 3 and q in n:
        return SUBSTRING
    return NONE


def _all_words_prefix(q_tokens: list[str], n_tokens: list[str]) -> bool:
    remaining = list(n_tokens)
    for q_word in q_tokens:
        for i, n_word in enumerate(remaining):
            if n_word.startswith(q_word):
                del remaining[i]
                break
        else:
            return False
    return True
