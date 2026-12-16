# Changelog

## Amber 7.1.0

### Android

- New: add a Quick Settings tile to toggle the kill switch (requiring unlock on the lock screen) and keep it in sync with the in-app toggle and status notification
- Show event content and alt-tag previews on single-request, batch approval and notification cards
- Store compact valid JSON in signing history instead of truncating large event payloads mid-JSON
- Fix false abnormal exit crash reports from historical exit records on upgrade and routine low-memory background kills of the connectivity service

### Desktop

- New: add an official Nix flake for x86_64-linux and aarch64-linux with desktop entry, `nostrconnect://` handler, system tray, notifications and built-in Tor support
- Show event content and alt-tag previews on request details, native notifications and popups
- Preserve stable Nix profile and system symlinks in start-on-boot and skip runtime `nostrconnect://` desktop-file rewrites for Nix-packaged runs
- Fix Linux Secret Service (GNOME Keyring / KWallet) credential storage compatibility with dbus-java 5

### CLI

- New: add an official Nix flake for x86_64-linux and aarch64-linux
- Fix Linux Secret Service (GNOME Keyring / KWallet) credential storage compatibility with dbus-java 5

Download it with [Zapstore](https://zapstore.dev/apps/com.greenart7c3.nostrsigner), [Obtainium](https://github.com/ImranR98/Obtainium), [f-droid](https://f-droid.org/packages/com.greenart7c3.nostrsigner) or download it directly in the [releases page](https://github.com/greenart7c3/Amber/releases/tag/v7.1.0)

If you like my work consider making a [donation](https://greenart7c3.com)

## Verifying the release

In order to verify the release, you'll need to have `gpg` or `gpg2` installed on your system. Once you've obtained a copy (and hopefully verified that as well), you'll first need to import the keys that have signed this release if you haven't done so already:

``` bash
gpg --keyserver hkps://keys.openpgp.org --recv-keys 44F0AAEB77F373747E3D5444885822EED3A26A6D
```

Once you have his PGP key you can verify the release (assuming `manifest-v7.1.0.txt` and `manifest-v7.1.0.txt.sig` are in the current directory) with:

``` bash
gpg --verify manifest-v7.1.0.txt.sig manifest-v7.1.0.txt
```

You should see the following if the verification was successful:

``` bash
gpg: Signature made Fri 13 Sep 2024 08:06:52 AM -03
gpg:                using RSA key 44F0AAEB77F373747E3D5444885822EED3A26A6D
gpg: Good signature from "greenart7c3 <greenart7c3@proton.me>"
```

That will verify the signature on the main manifest page which ensures integrity and authenticity of the binaries you've downloaded locally. Next, depending on your operating system you should then re-calculate the sha256 sum of the binary, and compare that with the following hashes:

``` bash
cat manifest-v7.1.0.txt
```

## Older versions

Release notes for previous versions live in [docs/changelogs](docs/changelogs/README.md).
