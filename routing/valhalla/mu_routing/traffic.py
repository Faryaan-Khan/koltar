"""Read and write Valhalla's live traffic file (traffic.tar).

`valhalla_build_extract --with-traffic` writes one tar entry per routing tile,
named like the tile (`2/000/791/360.gph`), after a first `index.bin` entry.
Each entry is a 32-byte header followed by one 64-bit slot per directed edge,
in the same order as the edges in the routing tile:

    header  <2Q4I  tile_id, last_update, directed_edge_count,
                   traffic_tile_version (3), spare, spare
    slot    <Q     bitfields, from bit 0:
                     overall_encoded_speed 7, encoded_speed1 7, encoded_speed2 7,
                     encoded_speed3 7, breakpoint1 8, breakpoint2 8,
                     congestion1 6, congestion2 6, congestion3 6,
                     has_incidents 1, spare 1

Speeds are stored in 2 km/h steps; 127 means unknown. Valhalla only uses a slot
when breakpoint1 != 0 and the overall speed is not 127, and it ignores a speed
of 0. A congestion value of 63 marks the part of the edge as closed, so this
module never writes it (closures go through exclude_polygons instead).

valhalla_service memory-maps the file, so writes made here go live without a
restart. Each slot is 8-byte aligned and written as one 8-byte value.
"""
from __future__ import annotations

import mmap
import struct
import tarfile
import time
from dataclasses import dataclass
from pathlib import Path
from typing import Iterable, Mapping

from .graphid import GraphId

HEADER = struct.Struct("<2Q4I")
SLOT = struct.Struct("<Q")
TRAFFIC_TILE_VERSION = 3

UNKNOWN_SPEED_RAW = 127
MAX_SPEED_KPH = (UNKNOWN_SPEED_RAW - 1) * 2  # 252
MAX_CONGESTION_WRITTEN = 62  # 63 would close the edge

_FIELDS = (
    ("overall_encoded_speed", 0, 7),
    ("encoded_speed1", 7, 7),
    ("encoded_speed2", 14, 7),
    ("encoded_speed3", 21, 7),
    ("breakpoint1", 28, 8),
    ("breakpoint2", 36, 8),
    ("congestion1", 44, 6),
    ("congestion2", 50, 6),
    ("congestion3", 56, 6),
    ("has_incidents", 62, 1),
    ("spare", 63, 1),
)


def pack_slot(**fields: int) -> int:
    value = 0
    for name, shift, bits in _FIELDS:
        v = int(fields.get(name, 0))
        if not 0 <= v < (1 << bits):
            raise ValueError(f"{name}={v} does not fit in {bits} bits")
        value |= v << shift
    return value


def unpack_slot(value: int) -> dict[str, int]:
    return {name: (value >> shift) & ((1 << bits) - 1) for name, shift, bits in _FIELDS}


def congestion_for(speed_kph: float, free_flow_kph: float | None) -> int:
    """Congestion level 1 (free flowing) to 62 (crawling); 0 when unknown."""
    if not free_flow_kph or free_flow_kph <= 0:
        return 0
    ratio = max(0.0, min(1.0, 1.0 - speed_kph / free_flow_kph))
    return 1 + round(ratio * (MAX_CONGESTION_WRITTEN - 1))


def encode_speed(speed_kph: float, congestion: int = 0) -> int:
    """Slot value for one speed over the whole edge."""
    raw = max(1, min(UNKNOWN_SPEED_RAW - 1, round(speed_kph / 2)))
    congestion = max(0, min(MAX_CONGESTION_WRITTEN, int(congestion)))
    return pack_slot(
        overall_encoded_speed=raw,
        encoded_speed1=raw,
        encoded_speed2=raw,
        encoded_speed3=raw,
        breakpoint1=255,
        breakpoint2=255,
        congestion1=congestion,
        congestion2=congestion,
        congestion3=congestion,
    )


def decode_speed(value: int) -> float | None:
    """Speed in km/h that Valhalla would use from this slot, or None."""
    f = unpack_slot(value)
    if f["breakpoint1"] == 0 or f["overall_encoded_speed"] == UNKNOWN_SPEED_RAW:
        return None
    if f["overall_encoded_speed"] == 0:
        return None
    return f["overall_encoded_speed"] * 2.0


def tile_value_from_name(name: str) -> int:
    """`2/000/791/360.gph` -> numeric tile id with level (as in the traffic header)."""
    parts = name[: -len(".gph")].split("/")
    level = int(parts[0])
    index = int("".join(parts[1:]))
    return level | (index << 3)


@dataclass(frozen=True)
class TileSlots:
    name: str
    header_offset: int
    edge_count: int

    @property
    def first_slot(self) -> int:
        return self.header_offset + HEADER.size


