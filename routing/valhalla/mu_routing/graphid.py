"""Valhalla graph ids.

A graph id packs a hierarchy level (3 bits), a tile index (22 bits) and an
index inside the tile (21 bits) into one integer. trace_attributes returns
directed edges as this integer (`edge.id`).
"""
from __future__ import annotations

from typing import NamedTuple

LEVEL_BITS = 3
TILE_BITS = 22
ID_BITS = 21


class GraphId(NamedTuple):
    level: int
    tile: int
    index: int

    @classmethod
    def from_value(cls, value: int) -> "GraphId":
        value = int(value)
        return cls(
            value & ((1 << LEVEL_BITS) - 1),
            (value >> LEVEL_BITS) & ((1 << TILE_BITS) - 1),
            (value >> (LEVEL_BITS + TILE_BITS)) & ((1 << ID_BITS) - 1),
        )

    @property
    def value(self) -> int:
        return self.level | (self.tile << LEVEL_BITS) | (self.index << (LEVEL_BITS + TILE_BITS))

    @property
    def tile_value(self) -> int:
        """Id of the tile itself (index 0), as used in traffic tile headers."""
        return self.level | (self.tile << LEVEL_BITS)
