# Changelog

## Amber 7.0.0

### Android

- New: add "Login as bunker proxy" on the login screen to forward NIP-55 signing requests to a remote NIP-46 bunker via a `bunker://` or `nostrconnect://` URI
- New: add Approve and Deny action buttons to bunker request notifications
- New: add a local WebSocket relay (`ws://127.0.0.1:7777`, off by default, under Settings → Relays) so NIP-46 clients on the phone reach the bunker without public relays
- New: accept NIP-55 requests and replies too large for an Intent or the ContentProvider by streaming them through Amber's own content provider (`payload_uri`, `payload_in_uri`, `result_uri`), and let a query hand its staged payload to the Intent with `retain_payload=1`
- New: add a pure-black AMOLED theme and an appearance setting to pick the theme
- New: add a "Load app icons" switch to the Security settings; when off, Amber downloads no icons for connected apps and shows the first letter of the app's name instead
- New: add a Refresh all profiles button to the account sheet and the default profile relays screen, which fetches every account's name and picture now, whatever the fetch interval says
- New: add an "Add app" launcher shortcut that opens Add a new application
- New: add an A to Z toggle on the Applications screen to sort apps alphabetically instead of by most recent use
- New: search saved accounts by name or npub in the account switcher and the approval account picker, and keep favorite accounts at the top
- New: list the backed-up applications before a restore and pick which ones to restore, refusing encrypt-to-self permission backups
- New: publish "Amber Offline" as a separate Zapstore listing under its own application id (`com.greenart7c3.nostrsigner.offline`) while keeping releases-page and Obtainium offline APKs on the existing id so installs update in place, and show a hint on onboarding when accounts live in the other install
- New: send crash reports anonymously if you prefer, and report out-of-memory crashes and silent deaths that were lost before
- New: add a British English translation
- Redesign the multi-request batch approval screen with grouped request cards, partial-approval counts, Approve all / Deny all controls, and inline Remember and Scope options on every group
- Show which account each batched request signs as, never show a connect request on the batch screens, and apply the auth whitelist to relay auth there
- Show a private zap's message on the decrypt approval card instead of the raw zap request, and word the bunker prompt like the intent one
- Show NIP-44 v3 payloads that are not readable text as "Binary data (N bytes)" with a hex preview instead of garbled text
- Show relay status in plain words in the relay notification, listing only relays that are offline or failing, and show each relay's ping, sent, failed and error counts on the Active relays screen
- Show the request description in redacted bunker notifications
- Show a progress indicator while a request is still being read instead of "Nothing to approve yet"
- Show a warning dialog instead of a short toast when a reply is too large to return to the app, and only save the approval once the reply is delivered
- Show failed backup imports in a dialog instead of a toast, and translate the failed key export, account import, search, loading, error and "Not logged in" texts
- Show the app version and device in ANR, low-memory and native-crash reports
- Keep each calling app's NIP-55 requests on its own screen, and sign intents with the account that authorizes them
- Keep logs and activity longer with a size budget
- Copy decrypt results to the clipboard as sensitive and clear them
- Fetch the profiles of accounts shown together in one request per relay, and show a profile as soon as any relay sends it
- Send NIP-46 responses, feedback and application backups as soon as the first relay accepts them instead of waiting for every relay
- Format dates and times with the system date order and 12/24-hour setting
- Ask for the camera permission before scanning a QR code, and point to the system settings when it is denied
- Add event kind labels used by ngit, divine, Staircase, White Noise and PAFF (27240, 27241), and name unknown event kinds by their alt tag in bunker batches
- Check reliable update relays (relay.zapstore.dev, relay.primal.net, relay.snort.social, offchain.pub and purplerelay.com), offer newer pre-releases to beta users, and remove the "every app start" update check frequency
- Send an Amber User-Agent from every HTTP client and WebDAV backup
- Fix unreadable light-on-amber elements in the dark theme
- Fix `nostrsigner:` web link payloads being truncated when the event JSON, plaintext or NIP-04 ciphertext contains an encoded `?`
- Isolate incoming NIP-55 intents in a dedicated trampoline process and lower the inline intent reply cap to 400 KB so oversized intents cannot kill Amber or the calling app
- Fix crashes when receiving or replying to very large NIP-55 intents and ContentProvider requests
- Fix tapping Stop service on Amber's notification triggering a false abnormal exit crash report on the next launch
- Fix Amber closing after a fingerprint or face that does not match
- Fix a launcher shortcut opened while the biometric/PIN lock is showing being lost
- Fix a bunker request being handled twice when relays deliver it at the same moment
- Fix the background battery drain caused by relay reconnect storms and leaked Tor clients, and stop relay checks from waking the CPU after they finish
- Fix newer bunker connections going deaf on relays that cap subscriptions per socket (relay.primal.net), by sharing one subscription per relay
- Fix approving a bunker `decrypt_zap_event` on screen replying with an empty result, and return the real result for NIP-46 and NIP-55 seal encrypt/decrypt requests
- Fix '+' in app names that clients form-encode in bunker URIs, and sanitize client-chosen app names so they stay out of notification bodies
- Fix permissions granted on connect being stored under names later requests never matched, so apps were asked again
- Fix permission labels and recovery words breaking on a Turkish phone
- Fix "remember for 10 minutes" lasting 15 minutes
- Fix sign grants remembered on a batch screen being stored as "just this time"
- Fix rejecting a request from a website leaving the approval sheet open
- Fix an ANR when log cleanup hung
- Fix the spinner staying on after typing an address that is not a relay URL in the relays screen, and fix the squeezed relay port field
- Fix the swapped label of the show/hide button on the backup password and the login key fields
- Fix accounts of installs from 3.3.0 or older not being restored
- Fix crashes when the Android keystore prunes a cipher operation, by retrying it
- Load settings before anything can read them on a cold start, start the connectivity functions after every startup, refresh relay subscriptions on unlock, and stop reporting a locked Keystore as a broken key
- Handle revoked and expired NIP-46 connections: refuse connect requests using an expired connection's secret, never resurrect a revoked connection from queued requests, treat expired connections as absent, and replace a saved connection when a nostrconnect reuses its key
- Verify the NIP-46 sender's key before using the account key with it, require a lowercase hex client key in nostrconnect URIs, refuse requests missing required parameters with "invalid params", rate-limit events from unknown senders, and answer unverified senders or multi-relay auth events from unknown senders only once
- Take back exactly the grants an approval added when its reply never reaches the client, so the client is not auto-approved later
- Answer a rejected or malformed NIP-46 request with an error instead of crashing or staying silent
- Handle a locked device: answer each locked request once across relays, keep interrupted requests queued for redelivery, check the lock before opening NIP-46 requests, and explain the software-only unlock gate on Android 8
- Refuse non-ASCII relay URLs from links, QR codes and user input so malformed hosts cannot hang the signer (internationalized domains work in punycode)
- Never let an older kind-0 overwrite a newer profile, only accept profile events the fetch asked for, and keep the NIP-46 subscription `since` from following future-dated events
- Refuse to sign PSBTs whose sighash does not commit to all outputs, validate PSBT hex before decoding, and label PSBT change by the output script instead of requester metadata
- Only accept Zapstore release events signed by the developer key, refuse an update without a download hash, and never treat an unparsable release version as newer
- Refuse WebDAV redirects that leave HTTPS, and connect directly when Tor is not used
- Require per-listener credentials on the built-in Tor SOCKS port, fail closed to a proxy when built-in Tor releases its port, decide Tor bypass on the parsed host instead of a URL substring, and resolve `.localhost` and `.local` relay names without the system resolver
- Serve only `share/` and `updates/` from the FileProvider, load client icons only over HTTPS and native icons only from Amber's store, accept notification routes only from Amber's own intents, and make all PendingIntents immutable
- Scope the provider's NIP-44 v3 decrypt pre-check to the requested kind, only let accepting grants past it, record encrypt/decrypt intents under the account that handled them, rate-limit `nip44v3_encrypt`, `nip44v3_decrypt` and `sign_psbt` intents, make generic permission lookup exact, and treat blank-relay auth grants as all relays on approval screens
- Harden the local WebSocket relay against malformed frames, CRLF in Origin headers and negative or overflowing REQ limits
- Redact secret keys next to underscores or combining characters in crash reports, and delete an account's databases at logout
- Make the release APKs reproducible, and verify the checksum of every dependency and plugin
- Update Quartz to 2.34.0, Arti to 2.8.0 (with rustls 0.23.46), Compose UI to 1.13, OkHttp to 5.5.1 and the rest of the dependency stack

