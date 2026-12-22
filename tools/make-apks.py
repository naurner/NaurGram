#!/usr/bin/env python3
"""Build naurgram.apks from your own copy of Instagram.

    python make-apks.py instagram.apks naurgram-module.apk lspatch.jar

The first file can be .apks, .xapk or .apkm (a zip with split APKs) or a single
.apk. Every APK inside is patched with LSPatch, the module is embedded, and the
result is packed into naurgram.apks. Needs Python 3.8+ and Java 21+.
Do not share the result: it contains Instagram's code.
"""
import argparse
import shutil
import subprocess
import sys
import tempfile
import zipfile
from pathlib import Path

VERSION = "460.0.0.45.74 or 453.0.0.55.79"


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
