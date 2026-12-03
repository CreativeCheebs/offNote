#!/usr/bin/env python3
"""Send an APK to the APK folder on the Linux server.

Needs send.py beside this file (the pair is meant to be copied together).
Standard library only. Uses the same shared password as send.py:
$JITTERBUG_SHIP_TOKEN, else a file named "token" beside this script,
else ~/.jitterbug-ship-token.

    python send_apk.py                      newest .apk found under this folder
    python send_apk.py app-release.apk      a specific file
    python send_apk.py my.apk --server <server-ip> --dir <server-path>/apks

The server must be running receive.py with --allow-exec.
Steps: upload the file, move it into the APK folder, print its size and
SHA-256 there, and compare that with the local SHA-256.
"""

import argparse
import os
import re
import shlex
import sys

import send  # send.py, the transfer tool

DEFAULT_SERVER = "<server-ip>"
DEFAULT_DIR = "<server-path>/apks"
NAME_OK = re.compile(r"^[A-Za-z0-9][A-Za-z0-9._-]{0,127}$")  # what receive.py accepts
SKIP_DIRS = {".git", "node_modules", ".gradle", "__pycache__"}


def newest_apk(root):
    found = []
    for folder, dirs, files in os.walk(root):
        dirs[:] = [d for d in dirs if d not in SKIP_DIRS]
        found += [os.path.join(folder, f) for f in files if f.lower().endswith(".apk")]
    return max(found, key=os.path.getmtime) if found else None


def main():
    ap = argparse.ArgumentParser(description="Send an APK to the APK folder on the server.")
    ap.add_argument("apk", nargs="?", help="the .apk file (default: newest .apk under the current folder)")
    ap.add_argument("--server", default=DEFAULT_SERVER, help=f"host or host:port (default {DEFAULT_SERVER})")
    ap.add_argument("--dir", default=DEFAULT_DIR, help=f"APK folder on the server (default {DEFAULT_DIR})")
    args = ap.parse_args()

    apk = args.apk or newest_apk(os.getcwd())
    if not apk:
        sys.exit("no .apk found; pass the file name")
    if not os.path.isfile(apk):
        sys.exit(f"not a file: {apk}")
    name = os.path.basename(apk)
    if not NAME_OK.match(name):
        sys.exit(f"file name {name!r} is not allowed by the receiver: use letters, digits, '.', '_' and '-' only")
    print(f"APK: {apk}")

    host, _, port = args.server.partition(":")
    port = int(port) if port else send.DEFAULT_PORT
    token = send.load_token()
    local_sha = send.sha256_of(apk)

    print(f"sending {name} ({os.path.getsize(apk)} bytes) to {host} ...", flush=True)
    try:
        status, body = send.send(host, port, token, apk)
    except OSError as e:
        sys.exit(f"cannot reach {host}:{port}: {e}")
    print(f"  {status}: {body}")
    if status != 200:
        sys.exit(1)

    # The receiver drops the file in its own folder; move it into the APK folder.
    d, n = shlex.quote(args.dir), shlex.quote(name)
    cmd = f"mkdir -p {d} && mv -f {n} {d}/ && ls -l {d}/{n} && sha256sum {d}/{n}"
    try:
        status, code, out = send.run(host, port, token, cmd, 120)
    except OSError as e:
        sys.exit(f"cannot reach {host}:{port}: {e}")
    sys.stdout.write(out)
    if status != 200 or code != 0:
        sys.exit(f"moving the file into {args.dir} failed (http {status}, exit {code}). "
                 "Is receive.py running with --allow-exec?")

    if local_sha not in out:
        sys.exit(f"CHECKSUM MISMATCH: local {local_sha} is not what the server has")
    print(f"done: {args.dir}/{name} (sha256 {local_sha}, matches)")


if __name__ == "__main__":
    main()
