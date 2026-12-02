# Changelog

## Amber 7.0.0-pre7

### Android

- New: add a Refresh all profiles button to the account sheet and the default profile relays screen, which fetches every account's name and picture now, whatever the fetch interval says
- New: add an "Add app" launcher shortcut that opens Add a new application
- New: accept NIP-55 requests and replies too large for an Intent or the ContentProvider by streaming them through Amber's own content provider (`payload_uri`, `payload_in_uri`, `result_uri`), and let a query hand its staged payload to the Intent with `retain_payload=1`
- Add labels for PAFF's P2P node identity (27240) and ownership (27241) event kinds
- Fetch the profiles of accounts shown together in one request per relay, and show a profile as soon as any relay sends it
- Show NIP-44 v3 payloads that are not readable text as "Binary data (N bytes)" with a hex preview instead of garbled text
- Show relay status in plain words in the relay notification, listing only relays that are offline or failing, and show each relay's ping, sent, failed and error counts on the Active relays screen
- Show a progress indicator while a request is still being read instead of "Nothing to approve yet"
- Show a warning dialog instead of a short toast when a reply is too large to return to the app, and only save the approval once the reply is delivered
- Fix Amber closing after a fingerprint or face that does not match
- Fix crashes when receiving or replying to very large NIP-55 intents and ContentProvider requests
- Fix a launcher shortcut opened while the biometric/PIN lock is showing being lost
- Fix a bunker request being handled twice when relays deliver it at the same moment
- Update Quartz to 2.32.1, Arti to 2.8.0, Compose UI to 1.13 and the rest of the dependency stack

### Desktop

- New: unlock Amber with Windows Hello (PIN, fingerprint or face) on Windows 10/11, with the passphrase as a fallback
- New: add a Refresh all profiles button to the settings, which fetches every account's name and picture now
- Fetch the profiles of all accounts in one request per relay
- Add labels for PAFF's P2P node identity (27240) and ownership (27241) event kinds
- Show NIP-44 v3 payloads that are not readable text as "Binary data (N bytes)" with a hex preview instead of garbled text
- Fix the app keeping about 400 MB of memory it no longer used after setting the passphrase or unlocking
- Update Quartz to 2.32.1, Arti to 2.8.0, dbus-java to 5 and the rest of the dependency stack

### CLI

- Update Quartz to 2.32.1 and the rest of the dependency stack

Download it with [Zapstore](https://zapstore.dev/apps/com.greenart7c3.nostrsigner), [Obtainium](https://github.com/ImranR98/Obtainium), [f-droid](https://f-droid.org/packages/com.greenart7c3.nostrsigner) or download it directly in the [releases page](https://github.com/greenart7c3/Amber/releases/tag/v7.0.0-pre7)

If you like my work consider making a [donation](https://greenart7c3.com)

## Verifying the release

In order to verify the release, you'll need to have `gpg` or `gpg2` installed on your system. Once you've obtained a copy (and hopefully verified that as well), you'll first need to import the keys that have signed this release if you haven't done so already:

``` bash
gpg --keyserver hkps://keys.openpgp.org --recv-keys 44F0AAEB77F373747E3D5444885822EED3A26A6D
```

Once you have his PGP key you can verify the release (assuming `manifest-v7.0.0-pre7.txt` and `manifest-v7.0.0-pre7.txt.sig` are in the current directory) with:

``` bash
gpg --verify manifest-v7.0.0-pre7.txt.sig manifest-v7.0.0-pre7.txt
```

You should see the following if the verification was successful:

``` bash
gpg: Signature made Fri 13 Sep 2024 08:06:52 AM -03
gpg:                using RSA key 44F0AAEB77F373747E3D5444885822EED3A26A6D
gpg: Good signature from "greenart7c3 <greenart7c3@proton.me>"
```

That will verify the signature on the main manifest page which ensures integrity and authenticity of the binaries you've downloaded locally. Next, depending on your operating system you should then re-calculate the sha256 sum of the binary, and compare that with the following hashes:

``` bash
cat manifest-v7.0.0-pre7.txt
```

## Older versions

Release notes for previous versions live in [docs/changelogs](docs/changelogs/README.md).
