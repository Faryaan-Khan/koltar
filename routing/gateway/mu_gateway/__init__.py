"""Routing server gateway for Mauritius and Rodrigues (docs/api.md)."""

from .app import Gateway, make_server
from .config import Settings

__all__ = ["Gateway", "Settings", "make_server"]
__version__ = "0.1.0"
