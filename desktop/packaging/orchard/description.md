Amber Desktop is a Nostr event signer (NIP-46 remote bunker and NIP-5F local
socket signer) that keeps your private keys segregated in a dedicated
passphrase-protected application.

Features:

- Multiple Nostr accounts with mandatory Argon2id passphrase encryption and
  freedesktop Secret Service second-factor integration
- Fine-grained per-application and per-event-kind approval rules, time-bound
  grants, activity history, and relay logs
- Connect web and desktop clients via `bunker://` and `nostrconnect://` URIs,
  the built-in local relay (`ws://127.0.0.1:7777`), or the NIP-5F local socket
  signer (`~/.local/share/nostr/signer.sock`)
- Built-in Tor (Arti) or external SOCKS5 proxy support
- Native desktop notifications with Approve/Reject quick actions and system
  tray integration
