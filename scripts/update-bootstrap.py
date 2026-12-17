#!/usr/bin/env python3
"""Puts the current suplad and supladroid.cnf from this repo into a ready bootstrap zip.

The programs in the bootstrap change rarely and take hours to build, suplad changes
often. This lets CI build the app from a published bootstrap and today's suplad.

Usage: update-bootstrap.py <bootstrap.zip> <version>
"""
import shutil
import sys
import time
import zipfile
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
PREFIX = "/data/data/pl.supladroid/files/usr"


def suplad(version):
    text = (ROOT / "bin/suplad").read_text()
    return text.replace("@SDR_VERSION@", version).replace("/data/data/com.termux/files/usr", PREFIX)


def main():
    path, version = Path(sys.argv[1]), sys.argv[2]
    new = {
        "bin/suplad": suplad(version).encode(),
        "etc/my.cnf.d/supladroid.cnf": (ROOT / "etc/supladroid.cnf").read_bytes(),
        "share/supladroid/panel/index.php": (ROOT / "panel/index.php").read_bytes(),
    }
    # Files that came after the bootstrap was built are added; anything else missing is a mistake.
    added = ("share/supladroid/panel/",)
    tmp = path.with_suffix(".tmp")
    with zipfile.ZipFile(path) as src, zipfile.ZipFile(tmp, "w", zipfile.ZIP_DEFLATED) as dst:
        for info in src.infolist():
            data = new.pop(info.filename, None)
            if data is not None:
                info.date_time = time.localtime()[:6]
            else:
                data = src.read(info)
            dst.writestr(info, data)
        for name in [n for n in new if n.startswith(added)]:
            info = zipfile.ZipInfo(name, time.localtime()[:6])
            info.external_attr = 0o644 << 16
            dst.writestr(info, new.pop(name), zipfile.ZIP_DEFLATED)
    if new:
        tmp.unlink()
        sys.exit(f"not in the bootstrap: {', '.join(new)}")
    shutil.move(tmp, path)


if __name__ == "__main__":
    main()
