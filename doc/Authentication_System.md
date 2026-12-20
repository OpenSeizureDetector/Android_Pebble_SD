# Remote Access Authentication: Overview

This is a short overview of how the host's web server (port 8080) authenticates remote clients.
The exact rules, with IDs for testing, are in `doc/Authentication_Behaviour.md`. The comparison
with the QR-code pairing branch and the plan to merge it are in
`doc/Authentication_Comparison_and_Merge_Plan.md`.

## Summary

* **Local requests** (loopback address, the host's own app and the watch) need no credential.
* **Remote requests** need a credential when *Require Authentication* is on (the default).
* A remote **browser** gets a token by entering a **6-digit PIN** shown on the host's Connect screen.
  The PIN is valid for 60 seconds and can be used once. The token is a 32-character hexadecimal string.
* A **Network Data Source** pairs by scanning a QR code shown on the host, or by entering the same PIN.
  Either way it gets the same device credential: an id and a 256-bit key that signs each request.
* All paired browsers and devices are listed on the Remote Access settings page. Each one can be removed, or all can be removed (*Log Out All*).
* *Enable Remote Access* (on by default) refuses every remote request when it is turned off.

## Where things are stored

| Item | Location |
|---|---|
| Browser entries and device entries | `osd_paired_devices` preferences file, encrypted (browser tokens stored as SHA-256 hashes, device keys encrypted with a Keystore key) |
| Browser token (client side) | Cookie `session_token` (set by the server) and `localStorage` key `osd_token` |
| Network Data Source credential | `osd_pairing_credential` preferences file on the receiving phone (`ClientCredentialStore`), encrypted with a Keystore key |
| Data-sharing login token | Preference `webApiAuthToken`. This is for the remote data-sharing API and is **not** used by the web server. |

## Limitations

* Traffic is plain HTTP, so a token can be read by anyone on the same network.
* Tokens do not expire. They stay valid until removed.
* A lost Keystore key (for example after a restore from backup) makes the stored credentials unusable. Devices must pair again.
* Any app on the host device can reach the server without a token, because local requests are exempt.

## More detail

* `doc/Authentication_Behaviour.md`: the numbered rules and tests.
* `doc/NetworkDatasourcePairing.md`: the signed-credential protocol and the pairing steps.
* `doc/Authentication_Comparison_and_Merge_Plan.md`: why the design is what it is.
