#!/usr/bin/env python3
"""Check a folder of MOTD files before publishing them.

    ./validate_motd.py DIR [--pubkey-b64 BASE64] [--require-signatures]

Checks every motd_<lang>.json in DIR against the rules the Android app applies, and that all
languages carry exactly the same message ids and types as motd_en.json (read state is tracked by
id, so a language that disagrees would resurrect or hide messages when the phone language changes).
With --pubkey-b64 (the value of MotdConfig.PUBLIC_KEY_B64) the .sig files are verified too
(needs the openssl command line tool).  Exit status is non-zero if anything is wrong.
"""
import argparse
import base64
import datetime
import glob
import json
import os
import re
import subprocess
import sys
import tempfile
from urllib.parse import urlparse

MAX_FILE = 64 * 1024
MAX_TITLE = 100
MAX_TEXT = 2000
MAX_MESSAGES = 50
ALLOWED_HOSTS = ("osdapi.org.uk", "openseizuredetector.org.uk")
TYPES = ("info", "security")


def url_ok(url):
    try:
        u = urlparse(url)
        host = (u.hostname or "").lower()
        return (u.scheme == "https" and "@" not in u.netloc and
                any(host == h or host.endswith("." + h) for h in ALLOWED_HOSTS))
    except ValueError:
        return False


def check_file(path, errors):
    """Return {id: type} for a language file, appending problems to errors."""
    name = os.path.basename(path)

    def err(msg):
        errors.append(f"{name}: {msg}")

    raw = open(path, "rb").read()
    if len(raw) > MAX_FILE:
        err(f"file is {len(raw)} bytes, the app rejects files over {MAX_FILE}")
    try:
        data = json.loads(raw.decode("utf-8"))
    except (UnicodeDecodeError, ValueError) as e:
        err(f"not valid UTF-8 JSON: {e}")
        return {}
    if not isinstance(data, dict) or data.get("schema") != 1:
        err('"schema" must be 1')
        return {}
    msgs = data.get("messages")
    if not isinstance(msgs, list):
        err('"messages" must be an array')
        return {}
    if len(msgs) > MAX_MESSAGES:
        err(f"more than {MAX_MESSAGES} messages; the app ignores the rest")

    ids = {}
    for i, m in enumerate(msgs):
        where = f"messages[{i}]"
        if not isinstance(m, dict):
            err(f"{where}: not an object")
            continue
        mid = m.get("id")
        if not isinstance(mid, int) or isinstance(mid, bool) or mid <= 0:
            err(f"{where}: id must be a positive integer")
            continue
        if mid in ids:
            err(f"{where}: duplicate id {mid}")
        if m.get("type") not in TYPES:
            err(f"{where} (id {mid}): type must be one of {TYPES}")
        ids[mid] = m.get("type")
        title, text = m.get("title"), m.get("text")
        if not isinstance(title, str) or not title.strip() or len(title.strip()) > MAX_TITLE:
            err(f"{where} (id {mid}): title must be 1-{MAX_TITLE} characters")
        if not isinstance(text, str) or len(text.strip()) > MAX_TEXT:
            err(f"{where} (id {mid}): text must be a string of at most {MAX_TEXT} characters")
        if "url" in m and not (isinstance(m["url"], str) and url_ok(m["url"])):
            err(f"{where} (id {mid}): url must be https on {' or '.join(ALLOWED_HOSTS)} "
                "(the app silently drops other links)")
        if "expires" in m:
            try:
                datetime.date.fromisoformat(m["expires"])
            except (TypeError, ValueError):
                err(f"{where} (id {mid}): expires must be YYYY-MM-DD "
                    "(the app treats a bad date as already expired)")
        for k in ("minVersionCode", "maxVersionCode"):
            if k in m and (not isinstance(m[k], int) or isinstance(m[k], bool)):
                err(f"{where} (id {mid}): {k} must be an integer")
        if (isinstance(m.get("minVersionCode"), int) and isinstance(m.get("maxVersionCode"), int)
                and m["minVersionCode"] > m["maxVersionCode"]):
            err(f"{where} (id {mid}): minVersionCode is greater than maxVersionCode")
    return ids


def verify_signature(path, pubkey_b64, errors):
    name = os.path.basename(path)
    sig_path = path + ".sig"
    if not os.path.exists(sig_path):
        errors.append(f"{name}: missing {name}.sig")
        return
    try:
        der_pub = base64.b64decode(pubkey_b64)
        der_sig = base64.b64decode(open(sig_path, "rb").read())
    except ValueError as e:
        errors.append(f"{name}: cannot decode key or signature: {e}")
        return
    with tempfile.TemporaryDirectory() as tmp:
        pub = os.path.join(tmp, "pub.der")
        sig = os.path.join(tmp, "sig.der")
        open(pub, "wb").write(der_pub)
        open(sig, "wb").write(der_sig)
        r = subprocess.run(["openssl", "dgst", "-sha256", "-verify", pub, "-keyform", "DER",
                            "-signature", sig, path], capture_output=True, text=True)
        if r.returncode != 0:
            errors.append(f"{name}: signature does NOT verify (edited after signing, or wrong key?)")


def main():
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("directory")
    ap.add_argument("--pubkey-b64", help="base64 DER public key; verifies the .sig files")
    ap.add_argument("--require-signatures", action="store_true", help="error if a .sig file is missing")
    args = ap.parse_args()

    files = sorted(glob.glob(os.path.join(args.directory, "motd_*.json")))
    errors, warnings = [], []
    langs = {}
    for f in files:
        m = re.fullmatch(r"motd_([a-z]{2,3})\.json", os.path.basename(f))
        if not m:
            errors.append(f"{os.path.basename(f)}: file name must be motd_<2-3 letter language>.json")
            continue
        langs[m.group(1)] = check_file(f, errors)
        if args.pubkey_b64:
            verify_signature(f, args.pubkey_b64, errors)
        elif not os.path.exists(f + ".sig"):
            (errors if args.require_signatures else warnings).append(
                f"{os.path.basename(f)}: no .sig file (unsigned)")

    if "en" not in langs:
        errors.append("motd_en.json is required: it is the fallback for every other language")
    else:
        ref = langs["en"]
        for lang, ids in sorted(langs.items()):
            if lang == "en":
                continue
            missing = sorted(set(ref) - set(ids))
            extra = sorted(set(ids) - set(ref))
            if missing:
                errors.append(f"motd_{lang}.json: missing ids {missing} that motd_en.json has")
            if extra:
                errors.append(f"motd_{lang}.json: ids {extra} do not exist in motd_en.json")
            for i in sorted(set(ref) & set(ids)):
                if ref[i] != ids[i]:
                    errors.append(f"motd_{lang}.json: id {i} has type {ids[i]!r} but motd_en.json has {ref[i]!r}")

    for w in warnings:
        print("warning:", w)
    for e in errors:
        print("ERROR:", e)
    if errors:
        sys.exit(1)
    print(f"OK: {len(langs)} language file(s) checked ({', '.join(sorted(langs))})")


if __name__ == "__main__":
    main()
