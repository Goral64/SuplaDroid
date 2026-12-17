#!/bin/bash
# Builds the SuplaDroid .deb packages for Termux (aarch64) with the termux-packages
# Docker builder. Result: dist/*.deb
#
# Usage: scripts/build-packages.sh [version]
set -euo pipefail

TERMUX_PACKAGES_COMMIT=b727714e2e552c47af4372556a2fd8c87e93a767
ROOT=$(cd "$(dirname "$0")/.." && pwd)
VERSION=${1:-$(cat "$ROOT/VERSION")}
WORK=${WORK:-$ROOT/build}
TP=$WORK/termux-packages
export CONTAINER_NAME=${CONTAINER_NAME:-supladroid-builder}

if [ ! -d "$TP/.git" ]; then
	mkdir -p "$WORK"
	git clone --filter=blob:none https://github.com/termux/termux-packages.git "$TP"
fi
git -C "$TP" fetch --quiet origin "$TERMUX_PACKAGES_COMMIT" || true
git -C "$TP" checkout --quiet --force "$TERMUX_PACKAGES_COMMIT"
git -C "$TP" clean -fdq packages

for p in mariadb libpqxx supla-core supladroid; do
	rm -rf "${TP:?}/packages/$p"
	cp -r "$ROOT/packages/$p" "$TP/packages/$p"
done
mkdir -p "$TP/packages/supladroid/files"
cp "$ROOT/bin/suplad" "$ROOT/etc/supladroid.cnf" "$TP/packages/supladroid/files/"
cp -r "$ROOT/panel" "$TP/packages/supladroid/files/"
sed -i "s|^TERMUX_PKG_VERSION=.*|TERMUX_PKG_VERSION=\"$VERSION\"|" "$TP/packages/supladroid/build.sh"

cd "$TP"
for p in mariadb supla-core; do
	./scripts/run-docker.sh ./build-package.sh -a aarch64 -I "$p"
done
# Always rebuild the small supladroid package, its scripts change without a version bump during work.
./scripts/run-docker.sh ./build-package.sh -a aarch64 -I -f supladroid

mkdir -p "$ROOT/dist"
rm -f "$ROOT"/dist/*.deb
# Fixed asset names, so install.sh can always take them from the latest release.
newest() { ls -t output/$1 | head -n1; }
cp "$(newest 'mariadb_*_aarch64.deb')" "$ROOT/dist/mariadb.deb"
cp "$(newest 'libpqxx_*_aarch64.deb')" "$ROOT/dist/libpqxx.deb"
cp "$(newest 'supla-core_*_aarch64.deb')" "$ROOT/dist/supla-core.deb"
cp "$(newest 'supladroid_*_all.deb')" "$ROOT/dist/supladroid.deb"
(cd "$ROOT/dist" && sha256sum ./*.deb > SHA256SUMS)
ls -l "$ROOT/dist"
