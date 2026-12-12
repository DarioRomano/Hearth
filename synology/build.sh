#!/bin/sh
# Builds the Synology package: dist/hearth-<version>.spk
# Needs Node.js, Go and Python 3 (for the icons, with Pillow). Run from anywhere.
#   VERSION=1.0.0 BUILD=1 synology/build.sh
set -eu
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
VERSION="${VERSION:-1.0.0}"
BUILD="${BUILD:-1}"
PKGVER="$VERSION-$(printf '%04d' "$BUILD")"
OUT="$ROOT/dist"
WORK="$(mktemp -d)"
trap 'rm -rf "$WORK"' EXIT

echo "Building the web app"
(cd "$ROOT/web" && npm ci --no-audit --no-fund >/dev/null && npm run build >/dev/null)
find "$ROOT/server/webdist" -mindepth 1 ! -name .keep -delete
cp -r "$ROOT/web/dist/." "$ROOT/server/webdist/"

echo "Building the server for x86-64, ARM64 and ARMv7"
mkdir -p "$WORK/package/bin"
for target in amd64:amd64: arm64:arm64: armv7:arm:7; do
    name="${target%%:*}"; rest="${target#*:}"; goarch="${rest%%:*}"; goarm="${rest#*:}"
    (cd "$ROOT/server" && CGO_ENABLED=0 GOOS=linux GOARCH="$goarch" GOARM="$goarm" \
        go build -trimpath -ldflags="-s -w -X hearth/hearth.Version=$PKGVER" -o "$WORK/package/bin/hearth-$name" .)
done
cp "$ROOT/synology/hearth.sc" "$WORK/package/"

echo "Assembling the package"
SPK="$WORK/spk"
mkdir -p "$SPK" "$WORK/package/ui"
python3 "$ROOT/synology/icons.py" "$SPK" "$WORK/package/ui/images"
cp "$ROOT/synology/ui/config" "$WORK/package/ui/"   # the DSM desktop shortcut
(cd "$WORK/package" && tar czf "$SPK/package.tgz" .)
cp -r "$ROOT/synology/scripts" "$ROOT/synology/conf" "$ROOT/synology/WIZARD_UIFILES" "$SPK/"
CHECKSUM="$(md5sum "$SPK/package.tgz" | cut -d' ' -f1)"
sed -e "s/@VERSION@/$PKGVER/" -e "s/@CHECKSUM@/$CHECKSUM/" "$ROOT/synology/INFO.in" > "$SPK/INFO"

mkdir -p "$OUT"
cp "$SPK/PACKAGE_ICON_256.PNG" "$OUT/hearth-icon.png"   # for Package Center (a release asset)
(cd "$SPK" && tar cf "$OUT/hearth-$PKGVER.spk" INFO package.tgz scripts conf WIZARD_UIFILES PACKAGE_ICON.PNG PACKAGE_ICON_256.PNG)
echo "Built $OUT/hearth-$PKGVER.spk ($(du -h "$OUT/hearth-$PKGVER.spk" | cut -f1))"
