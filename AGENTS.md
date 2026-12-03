# Offnote project guidance

**Next work:** when no specific task is given, open `ROADMAP.md`, follow its "How to pick up" steps, and start the first unchecked item. Leave anything marked Open in `DECISIONS.md` for the owner. After any code change, build and start the changed app (steps in `ROADMAP.md`).

Read `README.md`, `CLAUDE.md`, and relevant build files before changing code. This repository has two clients for one quick capture workflow: the Qt desktop app and the Android app. They do not share a UI or database. The earlier Tauri, WinForms, Avalonia, WinUI, GTK and Compose desktop clients were removed; they remain in git history (commit 84e8caa is the last one containing them).

## Layout

- `Android/app/`: Android app, Room outbox, WorkManager delivery, and lockscreen capture.
- `Android/shared-ui/`: platform-neutral Compose Material 3 screens. Read `Android/AGENTS.md`, `Android/CLAUDE.md`, and `Android/PROJECT-STATUS.md` before Android work.
- `qt-offnote/`: the chosen Windows desktop client (Qt 6 Widgets, C++): widget-free core (config, router, store, delivery) plus capture and Settings windows; `tests/` has `OffnoteQtTests` and a sidecar stub.
- `connectors/affine-sidecar/`: authenticated HTTP bridge to self-hosted AFFiNE.
- `connectors/setup/`: desktop configuration helper; see its limitation in `README.md`.

## Direction

Qt 6 Widgets is the only desktop client (lowest memory, about 50-60 MB). Its C++ routing and delivery is a port of the removed Tauri client's Rust logic. Keep Android notification, foreground service, Room, WorkManager and encrypted config on Android. No iOS target exists yet.

Saving must persist locally before network delivery. Failed delivery remains retryable. Preserve the `config.yaml` format, routing semantics, sidecar authentication, and existing user data.

## Workflow

Repository skills live in `.agents/skills/`; verify their instructions against actual files. On Windows run Gradle from `Android/` with `gradlew.bat`; use `npm` for the sidecar and `qt-offnote\build.bat` (MSYS2 MinGW, needs qt6-base and yaml-cpp) for Qt. Test Qt against a scratch `APPDATA`. Report exact checks and platform gaps. Never print credentials or commit local config, databases, signing material, or build outputs. Preserve unrelated working-tree edits.

After every finished task that changes an app (Qt, Android, sidecar): build it, quit the running copy, install and relaunch it, then re-verify. Qt: follow `ROADMAP.md` step 4 (quit the running Offnote first — it is single-instance, so a second copy only nudges the old one; back up the installed exe, copy the fresh build over it, check `ldd` finds every DLL, then start it). Android: `installDebug` plus the start intent when a device is present, otherwise say so. Never leave a stale running copy in place and never run the build-folder exe side by side with the installed one.

## Combined workspace and handoff

`Android/` is the imported Android project; do not recreate `android-offnote/`.
Read `PROJECT-STATUS.md` for the workspace handoff and the Android status for its
device history. Android and Qt have separate databases and version numbers.
Keep the YAML config shape and destination note formats aligned across clients.
Use semantic versioning for Android behavior changes; keep Android changelog
entries to one short line per change. Publish APKs only when requested, using
the F-Droid instructions in `Android/AGENTS.md`.

Skills in `.agents/skills/` are mirrored in `.claude/skills/`; review roles live
in `.claude/agents/` and `.agents/skills/engineering-review/references/`.
Android's scoped guidance and skills remain available under `Android/`.
For requested delegation, choose an efficient model with low reasoning for
routine work and stronger reasoning for complex work, using models available
to the current provider. Claude's Haiku/Sonnet/Opus routing is Android-scoped.

## Web app and server deployment

The web companion lives in `web/` (Go + SQLite, one static binary, read
`web/README.md` first). Passwordless SSH is available on `192.168.0.8` as
user `aakash`. The server keeps a folder `~/offnote-web` (binary,
`Dockerfile`, `compose.yaml`) and a Docker container whose volume mount
holds **everything** in SQLite (`auth.db` plus `notes/user_<id>.db`);
never store web state anywhere else. After every task that changes the web
app: rebuild the Linux binary, copy it over with the deploy files, repack
the container and restart the server on `192.168.0.8`:

```powershell
# From X:\Personal\Offnote\web
$env:GOOS = 'linux'; $env:CGO_ENABLED = '0'
go build -trimpath -ldflags '-s -w' -o offnote-web ./cmd/web
scp offnote-web Dockerfile compose.yaml aakash@192.168.0.8:offnote-web/
ssh aakash@192.168.0.8 'cd ~/offnote-web && chmod +x offnote-web && docker compose up --build -d && sleep 3 && curl -sf http://localhost:8091/health'
```

New binary names are executable only after an explicit `chmod +x` (scp
drops the bit); the health check must print `ok`. Never ship live database
files or credentials. If the site is unreachable after a restart, roll back
to the previous binary kept beside it and report.

## Linux sidecar source and deployment

The maintained source is `connectors/affine-sidecar/`. The deployed copy is
`<server-path>/affine-sidecar` on the Linux host, managed by the user
service `offnote-sidecar.service`. Read `docs/SIDECAR-DEPLOYMENT.md` and the local
`tools/README.md` for the authenticated ship connection. Pull and compare the
deployed source before updating, edit/test here, then deploy only when asked.
Keep credentials, node_modules, databases and server data out of source sync.
