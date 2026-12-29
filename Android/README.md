# Offnote

Jot a thought down in a second, then forget about it. Offnote is an Android
note-taking app with a persistent lock-screen notification: pull down the shade,
type, and save. Every note is kept safe on your phone first, then sent where you
want it: a markdown file on the device or your own
[AFFiNE](https://affine.pro/) workspace. If the destination is unreachable, the
note waits and is retried automatically. Nothing is lost.

## What you get

- **Lock-screen capture**: a persistent notification with an **Add note** reply
  field. Type and send without opening the app. Tapping the notification opens a
  full-screen capture screen instead; its **Voice** and **Ink** buttons open it
  straight into recording or stylus writing.
- **Ink notes**: stylus-only writing with a Ballpoint or Fountain pen, color and
  nib-width choices; scroll the page with two fingers.
- **Capture screen**: type on the open page and tap **Save**, or choose **Ink** or **Voice**.
- **Widgets**: add **Record voice note**, **Write text note**, or **Write with stylus** from the Offnote widget picker. **Quick note** opens the general capture screen.
- **Tags decide where a note goes.** Write `#work call the dentist` and the note
  goes to whatever you linked to `work`. Notes with no matching tag go to your
  default connection.
- **Notes**: switch between the grid and timeline with the icon beside **Notes**.
  Both group notes by day. Tap a hashtag to filter or search within a filter.
  Offnote remembers your view on this phone. Settings → More → **Delivery log** shows whether each note was sent,
  is waiting, or was not sent, with **Try again**.
- **Appearance**: Settings → Appearance offers System, Light, Dark, Wallpaper
  colours (Android 12+), Paper, Sage and Night. Select Paper, Sage or Night to
  preview the theme and open **Reading options**. Each remembers its own note
  size, line spacing, typeface and contrast on this phone. Use **Reset reading
  options** to restore just that theme's defaults. **Open app to**
  chooses what the launcher icon opens.
- Markdown folders are filed by your PC: the phone keeps any it finds in the
  config (shown read-only) but only adds AFFiNE connections.

## Install

Requires the Android SDK and JDK 17. From the repository root:

```
gradlew.bat :app:assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

(`./gradlew` on macOS or Linux.) Offnote needs Android 8.0 (API 26) or newer.

Open Offnote once and allow notifications (Android 13 and newer ask). The
capture notification then stays in the shade and on the lock screen. If you
swipe the app away or reboot, it comes back on its own.

On a phone with a secure lock screen you may need to unlock before the reply
field accepts input. That is an Android rule, not something an app can bypass.
If the notification is hidden on the lock screen, check Settings > Notifications
> Lock screen for Offnote and the "Quick capture" channel.

Lock-screen widget taps depend on the phone's widget host. Pixel's widget
page supports showing Offnote's capture screen over the lock screen. Samsung
Good Lock's LockStar can require an unlock before handing the tap to Offnote.
If it asks to unlock, the persistent Offnote notification is another way to
open quick capture.

## Using it

| You want to | Do this |
|---|---|
| Add a note from the lock screen | Pull down the notification, tap **Add note**, type, send |
| Open the full capture box | Tap the Offnote notification |
| Record or write from the lock screen | Tap **Voice** or **Ink** on the notification |
| Start a voice note from a widget | Tap **Record voice note**, allow microphone access on first use, then tap **Stop & save** |
| Capture with the keyboard or a stylus | Tap **Write text note** or **Write with stylus** |
| Remove a saved capture | In the app, open **Notes**, then choose **Remove from this phone** in the note's menu |
| Add a note in the app | Type in the capture screen and tap **Save** |
| Write while browsing Notes | Type in **Any thoughts?** and tap **Save**. For more space, tap **New note** while the field is empty. |
| See your notes | Tap the **Notes** icon on the capture screen (or set Settings → Appearance → Open app to → Notes) |
| See what was delivered or is waiting | Settings → More → **Delivery log** |
| Retry waiting notes now | Tap **Try again** in the Delivery log (shown only when a delivery has failed) |
| Change connections and routing | Tap **Settings** |

Blank notes are ignored. Destination timestamps and journal dates use the time
the note was saved, including after a retry.

Closing quick capture, going Home, or locking the screen saves non-empty
notes and stops and saves any active recording. Recordings follow **Settings**
under **When I stop a recording**. The old **Ask every time** setting now
saves audio and queues transcription for later.

## Choosing where notes go (Settings)

**Settings** is a single YAML text box with two sections, `connections` and
`routing`. Paste or edit it and tap **Save configuration**. The text is checked before it is
stored, so a typo cannot break delivery. It is kept in the phone's encrypted
storage.

```yaml
connections:
  - name: journal
    type: markdown
    path: notes            # folder under the app's private storage
  - name: work
    type: affine
    sidecar_url: https://affine-sidecar.example.com
    sidecar_token: YOUR_TOKEN
    sidecar_connector: work
routing:
  default: journal
  tags:
    work: work
```

- `markdown` appends each note, with its timestamp, to `<path>/offnote.md` in
  the app's private storage. Other apps cannot read it, and it is removed when
  you uninstall Offnote. Use it to try the app; for notes you want to keep, use
  AFFiNE.
- `affine` sends the note to your AFFiNE workspace through the sidecar below.
- A tag is the text after `#` (letters, digits, `_` and `-`). If a note has
  several tags, it goes to every matching connection. With no matching tag it
  goes to `routing.default`. With neither, the note stays in the local outbox
  and is marked delivered with no destination.

The config uses the same shape as the desktop Offnote `config.yaml`, so you can
paste connections between them. Keyboards that insert curly quotes or long
dashes are handled: they are converted back to plain characters before parsing.

## Optional: send notes to AFFiNE

AFFiNE needs a small helper service, called the sidecar, running next to your
AFFiNE server. It keeps your AFFiNE login on the server, so the phone never
stores your AFFiNE password. The sidecar is a separate project and is not in
this repository.

The app stores only the sidecar address, the token, and the connector name. Use
an `https://` address or a private network such as Tailscale: a plain `http://`
address sends your token unencrypted, and Android blocks it by default.

To allow plain HTTP to your own host for testing, create
`app/src/debug/res/xml/network_security_config.xml` (copy
`app/src/main/res/xml/network_security_config.xml` and put your host in it). It
applies to debug builds only. Keep it out of version control.

## Sync with your account

Settings → **Account & sync** signs this phone in to your Offnote web server.
The easiest way is **Scan QR to sign in**: on the website or your PC, open
Settings and choose **Sign in a phone**, then scan the code and confirm the
server address. **Use a password instead** lets you type the server address,
username and password; the password is used once and not kept, the phone keeps
only a key. Old desktop QR codes (OFFNOTE1/OFFNOTE2) only import settings now;
they no longer sign in.

- Web, desktop and phone all use the same account. Your connections, tag rules
  and voice-to-text settings are shared. A phone joining an account that has
  settings takes them and keeps its previous settings in a private backup. If
  the account has no settings yet, the phone asks before sharing its own
  destinations and voice-to-text key (and asks again when you press Save).
- Saving Settings while signed in updates the account. If they were changed on
  another device first, this phone takes those instead and tells you.
- Theme, Open app to, desktop shortcuts and the switch below stay on this
  phone only.
- Text notes, voice notes (with their written-down words) and drawings sync.
  Drawings always upload their picture. **Sync audio recordings** (on by
  default) uploads the audio too; when it is off the note shows "Audio on this
  phone only". Turning it on uploads earlier recordings. If the server's
  storage is full, Settings says so once and the files wait on the phone.
- A voice note or drawing from another device downloads when you open it. If
  its file is not on the server yet, the note says "Audio not uploaded yet".

## How delivery works

1. Saving writes the note to the on-device database first.
2. A background delivery runs right away and again about every 15 minutes while
   the phone has a network connection (15 minutes is the shortest interval
   Android allows).
3. If only some destinations fail, only those are retried. A destination that
   already received the note is not sent it again.

## Your data and privacy

- Notes are stored on your device and sent only to the destinations you set up.
- The sidecar token is stored in the phone's encrypted storage. App backups are
  turned off.
- Notification text never contains your notes.
- Offnote never logs your notes or tokens.

## Troubleshooting

- **No notification**: allow notifications for Offnote, then open the app once.
  On Android 13 and newer, check that the foreground service was not stopped
  from the Task Manager in system settings.
- **Not shown on the lock screen**: see the install notes above, and make sure
  the "Quick capture" channel is not set to silent.
- **A note shows "Not sent" in the Delivery log**: the line under it says why (for
  example, the sidecar is unreachable, or routing points to a connection that
  is not defined). It retries automatically; tap **Try again** to try now.
- **"Invalid config" when saving Settings**: the YAML has a typo, or a
  connection is missing `name` or `type`. Fix it and save again.
- **Sidecar works on Wi-Fi but not mobile data**: the address is only reachable
  on your local network. Use a public `https://` address or a private network
  such as Tailscale.
