#!/bin/bash
# Builds the SuplaDroid app (APK) with all server programs inside.
#
# 1. termux-packages builds every program from source for the app's own path,
#    /data/data/pl.supladroid/files/usr (the Termux packages only work in com.termux).
#    The first run takes about two hours, later runs only rebuild what changed.
# 2. make-bootstrap.py packs the runtime part of it, plus the SUPLA Cloud, into
#    build/bootstrap/bootstrap-aarch64.zip.
# 3. Gradle builds android/ with that zip as an asset.
#
# Usage: scripts/build-apk.sh [gradle task...]   (default: clean assembleDebug)
# Result: android/app/build/outputs/apk/debug/app-debug.apk
set -euo pipefail

TERMUX_PACKAGES_COMMIT=b727714e2e552c47af4372556a2fd8c87e93a767
# PHP 8.5.14
PHP_COMMIT=7b184ebacdb7893700445b02282832e0522eb7f6
APP_PACKAGE=pl.supladroid
ROOT=$(cd "$(dirname "$0")/.." && pwd)
WORK=${WORK:-$ROOT/build}
TP=$WORK/termux-packages-app
BUILDER_IMAGE=ghcr.io/termux/package-builder
export CONTAINER_NAME=${CONTAINER_NAME:-supladroid-app-builder}

# A termux-packages tree of its own: the package name in it differs from the one
# scripts/build-packages.sh uses for the Termux version.
if [ ! -e "$TP" ]; then
	mkdir -p "$WORK"
	git clone --filter=blob:none https://github.com/termux/termux-packages.git "$TP"
fi
git -C "$TP" fetch --quiet origin "$TERMUX_PACKAGES_COMMIT" 2>/dev/null || true
git -C "$TP" checkout --quiet --force "$TERMUX_PACKAGES_COMMIT"
git -C "$TP" clean -fdq packages
# PHP security releases come faster than we move the whole tree: only its recipe from a newer commit.
git -C "$TP" fetch --quiet origin "$PHP_COMMIT" 2>/dev/null || true
rm -rf "$TP/packages/php"
git -C "$TP" checkout --quiet "$PHP_COMMIT" -- packages/php
sed -i "s|^TERMUX_APP__PACKAGE_NAME=\"com.termux\"|TERMUX_APP__PACKAGE_NAME=\"$APP_PACKAGE\"|" "$TP/scripts/properties.sh"
grep -q "^TERMUX_APP__PACKAGE_NAME=\"$APP_PACKAGE\"" "$TP/scripts/properties.sh" || {
	echo "could not set the package name in termux-packages" >&2; exit 1; }

for p in mariadb libpqxx supla-core supla-device-linux supladroid; do
	rm -rf "${TP:?}/packages/$p"
	cp -r "$ROOT/packages/$p" "$TP/packages/$p"
done
mkdir -p "$TP/packages/supladroid/files"
cp "$ROOT/bin/suplad" "$ROOT/etc/supladroid.cnf" "$TP/packages/supladroid/files/"
cp -r "$ROOT/panel" "$TP/packages/supladroid/files/"
sed -i "s|^TERMUX_PKG_VERSION=.*|TERMUX_PKG_VERSION=\"$(cat "$ROOT/VERSION")\"|" "$TP/packages/supladroid/build.sh"
# The Cloud uses gd only for small images. Without AVIF, HEIF and TIFF the app is
# spared a dozen codec libraries (libheif alone pulls in x265, aom, dav1d...).
sed -i -e 's|^TERMUX_PKG_DEPENDS="fontconfig, freetype, libavif, libheif, libiconv, libjpeg-turbo, libpng, libtiff, libwebp, zlib"|TERMUX_PKG_DEPENDS="fontconfig, freetype, libiconv, libjpeg-turbo, libpng, libwebp, zlib"|' \
	-e 's|^TERMUX_PKG_EXTRA_CONFIGURE_ARGS="--without-vpx --without-x"|TERMUX_PKG_EXTRA_CONFIGURE_ARGS="--without-vpx --without-x --without-avif --without-heif --without-tiff"|' \
	"$TP/packages/libgd/build.sh"
grep -q -- "--without-heif" "$TP/packages/libgd/build.sh" || { echo "libgd recipe changed, check the sed above" >&2; exit 1; }

cd "$TP"
# Without -I: nothing comes from the Termux repository, everything is built for our path.
./scripts/run-docker.sh ./build-package.sh -a aarch64 termux-exec supla-device-linux
# The supladroid package is small and its script changes without a version bump during work.
./scripts/run-docker.sh ./build-package.sh -a aarch64 supladroid
./scripts/run-docker.sh ./build-package.sh -a aarch64 -f supladroid

# The Cloud goes into the app too: the same version suplad would download, checked the same way.
eval "$(grep -E '^CLOUD_(VERSION|SHA1|URL)=' "$ROOT/bin/suplad")"
CLOUD_TAR=$WORK/cloud/supla-cloud-$CLOUD_VERSION.tar.gz
if [ ! -f "$CLOUD_TAR" ]; then
	mkdir -p "$WORK/cloud"
	curl -fL -o "$CLOUD_TAR.part" "$CLOUD_URL"
	mv "$CLOUD_TAR.part" "$CLOUD_TAR"
fi
echo "$CLOUD_SHA1  $CLOUD_TAR" | sha1sum -c --quiet

mkdir -p "$WORK/bootstrap"
python3 "$ROOT/scripts/make-bootstrap.py" --cloud "$CLOUD_TAR" "$TP/output" "/data/data/$APP_PACKAGE/files/usr" \
	"$WORK/bootstrap/bootstrap-aarch64.zip" supladroid termux-exec supla-device-linux

# From clean: incremental packaging keeps old copies of the 80 MB zip inside the APK.
TASKS=("$@")
[ ${#TASKS[@]} -gt 0 ] || TASKS=(clean assembleDebug)
# Gradle runs in the same builder image, which has Java and the Android SDK.
# As root, because the SDK sits in the builder user's home; files are handed back afterwards.
mkdir -p "$WORK/gradle-home"
docker run --rm -u 0 -e HOME=/root -v "$ROOT:/src" -v "$WORK/gradle-home:/gradle-home" "$BUILDER_IMAGE" \
	bash -c '
		export ANDROID_HOME=$(ls -d /home/builder/lib/android-sdk-* | head -n1)
		export GRADLE_USER_HOME=/gradle-home
		# Keep the debug signing key between builds, or phones refuse the update.
		export ANDROID_USER_HOME=/gradle-home/android
		cd /src/android
		rc=0; ./gradlew --no-daemon "$@" || rc=$?
		chown -R '"$(id -u):$(id -g)"' /src/android /gradle-home
		exit $rc' gradle "${TASKS[@]}"
ls -l "$ROOT/android/app/build/outputs/apk/"*/*.apk
