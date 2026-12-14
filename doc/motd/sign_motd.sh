#!/bin/sh
# Create the detached signature (<file>.sig) for each given MOTD file.
#
#   ./sign_motd.sh motd_private.pem motd_en.json motd_fr.json ...
#
# The signature is ECDSA P-256 / SHA-256 over the exact bytes of the file, DER encoded and
# base64 text.  Re-run this after EVERY edit of a .json file: even a changed space invalidates it.
set -eu
if [ "$#" -lt 2 ]; then
    echo "usage: $0 private-key.pem file.json [file.json ...]" >&2
    exit 2
fi
key="$1"; shift
for f in "$@"; do
    openssl dgst -sha256 -sign "$key" "$f" | openssl base64 -A > "$f.sig"
    echo "signed $f -> $f.sig"
done
