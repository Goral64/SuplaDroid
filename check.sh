#!/data/data/com.termux/files/usr/bin/bash
# Checks whether this phone can run SuplaDroid. Installs and changes nothing.
# curl -fsSL https://github.com/Goral64/SuplaDroid/releases/latest/download/check.sh | bash
# SPDX-License-Identifier: GPL-3.0-or-later

PREFIX=${PREFIX:-/data/data/com.termux/files/usr}
fails=0
warns=0

ok()   { printf '  OK    %s\n' "$*"; }
warn() { printf '  WARN  %s\n' "$*"; warns=$((warns + 1)); }
fail() { printf '  FAIL  %s\n' "$*"; fails=$((fails + 1)); }
prop() { getprop "$1" 2>/dev/null; }

echo "SuplaDroid phone check"
echo

model="$(prop ro.product.manufacturer) $(prop ro.product.model)"
android=$(prop ro.build.version.release)
sdk=$(prop ro.build.version.sdk)
echo "  Phone:   $model"
echo "  Android: $android (API $sdk)"
echo

case "$PREFIX" in
	*/com.termux/*) ok "running in Termux" ;;
	*) fail "this is not Termux"; echo; echo "Run this in Termux."; exit 1 ;;
esac

# Termux 0.119 renamed its variables; Play Store builds have a "googleplay." version.
release=${TERMUX_APK_RELEASE:-${TERMUX_APP__APK_RELEASE:-}}
case "$release:${TERMUX_VERSION:-}" in
	GOOGLE_PLAY_STORE:*|*:googleplay.*) fail "Termux is from the Play Store; install it from GitHub or F-Droid instead" ;;
	GITHUB:*|F_DROID:*) ok "Termux ${TERMUX_VERSION:-} from $release" ;;
	:?*) ok "Termux ${TERMUX_VERSION}" ;;
	*) warn "cannot tell where Termux comes from; it must be from GitHub or F-Droid" ;;
esac

if [ "${sdk:-0}" -ge 24 ]; then
	ok "Android $android"
else
	fail "Android $android is too old, 7 or newer is needed"
fi

# A 64-bit CPU is not enough: many phones run a 32-bit Android on it.
abis=$(prop ro.product.cpu.abilist)
case ",$abis," in
	*,arm64-v8a,*) ok "64-bit Android (arm64-v8a)" ;;
	*) fail "Android is not 64-bit ARM (has: ${abis:-unknown}); SuplaDroid needs arm64-v8a" ;;
esac
[ "$(uname -m)" = "aarch64" ] || fail "Termux runs as $(uname -m), not aarch64; install the arm64-v8a Termux"

ram_mb=$(awk '/^MemTotal:/ {print int($2 / 1024)}' /proc/meminfo)
avail_mb=$(awk '/^MemAvailable:/ {print int($2 / 1024)}' /proc/meminfo)
# Phones sold as "2 GB" report about 1.8 GB.
if [ "$ram_mb" -ge 2500 ]; then
	ok "RAM ${ram_mb} MB (free now ${avail_mb} MB)"
elif [ "$ram_mb" -ge 1700 ]; then
	warn "RAM ${ram_mb} MB is the minimum; close other apps, the server needs about 300 MB"
else
	fail "RAM ${ram_mb} MB is too little, at least 2 GB is needed"
fi

free_mb=$(df -Pk "$PREFIX" 2>/dev/null | awk 'NR==2 {print int($4 / 1024)}')
if [ -z "$free_mb" ]; then
	warn "cannot read free storage"
elif [ "$free_mb" -ge 2500 ]; then
	ok "free storage ${free_mb} MB"
elif [ "$free_mb" -ge 2000 ]; then
	warn "free storage ${free_mb} MB is just enough (about 1.6 GB is used)"
else
	fail "free storage ${free_mb} MB, at least 2 GB is needed"
fi

ip=$(ip -4 addr show wlan0 2>/dev/null | sed -n 's/.*inet \([0-9.]*\).*/\1/p' | head -n1)
# Newer Androids do not let apps ask for addresses (netlink); see which one a connection uses.
[ -n "$ip" ] || ip=$(curl -s -o /dev/null -m 5 -w '%{local_ip}' http://1.1.1.1/ 2>/dev/null)
case "$ip" in
	192.168.*|10.*|172.1[6-9].*|172.2[0-9].*|172.3[01].*) ok "Wi-Fi address $ip" ;;
	"") warn "no network address; connect to the same Wi-Fi as your SUPLA devices" ;;
	*) warn "address $ip does not look like a home network; use Wi-Fi, not mobile data" ;;
esac

# Android 12+ kills background child processes above a limit; SuplaDroid runs about 15.
if [ "${sdk:-0}" -ge 31 ]; then
	ppk=$(prop persist.sys.fflag.override.settings_enable_monitor_phantom_procs)
	if [ "$ppk" = "false" ]; then
		ok "Android child process limit is turned off"
	else
		warn "Android 12+ may stop the server in the background (child process limit); on Android 14+ turn on \"Disable child process restrictions\" in Developer options. Not tested yet, please report how it goes"
	fi
fi

maker=$(prop ro.product.manufacturer | tr '[:upper:]' '[:lower:]')
case "$maker" in
	xiaomi|redmi|poco|huawei|honor|oppo|realme|vivo|oneplus|meizu|asus|tecno|infinix)
		warn "$maker phones stop background apps aggressively; besides battery optimization allow Termux to autostart and lock it in recent apps (see dontkillmyapp.com)" ;;
esac

if [ -d "$PREFIX/var/lib/mysql" ] && [ ! -d "$PREFIX/var/lib/supladroid" ]; then
	warn "Termux already has a MariaDB data folder; the installer stops if it holds your own databases"
fi

echo
if [ "$fails" -gt 0 ]; then
	echo "Verdict: this phone will not run SuplaDroid."
elif [ "$warns" -gt 0 ]; then
	echo "Verdict: should work, but read the warnings above."
else
	echo "Verdict: this phone looks good for SuplaDroid."
fi
echo "Phone: $model, Android $android, ${ram_mb} MB RAM"
