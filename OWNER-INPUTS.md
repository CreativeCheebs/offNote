# Waiting for you (2026-12-05)

Everything below was decided for you so the work did not stop. Change any of
them by replying with the item letter. Nothing here is urgent.

## Decided for you (say if you want it different)

- **A. Opening screen.** The phone still opens on a new note. You can switch
  to "Notes" in Settings → Appearance → Open app to.
- **B. Old QR codes.** The PC no longer makes the big QR that carried all your
  settings. Phones can still read old ones.
- **C. Phone notes for Markdown folders.** The PC files them, but only notes
  written after that PC signed in. That keeps old notes from flooding your folders.
- **D. Drawings** always upload to your server (they are small). The "Sync
  audio recordings" switch only covers voice recordings.
- **E. Settings conflict.** If two devices change settings at the same
  time, the one saved first wins. The other device switches to it and tells you.
- **F. Tokens and keys** (AFFiNE, voice-to-text) are now stored on your
  server, as you chose. Since 2026-12-05 the server is also on HTTPS through
  Tailscale (port 8443, tailnet only). Once every device uses the HTTPS
  address, the plain-HTTP home-network port gets closed.

- **G. Signing in a phone.** "Scan QR to sign in" is the main button. Signing in
  with a password is tucked under "Use a password instead". Before signing in,
  the phone shows the server address and asks you to confirm it is yours.
- **H. A new account with no settings.** When a phone signs in to an account that
  has no settings yet, the phone asks before sharing its destinations and keys.
  The PC shares its settings without asking.
- **I. Folders on the PC.** The PC only files phone notes into folders you have
  saved in that PC's Settings. A folder that arrives from your account waits
  until you press Save there once.
- **J. Same words everywhere:** "Destinations", "Delivery log", "Sign in a phone".
- **K. Website About page.** It lists the decisions still open, as you asked.

## What to check when you're back

- Update Offnote on each phone from your F-Droid repo (version 1.9.0).
- Sign in a phone: website → Settings → Sign in a phone → scan with the phone.
- The desktop app on this PC is already updated (0.3.0). Your old version is
  kept next to it as `Offnote.exe.bak-0.2-20261205`.

## Questions only you can answer

1. **Notes written on the website.** Nothing sends them to AFFiNE today.
   Should the server send them?
2. **Voice notes without a transcript.** Should the server transcribe them
   itself, using your voice-to-text settings?
3. **Edit, delete and pin.** You said "later". When?
4. **Two PCs.** If you sign in on two PCs, both write Markdown copies of phone
   notes. Keep that, or pick one PC?
5. **App name.** An iOS app called "offnote" already exists. Keep the name?