class TrafficFile:
    """A traffic.tar opened for in-place reads and writes."""

    def __init__(self, path: str | Path):
        self.path = Path(path)
        self.tiles: dict[int, TileSlots] = {}
        with tarfile.open(self.path, "r:") as tar:
            for member in tar:
                if not member.name.endswith(".gph"):
                    continue
                tile_value = tile_value_from_name(member.name)
                self.tiles[tile_value] = TileSlots(member.name, member.offset_data, 0)
        self._fh = open(self.path, "r+b")
        self._mm = mmap.mmap(self._fh.fileno(), 0, access=mmap.ACCESS_WRITE)
        for tile_value, slots in list(self.tiles.items()):
            tile_id, _, count, version, _, _ = HEADER.unpack_from(self._mm, slots.header_offset)
            if tile_id != tile_value:
                raise ValueError(f"{slots.name}: header tile id {tile_id} != {tile_value}")
            if version != TRAFFIC_TILE_VERSION:
                raise ValueError(f"{slots.name}: traffic tile version {version}")
            self.tiles[tile_value] = TileSlots(slots.name, slots.header_offset, count)

    # -- context manager -------------------------------------------------
    def close(self) -> None:
        if self._mm is not None:
            self._mm.flush()
            self._mm.close()
            self._fh.close()
            self._mm = None

    def __enter__(self) -> "TrafficFile":
        return self

    def __exit__(self, *exc) -> None:
        self.close()

    # -- slots -----------------------------------------------------------
    @property
    def edge_count(self) -> int:
        return sum(t.edge_count for t in self.tiles.values())

    def slot_offset(self, edge: int | GraphId) -> int:
        gid = edge if isinstance(edge, GraphId) else GraphId.from_value(edge)
        tile = self.tiles.get(gid.tile_value)
        if tile is None or gid.index >= tile.edge_count:
            raise KeyError(f"edge {gid} is not in {self.path.name}")
        return tile.first_slot + gid.index * SLOT.size

    def read(self, edge: int | GraphId) -> int:
        return SLOT.unpack_from(self._mm, self.slot_offset(edge))[0]

    def _write(self, offset: int, value: int) -> None:
        # one 8-byte, 8-byte aligned store
        self._mm[offset:offset + SLOT.size] = SLOT.pack(value)

    def set_speed(self, edge: int | GraphId, speed_kph: float, congestion: int = 0) -> None:
        self._write(self.slot_offset(edge), encode_speed(speed_kph, congestion))

    def clear(self, edge: int | GraphId) -> None:
        self._write(self.slot_offset(edge), 0)

    def _touch(self, tile_values: Iterable[int], now: int) -> None:
        for tv in tile_values:
            off = self.tiles[tv].header_offset + 8  # last_update
            self._mm[off:off + 8] = struct.pack("<Q", now)

    def replace_all(
        self,
        speeds: Mapping[int, float],
        congestion: Mapping[int, int] | None = None,
        now: int | None = None,
    ) -> dict[str, int]:
        """Make the file hold exactly `speeds` (edge id -> km/h); every other slot is cleared.

        Only slots whose value changes are written. Returns counts of
        written, cleared and unknown (edge ids not in this file) slots.
        """
        now = int(time.time() if now is None else now)
        congestion = congestion or {}
        wanted: dict[int, int] = {}
        unknown = 0
        for edge, kph in speeds.items():
            try:
                wanted[self.slot_offset(edge)] = encode_speed(kph, congestion.get(edge, 0))
            except KeyError:
                unknown += 1
        written = cleared = 0
        touched: set[int] = set()
        for tv, tile in self.tiles.items():
            for i in range(tile.edge_count):
                off = tile.first_slot + i * SLOT.size
                new = wanted.get(off, 0)
                if SLOT.unpack_from(self._mm, off)[0] != new:
                    self._write(off, new)
                    touched.add(tv)
                    if new:
                        written += 1
                    else:
                        cleared += 1
        self._touch(touched, now)
        self._mm.flush()
        return {"written": written, "cleared": cleared, "unknown": unknown}

    def live_speeds(self) -> dict[int, float]:
        """All edges that currently carry a usable live speed."""
        out: dict[int, float] = {}
        for tile_value, tile in self.tiles.items():
            base = GraphId.from_value(tile_value)
            for i in range(tile.edge_count):
                value = SLOT.unpack_from(self._mm, tile.first_slot + i * SLOT.size)[0]
                kph = decode_speed(value)
                if kph is not None:
                    out[GraphId(base.level, base.tile, i).value] = kph
        return out
