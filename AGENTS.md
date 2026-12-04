# Offnote project guidance

**Next work:** when no specific task is given, open `ROADMAP.md`, follow its "How to pick up" steps, and start the first unchecked item. Leave anything marked Open in `DECISIONS.md` for the owner. After any code change, build and start the changed app (steps in `ROADMAP.md`).

## Working with the owner

The owner is not a developer; treat them as the client and end user. Requests
are often short or vague ("add sync", "this isn't working"). Your job:

- Work out what they actually need as a user, including the obvious pieces they
  did not mention (settings UI, error messages, both clients, docs, migration of
  existing data), and decide how to build it. Ask only about real product
  choices, in plain language, never about implementation details.
- A feature is done only when the owner can use it: it compiles, tests pass,
  and the changed app is rebuilt, installed/deployed and running (see Workflow
  and the deployment sections below). Edited source that was never built or
  shipped is not done.
- Report in plain language: what changed, what they will see, how to try it,
  and anything you could not check (device, visual, server).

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

The primary AI must plan each task and delegate routine execution to one or
more smaller/lower-sized AI agents. For security, architecture, build
foundations, and foundational boilerplate, the primary/larger AI should
implement directly when appropriate or require substantive review of delegated
work before integration. The primary AI remains responsible for the result,
reconciling changes, and preserving unrelated working-tree edits.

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
Choose an efficient smaller/lower-sized model with low reasoning for routine
work and a stronger model for complex work, using models available to the
current provider. Claude's Haiku/Sonnet/Opus routing is Android-scoped.

## Web app and server deployment

The web companion lives in `web/` (Go + SQLite, one static binary; read
`web/README.md` first). For local deployment endpoints, SSH targets, remote
paths, and commands, consult the ignored `PRIVATE-OPERATIONS.md` on this
machine. Keep SQLite state (`auth.db` and per-user note databases) on the
server volume; never copy live databases or credentials into source sync.
After a web app change, use `web/build.ps1` and `web/deploy.ps1` as described
in the private operations file, then verify the health check. Roll back to the
previous binary if the site is unreachable after restart and report.

## Linux sidecar source and deployment

The maintained source is `connectors/affine-sidecar/`. For local deployment
host, path, and connection details, consult the ignored `PRIVATE-OPERATIONS.md`.
Read `docs/SIDECAR-DEPLOYMENT.md` for the source sync workflow. Pull and compare
the deployed source before updating, edit/test here, then deploy only when
asked. Keep credentials, node_modules, databases and server data out of source
sync.
