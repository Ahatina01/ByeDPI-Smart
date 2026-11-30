#!/bin/sh
# Downloads pinned native dependencies of ByeDPI Smart.
#
# The vendored sources are fetched by exact commit SHA so that builds are
# reproducible. Run once before the first Gradle build (CI runs it
# automatically). No git required: plain HTTPS tarballs.
#
# Pins are also documented in docs/PROVENANCE.md.

set -e

BYEDPI_REPO="hufrea/byedpi"
BYEDPI_SHA="ba532298de7b28cfe854aea83d061369d13ca290"

HEV_REPO="heiher/hev-socks5-tunnel"
HEV_SHA="4d6c334dbfb68a79d1970c2744e62d09f71df12f"

CORE_REPO="heiher/hev-socks5-core"
CORE_SHA="4be2e62"

TASKS_REPO="heiher/hev-task-system"
TASKS_SHA="8d83bbb"

LWIP_REPO="heiher/lwip"
LWIP_SHA="07dbf16"

YAML_REPO="heiher/yaml"
YAML_SHA="efa3611"

APP_DIR="$(cd "$(dirname "$0")/.." && pwd)/app/src/main"
CPP_DIR="$APP_DIR/cpp/byedpi"
JNI_DIR="$APP_DIR/jni/hev-socks5-tunnel"

fetch() {
    repo="$1"
    sha="$2"
    dest="$3"
    if [ -d "$dest" ] && [ -f "$dest/.fetched-sha" ] && [ "$(cat "$dest/.fetched-sha")" = "$sha" ]; then
        echo "Skip $repo @ $sha (already fetched)"
        return 0
    fi
    echo "Fetching $repo @ $sha -> $dest"
    tmp="$(mktemp -d)"
    curl -fsSL "https://codeload.github.com/$repo/tar.gz/$sha" | tar -xz -C "$tmp"
    src_dir="$(ls "$tmp" | head -n 1)"
    rm -rf "$dest"
    mkdir -p "$(dirname "$dest")"
    mv "$tmp/$src_dir" "$dest"
    rm -rf "$tmp"
    echo "$sha" > "$dest/.fetched-sha"
}

fetch "$BYEDPI_REPO" "$BYEDPI_SHA" "$CPP_DIR"
fetch "$HEV_REPO" "$HEV_SHA" "$JNI_DIR"
fetch "$CORE_REPO" "$CORE_SHA" "$JNI_DIR/src/core"
fetch "$TASKS_REPO" "$TASKS_SHA" "$JNI_DIR/third-part/hev-task-system"
fetch "$LWIP_REPO" "$LWIP_SHA" "$JNI_DIR/third-part/lwip"
fetch "$YAML_REPO" "$YAML_SHA" "$JNI_DIR/third-part/yaml"

echo "Native dependencies are in place."
