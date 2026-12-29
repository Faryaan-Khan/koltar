"""Tests for fonts/glyphs.py: font names, PBF decoding, the sample text check and the pack.

Fonts and glyph PBFs are written by hand here, so the tests need neither font files nor the
glyph builder.

    python3 -m unittest discover -s tiles/tests
"""
import contextlib
import hashlib
import io
import json
import os
import shutil
import struct
import sys
import tempfile
import unittest
import zipfile

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, os.path.join(HERE, "..", "fonts"))

import glyphs  # noqa: E402

FRENCH = "éèçôÎœ€Rivière du Rempart"


# ---- hand-made inputs --------------------------------------------------------------------------

def varint(n):
    out = bytearray()
    while True:
        b = n & 0x7F
        n >>= 7
        out.append(b | (0x80 if n else 0))
        if not n:
            return bytes(out)


def field(number, value):
    if isinstance(value, int):
        return varint(number << 3) + varint(value)
    return varint(number << 3 | 2) + varint(len(value)) + value


def zigzag(n):
    return (n << 1) ^ (n >> 31)


def glyph_pbf(name, start, codepoints, bad_bitmap=None):
    """A glyphs.proto message with one stack and a small glyph per code point."""
    out = b""
    for cp in codepoints:
        w, h = 4, 5
        size = (w + 6) * (h + 6) if cp != bad_bitmap else 7
        out += field(3, field(1, cp) + field(2, bytes(size)) + field(3, w) + field(4, h)
                     + field(5, zigzag(0)) + field(6, zigzag(-3)) + field(7, w + 1))
    stack = field(1, name.encode()) + field(2, f"{start}-{start + 255}".encode()) + out
    return field(1, stack)


def write_raw(root, stacks, text=glyphs.SAMPLE_TEXT, ranges=range(0, 65536, 256)):
    """A builder output folder: every range of every stack, holding the text's code points."""
    cps = {ord(c) for c in text}
    for name in stacks:
        os.makedirs(os.path.join(root, name))
        for start in ranges:
            inside = sorted(cp for cp in cps if start <= cp <= start + 255)
            with open(os.path.join(root, name, f"{start}-{start + 255}.pbf"), "wb") as f:
                f.write(glyph_pbf(name, start, inside))


def name_record(platform, encoding, language, name_id, text):
    raw = text.encode("utf-16-be" if platform in (0, 3) else "mac_roman")
    return (platform, encoding, language, name_id, raw)


def sfnt(records, tag=b"\x00\x01\x00\x00", extra_tables=()):
    """A font file with a name table (and empty extra tables): enough for the name reader."""
    strings = b""
    recs = b""
    for platform, encoding, language, name_id, raw in records:
        recs += struct.pack(">HHHHHH", platform, encoding, language, name_id, len(raw), len(strings))
        strings += raw
    name_table = struct.pack(">HHH", 0, len(records), 6 + len(recs)) + recs + strings
    tables = [(b"name", name_table)] + [(t, b"\x00" * 4) for t in extra_tables]
    header = tag + struct.pack(">HHHH", len(tables), 0, 0, 0)
    offset = 12 + 16 * len(tables)
    directory, body = b"", b""
    for t, data in tables:
        directory += struct.pack(">4sIII", t, 0, offset + len(body), len(data))
        body += data
    return header + directory + body


def font(family, style, typographic=None, **kw):
    records = [name_record(3, 1, 0x409, 1, family), name_record(3, 1, 0x409, 2, style),
               name_record(1, 0, 0, 1, "Mac " + family)]
    if typographic:
        records += [name_record(3, 1, 0x409, 16, typographic[0]), name_record(3, 1, 0x409, 17, typographic[1])]
    return sfnt(records, **kw)


def quiet():
    return contextlib.redirect_stdout(io.StringIO())


# ---- tests --------------------------------------------------------------------------------------

class FontNameTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.dir = self.tmp.name

    def tearDown(self):
        self.tmp.cleanup()

    def write(self, name, data):
        path = os.path.join(self.dir, name)
        with open(path, "wb") as f:
            f.write(data)
        return path

    def test_windows_names(self):
        info = glyphs.read_font(self.write("a.ttf", font("Atkinson Hyperlegible Next", "Regular")))
        self.assertEqual(glyphs.stack_name(info), "Atkinson Hyperlegible Next Regular")
        self.assertFalse(info["variable"])

    def test_typographic_names_win(self):
        # A Medium weight reports family "X Medium" / style "Regular" in IDs 1-2 and the real
        # family and style in IDs 16-17.
        data = font("Atkinson Hyperlegible Next Medium", "Regular",
                    typographic=("Atkinson Hyperlegible Next", "Medium"), tag=b"OTTO")
        info = glyphs.read_font(self.write("m.otf", data))
        self.assertEqual(glyphs.stack_name(info), "Atkinson Hyperlegible Next Medium")

    def test_variable_font_flagged(self):
        info = glyphs.read_font(self.write("v.ttf", font("Fam", "Regular", extra_tables=(b"fvar",))))
        self.assertTrue(info["variable"])

    def test_not_a_font(self):
        with self.assertRaises(glyphs.Problem):
            glyphs.read_font(self.write("x.ttf", b"<html>not a font</html>"))
        with self.assertRaises(glyphs.Problem):
            glyphs.read_font(self.write("c.ttc", b"ttcf" + bytes(20)))

    def test_stage_names_files_and_filters_styles(self):
        src = os.path.join(self.dir, "src")
        os.makedirs(src)
        for file, style in (("A-Regular.ttf", "Regular"), ("A-Bold.ttf", "Bold"),
                            ("A-Italic.ttf", "Italic"), ("A-Light.ttf", "Light")):
            with open(os.path.join(src, file), "wb") as f:
                f.write(font("Atkinson Hyperlegible Next", style))
        with open(os.path.join(src, "A-VF.ttf"), "wb") as f:
            f.write(font("Atkinson Hyperlegible Next", "Thin", extra_tables=(b"fvar",)))
        with open(os.path.join(src, "OFL.txt"), "w") as f:
            f.write("licence")
        stage = os.path.join(self.dir, "stage")
        with quiet():
            stacks = glyphs.stage(src, stage, "Regular,Bold,Italic")
        self.assertEqual(stacks, ["Atkinson Hyperlegible Next Bold", "Atkinson Hyperlegible Next Italic",
                                  "Atkinson Hyperlegible Next Regular"])
        self.assertEqual(sorted(os.listdir(stage)), [s + ".ttf" for s in stacks])

    def test_stage_rejects_odd_names_and_duplicates(self):
        src = os.path.join(self.dir, "src")
        os.makedirs(src)
        with open(os.path.join(src, "a.ttf"), "wb") as f:
            f.write(font("../../etc", "Regular"))
        with quiet(), self.assertRaises(glyphs.Problem):
            glyphs.stage(src, os.path.join(self.dir, "s1"), "all")
        os.remove(os.path.join(src, "a.ttf"))
        for n in ("a.ttf", "b.otf"):
            with open(os.path.join(src, n), "wb") as f:
                f.write(font("Fam", "Regular"))
        with quiet(), self.assertRaisesRegex(glyphs.Problem, "same stack name"):
            glyphs.stage(src, os.path.join(self.dir, "s2"), "all")


class DecodeAndCheckTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.dir = self.tmp.name

    def tearDown(self):
        self.tmp.cleanup()

    def test_decode(self):
        stacks = glyphs.decode_glyphs(glyph_pbf("Fam Regular", 0, [ord("é"), ord("A")]))
        self.assertEqual(stacks[0]["name"], "Fam Regular")
        self.assertEqual(stacks[0]["range"], "0-255")
        self.assertEqual([g["id"] for g in stacks[0]["glyphs"]], [233, 65])
        self.assertEqual(stacks[0]["glyphs"][0]["bitmap"], 10 * 11)

    def test_truncated(self):
        with self.assertRaises(glyphs.Problem):
            glyphs.decode_glyphs(glyph_pbf("F", 0, [65])[:-3])

    def test_french_sample_passes(self):
        write_raw(self.dir, ["Fam Regular"], text=FRENCH, ranges=[glyphs.parse_range(r)[0] for r in glyphs.DEFAULT_RANGES])
        report = glyphs.check(self.dir, FRENCH)
        self.assertEqual(report["Fam Regular"]["0-255"], len({c for c in FRENCH if ord(c) < 256}))
        self.assertEqual(report["Fam Regular"]["256-511"], 1)  # œ
        self.assertEqual(report["Fam Regular"]["8192-8447"], 1)  # €

    def test_missing_glyph_named(self):
        write_raw(self.dir, ["Fam Regular"], text="Riviere du Rempart", ranges=[0])
        with self.assertRaisesRegex(glyphs.Problem, r"'è' U\+00E8"):
            glyphs.check(self.dir, "Rivière du Rempart")

    def test_bad_bitmap_size(self):
        os.makedirs(os.path.join(self.dir, "F"))
        with open(os.path.join(self.dir, "F", "0-255.pbf"), "wb") as f:
            f.write(glyph_pbf("F", 0, [65, 66], bad_bitmap=66))
        with self.assertRaisesRegex(glyphs.Problem, "glyph 66 bitmap"):
            glyphs.check(self.dir, "AB")

    def test_ranges(self):
        self.assertEqual(glyphs.parse_range("8192-8447"), (8192, 8447))
        for bad in ("0-256", "1-256", "65536-65791", "a-b", "../0-255"):
            with self.assertRaises(glyphs.Problem):
                glyphs.parse_range(bad)
        self.assertEqual(glyphs.range_of(ord("€")), "8192-8447")
        self.assertEqual(glyphs.range_of(ord("œ")), "256-511")


