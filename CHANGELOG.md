# Changelog

## Amber 7.3.0

### Android

- Stop the foreground ConnectivityService automatically when no saved account has active remote NIP-46 web applications or bunker proxy relays, and start built-in Tor on demand for foreground actions and background workers
- Remove `auth.nostr1.com` from default relays and resolve the developer's DM inbox relays when sending crash and translation reports
- Default new onboarding accounts to manual approval (`Sign policy: Manual`) and show an expandable "Included permissions (26)" breakdown whenever Basic policy is selected
- Default requested connect permissions unchecked on bunker and login approval screens, and label kind `22242` wildcard grants clearly
- Show and allow revoking full-trust (`Always approve`) sign policies directly from the Applications list and app permission screen
- Deny requests that arrive mid-review in a batch approval session by default instead of pre-selecting them
- Re-lock the app automatically on background return with a secure overlay, add persisted progressive PIN lockout backoff, require PIN verification for sensitive key exports and backups, and refuse enabling biometrics when the device has no screen lock
- Pin Android NIP-55 callers by their APK signing certificate and warn when a caller's certificate changes
- Validate NIP-55 web callback URLs, display the web destination clearly on approval cards, and ignore spoofed `appName` extras
- Guard web and null-package `nostrsigner://` deeplinks on bunker-proxy accounts behind the visible approval UI and enforce the auth whitelist before proxy passthrough
- Enforce per-kind permission precedence over broad NIP grants so specific rules and denials are never shadowed
- Enforce minimum password length and password confirmation for `ncryptsec` key and account backups
- Preserve pre-configured bunker `deleteAfter` expiry timestamps when approving connect requests
- Enforce a 10-minute TTL and NIP-40 expiration on queued NIP-46 bunker requests

### Desktop

- New: package Amber Desktop as a sandboxed Linux Flatpak (`.flatpak` bundle and Orchard Flatpak OCI distribution) with XDG Background Portal autostart, isolated runtime IPC, StatusNotifierItem tray icons, and XDG FileChooser Portal backup access
- New: add responsive mobile Linux layout and touch input support with touch-drag momentum scrolling, compact horizontal swipe navigation, responsive dialogs with 48dp+ touch targets, on-screen keyboard focus handling, convergent window bounds persistence, and `X-Purism-FormFactor` desktop metadata
- New: add a Start minimized option in Desktop settings
- New: add a monochrome Tray icon setting (Default, White, Black) in Desktop settings with HiDPI-native StatusNotifierItem tray icon scaling
- Remove `auth.nostr1.com` from default relays and resolve the developer's DM inbox relays when sending crash reports
- Support `systemd` credential unlock for unattended Linux desktop deployments
- Fix system dark and light theme detection on Linux (via XDG Desktop Portal with desktop-environment fallbacks) and macOS, frame the unlock and passphrase setup screens over the themed window background, and improve light-mode foreground contrast across controls
- Fix NIP-46 lock handling so locked stores return explicit locked errors instead of timing out, avoid poisoning per-account caches while locked, recover relay subscriptions cleanly on unlock, and warn before disabling auto-lock
- Fix startup delays when D-Bus Secret Service sockets are unavailable on Linux
- Show an expandable "Included permissions (26)" breakdown whenever Basic sign policy is selected during connect or in account settings
- Default requested connect permissions unchecked on bunker connect screens and label kind `22242` wildcard grants clearly
- Show and allow revoking full-trust sign policies directly from the Applications list and application details screen
- Deny requests that arrive mid-review in a batch approval session by default instead of pre-selecting them
- Enforce minimum password length and password confirmation for `ncryptsec` key backups
- Preserve pre-configured bunker `deleteAfter` expiry timestamps when approving connect requests

### CLI

- Remove `auth.nostr1.com` from default relays
- Fix startup delays when D-Bus Secret Service sockets are unavailable on Linux

Thanks to **dsidxavekko** for the security review.

Download it with [Zapstore](https://zapstore.dev/apps/com.greenart7c3.nostrsigner), [Obtainium](https://github.com/ImranR98/Obtainium), [f-droid](https://f-droid.org/packages/com.greenart7c3.nostrsigner) or download it directly in the [releases page](https://github.com/greenart7c3/Amber/releases/tag/v7.3.0)

If you like my work consider making a [donation](https://greenart7c3.com)

## Verifying the release

In order to verify the release, you'll need to have `gpg` or `gpg2` installed on your system. Once you've obtained a copy (and hopefully verified that as well), you'll first need to import the keys that have signed this release if you haven't done so already:

``` bash
gpg --keyserver hkps://keys.openpgp.org --recv-keys 44F0AAEB77F373747E3D5444885822EED3A26A6D
```

Once you have his PGP key you can verify the release (assuming `manifest-v7.3.0.txt` and `manifest-v7.3.0.txt.sig` are in the current directory) with:

``` bash
gpg --verify manifest-v7.3.0.txt.sig manifest-v7.3.0.txt
```

You should see the following if the verification was successful:

``` bash
gpg: Signature made Fri 13 Sep 2024 08:06:52 AM -03
gpg:                using RSA key 44F0AAEB77F373747E3D5444885822EED3A26A6D
gpg: Good signature from "greenart7c3 <greenart7c3@proton.me>"
```

That will verify the signature on the main manifest page which ensures integrity and authenticity of the binaries you've downloaded locally. Next, depending on your operating system you should then re-calculate the sha256 sum of the binary, and compare that with the following hashes:

``` bash
cat manifest-v7.3.0.txt
```

## Older versions

Release notes for previous versions live in [docs/changelogs](docs/changelogs/README.md).
