# Network Datasource: QR code pairing

A transmitting phone can be set to accept only phones that have been *paired* with it by
scanning a QR code shown on its screen.  This is optional and off by default, so existing
set-ups are unchanged.

## Using it

Transmitting phone: Settings - General - *Secure access*
1. *Add a phone* - enter a name, then show the QR code that appears.
2. On the receiving phone (Data Source = Network): Settings - Data Source - *Pair with server* -
   *Scan QR code*, check the name and address shown, and confirm.  The receiving phone is also
   pointed at the transmitting phone's address.  (*Type the code in* is there for phones that
   cannot scan, e.g. no Google Play services.)
3. Turn on *Only allow paired phones*.  Unpaired phones now get HTTP 401.
4. *Paired phones* lists the paired phones, and removes any of them.

A QR code that is not used within 10 minutes stops working.  Every extra phone needs its own
QR code, and a phone that is removed is refused on its next request.

## How it works

The QR code contains `osdpair://v1?h=<ip>&p=8080&id=<16 hex>&k=<32 random bytes, base64url>&n=<name>`.
The key `k` is shown on the transmitting phone's screen and never sent over the network.  Both
phones store it encrypted with an Android Keystore key.

Each request from a paired phone carries

    Authorization: Bearer <id>.<unix seconds>.<nonce>.<signature>

where `signature` is base64url(HMAC-SHA256(k, "OSD1\n" + method + "\n" + path + "\n" + query +
"\n" + seconds + "\n" + nonce)).  The server accepts a request only if the device is known, the
signature is right, the timestamp is within 120 s of its own clock and the nonce has not been
seen before.  Every response carries `X-OSD-Time` (the server's clock), which the receiving phone
uses for its timestamps, so a wrong clock on the receiving phone cannot lock it out.

Code: `uk.org.openseizuredetector.pairing` (`PairingPayload`, `RequestSigner`, `RequestVerifier`
have no Android dependencies and are unit tested on a plain JVM).

## What it does not do

* **Traffic is still plain HTTP**, so the seizure data can be read by someone on the same Wi-Fi.
  It stops other devices connecting, and stops captured requests being replayed or forged.
* **Responses are not authenticated**, so someone who can intercept traffic could feed false
  data to a receiving phone.  Fixing that (and encryption) needs TLS with a certificate pinned
  by the QR code; the QR format is versioned so the fingerprint can be added later.
* **Only GET requests** are accepted while *Only allow paired phones* is on (the signature does
  not cover a request body).  Web browsers, Garmin watches posting to `/data`, and the web
  page's settings changes are therefore refused in that mode.
* Anyone who gets to see or photograph the QR code while it is valid can pair.  The receiving
  phone shows the name and address from the code and asks for confirmation before using it.
