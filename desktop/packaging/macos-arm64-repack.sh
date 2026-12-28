#!/bin/bash
# Cross-packages macOS arm64 (Apple Silicon) Amber Desktop (.dmg) and Amber CLI
# (.tar.gz) bundles on a macOS x86_64 host from freshly built macOS x64 app
# images plus the matching official Temurin 21 macOS aarch64 JDK archive.
#
# Usage:
#   desktop/packaging/macos-arm64-repack.sh \
#     --x64-jdk <jdk-home> \
#     --arm64-jdk <jdk-home> \
#     --desktop-app <path/to/Amber.app> \
#     --cli-app <path/to/amber-cli.app> \
#     --skiko-jar <path/to/skiko-awt-runtime-all-*.jar> \
#     --arti-dylib <path/to/desktop/appResources/macos-arm64/libamber_arti.dylib> \
#     --version <X.Y.Z> \
#     --cli-version <fullVersion> \
#     --out <outDir>
set -euo pipefail

x64_jdk=""
arm64_jdk=""
desktop_app=""
cli_app=""
skiko_jar=""
arti_dylib=""
version=""
cli_version=""
out=""

while [ "$#" -gt 0 ]; do
  case "$1" in
    --x64-jdk) x64_jdk="$2"; shift 2 ;;
    --arm64-jdk) arm64_jdk="$2"; shift 2 ;;
    --desktop-app) desktop_app="$2"; shift 2 ;;
    --cli-app) cli_app="$2"; shift 2 ;;
    --skiko-jar) skiko_jar="$2"; shift 2 ;;
    --arti-dylib) arti_dylib="$2"; shift 2 ;;
    --version) version="$2"; shift 2 ;;
    --cli-version) cli_version="$2"; shift 2 ;;
    --out) out="$2"; shift 2 ;;
    *) echo "Unknown option: $1" >&2; exit 2 ;;
  esac
done

for req in x64_jdk arm64_jdk desktop_app cli_app skiko_jar arti_dylib version cli_version out; do
  if [ -z "${!req}" ]; then
    echo "Missing required option: --${req//_/-}" >&2
    exit 2
  fi
done

resolve_jdk_home() {
  local dir="$1"
  if [ -d "$dir/Contents/Home/jmods" ]; then
    (cd "$dir/Contents/Home" && pwd)
  elif [ -d "$dir/jmods" ]; then
    (cd "$dir" && pwd)
  else
    echo "Invalid JDK directory (missing jmods/): $dir" >&2
    exit 1
  fi
}

x64_jdk="$(resolve_jdk_home "$x64_jdk")"
arm64_jdk="$(resolve_jdk_home "$arm64_jdk")"

[ -x "$x64_jdk/bin/jlink" ] || { echo "Missing jlink in $x64_jdk" >&2; exit 1; }
[ -x "$x64_jdk/bin/jmod" ] || { echo "Missing jmod in $x64_jdk" >&2; exit 1; }
[ -f "$arm64_jdk/jmods/jdk.jpackage.jmod" ] || { echo "Missing jdk.jpackage.jmod in $arm64_jdk" >&2; exit 1; }
[ -f "$arm64_jdk/lib/libjli.dylib" ] || { echo "Missing libjli.dylib in $arm64_jdk" >&2; exit 1; }
[ -d "$desktop_app/Contents" ] || { echo "Invalid desktop app bundle: $desktop_app" >&2; exit 1; }
[ -d "$cli_app/Contents" ] || { echo "Invalid CLI app bundle: $cli_app" >&2; exit 1; }
[ -f "$skiko_jar" ] || { echo "Missing Skiko runtime jar: $skiko_jar" >&2; exit 1; }
[ -f "$arti_dylib" ] || { echo "Missing arm64 Arti dylib: $arti_dylib" >&2; exit 1; }

for tool in codesign file hdiutil lipo shasum tar unzip xattr; do
  command -v "$tool" >/dev/null 2>&1 || { echo "Missing required macOS tool: $tool" >&2; exit 1; }
done

mkdir -p "$out"
out="$(cd "$out" && pwd)"

work="$(mktemp -d "${TMPDIR:-/tmp}/amber-macos-arm64-repack.XXXXXX")"
cleanup() {
  rm -rf "$work"
}
trap cleanup EXIT

