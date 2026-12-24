# Remote Access Authentication: Overview

This is a short overview of how the host's web server (port 8080) authenticates remote devices.
The rules, with IDs for testing, are in `doc/Authentication_Behaviour.md`. The signature format is in
`doc/NetworkDatasourcePairing.md`. The reasons for the design are in `doc/Authentication_Comparison_and_Merge_Plan.md`.

## Summary

* **Local requests** (the host's own app and the watch) need no credential.
* **Remote requests** to the data need a signed credential when *Require Authentication* is on (the default).
  The page itself is served without one, and shows a PIN form until it is paired.
* A **web browser** and a **Network Data Source** pair in the same way, with a 6-digit PIN shown on the host
  (*Add a remote device - Show a 6-digit PIN*) (valid 60 seconds, used once), or (Network Data Source only) by scanning a QR code on the host.
  Either way the device gets an id and a 256-bit key, and signs every request with it.
* All paired devices are listed on the Remote Access settings page. Each one can be removed, or all can be removed (*Log Out All*).
* *Require Authentication* (on by default) is the only remote-access switch. When it is off, other devices connect without pairing, and the pairing items on the Remote Access page are hidden.

## Where things are stored

| Item | Location |
|---|---|
| Paired devices (host) | `osd_paired_devices` preferences file, encrypted. Keys are encrypted with a Keystore key. |
| Browser key (browser) | `localStorage` key `osd_credential` (id and key). Not a cookie, so the key is never sent by the browser except inside the signature. |
| Network Data Source credential | `osd_pairing_credential` preferences file on the receiving phone (`ClientCredentialStore`), encrypted. |
| Data-sharing login token | Preference `webApiAuthToken`. This is for the remote data-sharing API and is **not** used by the web server. |

## Limitations

* Traffic is plain HTTP, so requests and responses can be read by anyone on the same network. A signed request cannot be replayed, but the key is sent once, in the clear, when a device pairs.
* A lost Keystore key (for example after a restore from backup) makes the stored credentials unusable. Devices must pair again.
* The page is served without a credential. It contains no data, but anyone on the network can read its code.
* Any app on the host device can reach the server without a credential, because local requests are exempt.

## More detail

* `doc/Authentication_Behaviour.md`: the numbered rules and tests.
* `doc/NetworkDatasourcePairing.md`: the signature and the pairing steps.
* `doc/Authentication_Comparison_and_Merge_Plan.md`: why the design is what it is.
