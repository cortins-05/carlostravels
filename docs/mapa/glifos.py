#!/usr/bin/env python3
"""Builds the map's glyph PBFs from the app's own fonts.

    pip install freetype-py==2.5.1
    python3 docs/mapa/glifos.py          # needs npm, only to fetch the Noto fallbacks

MapLibre Native asks for glyphs in blocks of 256 code points and leaves a whole tile without
names when one block fails, so all 256 blocks of the Basic Multilingual Plane are written, empty
ones included. CJK, kana and hangul are not here: both SDKs draw them with the system font.
"""

import hashlib
import io
import subprocess
import tarfile
import tempfile
from pathlib import Path

import freetype

ROOT = Path(__file__).resolve().parents[2]
FONTS = ROOT / "android/app/src/main/res/font"
OUT = ROOT / "docs/mapa/assets/mapa/glifos"

SIZE = 24  # pixels per em expected by MapLibre
BORDER = 3  # pixels around each bitmap
ASCENDER = 25  # one baseline for every font of a stack

# Stack name -> (bundled font, variation axes)
STACKS = {
    "Bricolage-ExtraBold": ("bricolage_grotesque.ttf", {"wght": 800, "opsz": 24, "wdth": 100}),
    "NunitoSans-Bold": ("nunito_sans.ttf", {"wght": 750, "opsz": 12, "wdth": 100, "YTLC": 500}),
    "Caveat-SemiBold": ("caveat.ttf", {"wght": 600}),
}

# What the bundled fonts lack comes from Noto Sans Bold, pinned by version and checksum.
FALLBACKS = [
    ("@expo-google-fonts/noto-sans", "0.4.2",
     "98cf14a19b8e67a0e76bfd4d5df98937b9734e6dde570bd750f2259042042548"),
    ("@expo-google-fonts/noto-sans-arabic", "0.4.3",
     "29e966f9d48a4ce7dd3c2c4c016f29cd888089538217303fb2c87de9e7f048ed"),
    ("@expo-google-fonts/noto-sans-armenian", "0.4.2",
     "2e25bf01929800ac7f61cb69750839a92555371f66d5d1fef515b2b2ad83b0fc"),
    ("@expo-google-fonts/noto-sans-devanagari", "0.4.2",
     "3686f5de394c1c9674366137d813eaf01320d9939982678fa82f80b422fe0d55"),
    ("@expo-google-fonts/noto-sans-georgian", "0.4.4",
     "54a1c7adab7769624174ae3c948d577af7dee96bb821d7dadcd976139c13156c"),
    ("@expo-google-fonts/noto-sans-hebrew", "0.4.1",
     "f82f8e852e3355521c511f2762a0130216d208d108bf4739aa977eb6a6d3012c"),
    ("@expo-google-fonts/noto-sans-thai", "0.4.2",
     "44282ae7c24587e7e50f083e5db3aafa8011ac2eac1159ef62be4fc516a66165"),
]

# Scripts taken from the fallbacks (the bundled font is used wherever it has the character).
SCRIPTS = [
    (0x0020, 0x036F), (0x0370, 0x052F), (0x0530, 0x058F), (0x0591, 0x05F4), (0x0600, 0x06FF),
    (0x0750, 0x077F), (0x0900, 0x097F), (0x0E00, 0x0E7F), (0x10A0, 0x10FF), (0x1C90, 0x1CBF),
    (0x1E00, 0x1FFF), (0x2000, 0x206F), (0x20A0, 0x20BF), (0x2116, 0x2122), (0x2190, 0x2193),
    (0x2212, 0x2212), (0x25B2, 0x25CF), (0xFB50, 0xFDFF), (0xFE70, 0xFEFF),
]


def varint(value):
    out = bytearray()
    while True:
        byte = value & 0x7F
        value >>= 7
        out.append(byte | (0x80 if value else 0))
        if not value:
            return bytes(out)


def number(field, value):
    return varint(field << 3) + varint(value)


def signed(field, value):
    return number(field, (value << 1) ^ (value >> 31))


def chunk(field, data):
    return varint(field << 3 | 2) + varint(len(data)) + data


def fetch_fallbacks(folder):
    faces = []
    for package, version, checksum in FALLBACKS:
        name = subprocess.run(
            ["npm", "pack", "--silent", f"{package}@{version}"],
            cwd=folder, check=True, capture_output=True, text=True,
        ).stdout.strip()
        data = (folder / name).read_bytes()
        if hashlib.sha256(data).hexdigest() != checksum:
            raise SystemExit(f"{package}@{version}: unexpected checksum")
        with tarfile.open(fileobj=io.BytesIO(data)) as archive:
            member = next(m for m in archive if m.name.endswith("_700Bold.ttf"))
            # Read in memory: nothing from the archive chooses a path on disk.
            faces.append(freetype.Face(io.BytesIO(archive.extractfile(member).read())))
    return faces


def set_axes(face, axes):
    info = face.get_variation_info()
    face.set_var_design_coords([axes.get(a.tag, a.default) for a in info.axes])


def glyph(face, code):
    """One glyph message: a signed distance field with the edge at 192, as fontnik writes it."""
    face.load_char(chr(code), freetype.FT_LOAD_NO_HINTING | freetype.FT_LOAD_NO_BITMAP)
    slot = face.glyph
    advance = (slot.advance.x + 32) >> 6
    width = height = left = top = 0
    bitmap = b""
    if slot.outline.n_points:
        # Anti-aliased first, then distances from that bitmap: variable fonts overlap contours.
        slot.render(freetype.FT_RENDER_MODE_NORMAL)
        width, height = slot.bitmap.width, slot.bitmap.rows
        left, top = slot.bitmap_left, slot.bitmap_top - ASCENDER
        slot.render(freetype.FT_RENDER_MODE_SDF)
        source = slot.bitmap
        spread = (source.width - width) // 2
        pixels = source.buffer
        out = bytearray()
        for y in range(height + 2 * BORDER):
            for x in range(width + 2 * BORDER):
                row, column = y - BORDER + spread, x - BORDER + spread
                raw = pixels[row * source.pitch + column]
                distance = (raw - 128) * spread / 128  # pixels, positive inside
                out.append(max(0, min(255, round(191.25 + distance * 31.875))))
        bitmap = bytes(out)
    message = number(1, code)
    if bitmap:
        message += chunk(2, bitmap)
    message += number(3, width) + number(4, height) + signed(5, left) + signed(6, top)
    return chunk(3, message + number(7, advance))


def main():
    with tempfile.TemporaryDirectory() as folder:
        fallbacks = fetch_fallbacks(Path(folder))
        wanted = [c for first, last in SCRIPTS for c in range(first, last + 1)]
        for stack, (file, axes) in STACKS.items():
            primary = freetype.Face(str(FONTS / file))
            set_axes(primary, axes)
            faces = [primary] + fallbacks
            for face in faces:
                face.set_pixel_sizes(0, SIZE)
            glyphs = {}
            for code in wanted:
                face = next((f for f in faces if f.get_char_index(code)), None)
                if face is not None:
                    glyphs.setdefault(code >> 8, []).append(glyph(face, code))
            target = OUT / stack
            target.mkdir(parents=True, exist_ok=True)
            for block in range(256):
                name = f"{block * 256}-{block * 256 + 255}"
                body = chunk(1, stack.encode()) + chunk(2, name.encode()) + b"".join(glyphs.get(block, []))
                (target / f"{name}.pbf").write_bytes(chunk(1, body))
            print(stack, sum(len(g) for g in glyphs.values()), "glyphs")


if __name__ == "__main__":
    main()