extract_modules_csv() {
  local release_file="$1"
  [ -f "$release_file" ] || { echo "Missing runtime release file: $release_file" >&2; exit 1; }
  local mods
  mods="$(sed -nE 's/^MODULES="([^"]+)"$/\1/p' "$release_file" | head -1 | tr ' ' ',')"
  [ -n "$mods" ] || { echo "Could not read MODULES from $release_file" >&2; exit 1; }
  printf '%s' "$mods"
}

assert_has_arm64() {
  local binary="$1"
  [ -f "$binary" ] || { echo "Expected Mach-O file missing: $binary" >&2; exit 1; }
  local archs
  archs="$(lipo -archs "$binary" 2>/dev/null || true)"
  case " $archs " in
    *" arm64 "*) ;;
    *)
      echo "Expected arm64 slice in $binary, got: ${archs:-<non-Mach-O>}" >&2
      exit 1
      ;;
  esac
}

audit_bundle_macho() {
  local bundle="$1"
  local bad=0
  local checked=0
  while IFS= read -r -d '' f; do
    if file -b "$f" | grep -q 'Mach-O'; then
      checked=$((checked + 1))
      local archs
      archs="$(lipo -archs "$f" 2>/dev/null || true)"
      case " $archs " in
        *" arm64 "*) ;;
        *)
          echo "Non-arm64 Mach-O found in $bundle: $f (archs: ${archs:-unknown})" >&2
          bad=1
          ;;
      esac
    fi
  done < <(find "$bundle" -type f -print0)
  if [ "$checked" -eq 0 ]; then
    echo "No Mach-O binaries found in $bundle" >&2
    exit 1
  fi
  if [ "$bad" -ne 0 ]; then
    exit 1
  fi
  echo "Verified $checked Mach-O files in $(basename "$bundle") carry arm64."
}

