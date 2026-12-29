# Offnote

Jot a thought down in a second, then forget about it. Press a hotkey on your PC
(or tap a lockscreen notification on your phone), type, and save. Offnote keeps
every note safe on your device first, then sends it where you want it: a
markdown file, an Obsidian vault, a Logseq graph, or your own
[AFFiNE](https://affine.pro/) workspace. If the destination is unreachable,
the note waits and is retried automatically. Nothing is lost.

## What you get

- **Windows app**: lives in the system tray, opens with `Alt+Space`, saves with
  `Ctrl+Enter`, hides with `Esc`. Uses roughly 50-60 MB of memory.
- **Android app**: a persistent notification lets you capture a note from the
  lockscreen.
- **Tags decide where a note goes.** Write `#work call the dentist` and the note
  goes to whatever you linked to `work`. Notes with no matching tag go to your
  default destination.

[Download Offnote for Windows or Android](https://creativecheebs.github.io/offNote/get-started.html) ·
[Try the reading themes](https://creativecheebs.github.io/offNote/features.html#reading-themes) ·
[Self-host the web app](web/README.md#deploy)

## Install the Windows app

[Download the Windows installer](https://creativecheebs.github.io/offNote/get-started.html#windows)
and run it. It installs for your Windows user and adds Offnote to the Start menu.
Your notes and settings remain in `%APPDATA%\QuickNote` when you uninstall.

The release is signed with a local self-signed certificate. Windows may show a
SmartScreen warning because the certificate is not issued by a trusted authority.
For the portable ZIP, extract the whole folder and run `Offnote.exe`.

To build from source instead (about five minutes):

1. Install [MSYS2](https://www.msys2.org/) with the default options.
2. Open the **MSYS2 MINGW64** terminal and run:

   ```
   pacman -S --needed mingw-w64-x86_64-gcc mingw-w64-x86_64-cmake mingw-w64-x86_64-make mingw-w64-x86_64-qt6-base mingw-w64-x86_64-yaml-cpp mingw-w64-x86_64-sqlite3
   ```
3. Download this repository and double-click **`launch-qt.bat`**. It builds the
   app and starts it. (Quit Offnote before running it again, so it can rebuild.)

Offnote opens Settings and appears in the system tray. Opening its Start menu shortcut again brings Settings forward. Press `Alt+Space` to write a note.

**Start with Windows:** right-click the tray icon, **Settings...**, **General**,
tick "Start Offnote when I sign in to Windows", then **Save**.

## Using it

| You want to | Do this |
|---|---|
| Open or hide the note box | `Alt+Space` (changeable in Settings) |
| Save the note | `Ctrl+Enter` or `Alt+Enter` |
| Hide without saving | `Esc` |
| Move the window | Drag it by its background |
| See what was delivered or is waiting | Right-click the tray icon, **Outbox** |
| Retry waiting notes now | Right-click the tray icon, **Retry pending now** |

The footer confirms when the note is saved locally. Recognized hashtags are highlighted as you type, matching the tags used for routing. The tray icon tooltip
shows how many notes are still waiting to be delivered. The retry action appears when a delivery has failed. Destination timestamps reflect when the note was saved, including after a retry.

New notes use the same timestamped bullet format in Markdown, Obsidian, Logseq,
and AFFiNE: `- 14:05:09 Your note #idea`. Continuation lines stay inside the
same bullet. Existing entries are left as they are. Update the AFFiNE sidecar
alongside the desktop app to render new entries as native bullets.

Offnote keeps one running instance so the global shortcut remains available.

## Reading themes

Open **Settings → Appearance** in the web, Android or Windows app. Choose
**Paper** for warm cream, **Sage** for a muted green surface or **Night** for
light text on charcoal. Your current theme stays in place until you choose one.

Open **Reading options** to change note size, line spacing, typeface or contrast.
Each theme remembers its own choices. **Reset reading options** restores just
the selected theme. On the web, use **Save theme** to apply the preview to your
account. On Android and Windows, changes apply immediately on that device.
Theme choices leave saved notes, exports and destination formatting unchanged.

## Choosing where notes go (Settings)

Right-click the tray icon and choose **Settings...**.

- **Connections**: add the places notes can go. Pick a type:
  - *Markdown folder*: one file per day.
  - *Obsidian vault*: the same, inside your vault.
  - *Logseq graph*: added to today's journal.
  - *AFFiNE (via sidecar)*: your AFFiNE workspace, see below.

  **Send test note** checks that a connection works.
- **Routing**: pick a default connection and link tags to connections. The
  **Try it** box shows where a sample note would go.
- **Shortcuts**: click a box and press the keys you want.
- **General**: start with Windows, and where your data is stored.
- **Outbox**: every recent note and whether it was delivered.

Press **Save** (or `Ctrl+S`) to apply. Your settings and notes live in
`%APPDATA%\QuickNote`.

## Optional: send notes to AFFiNE

AFFiNE needs a small helper service, called the sidecar, running next to your
AFFiNE server. It keeps your AFFiNE login on the server, so neither the PC nor
the phone ever stores your AFFiNE password.

1. On the Linux machine that runs (or can reach) AFFiNE, copy the
   `connectors/affine-sidecar` folder and run `./install.sh`. It asks for your
   AFFiNE details and prints an address and a token.
2. In Offnote **Settings, Connections**, add an *AFFiNE (via sidecar)*
   connection with that address, the token, and the connector name you chose.
3. Press **Send test note** to confirm.

More detail is in `connectors/affine-sidecar/README.md`. Use an `https://`
address or a private network such as Tailscale: a plain `http://` address sends
your token unencrypted.

## Install the Android app

1. [Download the signed Android APK](https://creativecheebs.github.io/offNote/get-started.html#android)
   and open it on your phone. If prompted, allow installation from the app you used to open it.
2. Open Offnote and allow notifications for quick capture.
3. Choose a destination in **Settings**. To connect your account, open **Settings → Sign in a phone**
   on the web or Windows, then choose **Scan QR to sign in** on your phone.

See the [Android developer guide](Android/README.md) to build from source.
Debug builds use a different signature. Use a separate test device or emulator for those builds.

A persistent notification then lets you capture a note from the lockscreen. On
a phone with a screen lock you may need to unlock first; that is an Android
rule, not something an app can bypass.

## Your data and privacy

- Notes are stored on your device and sent only to the destinations you set up.
- The AFFiNE token is stored in `%APPDATA%\QuickNote\config.yaml` on your PC
  (and in the phone's encrypted storage). Treat that file like a password.
- Offnote never logs your notes or tokens.

## Troubleshooting

- **`Alt+Space` does nothing**: another program already uses it. Choose another
  combination in **Settings, Shortcuts**.
- **A note stays "Retrying" in the Outbox**: hover over the status to see why
  (for example, the sidecar is unreachable). It is retried every 30 seconds.
- **"config.yaml could not be read"**: the file has a typo. Fix it in a text
  editor, or move it aside and Offnote creates a fresh one.
- **The first run fails to build**: re-check step 2 of the install, then run
  `launch-qt.bat` again.

## Project status and decisions

Offnote is open source under the Apache-2.0 license.

- [DECISIONS.md](DECISIONS.md): settled decisions and open questions.
- [LICENSE](LICENSE) and [NOTICE](NOTICE): license and third-party components.
- [SECURITY.md](SECURITY.md): how to report a vulnerability privately.
- [CONTRIBUTING.md](CONTRIBUTING.md): building, testing and sending changes.

Offnote is a note-capture tool. It is not a medical device and must not be
relied on for health, safety or time-critical purposes.
