# Local socket signer (NIP-5F)

Amber Desktop can sign for command-line tools such as nak, ngit, scripts and AI
agents over a local Unix domain socket. It follows NIP-5F, which keeps the wire
format of the closed draft
([nostr-protocol/nips#1862](https://github.com/nostr-protocol/nips/pull/1862))
and adopts NIP-55's account model: a tool logs in with `get_public_key`, where
you pick the account, then names the account in every request.

You configure every account once in Amber. Any tool on the machine can then use
them without its own key storage, relay setup or pairing string. Every request
still goes through Amber's normal approval and permission system.

It's always on: Amber starts the socket at launch.

## Contents

- [Why a socket](#why-a-socket)
- [Where the socket is](#where-the-socket-is)
- [Session walkthrough](#session-walkthrough)
- [Message format](#message-format)
- [Methods](#methods)
- [Logging in](#logging-in)
- [The tool secret](#the-tool-secret)
- [Approval and permissions](#approval-and-permissions)
- [Errors](#errors)
- [Security model](#security-model)
- [Writing a client](#writing-a-client)
- [How it works inside Amber](#how-it-works-inside-amber)
- [Testing](#testing)

## Why a socket

- **Local only.** The socket is a file on your disk with owner-only permissions.
  No relay sees the requests, and nothing is exposed on the network.
- **Fast.** NIP-46 sends each request as an encrypted kind-24133 event through a
  relay and waits for the reply event. A request over the socket is a local
  read and write.
- **Works offline.** No relays are needed.
- **Configure once.** One Amber serves every tool and every account.
- **Cross-platform.** AF_UNIX sockets work on Linux, macOS and Windows 10 and
  later. The desktop app runs on JDK 21, which supports them on all three.

## Where the socket is

| Build                            | Path                                     |
| -------------------------------- | ---------------------------------------- |
| Release (installed app)          | `~/.local/share/nostr/signer.sock`       |
| Debug (`./gradlew :desktop:run`) | `~/.local/share/nostr/signer-debug.sock` |

The path is the same on every OS. On Windows `~` is the user profile folder,
for example `C:\Users\you\.local\share\nostr\signer.sock`. Clients should use
`$NOSTR_SIGNER_SOCKET` instead when it is set.

What happens to the file:

- **Start:** Amber creates `~/.local/share/nostr/` with mode `0700` and the
  socket with mode `0600`.
- **Stop:** Amber deletes the socket when the app exits.
- **Leftover file:** a socket file left behind by a crash is replaced.
- **Path already in use:** if another program is listening on that path,
  Amber doesn't take it over and logs it.

The socket stays open while Amber is locked. Requests made while it's locked
are answered with error `10` ("signer locked") instead of hanging.

## Session walkthrough

First run of a tool:

```
tool                                      Amber
  |  connect to signer.sock                 |
  |<-- {"name":"Amber","supported_methods":[...]}       handshake
  |--> {"client":"nak"}                                  hello
  |--> {"id":"1","method":"get_public_key","params":[]}
  |                                         |  login prompt: you pick an account
  |<-- {"id":"1","result":"<hex pubkey>","secret":"<64 hex>","error":null}
  |    (the tool saves the secret and the pubkey)
  |--> {"id":"2","method":"sign_event","params":[{...},"<hex pubkey>"]}
  |                                         |  stored permission → sign now
  |                                         |  denied → error 5
  |                                         |  no rule → approval prompt
  |<-- {"id":"2","result":{signed event},"error":null}
```

Every run after that:

```
  |<-- {"name":"Amber",...}
  |--> {"client":"nak","secret":"<saved secret>"}
  |--> {"id":"1","method":"ping","params":["<hex pubkey>"]}
  |<-- {"id":"1","result":"pong","error":null}            still logged in
```

## Message format

Each message is one JSON object on one line: UTF-8, ending in `\n`, at most
1 MiB. Public keys are always 64 lowercase hex characters; anything else,
including an npub, is error `3`.

**Handshake.** Amber sends it first:

```json
{"name":"Amber","supported_methods":["get_public_key","sign_event","nip04_encrypt","nip04_decrypt","nip44_encrypt","nip44_decrypt","nip44v3_encrypt","nip44v3_decrypt","decrypt_zap_event","ping","disconnect"]}
```

**Hello.** The client's first line, every field optional:

```json
{"client":"ngit","url":"https://ngit.dev","image":"https://ngit.dev/icon.png","secret":"<secret from the first login>"}
```

`client` and `url` are shown in the login prompt and under Applications
(`image` is saved on the app record), and none of them are used for decisions;
[the secret](#the-tool-secret) identifies the tool. Only the first line can be
a hello: one sent after a request is answered as an invalid request. If a client
skips it and sends a request straight away, Amber treats it as an unnamed client
("Local client").

**Request:**

```json
{"id":"<string or number>","method":"<method>","params":[...]}
```

**Response.** The `id` is echoed back as a string:

```jsonl
{"id":"1","result":"<value>","error":null}
{"id":"1","result":"<hex pubkey>","secret":"<64 hex>","error":null}
{"id":"1","result":null,"error":{"code":5,"message":"user rejected"}}
```

The form with `secret` only appears on the login that issued it. An error that
can't be matched to a request (a line that isn't JSON or has no valid `id`, a
late hello, a line over 1 MiB) has `"id":null`.

**Rules for clients:**

- **Requests can overlap.** A client can send more requests while an earlier
  one is still waiting for approval. Answers come back as each one finishes, so
  match them by `id`, not by order.
- **One-shot pipes work for answers that need no prompt.** A client can send
  everything and then close its sending side, as `echo … | nc -U` does. Amber
  still answers every request it already received before closing the
  connection. Amber can't tell a half-close from a tool that exited, so a
  request that would need a prompt is answered at once with error `10`
  "connection closed before approval" instead of waiting. Keep the
  connection open until the answers you're waiting for arrive.
- **Many clients at once.** Each connection is a separate session. Prompts
  from different tools queue side by side, and each answer goes back only to
  the connection that asked.

## Methods

The account a request acts as is its last param, and is required (optional for
`ping`). There is no default account.

| Method              | Params                                             | Result                             | Asks you |
| ------------------- | -------------------------------------------------- | ---------------------------------- | -------- |
| `get_public_key`    | `[permissions?]`                                   | hex pubkey; logs the tool in       | always   |
| `ping`              | `[pubkey?]`                                        | `"pong"`                           | never    |
| `disconnect`        | `[pubkey]`                                         | `true`                             | never    |
| `sign_event`        | `[template, pubkey]`                               | the signed event (object)          | maybe    |
| `nip04_encrypt`     | `[peer, plaintext, pubkey]`                        | ciphertext                         | maybe    |
| `nip04_decrypt`     | `[peer, ciphertext, pubkey]`                       | plaintext                          | maybe    |
| `nip44_encrypt`     | `[peer, plaintext, pubkey]`                        | ciphertext                         | maybe    |
| `nip44_decrypt`     | `[peer, ciphertext, pubkey]`                       | plaintext                          | maybe    |
| `nip44v3_encrypt`   | `[peer, kind, scope, base64 plaintext, pubkey]`    | ciphertext                         | maybe    |
| `nip44v3_decrypt`   | `[peer, kind, scope, ciphertext, pubkey]`          | base64 plaintext                   | maybe    |
| `decrypt_zap_event` | `[zap request event, pubkey]`                      | the decrypted zap request (object) | maybe    |

The NIP-44 v3 and zap methods are Amber's own; like the rest, they only work
for an account the tool is logged in to.

- **`ping`** answers `"pong"` if the tool is logged in to `pubkey`, else error
  `4`. Without `pubkey` it only checks that Amber is up.
- **`disconnect`** logs the tool out of `pubkey`: its app for that account is
  deleted with all its remembered permissions, as if you had deleted it under
  Applications, and requests it still has waiting as that account end with
  error `4`. Its other logins stay. It answers `true` whether or not the tool
  was logged in.
- **`sign_event`** takes an object with exactly `kind`, `content`, `tags` and
  `created_at`. A JSON string, or a template with `pubkey`, `id`, `sig` or any
  other field, is error `3`. The result is the full signed event object.
- **NIP-44 v3** uses the same layout as Amber's NIP-46 bunker: `kind` is the
  context kind (a JSON number or a numeric string), `scope` the context scope
  string, and plaintext travels as base64 both ways. Grants are per context
  kind; the scope is shown in the prompt but is not part of the grant.

**Not implemented:** the draft's `list_public_keys` and any `connect` method.

## Logging in

`get_public_key` is the login, as in NIP-55, and it always asks.

- **The prompt** has an account picker (starting on the current account), the
  sign policy (basic, manual or full trust), a "delete after" time, and the
  permissions the tool asked for, which you can untick.
- **Permissions** are NIP-55 objects:
  `[{"type":"sign_event","kind":1},{"type":"nip44_encrypt"}]`. A `sign_event`
  without a kind, or a `nip` Amber doesn't know, is dropped, as for a
  `nostrconnect://` URI. A param that isn't an array of such objects is error
  `3`.
- **You approve it:** the tool is logged in to the account you picked, and the
  answer is that account's pubkey. Amber creates a "Local socket" app for it
  under Applications, or updates the one the tool already has in that account.
- **A tool already logged in** gets the same prompt: picking another account
  adds it, and picking one it has re-applies the policy and permissions you
  choose. A tool that wanted a particular account checks the pubkey it got.
- **Everything else** naming an account the tool isn't logged in to is error
  `4`, without a prompt. It's the same error whether or not Amber has that
  account.

## The tool secret

A socket doesn't say which program is on the other end, so a tool's name can't
be trusted. Any program running as you could claim to be `nak`. Amber
identifies tools by a secret instead.

- **Issued on the first login.** Amber generates a random 32-byte secret,
  returns it beside the pubkey, and stores only its SHA-256 hash on the app.
- **One secret per tool.** A tool that sends its secret and logs in to
  another account keeps it, and no new secret is returned. The same secret
  covers all its logins.
- **Presented in every later hello.** `{"client":"nak","secret":"…"}` makes
  the tool logged in to every account it logged in to with that secret. The
  name it uses doesn't matter.
- **The name alone gets you nothing.** A connection without a known secret is
  logged in nowhere. A guessed, made-up or forgotten secret counts as none:
  logging in issues a real one.
- **Concurrent first runs.** Two connections of a tool that log in for the
  first time at once get separate secrets. Clients should do their first login
  one process at a time.
- **Treat it like a password.** Store it only where your user can read it, for
  example in a `0600` config file. To revoke it, delete the app under
  Applications, or have the tool call `disconnect`.

## Approval and permissions

After login, a tool's requests are checked against its app's stored
permissions, exactly like a NIP-46 connection:

| Stored rule                     | What happens                                                            |
| ------------------------------- | ----------------------------------------------------------------------- |
| allow (until a time, or always) | answered immediately                                                    |
| deny                            | answered with error `5`                                                 |
| none                            | an approval prompt in Incoming requests, with a notification if enabled |

Your choice can be remembered for a set time or always. Encryption and
decryption grants are scoped by content type, as on Android. NIP-44 v3 grants
are scoped by context kind only, not by the scope string.

**Pending requests** expire after 10 minutes. If one is dropped instead of
being answered, the tool still gets a reply:

| Reason                           | Error                                                            |
| -------------------------------- | ---------------------------------------------------------------- |
| Expired                          | `5` "request expired"                                            |
| App deleted, or `disconnect`     | `4`                                                              |
| Account removed from Amber       | `4` "account removed" (`5` for a waiting `get_public_key` login) |
| Amber locked                     | `10` "signer locked"                                             |
| Sending side closed              | `10` "connection closed before approval"                         |

If the tool disconnects, or closes its sending side, its pending prompts are
removed. Other tools' prompts stay.

**Activity** for each tool is recorded in its app history. Requests also
appear in the account log as `socket` / `local-signer`.

## Errors

| Code | Meaning                                            | Examples                                                                                                                   |
| ---- | -------------------------------------------------- | -------------------------------------------------------------------------------------------------------------------------- |
| 1    | Invalid request                                    | not JSON, missing `id` or `method`, line over 1 MiB, a hello after the first line                                          |
| 2    | Method not supported                               | `sign_psbt`, `connect`, `list_public_keys`                                                                                 |
| 3    | Invalid params                                     | missing account, an npub or upper-case key, a bad event template, a v3 kind that isn't a number, undecryptable ciphertext |
| 4    | Not logged in to that account, or it doesn't exist | no login for that account, an app deleted or disconnected while a request waited                                          |
| 5    | Declined, or nobody answered                       | rejected prompt, a remembered "deny" rule, a prompt left to expire, `get_public_key` with no accounts in Amber             |
| 10   | Internal error, or signer locked                   | signer locked, connection closed before approval                                                                           |

Malformed requests are reported first, before lock or account checks, so a
typo gets code 1, 2 or 3 even while Amber is locked. Every other request,
`ping` included, gets `10` while Amber is locked.

## Security model

- **Same user only.**
  - Socket file: `0600`, inside a `0700` directory.
  - Linux and macOS: Amber also checks the connecting process's credentials
    (`SO_PEERCRED`) and drops connections from other OS users.
  - Windows: no peer credentials. The ACLs on the user profile folder do the
    same job.
- **No impersonation by name.** A logged-in tool is identified by its secret,
  never by its name, URL or image.
- **No account discovery.** A tool learns only the accounts you pick for it.
  Error `4` is the same for an account it doesn't hold and one Amber doesn't
  have, and `disconnect` always answers `true`.
- **Nothing signs without your approval.** Any process running as you can
  connect, but it only gets what you approve, or what an earlier "remember"
  choice allows for its secret.
- **Abuse is bounded.** Bounded 1 MiB message buffers guard the socket reader,
  and a request from a tool that isn't logged in is answered once without a
  prompt, so a looping or hostile client cannot make Amber spin up unbounded
  work.
- **Keys never leave Amber.** Tools get signatures, ciphertexts and plaintexts,
  never keys.
- **Locked means locked.** While the passphrase lock is on, key material isn't
  in memory and every request fails with `10`.
- **Debug builds stay separate.** `:desktop:run` uses `signer-debug.sock`, so a
  development build never answers for, or takes over, the installed app.
- **Limits.** Programs running as the same user can read each other's files,
  secrets included. Amber doesn't yet bind a secret to the executable it was
  issued to; only OS isolation (separate users, sandboxes) fully separates
  programs.

## Writing a client

Minimal Python client that logs in once and reuses its secret and pubkey:

```python
import json, os, socket

SOCK = os.environ.get("NOSTR_SIGNER_SOCKET") or os.path.expanduser("~/.local/share/nostr/signer.sock")
STATE = os.path.expanduser("~/.config/my-tool/signer.json")   # keep it 0600

s = socket.socket(socket.AF_UNIX, socket.SOCK_STREAM)
s.connect(SOCK)
f = s.makefile("rw", encoding="utf-8")

def call(id, method, *params):
    f.write(json.dumps({"id": id, "method": method, "params": list(params)}) + "\n")
    f.flush()
    return json.loads(f.readline())

json.loads(f.readline())                                  # handshake
state = json.load(open(STATE)) if os.path.exists(STATE) else {}
hello = {"client": "my-tool"}
if "secret" in state:
    hello["secret"] = state["secret"]
f.write(json.dumps(hello) + "\n")

if "pubkey" not in state or call("1", "ping", state["pubkey"]).get("error"):
    reply = call("2", "get_public_key", [{"type": "sign_event", "kind": 1}])  # asks in Amber
    state["pubkey"] = reply["result"]
    state["secret"] = reply.get("secret", state.get("secret"))
    os.makedirs(os.path.dirname(STATE), exist_ok=True)
    fd = os.open(STATE, os.O_WRONLY | os.O_CREAT | os.O_TRUNC, 0o600)
    os.write(fd, json.dumps(state).encode())
    os.close(fd)

event = {"kind": 1, "content": "hello", "tags": [], "created_at": 1700000000}
print(call("3", "sign_event", event, state["pubkey"])["result"])
```

From a shell:

```bash
socat - UNIX-CONNECT:$HOME/.local/share/nostr/signer.sock
{"client":"socat"}
{"id":"1","method":"get_public_key","params":[]}
{"id":"2","method":"sign_event","params":[{"kind":1,"content":"hi","tags":[],"created_at":1700000000},"<pubkey from 1>"]}
```

## How it works inside Amber

| File                          | Role                                                                                                                                                          |
| ----------------------------- | ------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| `core/LocalSignerProtocol.kt` | Wire format: the method table, param checks, mapping calls onto Quartz NIP-46 `BunkerRequest`s, responses (including the `secret` field), error codes. No I/O. |
| `core/LocalSigner.kt`         | The server: starting and stopping the socket, the peer check, one session per connection, login, logout and secret handling, the per-request flow.            |
| `core/BunkerEngine.kt`        | Shared with NIP-46: `computeResult` (sign, encrypt, decrypt, v3), `lookupPermission`, the `pending` queue.                                                    |
| `core/BunkerApproval.kt`      | Shared with NIP-46: `approve`/`reject`. A socket login answers with the picked account and reuses the tool's app in it.                                       |
| `core/Models.kt`              | `AppRecord.transport` (`"nip46"` or `"socket"`) and `socketSecretHash`.                                                                                       |

**Request flow.** For each line, `LocalSigner` does the following.

1. Parse the line and check the params (`LocalSignerProtocol.toCall`). The
   event template becomes the JSON string NIP-46 uses.
2. Check the lock.
3. By method:
   - **`get_public_key`:** pick the secret (the hello's, if any app has its
     hash, else one issued for this connection) and queue a **connect**
     `PendingBunkerRequest` with no relays, the secret's hash, the hello's
     name, URL and image, the requested permissions and an account picker.
     Once you approve, the answer carries the picked account's pubkey, and the
     tool's response carries the secret if it was just issued.
   - **`ping`, `disconnect`:** look up the tool's app in the named account by
     the secret's hash; answer, or delete it.
   - **Everything else:** find the app the same way (error 4 if there is
     none), run `BunkerEngine.computeResult`, then `lookupPermission` and
     `isRemembered`: allow (answer now and write the history), deny (error 5)
     or ask (queue a `PendingBunkerRequest` whose `responder` writes the
     answer back to this connection).

When you approve or reject in the UI, `doApprove`/`doReject`
(`core/BunkerApproval.kt`) update permissions and history as for any
connection. They then call the request's `responder` instead of publishing a
kind-24133 event. They never set relays or per-connection keys on socket apps,
and they store the secret hash on new socket apps. `dropPending` answers
waiting socket clients when requests are removed without a decision.

**Queue ids.** Requests are queued under `socket-<session>-<seq>-<client id>`.
This keeps ids from different clients, or a client that reuses ids, from
colliding in the queue. A disconnect drops exactly that session's entries.

## Testing

- `LocalSignerProtocolTest`: parsing, the method table, the required account
  param, hex-only keys, the event template, login permissions, error codes and
  response shapes.
- `LocalSignerTest`: an end-to-end run over a real socket against the real
  approval queue, with no relays. It covers:
  - socket permissions
  - login, then remembered signing
  - login permissions, and the hello's URL and image
  - rejection
  - refusal without login, the same for unknown accounts
  - `ping` and `disconnect`
  - adding an account under the same secret, and re-login without a duplicate app
  - secret handout, reuse and impersonation attempts
  - NIP-44 v3 round trip with per-kind prompts
  - overlapping requests
  - eight clients queuing prompts at the same instant
  - dropped requests
  - tools that exit with a prompt open
  - half-closed clients, with and without prompts
  - leftover and in-use socket files

```bash
./gradlew :desktop:test --tests '*LocalSigner*'
```
