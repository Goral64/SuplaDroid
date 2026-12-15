#!/bin/bash
# Publishes build/bootstrap/bootstrap-aarch64.zip (from scripts/build-apk.sh) as a GitHub
# pre-release, so CI can build the app without compiling the programs again.
# Run it after the programs change; then commit android/bootstrap.properties.
#
# A pre-release never becomes "latest", so install.sh keeps taking the Termux packages.
set -euo pipefail
ROOT=$(cd "$(dirname "$0")/.." && pwd)
ZIP=$ROOT/build/bootstrap/bootstrap-aarch64.zip
[ -f "$ZIP" ] || { echo "no $ZIP, run scripts/build-apk.sh first" >&2; exit 1; }

TAG=bootstrap-$(date +%Y%m%d-%H%M)
SHA=$(sha256sum "$ZIP" | cut -d' ' -f1)
gh release create "$TAG" "$ZIP" --prerelease --latest=false \
	--title "Programs for the app ($TAG)" \
	--notes "Server programs packed for the SuplaDroid app. Used only to build the APK, not for installing."
printf 'tag=%s\nsha256=%s\n' "$TAG" "$SHA" > "$ROOT/android/bootstrap.properties"
echo "published $TAG; commit android/bootstrap.properties"