audit_jar_natives() {
  local app_dir="$1"
  local found_secp=false found_jna=false
  local jar listing
  for jar in "$app_dir"/*.jar; do
    [ -f "$jar" ] || continue
    listing="$(unzip -Z1 "$jar" 2>/dev/null || true)"
    if printf '%s\n' "$listing" | grep -qE 'libsecp256k1.*\.(dylib|jnilib)'; then
      found_secp=true
      if ! printf '%s\n' "$listing" | grep -qE '(aarch64|arm64).*libsecp256k1|darwin-aarch64.*libsecp256k1'; then
        local dylib_entry
        dylib_entry="$(printf '%s\n' "$listing" | grep -E 'libsecp256k1.*\.(dylib|jnilib)' | head -1)"
        unzip -p "$jar" "$dylib_entry" > "$work/check-secp.dylib"
        assert_has_arm64 "$work/check-secp.dylib"
      fi
    fi
    if printf '%s\n' "$listing" | grep -qE 'com/sun/jna/darwin-aarch64/libjnidispatch\.jnilib'; then
      found_jna=true
    fi
  done
  if [ "$found_secp" != true ]; then
    echo "Warning: no darwin secp256k1 native library found in $app_dir/*.jar" >&2
    exit 1
  fi
  if [ "$found_jna" != true ]; then
    echo "Missing darwin-aarch64 JNA native library in $app_dir/*.jar" >&2
    exit 1
  fi
}

rebuild_arm64_runtime() {
  local bundle="$1"
  local runtime_contents="$bundle/Contents/runtime/Contents"
  local runtime_home="$runtime_contents/Home"
  local modules_csv
  modules_csv="$(extract_modules_csv "$runtime_home/release")"
  local new_home="$work/runtime-home-$(basename "$bundle")"
  rm -rf "$new_home"
  "$x64_jdk/bin/jlink" \
    --module-path "$arm64_jdk/jmods" \
    --add-modules "$modules_csv" \
    --output "$new_home" \
    --strip-debug \
    --no-header-files \
    --no-man-pages
  rm -rf "$runtime_home" "$runtime_contents/_CodeSignature"
  mv "$new_home" "$runtime_home"
  mkdir -p "$runtime_contents/MacOS"
  cp -f "$arm64_jdk/lib/libjli.dylib" "$runtime_contents/MacOS/libjli.dylib"
  chmod 0755 "$runtime_contents/MacOS/libjli.dylib"
  assert_has_arm64 "$runtime_contents/MacOS/libjli.dylib"
  assert_has_arm64 "$runtime_home/lib/server/libjvm.dylib"
}

echo "Extracting arm64 jpackageapplauncher from $arm64_jdk/jmods/jdk.jpackage.jmod..."
mkdir -p "$work/jpackage-jmod"
"$x64_jdk/bin/jmod" extract --dir "$work/jpackage-jmod" "$arm64_jdk/jmods/jdk.jpackage.jmod"
arm64_launcher="$work/jpackage-jmod/classes/jdk/jpackage/internal/resources/jpackageapplauncher"
assert_has_arm64 "$arm64_launcher"
assert_has_arm64 "$arti_dylib"

# ---------------------------------------------------------------------------
# 1. Repackage Amber Desktop -> Amber-<version>-macos-arm64.dmg
# ---------------------------------------------------------------------------
desktop_stage="$work/desktop-dmg/Amber.app"
mkdir -p "$work/desktop-dmg"
cp -R "$desktop_app" "$desktop_stage"

rebuild_arm64_runtime "$desktop_stage"
cp -f "$arm64_launcher" "$desktop_stage/Contents/MacOS/Amber"
chmod 0755 "$desktop_stage/Contents/MacOS/Amber"

rm -f "$desktop_stage/Contents/app/libskiko-macos-x64.dylib" \
      "$desktop_stage/Contents/app/libskiko-macos-x64.dylib.sha256"
unzip -oqj "$skiko_jar" \
  "libskiko-macos-arm64.dylib" \
  "libskiko-macos-arm64.dylib.sha256" \
  -d "$desktop_stage/Contents/app"
assert_has_arm64 "$desktop_stage/Contents/app/libskiko-macos-arm64.dylib"
expected_skiko_sha="$(tr -d '[:space:]' < "$desktop_stage/Contents/app/libskiko-macos-arm64.dylib.sha256")"
actual_skiko_sha="$(shasum -a 256 "$desktop_stage/Contents/app/libskiko-macos-arm64.dylib" | awk '{print $1}')"
if [ "$expected_skiko_sha" != "$actual_skiko_sha" ]; then
  echo "Skiko arm64 SHA-256 mismatch: expected $expected_skiko_sha, got $actual_skiko_sha" >&2
  exit 1
fi

arti_replaced=0
while IFS= read -r -d '' target_arti; do
  cp -f "$arti_dylib" "$target_arti"
  chmod 0755 "$target_arti"
  arti_replaced=$((arti_replaced + 1))
done < <(find "$desktop_stage" -name 'libamber_arti.dylib' -print0)
if [ "$arti_replaced" -eq 0 ]; then
  echo "Did not find libamber_arti.dylib inside $desktop_stage to replace" >&2
  exit 1
fi

if grep -qE 'macos-x64|x86_64' "$desktop_stage/Contents/app/Amber.cfg"; then
  echo "Unexpected x64 reference in Amber.cfg" >&2
  exit 1
fi

find "$desktop_stage" -name '_CodeSignature' -type d -exec rm -rf {} +
audit_bundle_macho "$desktop_stage"
audit_jar_natives "$desktop_stage/Contents/app"

xattr -cr "$desktop_stage"
codesign --force --deep --sign - "$desktop_stage"
codesign --verify --deep --strict --verbose=2 "$desktop_stage"

ln -s /Applications "$work/desktop-dmg/Applications"
dmg_out="$out/Amber-${version}-macos-arm64.dmg"
rm -f "$dmg_out"
hdiutil create \
  -volname "Amber" \
  -srcfolder "$work/desktop-dmg" \
  -ov \
  -format UDZO \
  "$dmg_out"

# ---------------------------------------------------------------------------
# 2. Repackage Amber CLI -> amber-cli-<cli_version>-macos-arm64.tar.gz
# ---------------------------------------------------------------------------
cli_stage_root="$work/cli-stage"
cli_stage="$cli_stage_root/amber-cli.app"
mkdir -p "$cli_stage_root"
cp -R "$cli_app" "$cli_stage"

rebuild_arm64_runtime "$cli_stage"
cp -f "$arm64_launcher" "$cli_stage/Contents/MacOS/amber"
chmod 0755 "$cli_stage/Contents/MacOS/amber"

find "$cli_stage" -name '_CodeSignature' -type d -exec rm -rf {} +
audit_bundle_macho "$cli_stage"
audit_jar_natives "$cli_stage/Contents/app"

xattr -cr "$cli_stage"
codesign --force --deep --sign - "$cli_stage"
codesign --verify --deep --strict --verbose=2 "$cli_stage"

cli_out="$out/amber-cli-${cli_version}-macos-arm64.tar.gz"
rm -f "$cli_out"
COPYFILE_DISABLE=1 tar -C "$cli_stage_root" -czf "$cli_out" amber-cli.app

ls -lh "$dmg_out" "$cli_out"