### Desktop

- New: ship Amber for desktop (Windows, macOS and Linux) — a NIP-46 signer that mirrors the Android permission model, with a mandatory passphrase lock, keys kept in the OS credential store and each account's data encrypted at rest
- New: unlock Amber with Windows Hello (PIN, fingerprint or face) on Windows 10/11, with the passphrase as a fallback
- New: add a NIP-5F local socket signer so CLI tools sign through the same permission and approval pipeline as bunker apps, with `get_public_key` account picker and requested NIP-55 permissions, `ping` and `disconnect` methods, per-request account verification, client metadata display and fresh secret rotation on re-login
- New: add a local WebSocket relay (`ws://127.0.0.1:7777`, port editable or opt out under Settings → Desktop) so NIP-46 clients on the same machine reach the bunker without public relays
- New: review multiple pending requests on a batch approval screen grouped by app and request type, with partial-approval counts, Approve all / Deny all controls, per-group Remember and Scope options, keyboard shortcuts, a live side-by-side request details inspector on wide windows and compact layout support for small windows
- New: approve or reject requests from native system notifications on Linux, macOS and Windows, with a tray icon, start-on-boot, `nostrconnect://` links, built-in Tor support, per-app relay management and a per-relay client auth whitelist
- New: customize appearance with light, dark and pure-black AMOLED themes, search and favorite accounts, sort apps A to Z, manage profile fetching with a Fetch profiles switch and Refresh all profiles button, inspect decoded PSBT outputs/change/fee, private zap messages, sealed events and NIP-44 v3 binary previews, and keep crash reports encrypted on disk
- New: include an `install-desktop-entry.sh` script in the Linux desktop tarball that adds Amber to the app launcher
- Build reproducible installers (`.deb`, `.rpm`, `.tar.xz`, `.AppImage`, `.dmg`, `.exe`, `.msi`) with verified dependency checksums, shipped with Quartz 2.34.0, Arti 2.8.0 (with rustls 0.23.46), Compose Multiplatform 1.12.2 and dbus-java 5.2.2

