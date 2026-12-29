"""Place search for Mauritius and Rodrigues.

Merges Photon results with the project's own list of everyday place names
and returns Photon-style GeoJSON as described in docs/api.md (sections 2 and 3).
"""

from .islands import ISLANDS, island_for
from .local_names import LocalIndex, LocalPlace
from .normalize import fold, normalize
from .photon import PhotonClient, PhotonUnavailable
from .service import BadRequest, SearchParams, SearchService, parse_search_params

__all__ = [
    "ISLANDS",
    "BadRequest",
    "LocalIndex",
    "LocalPlace",
    "PhotonClient",
    "PhotonUnavailable",
    "SearchParams",
    "SearchService",
    "fold",
    "island_for",
    "normalize",
    "parse_search_params",
]
