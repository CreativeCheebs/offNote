> **Superseded** by `fdroid-push` (see `Android/AGENTS.md`). Kept only for reference; the default server
> address and folder are placeholders you must set. Recommended for removal before public release.

# apk-send: send an APK to the server

Three files, keep them together in one folder:

- `send_apk.py` - run this one
- `send.py` - the transfer tool it uses
- `token` - the shared password (see below)

Needs only Python 3. No installs.

## Use

Run from the project folder that holds the APK:

    python path\to\apk-send\send_apk.py                  newest .apk under the current folder
    python path\to\apk-send\send_apk.py app-release.apk  a specific file

It uploads the APK to the server (<server-ip>), moves it into
<server-path>/apks, and checks the file's checksum on the server matches.
The last line says "done ... matches" when it worked.

Options: `--server HOST[:PORT]` and `--dir /server/folder` change where it goes.

## Rules

- The file name may use only letters, digits, `.`, `_` and `-` (no spaces).
- The server must be running the receiver (`receive.py --allow-exec`).
  If you see "Is receive.py running", start it on the Linux machine.
- Your PC and the server clocks must agree within 2 minutes.
- Home network only: traffic is not encrypted.

## The token (secret)

`token` is the shared password. Anyone with it can send files to, and run
commands on, the server. Do NOT commit it to git. The `.gitignore` in this folder already
makes git skip `token` (keep that file with the others). Instead of the file you can set the environment
variable `JITTERBUG_SHIP_TOKEN`, or keep one copy at
`C:\Users\<you>\.jitterbug-ship-token` for all projects.
