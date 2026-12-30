import sys
from pathlib import Path

# mu_search lives next door in search/; make it importable when running unittest directly.
_SEARCH = str(Path(__file__).resolve().parents[2] / "search")
if _SEARCH not in sys.path:
    sys.path.insert(0, _SEARCH)
