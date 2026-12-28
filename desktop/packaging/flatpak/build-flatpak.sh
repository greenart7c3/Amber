#!/bin/bash
# Builds the Amber Desktop Flatpak bundle (and optional clean Flatpak tree for
# Orchard) from the jpackage app image (./gradlew :desktop:createDistributable).
#
# Usage:
#   desktop/packaging/flatpak/build-flatpak.sh <version> <out-dir> [--arch x86_64|aarch64] [--tree-out <dir>]
#
# Outputs:
#   <out-dir>/Amber-<version>-linux-<arch>.flatpak
#   <tree-out>/{files,export,metadata}   (when --tree-out is passed; excludes var/)
set -euo pipefail

if [ "$#" -lt 2 ]; then
  echo "Usage: $0 <version> <out-dir> [--arch x86_64|aarch64] [--tree-out <dir>]" >&2
  exit 1
fi

version="$1"
out="$2"
shift 2

arch="$(uname -m)"
tree_out=""
while [ "$#" -gt 0 ]; do
  case "$1" in
    --arch)
      [ "$#" -ge 2 ] || { echo "Missing value for --arch" >&2; exit 1; }
      arch="$2"
      shift 2
      ;;
    --tree-out)
      [ "$#" -ge 2 ] || { echo "Missing value for --tree-out" >&2; exit 1; }
      tree_out="$2"
      shift 2
      ;;
    *)
      echo "Unknown option: $1" >&2
      exit 1
      ;;
  esac
done

case "$arch" in
  x86_64 | amd64) arch="x86_64" ;;
  aarch64 | arm64) arch="aarch64" ;;
  *) echo "Unsupported architecture: $arch (expected x86_64 or aarch64)" >&2; exit 1 ;;
esac

app_id="com.greenart7c3.nostrsigner.desktop"
here=$(cd "$(dirname "$0")" && pwd)
desktop=$(cd "$here/../.." && pwd)
repo_root=$(cd "$desktop/.." && pwd)
image="$desktop/build/compose/binaries/main/app/Amber"
work="$desktop/build/flatpak"
stage="$work/stage"
build_dir="$work/build-dir"
ostree_repo="$work/repo"
state_dir="$work/state"

[ -x "$image/bin/Amber" ] || { echo "No app image at $image; run :desktop:createDistributable first" >&2; exit 1; }
for tool in flatpak flatpak-builder ostree eu-strip desktop-file-validate appstreamcli; do
  command -v "$tool" >/dev/null 2>&1 || { echo "Missing required tool: $tool" >&2; exit 1; }
done

mkdir -p "$out"
out=$(cd "$out" && pwd)
if [ -n "$tree_out" ]; then
  mkdir -p "$(dirname "$tree_out")"
  tree_out="$(cd "$(dirname "$tree_out")" && pwd)/$(basename "$tree_out")"
fi

rm -rf "$stage" "$build_dir" "$ostree_repo"
mkdir -p "$stage" "$ostree_repo" "$state_dir"

cp "$here/$app_id.yml" "$stage/$app_id.yml"
cp "$here/$app_id.desktop" "$stage/$app_id.desktop"
cp "$here/amber-flatpak-launcher.sh" "$stage/amber-flatpak-launcher.sh"
cp -a "$here/patches" "$stage/patches"
cp -a "$image" "$stage/amber-image"
cp "$repo_root/fastlane/metadata/android/en-US/images/icon.png" "$stage/icon-512.png"
cp "$desktop/icons/amber.svg" "$stage/amber.svg"

release_version="$version"
if ! [[ "$release_version" =~ ^[0-9]+(\.[0-9]+)*([-~][0-9A-Za-z.]+)?$ ]]; then
  release_version=$(sed -nE 's/^amberVersionName = "([^"]+)".*/\1/p' "$repo_root/gradle/libs.versions.toml" | head -1)
  release_version="${release_version:-0.0.0}"
fi
if [ -n "${SOURCE_DATE_EPOCH:-}" ]; then
  release_date="$(date -u -d "@$SOURCE_DATE_EPOCH" +%Y-%m-%d)"
else
  release_date="$(git -C "$repo_root" log -1 --format=%cs 2>/dev/null || date -u +%Y-%m-%d)"
fi
awk -v ver="$release_version" -v dt="$release_date" '
  /<release version=/ {
    sub(/version="[^"]*"/, "version=\"" ver "\"")
    sub(/date="[^"]*"/, "date=\"" dt "\"")
  }
  { print }
' "$here/$app_id.metainfo.xml" > "$stage/$app_id.metainfo.xml"

desktop-file-validate "$stage/$app_id.desktop"
appstreamcli validate --pedantic --no-net "$stage/$app_id.metainfo.xml"

flatpak-builder \
  --user \
  --force-clean \
  --disable-rofiles-fuse \
  --default-branch=stable \
  --arch="$arch" \
  --state-dir="$state_dir" \
  --repo="$ostree_repo" \
  "$build_dir" \
  "$stage/$app_id.yml"

bundle="$out/Amber-$version-linux-$arch.flatpak"
flatpak build-bundle \
  --arch="$arch" \
  --runtime-repo=https://dl.flathub.org/repo/flathub.flatpakrepo \
  "$ostree_repo" \
  "$bundle" \
  "$app_id" \
  stable

if [ -n "$tree_out" ]; then
  rm -rf "$tree_out"
  ostree --repo="$ostree_repo" checkout --user-mode -- "app/$app_id/$arch/stable" "$tree_out"
fi

ls -lh "$bundle"
