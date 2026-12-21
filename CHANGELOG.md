# Changelog

## Amber 7.2.0

### Android

- New: add encrypted backup import and export with connected applications and permissions (`.jsonl` / `.ncryptsec`) for cross-device migration, with selective restore during onboarding or under Settings -> Backup Keys, sensitive-permission confirmation, and optional relay backup restore
- New: add off-by-default auto-sign notifications under Settings -> General -> Auto-sign notifications with event-kind filters (all except muted or only selected), configurable non-event request types, per-app toggles, grouped coalescing, and lock-screen preview redaction
- New: add customizable app icon styles and colors (6 styles x 6 colors) with live preview under Settings -> General -> App icon
- New: allow editing relays on connected NIP-46 applications with a relay-switching warning and empty-list guard
- Show all accounts' connection and bunker-proxy relays in Active Relays with clickable owner chips to jump directly to the owning app or account
- Prune removed, reverted, or expired application relays from live subscriptions immediately so relay status and notifications stay accurate
- Request local network access permission when connecting to LAN relays on Android 17, remembering passive dismissal for the session and ignoring intentional disconnects
- Support mDNS `.local` resolution and unified LAN, Tailscale/CGNAT, IPv6 local, and `.localhost` relay detection, and allow NIP-46 bunker replies to private relays even when the SOCKS proxy is unavailable
- Fix `OutOfMemoryError` crashes under heavy NIP-46 and NIP-55 load by serializing Android Keystore operations, bounding database/background writers and WebSocket/request queues, caching application lookups, and capping error log and crash trace sizes
- Fix native NIP-55 intent payloads containing `%` sequences being corrupted by percent-decoding
- Fix duplicate confirmation dialogs when probing unreachable relays in Edit Relays
- Fix foreground service status notification deduplication and Kill Switch reactivity across settings reloads

### Desktop

- New: add encrypted backup export and restore (`.jsonl` / `.ncryptsec`) for accounts, connected NIP-46 applications, and permissions under Settings -> Backup & migration and on the login screen, with passphrase or Windows Hello verification and sensitive-permission confirmation
- New: add relay-based application backup and restore under Settings -> Backup & migration
- New: add off-by-default auto-sign notifications in Settings with event-kind filters (all except muted or only selected), configurable non-event request types, per-app toggles, and burst coalescing with in-place notification updates
- New: allow editing relays on connected NIP-46 applications with a relay-switching warning and empty-list guard
- Show all accounts' connection and bunker-proxy relays in Active Relays with clickable owner chips to jump directly to the owning app or account
- Prune removed, reverted, or expired application relays from live subscriptions immediately so relay status stays accurate
- Unify LAN, Tailscale/CGNAT, IPv6 local, `.localhost`, and `.local` relay address detection and normalization
- Fix a crash when closing overlays or dialogs during layout measurement
- Update Compose Multiplatform and Material3 to 1.13.0

Download it with [Zapstore](https://zapstore.dev/apps/com.greenart7c3.nostrsigner), [Obtainium](https://github.com/ImranR98/Obtainium), [f-droid](https://f-droid.org/packages/com.greenart7c3.nostrsigner) or download it directly in the [releases page](https://github.com/greenart7c3/Amber/releases/tag/v7.2.0)

If you like my work consider making a [donation](https://greenart7c3.com)

## Verifying the release

In order to verify the release, you'll need to have `gpg` or `gpg2` installed on your system. Once you've obtained a copy (and hopefully verified that as well), you'll first need to import the keys that have signed this release if you haven't done so already:

``` bash
gpg --keyserver hkps://keys.openpgp.org --recv-keys 44F0AAEB77F373747E3D5444885822EED3A26A6D
```

Once you have his PGP key you can verify the release (assuming `manifest-v7.2.0.txt` and `manifest-v7.2.0.txt.sig` are in the current directory) with:

``` bash
gpg --verify manifest-v7.2.0.txt.sig manifest-v7.2.0.txt
```

You should see the following if the verification was successful:

``` bash
gpg: Signature made Fri 13 Sep 2024 08:06:52 AM -03
gpg:                using RSA key 44F0AAEB77F373747E3D5444885822EED3A26A6D
gpg: Good signature from "greenart7c3 <greenart7c3@proton.me>"
```

That will verify the signature on the main manifest page which ensures integrity and authenticity of the binaries you've downloaded locally. Next, depending on your operating system you should then re-calculate the sha256 sum of the binary, and compare that with the following hashes:

``` bash
cat manifest-v7.2.0.txt
```

## Older versions

Release notes for previous versions live in [docs/changelogs](docs/changelogs/README.md).
