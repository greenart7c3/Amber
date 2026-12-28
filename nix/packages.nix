{
  lib,
  stdenv,
  fetchurl,
  unzip,
  jq,
  cacert,
  makeWrapper,
  makeDesktopItem,
  copyDesktopItems,
  symlinkJoin,
  mkShell,
  runCommand,
  writeShellScriptBin,
  temurin-bin-21,
  libx11,
  libxext,
  libxi,
  libxrender,
  libxtst,
  libxcursor,
  libxrandr,
  libxxf86vm,
  libxfixes,
  wayland,
  libGL,
  mesa,
  vulkan-loader,
  fontconfig,
  freetype,
  alsa-lib,
  gtk3,
  gsettings-desktop-schemas,
  glib,
  cairo,
  pango,
  gdk-pixbuf,
  atk,
  harfbuzz,
  libayatana-appindicator,
  libdbusmenu-gtk3,
  libsecret,
  dbus,
  xz,
  libnotify,
  xdg-utils,
  desktop-file-utils,
}:

let
  src = ./..;

  versionsToml = builtins.readFile (src + "/gradle/libs.versions.toml");
  readVersion =
    key:
    let
      m = builtins.match "(.*\n)?${key}[[:space:]]*=[[:space:]]*\"([^\"]+)\".*" versionsToml;
    in
    if m == null then throw "Could not find ${key} in gradle/libs.versions.toml" else builtins.elemAt m 1;

  version = readVersion "amberVersionName";
  composeVersion = readVersion "composeMultiplatform";

  wrapperProps = builtins.readFile (src + "/gradle/wrapper/gradle-wrapper.properties");
  readProp =
    key:
    let
      m = builtins.match "(.*\n)?${key}=([^\r\n]+).*" wrapperProps;
    in
    if m == null then
      throw "Could not find ${key} in gradle/wrapper/gradle-wrapper.properties"
    else
      builtins.replaceStrings [ "\\:" ] [ ":" ] (builtins.elemAt m 1);

  gradleUrl = readProp "distributionUrl";
  gradleSha256 = readProp "distributionSha256Sum";

  jdk = temurin-bin-21;

  gradleZip = fetchurl {
    url = gradleUrl;
    sha256 = gradleSha256;
  };

  gradle = runCommand "gradle-amber" { nativeBuildInputs = [ unzip ]; } ''
    mkdir -p "$out"
    unzip -q "${gradleZip}" -d "$TMPDIR"
    cp -r "$TMPDIR"/gradle-*/* "$out/"
  '';

  artiArch =
    if stdenv.hostPlatform.isx86_64 then
      "x64"
    else if stdenv.hostPlatform.isAarch64 then
      "arm64"
    else
      throw "Unsupported Linux architecture: ${stdenv.hostPlatform.system}";

  cleanSrc = lib.fileset.toSource {
    root = src;
    fileset = lib.fileset.difference (
      lib.fileset.unions [
        (src + "/build.gradle.kts")
        (src + "/settings.gradle.kts")
        (src + "/gradle.properties")
        (src + "/gradle")
        (src + "/config")
        (src + "/common")
        (src + "/commonsui")
        (src + "/desktop")
        (src + "/cli")
        (src + "/tools/architecture-tests/build.gradle.kts")
        (src + "/tools/detekt-rules/build.gradle.kts")
        (src + "/tools/fuzz-tests/build.gradle.kts")
        (src + "/tools/unused-code/build.gradle.kts")
      ]
    ) (
      lib.fileset.unions [
        (lib.fileset.maybeMissing (src + "/common/build"))
        (lib.fileset.maybeMissing (src + "/commonsui/build"))
        (lib.fileset.maybeMissing (src + "/desktop/build"))
        (lib.fileset.maybeMissing (src + "/cli/build"))
      ]
    );
  };

  # Fixed-output derivation caching both Maven/Gradle dependencies (including
  # both linux-x64 and linux-arm64 Compose/Skiko runtimes) and Magpie's locked
  # Nostr/Blossom mirror. To update after changing Gradle dependencies, set
  # depsHash to lib.fakeHash, run `nix build .#amber-cli`, and replace it with
  # the reported hash.
  depsHash = "sha256-UcFr8Cz8SGmEqkTVvlZgS4X7NAVXcCRxCXoDCVSQCmc=";

  gradleCommonFlags = [
    "--no-daemon"
    "-Dorg.gradle.configuration-cache=false"
    "-Dorg.gradle.caching=false"
    "-Dorg.gradle.java.installations.auto-download=false"
    "-Dorg.gradle.java.installations.paths=${jdk}"
  ];

  deps = stdenv.mkDerivation {
    pname = "amber-gradle-deps";
    inherit version;
    src = cleanSrc;

    nativeBuildInputs = [
      jdk
      gradle
      jq
      cacert
    ];

    outputHashMode = "recursive";
    outputHashAlgo = "sha256";
    outputHash = depsHash;

    dontConfigure = true;
    dontFixup = true;

    buildPhase = ''
      runHook preBuild

      export HOME="$TMPDIR/home"
      export GRADLE_USER_HOME="$TMPDIR/gradle-home"
      export JAVA_HOME="${jdk}"
      export CI=true
      mkdir -p "$HOME" "$GRADLE_USER_HOME" app
      touch keystore.properties

      gradle ${lib.escapeShellArgs gradleCommonFlags} \
        --init-script "${./fetch-deps.init.gradle.kts}" \
        -PamberNixComposeVersion="${composeVersion}" \
        :desktop:jar :desktop:skikoNatives :desktop:nixResolveAllLinuxDesktopDeps :cli:installDist

      runHook postBuild
    '';

    installPhase = ''
      runHook preInstall
      set -o pipefail

      mkdir -p "$out/m2" "$out/magpie"

      files_dir="$GRADLE_USER_HOME/caches/modules-2/files-2.1"
      if [ ! -d "$files_dir" ]; then
        echo "Expected Gradle artifact cache at $files_dir" >&2
        exit 1
      fi

      while IFS= read -r -d "" file; do
        rel="''${file#"$files_dir"/}"
        IFS='/' read -r group module ver _hash filename <<< "$rel"
        group_path="''${group//.//}"
        dest_dir="$out/m2/$group_path/$module/$ver"
        dest="$dest_dir/$filename"
        mkdir -p "$dest_dir"
        if [ -e "$dest" ] && ! cmp -s "$file" "$dest"; then
          echo "Hash collision for $dest" >&2
          exit 1
        fi
        cp "$file" "$dest"
      done < <(find "$files_dir" -type f -print0 | LC_ALL=C sort -z)

      # Gradle caches files under their .module "name", while Maven repos serve
      # them at their .module "url" (e.g. Compose KMP desktop jars). Create
      # relative symlinks so the local m2 repo serves both.
      while IFS= read -r -d "" mod; do
        dir=$(dirname "$mod")
        entries=$(jq -r '.variants[]?.files[]? | select(.name != null and .url != null and .name != .url) | "\(.name)\t\(.url)"' "$mod" | LC_ALL=C sort -u)
        while IFS=$'\t' read -r name url; do
          [ -n "$name" ] || continue
          case "$name" in
            */*) continue ;;
          esac
          case "$url" in
            */*) continue ;;
          esac
          if [ -f "$dir/$name" ] && [ ! -e "$dir/$url" ]; then
            ln -s "$name" "$dir/$url"
          fi
        done <<< "$entries"
      done < <(find "$out/m2" -name '*.module' -type f -print0 | LC_ALL=C sort -z)

      if [ -d "$GRADLE_USER_HOME/magpie/mirror" ]; then
        cp -r "$GRADLE_USER_HOME/magpie/mirror" "$out/magpie/mirror"
      fi

      runHook postInstall
    '';
  };

  # Dorkbox SystemTray looks for legacy libappindicator3 names; bridge them to
  # libayatana-appindicator on NixOS where /usr/lib does not exist.
  appindicatorShim = runCommand "amber-appindicator-shim" { } ''
    ayatana="${libayatana-appindicator}/lib/libayatana-appindicator3.so.1"
    if [ ! -e "$ayatana" ]; then
      echo "Missing expected Ayatana AppIndicator library at $ayatana" >&2
      exit 1
    fi
    mkdir -p "$out/lib"
    for name in \
      libappindicator3.so \
      libappindicator3.so.1 \
      libappindicator3-1.so \
      libappindicator-gtk3.so \
      libappindicator-gtk3-1.so
    do
      ln -s "$ayatana" "$out/lib/$name"
    done
  '';

  desktopRuntimeLibs = [
    libx11
    libxext
    libxi
    libxrender
    libxtst
    libxcursor
    libxrandr
    libxxf86vm
    libxfixes
    wayland
    libGL
    vulkan-loader
    fontconfig
    freetype
    stdenv.cc.cc.lib
    alsa-lib
    gtk3
    glib
    cairo
    pango
    gdk-pixbuf
    atk
    harfbuzz
    libayatana-appindicator
    libdbusmenu-gtk3
    libsecret
    dbus
    xz.out
  ];

  # Keep /run/opengl-driver/lib ahead of mesa so host GPU drivers (e.g. NVIDIA
  # or a different NixOS channel's Mesa) win over the flake's mesa fallback.
  desktopLibraryPath = "/run/opengl-driver/lib:${appindicatorShim}/lib:${lib.makeLibraryPath desktopRuntimeLibs}:${lib.makeLibraryPath [ mesa ]}";

  desktopSchemaDirs = "${gtk3}/share/gsettings-schemas/${gtk3.name}:${gsettings-desktop-schemas}/share/gsettings-schemas/${gsettings-desktop-schemas.name}";

  desktopRuntimeBins = [
    libnotify
    glib.bin
    xdg-utils
    desktop-file-utils
  ];

  cliRuntimeLibs = [
    libsecret
    dbus
    glib
    stdenv.cc.cc.lib
  ];

  cliRuntimeBins = [
    xdg-utils
  ];

  commonMeta = {
    homepage = "https://github.com/greenart7c3/Amber";
    license = lib.licenses.mit;
    platforms = [
      "x86_64-linux"
      "aarch64-linux"
    ];
  };

  desktopItem = makeDesktopItem {
    name = "amber";
    desktopName = "Amber";
    comment = "Nostr event signer";
    exec = "amber-desktop %u";
    icon = "amber";
    categories = [ "Network" ];
    startupWMClass = "amber-Amber";
    mimeTypes = [ "x-scheme-handler/nostrconnect" ];
    extraConfig = {
      "X-Purism-FormFactor" = "Workstation;Mobile;";
    };
  };

  amber-desktop = stdenv.mkDerivation {
    pname = "amber-desktop";
    inherit version;
    src = cleanSrc;

    nativeBuildInputs = [
      jdk
      gradle
      makeWrapper
      copyDesktopItems
    ];

    desktopItems = [ desktopItem ];

    dontConfigure = true;
    # Keep Skiko's extracted libskiko-linux-*.so byte-identical to its .sha256.
    dontPatchELF = true;

    buildPhase = ''
      runHook preBuild

      export HOME="$TMPDIR/home"
      export GRADLE_USER_HOME="$TMPDIR/gradle-home"
      export JAVA_HOME="${jdk}"
      export AMBER_NIX_M2="${deps}/m2"
      export CI=true
      mkdir -p "$HOME" "$GRADLE_USER_HOME" app
      if [ -d "${deps}/magpie" ]; then
        ln -s "${deps}/magpie" "$GRADLE_USER_HOME/magpie"
      fi
      touch keystore.properties

      gradle ${lib.escapeShellArgs gradleCommonFlags} \
        --offline \
        --init-script "${./offline.init.gradle.kts}" \
        :desktop:nixStageDesktop

      runHook postBuild
    '';

    installPhase = ''
      runHook preInstall

      share="$out/share/amber-desktop"
      mkdir -p "$share/lib" "$share/skiko" "$share/resources" "$out/bin"

      cp -r desktop/build/nix-desktop/lib/* "$share/lib/"
      cp -r desktop/build/nix-desktop/skiko/* "$share/skiko/"
      cp "desktop/appResources/linux-${artiArch}/libamber_arti.so" "$share/resources/libamber_arti.so"
      chmod 0755 "$share/resources/libamber_arti.so"

      ln -s "${appindicatorShim}/lib" "$share/appindicator-shim"

      install -Dm644 desktop/src/main/resources/icon.png "$out/share/pixmaps/amber.png"
      install -Dm644 desktop/src/main/resources/icon.png "$out/share/icons/hicolor/1024x1024/apps/amber.png"

      classpath=$(find "$share/lib" -maxdepth 1 -name '*.jar' | LC_ALL=C sort | paste -sd: -)

      makeWrapper "${jdk}/bin/java" "$out/bin/amber-desktop" \
        --add-flags "--add-opens=java.desktop/sun.awt.X11=ALL-UNNAMED" \
        --add-flags "-XX:+DisableAttachMechanism" \
        --add-flags "-XX:-HeapDumpOnOutOfMemoryError" \
        --add-flags "-XX:-CreateCoredumpOnCrash" \
        --add-flags "-Damber.version=${version}" \
        --add-flags "-Damber.skipUriHandlerRegistration=true" \
        --add-flags "-Djava.locale.providers=HOST,CLDR" \
        --add-flags "-Dskiko.library.path=$share/skiko" \
        --add-flags "-Dcompose.application.resources.dir=$share/resources" \
        --add-flags "-Djna.library.path=${desktopLibraryPath}" \
        --add-flags "-cp" \
        --add-flags "$classpath" \
        --add-flags "com.greenart7c3.nostrsigner.desktop.MainKt" \
        --suffix LD_LIBRARY_PATH : "${desktopLibraryPath}" \
        --suffix XDG_DATA_DIRS : "${desktopSchemaDirs}" \
        --prefix PATH : "${lib.makeBinPath desktopRuntimeBins}"

      ln -s amber-desktop "$out/bin/Amber"

      runHook postInstall
    '';

    meta = commonMeta // {
      description = "Amber Desktop - Nostr event signer (NIP-46 bunker)";
      mainProgram = "amber-desktop";
    };
  };

  amber-cli = stdenv.mkDerivation {
    pname = "amber-cli";
    inherit version;
    src = cleanSrc;

    nativeBuildInputs = [
      jdk
      gradle
      makeWrapper
    ];

    dontConfigure = true;

    buildPhase = ''
      runHook preBuild

      export HOME="$TMPDIR/home"
      export GRADLE_USER_HOME="$TMPDIR/gradle-home"
      export JAVA_HOME="${jdk}"
      export AMBER_NIX_M2="${deps}/m2"
      export CI=true
      mkdir -p "$HOME" "$GRADLE_USER_HOME" app
      if [ -d "${deps}/magpie" ]; then
        ln -s "${deps}/magpie" "$GRADLE_USER_HOME/magpie"
      fi
      touch keystore.properties

      gradle ${lib.escapeShellArgs gradleCommonFlags} \
        --offline \
        --init-script "${./offline.init.gradle.kts}" \
        :cli:installDist

      runHook postBuild
    '';

    installPhase = ''
      runHook preInstall

      share="$out/share/amber-cli"
      mkdir -p "$share/lib" "$out/bin"
      cp -r cli/build/install/amber-cli/lib/* "$share/lib/"

      libPath="${lib.makeLibraryPath cliRuntimeLibs}"
      classpath=$(find "$share/lib" -maxdepth 1 -name '*.jar' | LC_ALL=C sort | paste -sd: -)

      makeWrapper "${jdk}/bin/java" "$out/bin/amber" \
        --add-flags "-XX:+DisableAttachMechanism" \
        --add-flags "-XX:-HeapDumpOnOutOfMemoryError" \
        --add-flags "-XX:-CreateCoredumpOnCrash" \
        --add-flags "-Djna.library.path=$libPath" \
        --add-flags "-cp" \
        --add-flags "$classpath" \
        --add-flags "com.greenart7c3.nostrsigner.cli.MainKt" \
        --suffix PATH : "${lib.makeBinPath cliRuntimeBins}"

      runHook postInstall
    '';

    meta = commonMeta // {
      description = "Amber CLI - Nostr event signer command-line NIP-46 client";
      mainProgram = "amber";
    };
  };

  amber = symlinkJoin {
    name = "amber-${version}";
    paths = [
      amber-desktop
      amber-cli
    ];
    meta = commonMeta // {
      description = "Amber - Nostr event signer (Desktop and CLI)";
      mainProgram = "amber-desktop";
    };
  };

  amberDesktopDevRun = writeShellScriptBin "amber-desktop-run" ''
    export LD_LIBRARY_PATH="''${LD_LIBRARY_PATH:+$LD_LIBRARY_PATH:}${desktopLibraryPath}"
    export XDG_DATA_DIRS="''${XDG_DATA_DIRS:+$XDG_DATA_DIRS:}${desktopSchemaDirs}"
    exec ./gradlew :desktop:run -Djna.library.path="${desktopLibraryPath}" "$@"
  '';

  devShell = mkShell {
    packages = [
      jdk
      gradle
      amberDesktopDevRun
    ]
    ++ desktopRuntimeBins;

    JAVA_HOME = "${jdk}";
    AMBER_NIX_LD_LIBRARY_PATH = desktopLibraryPath;
  };

  checks = {
    amber-cli-smoke = runCommand "amber-cli-smoke" { } ''
      export HOME="$TMPDIR/home"
      export AMBER_CLI_HOME="$TMPDIR/amber-cli"
      mkdir -p "$HOME" "$AMBER_CLI_HOME"

      actual_version=$("${amber-cli}/bin/amber" --version)
      echo "amber --version => $actual_version"
      if [ "$actual_version" != "amber ${version}" ] && [ "$actual_version" != "${version}" ]; then
        echo "Unexpected version output: $actual_version (expected ${version})" >&2
        exit 1
      fi

      "${amber-cli}/bin/amber" help | head -n 20

      set +e
      "${amber-cli}/bin/amber" status
      rc=$?
      set -e
      if [ "$rc" -ne 3 ]; then
        echo "Expected exit code 3 (not paired), got $rc" >&2
        exit 1
      fi

      touch "$out"
    '';

    amber-desktop-layout = runCommand "amber-desktop-layout" { } ''
      test -x "${amber-desktop}/bin/amber-desktop"
      test -x "${amber-desktop}/bin/Amber"
      test -f "${amber-desktop}/share/applications/amber.desktop"
      "${desktop-file-utils}/bin/desktop-file-validate" "${amber-desktop}/share/applications/amber.desktop"
      test -f "${amber-desktop}/share/pixmaps/amber.png"
      test -f "${amber-desktop}/share/amber-desktop/resources/libamber_arti.so"
      test -L "${amber-desktop}/share/amber-desktop/appindicator-shim/libappindicator3.so.1"
      test -e "${amber-desktop}/share/amber-desktop/appindicator-shim/libappindicator3.so.1"

      skiko_so="${amber-desktop}/share/amber-desktop/skiko/libskiko-linux-${artiArch}.so"
      skiko_sha="$skiko_so.sha256"
      test -f "$skiko_so"
      test -f "$skiko_sha"
      expected_sha=$(cat "$skiko_sha")
      actual_sha=$(sha256sum "$skiko_so" | awk '{print $1}')
      if [ "$expected_sha" != "$actual_sha" ]; then
        echo "Skiko SHA-256 mismatch: expected $expected_sha, got $actual_sha" >&2
        exit 1
      fi

      touch "$out"
    '';
  };
in
{
  inherit
    amber
    amber-desktop
    amber-cli
    devShell
    checks
    ;
}
