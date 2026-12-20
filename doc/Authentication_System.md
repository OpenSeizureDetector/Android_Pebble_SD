# Remote Access Authentication: Overview

This is a short overview of how the host's web server (port 8080) authenticates remote clients.
The exact rules, with IDs for testing, are in `doc/Authentication_Behaviour.md`. The comparison
with the QR-code pairing branch and the plan to merge it are in
`doc/Authentication_Comparison_and_Merge_Plan.md`.

## Summary

* **Local requests** (loopback address, the host's own app and the watch) need no credential.
* **Remote requests** need a token when *Require Authentication* is on (the default).
* A remote browser or the Network Data Source gets a token by entering a **6-digit PIN**
  shown on the host's Connect screen. The PIN is valid for 60 seconds and can be used once.
* The token is a 32-character hexadecimal string, generated with `SecureRandom`.
* Remote devices are listed on the Remote Access settings page. Each one can be removed, or all can be removed (*Log Out All*).
* *Disable Remote Access* refuses every remote request.

## Where things are stored

| Item | Location |
|---|---|
| Issued tokens | Preference `webRemoteClients` (JSON list of id, token, label, creation time) |
| Browser token | Cookie `session_token` (set by the server) and `localStorage` key `osd_token` |
| Network Data Source token | Preference `networkDataSourceAuthToken` on the receiving phone |
| Data-sharing login token | Preference `webApiAuthToken`. This is for the remote data-sharing API and is **not** used by the web server. |

## Limitations

* Traffic is plain HTTP, so a token can be read by anyone on the same network.
* Tokens do not expire. They stay valid until removed.
* Tokens are stored unencrypted in the app's preferences. This is planned to change (see the merge plan).
* Any app on the host device can reach the server without a token, because local requests are exempt.

## Future work

The merge plan covers QR-code pairing for the Network Data Source (signed requests, encrypted
storage), and the remaining items in the known-gaps list in `Authentication_Behaviour.md`.
