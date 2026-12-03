#!/usr/bin/env python3
"""Send files to receive.py on the server host, and optionally run a
command there afterwards.

Runs on the build machine. Standard library only, no SSH.

    python tools/ship/send.py <server-ip> jitterbug
    python tools/ship/send.py myserver:8765 jitterbug other-file
    python tools/ship/send.py <server-ip> --run "ls -l data"
    python tools/ship/send.py <server-ip> jitterbug --run "./restart.sh"

The shared token is read from $JITTERBUG_SHIP_TOKEN, else from a
file named token beside this script, else from ~/.jitterbug-ship-token.
It signs each request and is never sent itself (see receive.py).
Each file keeps its own name on the server.
A file named "jitterbug" is marked executable.

--run needs the receiver started with --allow-exec. The command runs
with sh in the receiver's --dir; its output is printed here and this
script exits with the command's exit code.
"""

import argparse
import hashlib
import hmac
import http.client
import os
import secrets
import sys
import time

DEFAULT_PORT = 8765
CHUNK = 1024 * 1024


def load_token():
    token = os.environ.get("JITTERBUG_SHIP_TOKEN", "").strip()
    for path in (os.path.join(os.path.dirname(os.path.abspath(__file__)), "token"),
                 os.path.expanduser("~/.jitterbug-ship-token")):
        if not token and os.path.exists(path):
            with open(path, encoding="utf-8") as f:
                token = f.read().strip()
    if not token:
        sys.exit("no token: set JITTERBUG_SHIP_TOKEN or write tools/ship/token")
    return token


def sha256_of(path):
    digest = hashlib.sha256()
    with open(path, "rb") as f:
        for chunk in iter(lambda: f.read(CHUNK), b""):
            digest.update(chunk)
    return digest.hexdigest()


def sign(conn, token, method, path, body_sha):
    """Start a request and add the signature headers receive.py checks."""
    stamp = str(int(time.time()))
    nonce = secrets.token_hex(16)
    msg = "\n".join([method, path, stamp, nonce, body_sha]).encode("utf-8")
    conn.putrequest(method, path)
    conn.putheader("X-Time", stamp)
    conn.putheader("X-Nonce", nonce)
    conn.putheader("X-SHA256", body_sha)
    conn.putheader("X-Signature", hmac.new(token.encode("utf-8"), msg, hashlib.sha256).hexdigest())


def send(host, port, token, path):
    name = os.path.basename(path)
    size = os.path.getsize(path)
    conn = http.client.HTTPConnection(host, port, timeout=300)
    sign(conn, token, "PUT", "/" + name, sha256_of(path))
    conn.putheader("Content-Length", str(size))
    if name == "jitterbug":
        conn.putheader("X-Executable", "1")
    conn.endheaders()
    with open(path, "rb") as f:
        for chunk in iter(lambda: f.read(CHUNK), b""):
            conn.send(chunk)
    resp = conn.getresponse()
    body = resp.read().decode("utf-8", "replace").strip()
    conn.close()
    return resp.status, body


def run(host, port, token, command, timeout):
    """Returns (http status, command exit code or None, output)."""
    body = command.encode("utf-8")
    conn = http.client.HTTPConnection(host, port, timeout=timeout + 30)
    sign(conn, token, "POST", "/exec", hashlib.sha256(body).hexdigest())
    conn.putheader("Content-Length", str(len(body)))
    conn.putheader("X-Timeout", str(timeout))
    conn.endheaders()
    conn.send(body)
    resp = conn.getresponse()
    out = resp.read().decode("utf-8", "replace")
    code = resp.getheader("X-Exit-Code")
    conn.close()
    return resp.status, (int(code) if code is not None else None), out


def main():
    ap = argparse.ArgumentParser(description="Send files to receive.py, and optionally run a command there.")
    ap.add_argument("server", help=f"host or host:port (default port {DEFAULT_PORT})")
    ap.add_argument("files", nargs="*", help="files to send")
    ap.add_argument("--run", metavar="COMMAND", help="shell command to run on the server after sending")
    ap.add_argument("--timeout", type=int, default=600,
                    help="seconds the command may run (default: 600; the receiver may cap it lower)")
    args = ap.parse_args()
    if not args.files and not args.run:
        ap.error("give files to send, --run COMMAND, or both")

    host, _, port = args.server.partition(":")
    port = int(port) if port else DEFAULT_PORT
    token = load_token()

    for path in args.files:
        if not os.path.isfile(path):
            sys.exit(f"not a file: {path}")

    for path in args.files:
        print(f"sending {path} ({os.path.getsize(path)} bytes) ...", flush=True)
        try:
            status, body = send(host, port, token, path)
        except OSError as e:
            sys.exit(f"cannot reach {host}:{port}: {e}")
        print(f"  {status}: {body}")
        if status != 200:
            sys.exit(1)

    if args.run:
        print(f"running on {host}: {args.run}", flush=True)
        try:
            status, code, out = run(host, port, token, args.run, args.timeout)
        except OSError as e:
            sys.exit(f"cannot reach {host}:{port}: {e}")
        sys.stdout.write(out)
        if status != 200:
            sys.exit(f"refused ({status})")
        print(f"[exit {code}]")
        sys.exit(code if code is not None else 1)


if __name__ == "__main__":
    main()
