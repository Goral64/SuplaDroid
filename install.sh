#!/data/data/com.termux/files/usr/bin/bash
# SuplaDroid installer for Termux.
# curl -fsSL https://github.com/Goral64/SuplaDroid/releases/latest/download/install.sh | bash
# SPDX-License-Identifier: GPL-3.0-or-later
set -eu

REPO=${SUPLADROID_REPO:-Goral64/SuplaDroid}
BASE=${SUPLADROID_BASE:-https://github.com/$REPO/releases/latest/download}
PREFIX=${PREFIX:-/data/data/com.termux/files/usr}
TMP=$PREFIX/tmp/supladroid-install

die() { echo "error: $*" >&2; exit 1; }

case "$PREFIX" in */com.termux/*) ;; *) die "run this in Termux" ;; esac
[ "$(uname -m)" = "aarch64" ] || die "only 64-bit ARM phones (aarch64) are supported, this one is $(uname -m)"

# Do not touch a MariaDB that someone already uses for other things.
if [ -d "$PREFIX/var/lib/mysql" ] && [ ! -d "$PREFIX/var/lib/supladroid" ]; then
	other=$(find "$PREFIX/var/lib/mysql" -mindepth 1 -maxdepth 1 -type d -printf '%f ' | sed -E 's/\b(mysql|performance_schema|sys|test)\b//g; s/ +/ /g; s/^ //; s/ $//')
	[ -z "$other" ] || die "Termux already has MariaDB databases ($other). SuplaDroid installs its own MariaDB version and would change them. Use a clean Termux or move them away first."
fi

echo "== updating Termux packages"
export DEBIAN_FRONTEND=noninteractive
apt-get update
# Keep the user's own config files, above all the mirror chosen in sources.list.
apt-get -y -o Dpkg::Options::=--force-confdef -o Dpkg::Options::=--force-confold full-upgrade
# The upgrade can bring a new package source; without fresh lists apt sees no packages from it.
apt-get update

echo "== downloading SuplaDroid packages"
rm -rf "$TMP"; mkdir -p "$TMP"
for f in mariadb.deb libpqxx.deb supla-core.deb supladroid.deb SHA256SUMS; do
	curl -fsSL -o "$TMP/$f" "$BASE/$f" || die "download failed: $f"
done
(cd "$TMP" && sha256sum -c --quiet SHA256SUMS) || die "checksum mismatch"

echo "== installing"
if [ -d "$PREFIX/var/lib/mysql" ] && [ ! -d "$PREFIX/var/lib/supladroid" ]; then
	# MariaDB data from a newer version (Termux ships 13.x) cannot be opened by 11.8.
	mariadb-admin shutdown 2>/dev/null || true
	rm -rf "$PREFIX/var/lib/mysql"
fi
apt-get -y --allow-downgrades -o Dpkg::Options::=--force-confnew install \
	"$TMP/mariadb.deb" "$TMP/libpqxx.deb" "$TMP/supla-core.deb" "$TMP/supladroid.deb"
# Termux has a newer MariaDB that breaks the Cloud database migrations.
apt-mark hold mariadb >/dev/null
if [ ! -d "$PREFIX/var/lib/mysql/mysql" ]; then
	mariadb-install-db --datadir="$PREFIX/var/lib/mysql" >/dev/null
fi
rm -rf "$TMP"

echo
echo "== packages installed, now the first configuration"
suplad setup < /dev/tty
