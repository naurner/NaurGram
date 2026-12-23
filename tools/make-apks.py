#!/usr/bin/env python3
"""Build naurgram.apks from your own copy of Instagram.

    python make-apks.py instagram.apks naurgram-module.apk lspatch.jar

The first file can be .apks, .xapk or .apkm (a zip with split APKs) or a single
.apk. Every APK inside is patched with LSPatch, the module is embedded, and the
result is packed into naurgram.apks. Needs Python 3.8+ and Java 21+.
Do not share the result: it contains Instagram's code.
"""
import argparse
import io
import shutil
import struct
import subprocess
import sys
import tempfile
import zipfile
import zlib
from pathlib import Path

VERSION = "460.0.0.45.74 or 453.0.0.55.79"


ICONS_MARKER = struct.pack("<I", 1312904530)  # versionCode in icons/AndroidManifest.xml


def version_code(apk):
    """versionCode from a binary AndroidManifest.xml."""
    with zipfile.ZipFile(apk) as z:
        d = z.read("AndroidManifest.xml")
    u16, u32 = (lambda o: struct.unpack_from("<H", d, o)[0]), (lambda o: struct.unpack_from("<I", d, o)[0])
    ids, pos = [], 8
    while pos < len(d):
        kind, size = u16(pos), u32(pos + 4)
        if kind == 0x0180:  # attribute ids, in the order of the string pool
            ids = [u32(pos + 8 + 4 * i) for i in range((size - 8) // 4)]
        elif kind == 0x0102:  # the first element is <manifest>
            first, step, count = u16(pos + 24), u16(pos + 26), u16(pos + 28)
            for i in range(count):
                a = pos + 16 + first + step * i
                if u32(a + 4) < len(ids) and ids[u32(a + 4)] == 0x0101021B:
                    return u32(a + 16)
            break
        pos += size
    sys.exit("Cannot read the version code of Instagram")


def icon_split(module, code):
    """Naurgram's launcher icons: a split APK from the module with Instagram's version code."""
    with zipfile.ZipFile(module) as z:
        if "assets/icons.apk" not in z.namelist():
            return None  # a module older than 0.4.0
        apk = z.read("assets/icons.apk")
    with zipfile.ZipFile(io.BytesIO(apk)) as z:
        old = z.read("AndroidManifest.xml")
    new = old.replace(ICONS_MARKER, struct.pack("<I", code))
    crcs = [struct.pack("<I", zlib.crc32(x)) for x in (old, new)]
    # The archive is stored uncompressed, so both edits keep every offset.
    if old.count(ICONS_MARKER) != 1 or apk.count(old) != 1 or apk.count(crcs[0]) != 2:
        sys.exit("Unexpected icons.apk inside the module")
    return apk.replace(old, new).replace(crcs[0], crcs[1])


def main():
    p = argparse.ArgumentParser(description="Build naurgram.apks from your own copy of Instagram")
    p.add_argument("instagram", type=Path, help="Instagram %s: .apks, .xapk, .apkm or .apk" % VERSION)
    p.add_argument("module", type=Path, help="Naurgram module APK from Releases")
    p.add_argument("lspatch", type=Path, help="LSPatch command-line .jar")
    p.add_argument("-o", "--output", type=Path, default=Path("naurgram.apks"))
    p.add_argument("--java", default="java", help="path to java 21+")
    a = p.parse_args()
    for f in (a.instagram, a.module, a.lspatch):
        if not f.is_file():
            sys.exit("File not found: %s" % f)
    if not shutil.which(a.java):
        sys.exit("Java not found. Install JDK 21+ or pass --java")

    with tempfile.TemporaryDirectory() as tmp:
        src, out = Path(tmp, "in"), Path(tmp, "out")
        src.mkdir()
        out.mkdir()
        try:
            with zipfile.ZipFile(a.instagram) as z:
                names = z.namelist()
                if "AndroidManifest.xml" in names:
                    shutil.copy(a.instagram, src / "base.apk")
                else:
                    for n in names:
                        if n.lower().endswith(".apk"):
                            # Only the file name is used, so paths in the zip cannot escape src.
                            name = Path(n.replace("\\", "/")).name
                            # LSPatch tells splits from the main APK by the "split_" prefix,
                            # which .xapk files lack (config.arm64_v8a.apk).
                            if name.startswith("config."):
                                name = "split_" + name
                            (src / name).write_bytes(z.read(n))
        except zipfile.BadZipFile:
            sys.exit("%s is not a valid APK bundle" % a.instagram)
        apks = sorted(src.glob("*.apk"))
        if not apks:
            sys.exit("No APK files inside %s" % a.instagram)

        base = src / "base.apk"
        if not base.exists():
            base = max((f for f in apks if not f.name.startswith("split_")),
                       key=lambda f: f.stat().st_size, default=apks[0])
        icons = icon_split(a.module, version_code(base))
        if icons:
            (src / "split_naurgram.apk").write_bytes(icons)
            apks = sorted(src.glob("*.apk"))

        print("Patching %d APK file(s), this can take a few minutes..." % len(apks))
        r = subprocess.run([a.java, "-jar", str(a.lspatch.resolve()), "-f", "-l", "2",
                            "-m", str(a.module.resolve()), "-o", str(out)] + [str(f) for f in apks])
        done = sorted(out.glob("*.apk"))
        if r.returncode != 0 or len(done) != len(apks):
            sys.exit("LSPatch failed: %d of %d files patched" % (len(done), len(apks)))

        with zipfile.ZipFile(a.output, "w", zipfile.ZIP_STORED) as z:
            for f in done:
                z.write(f, f.name)
    print("Done: %s" % a.output.resolve())


if __name__ == "__main__":
    main()
