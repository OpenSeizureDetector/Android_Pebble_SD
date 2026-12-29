# Browser-side tests

These tests check the page's signing code (`assets/www/js/osd_auth.js`). They are plain Node
scripts, not part of the Gradle build. Run them with Node 18 or later:

    node app/src/test/js/osd_auth_signing_test.js
    node app/src/test/js/osd_auth_pairing_test.js

* `osd_auth_signing_test.js` compares the page's SHA-256, HMAC-SHA256 and base64url code with
  Node's `crypto` module, and checks signed requests against the canonical string the phone builds.
* `osd_auth_pairing_test.js` runs the page's pairing and signed requests against a small Node server
  that checks signatures the way `SdWebServer` does. The phone's clock is set 30 seconds ahead.

The Java known-answer vectors for the same signature are in `RequestSignerTest`.
