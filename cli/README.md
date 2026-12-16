# Amber CLI

A command-line NIP-46 client. It lets any script, app or agent on your computer
ask Amber to sign a Nostr event and get the signed event back.

It **holds no accounts and no keys of yours**: it only keeps the connections you
paired with Amber, and Amber (the desktop app on this computer, or the app on
your phone) decides every request with its normal approval and permission flow.

## Install

Every [GitHub release](https://github.com/greenart7c3/Amber/releases) ships a
self-contained archive for Linux, macOS and Windows with a trimmed Java runtime
bundled — **no Java installation is required**.

| Platform | Download |
| --- | --- |
| Linux (x86\_64) | `amber-cli-<version>-linux-x86_64.tar.gz` |
| macOS (Apple Silicon) | `amber-cli-<version>-macos-arm64.tar.gz` |
| macOS (Intel) | `amber-cli-<version>-macos-x86_64.tar.gz` |
| Windows (x64) | `amber-cli-<version>-windows-x86_64.zip` |

Keep the extracted directory intact: the launcher runs the Java runtime bundled
beside it, so copying `amber` or `amber.exe` out on its own will not start.
Symlinking the launcher (Linux/macOS) or adding the extracted folder to `PATH`
(Windows) lets you run `amber` from anywhere.

### Linux

```bash
tar xzf amber-cli-<version>-linux-x86_64.tar.gz
./amber-cli/bin/amber --version

# Optional: keep the directory and symlink the launcher onto your PATH
mkdir -p ~/.local/opt ~/.local/bin
rm -rf ~/.local/opt/amber-cli
mv amber-cli ~/.local/opt/amber-cli
ln -sf ~/.local/opt/amber-cli/bin/amber ~/.local/bin/amber
```

Make sure `~/.local/bin` is in your `PATH`, then verify with `amber --version`.

**Nix / NixOS (`x86_64-linux` and `aarch64-linux`):**

```bash
nix run github:greenart7c3/Amber#amber-cli -- --version
nix profile install github:greenart7c3/Amber#amber-cli
```

### macOS

```bash
tar xzf amber-cli-<version>-macos-arm64.tar.gz     # or macos-x86_64 on Intel
# Builds are ad-hoc signed and not notarized; clear browser quarantine:
xattr -dr com.apple.quarantine amber-cli.app
./amber-cli.app/Contents/MacOS/amber --version

# Optional: keep the bundle and symlink the launcher onto your PATH
mkdir -p ~/.local/opt ~/.local/bin
rm -rf ~/.local/opt/amber-cli.app
mv amber-cli.app ~/.local/opt/amber-cli.app
ln -sf ~/.local/opt/amber-cli.app/Contents/MacOS/amber ~/.local/bin/amber
```

Make sure `~/.local/bin` is in your `PATH` (or symlink into
`/usr/local/bin/amber`), then verify with `amber --version`.

### Windows

Extract `amber-cli-<version>-windows-x86_64.zip` to a permanent directory (for
example `%LOCALAPPDATA%\amber-cli`) and verify in PowerShell:

```powershell
Expand-Archive amber-cli-<version>-windows-x86_64.zip -DestinationPath "$env:LOCALAPPDATA" -Force
& "$env:LOCALAPPDATA\amber-cli\amber.exe" --version
```

To run `amber` from any terminal, add `%LOCALAPPDATA%\amber-cli` to your user
`PATH` (in **System Properties → Environment Variables → User variables →
Path**, or via PowerShell):

```powershell
$dir = "$env:LOCALAPPDATA\amber-cli"
$parts = @(([Environment]::GetEnvironmentVariable("Path", "User") -split ";") | Where-Object { $_ })
if ($parts -notcontains $dir) {
    [Environment]::SetEnvironmentVariable("Path", (($parts + $dir) -join ";"), "User")
}
```

Open a new terminal and run `amber --version`. Because the binary is unsigned,
Windows Defender SmartScreen may prompt on first run (**More info → Run
anyway**).

### From source

Requires JDK 21:

```bash
./gradlew :cli:packageCli          # builds the archive in cli/build/distributions/
./gradlew :cli:run --args="help"   # runs directly without packaging
```

On Windows, use `.\gradlew.bat` instead of `./gradlew`.

## Pairing (once, needs a human)

**With a bunker URI** — in Amber, open the connection's details, copy the
`bunker://` URI, then:

```bash
amber login 'bunker://<connection-pubkey>?relay=wss://...&secret=...'
```

The URI contains the connection's secret. On a shared machine, pass `-` and
pipe it in instead, so the secret stays out of the process list and your shell
history:

```bash
amber login - < bunker-uri.txt
```

**Without one** — let the CLI print a `nostrconnect://` URI and a QR code, then
paste or scan it into Amber and approve the connection there:

```bash
amber connect --qr
# ask up front for what the scripts need, so later requests do not prompt:
amber connect --perms 'sign_event:1,sign_event:30023,nip44_encrypt'
```

Both save the connection and print the hex public key Amber signs with. Use
`--profile NAME` (or `AMBER_PROFILE`) to keep several connections apart, e.g. one
for work scripts and one for an agent.

## Commands

| Command | What it does |
| --- | --- |
| `amber connect [--relay URL]... [--name N] [--perms LIST] [--qr] [--open]` | print a `nostrconnect://` URI/QR, wait for Amber's approval, save the connection |
| `amber login <bunker://…>` | pair with a bunker URI from Amber |
| `amber sign-event [JSON \| -]` | sign an event, print the signed event |
| `amber get-public-key` | print the hex key Amber signs with |
| `amber nip44-encrypt\|nip44-decrypt\|nip04-encrypt\|nip04-decrypt <pubkey> [TEXT \| -]` | NIP-44 / NIP-04 with anyone |
| `amber ping` | check that Amber answers |
| `amber status` | the saved connection and whether it answers right now |
| `amber switch-relays [--all]` | NIP-46 `switch_relays`: fetch updated relays from Amber and save them |
| `amber logout` | NIP-46 logout and delete the saved connection |
| `amber help [command]` | the full reference, also written for agents |

Global flags: `--profile NAME`, `--timeout SECONDS` (default 120: an approval
may need a human), `--json` (one result object), `--verbose`.

```bash
amber sign-event '{"kind":1,"content":"hello","tags":[]}'
echo '{"kind":30023,"content":"# post","tags":[]}' | amber sign-event -
amber --json get-public-key            # {"ok":true,"result":"<hex>"}
```

Results go to stdout and nothing else; instructions, warnings and QR codes go to
stderr, so `amber sign-event ... | jq .` just works.

## Exit codes

| Code | Meaning |
| --- | --- |
| 0 | success |
| 1 | error: invalid answer, broken saved file, I/O |
| 2 | bad usage: unknown command or option, missing input, invalid JSON |
| 3 | not paired for this profile (`login` or `connect` first) |
| 4 | refused: rejected in Amber, or Amber has no grant for it |
| 5 | timeout: Amber offline, or still waiting for a human |
| 6 | unreachable: no relay accepted a connection |

## Where state lives

`$AMBER_CLI_HOME`, or `~/.config/amber-cli` (`%APPDATA%\amber-cli` on Windows),
holding `connections.json` encrypted with AES-256-GCM. The key lives in the OS
credential store — macOS Keychain, Windows Credential Manager, a freedesktop
Secret Service — and, on a host with none running, in a `0600` key file beside
it. Another app cannot read the saved client keys; and those keys alone cannot
sign anything, because Amber approves every request.

That choice is made when the key is first saved and recorded in a `key-store`
file beside it, so a Secret Service that starts later (a desktop login, another
D-Bus environment under cron or systemd) does not lock the saved connections
out. `AMBER_CLI_KEY_STORE=file` or `=keyring` picks the backend explicitly, over
the recorded one. A locked credential store (a GNOME login keyring waiting for
its unlock prompt) is waited on for `--timeout` seconds, then the command exits
with code 5 instead of hanging; it never switches to the key file on its own.

Relays for `connect` default to the same list Amber itself uses
(`wss://auth.nostr1.com/`, `wss://bucket.coracle.social/`,
`wss://nrs.primal.net/`, `wss://relay.nip46.com/`), plus the local relay of a
running Amber (`ws://127.0.0.1:7777`, or `:7778` for a debug build) when that
port answers, so pairing and signing work with no public relay at all.

## Troubleshooting

- **Code 5 / "a human may need to approve"** — open Amber, approve the pending
  request (or grant it "always"), then run the command again. Pairing with
  `--perms` and remembering approvals in Amber avoids the prompts.
- **Code 4** — the request was rejected, or the connection was deleted in Amber.
  Pair again with `amber login` / `amber connect --force`.
- **Code 6** — no relay answered. Check `--relay` values, and that Amber is
  running with its relays connected.
- **`pure virtual method called` on stderr on some Linux hosts** — a message
  from the JDK's `jpackage` launcher on certain distributions, printed before
  the CLI runs; the command still works and exits with its real code.