class PackTest(unittest.TestCase):
    STACKS = ["Atkinson Hyperlegible Next Bold", "Atkinson Hyperlegible Next Italic",
              "Atkinson Hyperlegible Next Regular"]

    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.raw = os.path.join(self.tmp.name, "raw")
        self.out = os.path.join(self.tmp.name, "out")
        self.lic = os.path.join(self.tmp.name, "OFL.txt")
        with open(self.lic, "w") as f:
            f.write("SIL Open Font License 1.1\n")
        write_raw(self.raw, self.STACKS)

    def tearDown(self):
        self.tmp.cleanup()

    def pack(self, **kw):
        args = dict(version="2027.01.0", licenses=[self.lic], ranges=list(glyphs.DEFAULT_RANGES),
                    require=glyphs.STACKS_FILE, builder="build_pbf_glyphs 1.5.1")
        args.update(kw)
        return glyphs.pack(self.raw, self.out, **args)

    def test_pack(self):
        result = self.pack()
        self.assertEqual(result["stacks"], self.STACKS)
        zip_path = os.path.join(self.out, "koltar-glyphs-2027.01.0.zip")
        with open(zip_path, "rb") as f:
            digest = hashlib.sha256(f.read()).hexdigest()
        with open(zip_path + ".sha256") as f:
            self.assertEqual(f.read(), f"{digest}  koltar-glyphs-2027.01.0.zip\n")
        with zipfile.ZipFile(zip_path) as zf:
            names = zf.namelist()
            manifest = json.loads(zf.read("glyphs.json"))
        self.assertIn("LICENSES/OFL.txt", names)
        self.assertIn("fonts/Atkinson Hyperlegible Next Regular/8192-8447.pbf", names)
        self.assertEqual(len([n for n in names if n.endswith(".pbf")]), 3 * len(glyphs.DEFAULT_RANGES))
        self.assertEqual(manifest["ranges"], list(glyphs.DEFAULT_RANGES))
        # only the chosen ranges are kept for the gateway
        self.assertEqual(sorted(os.listdir(os.path.join(self.out, "fonts", self.STACKS[0]))),
                         sorted(f"{r}.pbf" for r in glyphs.DEFAULT_RANGES))

    def test_same_glyphs_same_zip(self):
        first = self.pack()["sha256"]
        self.assertEqual(self.pack()["sha256"], first)

    def test_styles_stacks_required(self):
        shutil.rmtree(os.path.join(self.raw, "Atkinson Hyperlegible Next Italic"))
        with self.assertRaisesRegex(glyphs.Problem, "Atkinson Hyperlegible Next Italic"):
            self.pack()

    def test_licence_and_version_checked(self):
        with self.assertRaisesRegex(glyphs.Problem, "licence"):
            self.pack(licenses=[])
        with self.assertRaisesRegex(glyphs.Problem, "bad version"):
            self.pack(version="../x")

    def test_fontstacks_file_matches_family(self):
        with open(glyphs.STACKS_FILE, encoding="utf-8") as f:
            spec = json.load(f)
        for stack in spec["stacks"].values():
            self.assertTrue(stack.startswith(spec["family"] + " "))
            self.assertRegex(stack, glyphs.STACK_NAME)


if __name__ == "__main__":
    unittest.main()
