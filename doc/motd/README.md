# Message of the day (MOTD)

The main display can show a small icon at the right of the **system status** box:

* an **info** icon when there is an unread information message,
* an **alarm (warning triangle)** icon when there is a security-relevant notice
  (it takes precedence if both are present),
* nothing at all when there is nothing unread.

Tapping the icon shows the messages. There is deliberately no pop-up and no sound, to avoid
"MOTD fatigue" and to keep the alarm path completely untouched.

## How it works

1. The messages are static files on the OSD server, **one file per language**, plus a detached
   signature for each file:

   ```
   https://osdapi.org.uk/static/motd/motd_en.json        motd_en.json.sig
   https://osdapi.org.uk/static/motd/motd_fr.json        motd_fr.json.sig
   https://osdapi.org.uk/static/motd/motd_de.json        ...
   ```

   `motd_en.json` is mandatory: it is used for every language that has no file of its own
   (or whose file fails verification).  The base URL is `MotdConfig.BASE_URL`.
2. A WorkManager job (`MotdWorker`) fetches the file for the phone's language about once a day,
   and shortly after the main display is shown if the last fetch was more than 6 hours ago.
   It only runs while the phone is online (WorkManager network constraint), has 5 s timeouts, a
   64 KB size cap, and fails silently.  A failed or invalid download never replaces the cached copy.
3. The verified file is cached on the phone.  **The icon is computed from the cache, not from the
   current network state**, so it does not flicker with connectivity and notices can be read offline.
   Never fetched yet (e.g. fresh install, never online) means no icon.
4. "Read" state is stored on the phone by message id, so it does not depend on the language.

Nothing in this feature touches the data source, the alarm logic or the alert sounds.

## File format (schema 1)

```json
{
  "schema": 1,
  "messages": [
    {
      "id": 12,
      "type": "security",
      "title": "Please update",
      "text": "Versions 5.1.0 to 5.1.5 can ...",
      "url": "https://www.openseizuredetector.org.uk/news",
      "minVersionCode": 200,
      "maxVersionCode": 216,
      "expires": "2027-03-01"
    }
  ]
}
```

| field | required | meaning |
|---|---|---|
| `id` | yes | Positive integer, **unique within the file and only ever increasing**. Identical in every language. |
| `type` | yes | `"info"` or `"security"`. |
| `title` | yes | 1-100 characters, plain text. |
| `text` | yes | Up to 2000 characters, plain text (no HTML or markdown is rendered). |
| `url` | no | `https` link on `osdapi.org.uk` or `openseizuredetector.org.uk` (or a sub-domain). Anything else is silently dropped by the app. Shown as a "More..." button. |
| `minVersionCode`, `maxVersionCode` | no | Inclusive range of app `versionCode`s (see `gradle.properties`) the message applies to. |
| `expires` | no | `YYYY-MM-DD`, valid through the end of that day (UTC). A malformed date counts as already expired. |

### Behaviour of the two types

* **info**: the icon disappears once the user has opened the messages once.
* **security**: opening the messages is *not* enough. The icon stays until the user presses
  **Dismiss security notice**, the message expires, or the user updates the app beyond
  `maxVersionCode`. Use the version range so people on fixed versions do not see warnings that
  do not apply to them.

The app remembers one number per type: the highest id the user has read (info) or dismissed
(security). A new message therefore needs a **higher id** than everything published before it.
To correct a message after publishing, publish it again under a new id and remove the old one.

## Translations

Each language is its own file, so translators never touch each other's work. Every file must contain
**the same ids with the same types** as `motd_en.json`. If a translation lags behind, delete the
language file for that release, or leave it out, and the English text is shown; for a security
notice that is better than showing nothing.

`validate_motd.py` checks this (and everything in the table above) before publishing:

```
./validate_motd.py /path/to/static/motd
```

## Signing

All files are signed with an ECDSA P-256 key. The app contains only the public key, so a
compromised web server cannot push a forged "security notice". Without a key compiled in, the app
accepts unsigned **info** messages only and discards every **security** message.

One-time setup (keep `motd_private.pem` offline and backed up; never commit it):

```
openssl ecparam -name prime256v1 -genkey -noout -out motd_private.pem
openssl ec -in motd_private.pem -pubout -outform DER | openssl base64 -A
```

Paste the printed single line into `MotdConfig.PUBLIC_KEY_B64`.

For every publication:

```
./sign_motd.sh motd_private.pem motd_en.json motd_fr.json motd_de.json
./validate_motd.py . --pubkey-b64 "<the same public key>" --require-signatures
```

and upload each `.json` together with its `.json.sig`. The signature covers the exact bytes of the
file, so **re-sign after every edit**, even of a single space.

If the private key is ever lost or leaked, a new app release with a new public key is needed;
old apps will ignore files signed with the new key.

## Privacy

The request contains no identifiers: a fixed user agent (not the default Android one, which
includes the device model), no cookies, no app version, no query string. The server can of course
see the phone's IP address and which language file was requested. The setting
**Show messages from the OpenSeizureDetector team** (default on) disables both the fetch and the icon.

## Testing

* `app/src/test/java/uk/org/openseizuredetector/motd/` contains JVM unit tests for parsing,
  state logic, signature verification and the fetch/fallback logic (against a local HTTP server).
* To try it on a phone, serve a folder with `python3 -m http.server`, temporarily point
  `MotdConfig.BASE_URL` at it (the fetcher insists on https, so use a tunnel or a test host with a
  certificate), and clear the app's data to reset the read state.
* `examples/` holds sample files. They are unsigned and must not be uploaded as they are.
