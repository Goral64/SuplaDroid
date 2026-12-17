#!/usr/bin/env python3
"""Builds the app's bootstrap zip from .deb packages made with termux-packages.

Takes only the runtime dependencies of the given packages (not everything that
was built), leaves out documentation and development files, and writes symlinks
to SYMLINKS.txt like the Termux bootstrap does.

With --cloud, the SUPLA Cloud release archive is unpacked into the place where
suplad keeps it, so the app does not have to download it.

usage: make-bootstrap.py [--cloud <supla-cloud.tar.gz>] <debs dir> <prefix> <out.zip> <package>...
"""
import os
import re
import shutil
import subprocess
import sys
import tarfile
import tempfile
import zipfile

SKIP_DIRS = ("include/", "share/man/", "share/doc/", "share/info/", "share/examples/",
             "share/bash-completion/", "share/zsh/", "share/fish/", "lib/pkgconfig/",
             "lib/cmake/", "share/aclocal/", "share/locale/", "var/lib/dpkg/", "etc/apt/")
SKIP_SUFFIX = (".a", ".la", ".h")
# Programs the server never runs. The big ones are PHP variants and MariaDB tools.
SKIP_FILES = {"bin/phpdbg", "bin/php-cgi", "bin/cstool", "bin/mariadb-client-test", "bin/mariadb-test",
              "bin/mariadb-slap", "bin/mariadb-import", "bin/mariadb-binlog", "bin/mariadb-show",
              "bin/mariadb-conv", "bin/mariadb-plugin", "bin/mariadb-waitpid", "bin/innochecksum",
              "bin/perror", "bin/resolve_stack_dump", "bin/myisampack", "bin/myisam_ftdump",
              "bin/myisamlog", "bin/aria_pack", "bin/aria_s3_copy", "bin/aria_ftdump", "bin/aria_dump_log",
              "bin/aria_read_log", "lib/mysql/plugin/ha_mroonga.so"}


def control(deb):
    out = subprocess.run(["dpkg-deb", "-f", deb], check=True, capture_output=True, text=True).stdout
    fields = {}
    key = None
    for line in out.splitlines():
        if line[:1] in (" ", "\t") and key:
            fields[key] += " " + line.strip()
        elif ":" in line:
            key, val = line.split(":", 1)
            fields[key] = val.strip()
    return fields


def deps(field):
    names = []
    for part in field.split(","):
        alt = part.split("|")[0].strip()
        if alt:
            names.append(re.split(r"[\s(]", alt)[0])
    return names


def main():
    args = sys.argv[1:]
    cloud = None
    if args[:1] == ["--cloud"]:
        cloud, args = args[1], args[2:]
    debs_dir, prefix, out_zip, *wanted = args
    debs = {}
    provides = {}
    for name in os.listdir(debs_dir):
        if not name.endswith(".deb"):
            continue
        path = os.path.join(debs_dir, name)
        c = control(path)
        # Old builds stay next to new ones; take the newest build of each package.
        old = debs.get(c["Package"])
        if old and os.path.getmtime(old[0]) >= os.path.getmtime(path):
            continue
        debs[c["Package"]] = (path, c)
        for p in deps(c.get("Provides", "")):
            provides.setdefault(p, c["Package"])

    chosen = []
    todo = list(wanted)
    while todo:
        name = todo.pop()
        name = name if name in debs else provides.get(name, name)
        if name in chosen:
            continue
        if name not in debs:
            sys.exit(f"missing package: {name}")
        chosen.append(name)
        c = debs[name][1]
        todo += deps(c.get("Depends", "")) + deps(c.get("Pre-Depends", ""))
    print(f"{len(chosen)} packages: {' '.join(sorted(chosen))}")

    with tempfile.TemporaryDirectory() as tmp:
        for name in chosen:
            subprocess.run(["dpkg-deb", "-x", debs[name][0], tmp], check=True)
            with tempfile.TemporaryDirectory() as ctl:
                subprocess.run(["dpkg-deb", "-e", debs[name][0], ctl], check=True)
                if os.path.exists(os.path.join(ctl, "postinst")):
                    print(f"note: {name} has a postinst script")
        root = os.path.join(tmp, prefix.lstrip("/"))
        if cloud:
            dest = os.path.join(root, "var/lib/supladroid/cloud")
            os.makedirs(dest)
            with tarfile.open(cloud) as t:
                t.extractall(dest, filter="data")
        links = []
        files = []
        for dirpath, dirnames, filenames in os.walk(root):
            for n in dirnames + filenames:
                full = os.path.join(dirpath, n)
                rel = os.path.relpath(full, root)
                in_cloud = rel.startswith("var/lib/supladroid/cloud/")
                if not in_cloud and ((rel + "/").startswith(SKIP_DIRS) or rel.endswith(SKIP_SUFFIX) or rel in SKIP_FILES):
                    continue
                if os.path.islink(full):
                    links.append(f"{os.readlink(full)}←./{rel}")
                elif os.path.isfile(full):
                    files.append(rel)
        size = 0
        with zipfile.ZipFile(out_zip, "w", zipfile.ZIP_DEFLATED, compresslevel=9) as z:
            for rel in sorted(files):
                z.write(os.path.join(root, rel), rel)
                size += os.path.getsize(os.path.join(root, rel))
            z.writestr("SYMLINKS.txt", "\n".join(links) + "\n")
        print(f"{len(files)} files ({size // 1048576} MB), {len(links)} links -> {out_zip} "
              f"({os.path.getsize(out_zip) // 1048576} MB)")


if __name__ == "__main__":
    main()
