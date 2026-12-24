# Network Datasource: pairing

A phone that transmits data (the host) can be set to accept only phones that have been *paired*
with it. A Network Data Source phone can pair in either of two ways. Both give it the same
credential, and after that the two are indistinguishable.

The rules are numbered in `doc/Authentication_Behaviour.md`; this document describes the steps and the protocol.

## Using it

Host (transmitting phone): **Settings - Remote Access**

* *Require Authentication* is on by default. Remote devices need a credential while it is on.
* *Add a remote device* - choose *Show a QR code* (enter a name, then show the code that appears) or *Show a 6-digit PIN*. This item and *Paired devices* are shown only while *Require Authentication* is on. The main menu has the same *Add a remote device* item, hidden in the same way. Turning *Require Authentication* off asks for confirmation.
* *Paired devices* - lists every paired browser and Network Data Source, and removes any of them.

Receiving phone (Data Source = Network): **Settings - Data Source**

* *Pair with server* - *Scan QR code* (check the name and address shown, then confirm), or *Type the code in*.
  Scanning uses the open-source zxing-android-embedded scanner (no Google Play services). It asks for the camera permission the first time. If the phone has no camera, or the permission is refused, the app offers *Type the code in* instead.
* *Authenticate* - enter the 6-digit PIN shown on the host (**Remote Access - Add a remote device - Show a 6-digit PIN**).

The onboarding wizard offers the same choices. When the host needs a credential, it shows *Scan QR code*,
*Type pairing code* and *Authenticate*.

The QR code is valid for 10 minutes. A phone that is removed on the host is refused on its next request and must pair again.

## How it works

### The credential

Pairing gives the receiving phone a **device id** and a **256-bit key**. The receiving phone stores them,
encrypted with an Android Keystore key, in `ClientCredentialStore`.

Each request carries

    Authorization: Bearer <id>.<unix seconds>.<nonce>.<signature>

where `signature` is base64url(HMAC-SHA256(key, "OSD1\n" + method + "\n" + path + "\n" + query +
"\n" + seconds + "\n" + nonce)).  The host accepts a request only if the device is known, the
signature is right, the timestamp is within 120 s of its own clock and the nonce has not been seen
before. Every response carries `X-OSD-Time` (the host's clock). The receiving phone uses it to
correct its own clock, so a wrong clock on the receiving phone cannot lock it out.

Only `GET` is accepted with this credential, because the signature does not cover a request body.
The Network Data Source only uses `GET` (`/data` and `/acceptalarm`).

### QR code pairing

The QR code contains `osdpair://v1?h=<ip>&p=8080&id=<16 hex>&k=<32 random bytes, base64url>&n=<name>`.
The key is shown on the transmitting phone's screen and is **never sent over the network**. The new
device is *pending* until its first valid request, and a pending device that is not used within 10 minutes expires.

### PIN pairing

The receiving phone sends the PIN to `POST /auth/connect` with `{"pin": "...", "name": "..."}`.
The host creates an active device entry and returns its `id` and `key` once. The key is therefore
sent over plain HTTP, once, during the 60-second life of the PIN.

A web browser pairs in exactly the same way (with `{"pin": "..."}`), and then signs its data requests
with the same key. Its key is kept in `localStorage` (see `doc/Authentication_Behaviour.md`, section 7).

Code: `uk.org.openseizuredetector.pairing` (`PairingPayload`, `RequestSigner`, `RequestVerifier`,
`PairedDeviceStore`, `ClientCredentialStore`). The signing and verification code has no
Android dependencies and is unit tested on a plain JVM.

## What it does not do

* **Traffic is still plain HTTP**, so the seizure data can be read by someone on the same Wi-Fi.
  Signing stops other devices from making requests and stops captured requests being replayed.
* **Responses are not authenticated**, so someone who can intercept traffic could feed false
  data to a receiving phone.  Fixing that (and encryption) needs TLS with a certificate pinned
  by the QR code; the QR format is versioned so the fingerprint can be added later.
* **PIN pairing sends the key over plain HTTP**, once. A passive observer during that
  60-second window could copy the key and sign requests with it. QR pairing does not have this
  exposure, so QR is the recommended way to pair. The PIN route exists so that existing
  workflows still work.
* **Only GET requests** are accepted with the device credential, because the signature does not
  cover a body. The web page only makes GET requests to the data endpoints.
* Anyone who gets to see or photograph the QR code while it is valid can pair. The receiving
  phone shows the name and address from the code and asks for confirmation before using it.