### CLI

- New: ship an `amber` command line client for Linux, macOS and Windows that asks a running Amber for NIP-46 signatures, so scripts and AI agents can sign events without speaking the protocol
- New: pair over `bunker://` or `nostrconnect://`, and let `amber login -` read the bunker URI from stdin so the connection secret stays out of the process list and shell history
- New: add `amber switch-relays` to save the relays Amber returns for a paired profile (`--all` for every profile)
- New: inspect signer reachability and approval state with `amber status` and machine-readable `--json` output
- New: encrypt paired connections in the OS keyring with a persistent backend choice, timeout handling for locked keyrings and private (`0600`) marker files
- Ship with Quartz 2.34.0 and verified dependency checksums

Download it with [Zapstore](https://zapstore.dev/apps/com.greenart7c3.nostrsigner), [Obtainium](https://github.com/ImranR98/Obtainium), [f-droid](https://f-droid.org/packages/com.greenart7c3.nostrsigner) or download it directly in the [releases page](https://github.com/greenart7c3/Amber/releases/tag/v7.0.0)

If you like my work consider making a [donation](https://greenart7c3.com)

## Verifying the release

In order to verify the release, you'll need to have `gpg` or `gpg2` installed on your system. Once you've obtained a copy (and hopefully verified that as well), you'll first need to import the keys that have signed this release if you haven't done so already:

``` bash
gpg --keyserver hkps://keys.openpgp.org --recv-keys 44F0AAEB77F373747E3D5444885822EED3A26A6D
```

Once you have his PGP key you can verify the release (assuming `manifest-v7.0.0.txt` and `manifest-v7.0.0.txt.sig` are in the current directory) with:

``` bash
gpg --verify manifest-v7.0.0.txt.sig manifest-v7.0.0.txt
```

You should see the following if the verification was successful:

``` bash
gpg: Signature made Fri 13 Sep 2024 08:06:52 AM -03
gpg:                using RSA key 44F0AAEB77F373747E3D5444885822EED3A26A6D
gpg: Good signature from "greenart7c3 <greenart7c3@proton.me>"
```

That will verify the signature on the main manifest page which ensures integrity and authenticity of the binaries you've downloaded locally. Next, depending on your operating system you should then re-calculate the sha256 sum of the binary, and compare that with the following hashes:

``` bash
cat manifest-v7.0.0.txt
```

## Older versions

Release notes for previous versions live in [docs/changelogs](docs/changelogs/README.md).
