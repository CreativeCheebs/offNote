# Contributing to Offnote

Thanks for helping. Read `README.md`, `DECISIONS.md` and `CLAUDE.md` first.

## Build in about five minutes

### Windows desktop (Qt 6)

1. Install [MSYS2](https://www.msys2.org/), then in the MinGW64 shell:
   `pacman -S mingw-w64-x86_64-{qt6-base,yaml-cpp,sqlite3,cmake,ninja,gcc}`
2. From the repo root: `qt-offnote\build.bat`, or
   `cmake -S qt-offnote -B qt-offnote/build -G Ninja && cmake --build qt-offnote/build`.
3. Test against a scratch profile so your real notes are untouched:
   `set APPDATA=%TEMP%\offnote-test` and `set QT_QPA_PLATFORM=offscreen`, then
   `ctest --test-dir qt-offnote/build --output-on-failure`.

### Android

1. Install JDK 17 and the Android SDK (set `ANDROID_HOME`).
2. From `Android/`: `./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleDebug`
   (`gradlew.bat` on Windows).
3. Device behavior needs a device or emulator; say plainly what you did not test.

Android currently lives in a nested git repository and is to be merged into
this one. Until then, send Android changes against the layout described in
`Android/AGENTS.md`.

### Sidecar

`cd connectors/affine-sidecar && npm ci && npm test`. Tests are offline; never
point them at a live AFFiNE or sidecar.

## Rules

- **Golden vectors.** Note format, tag routing and config parsing are shared by
  both clients through the test vectors in `spec/vectors/`. A behavior change
  updates the vectors first, and both clients must pass them.
- **No tokens or note text in logs**, diagnostics, tests or issue reports.
- Keep `config.yaml` and the database schema backward compatible; changes are
  additive and need a tested migration.
- Keep changes small and focused; update `README.md` when behavior changes.
- Do not commit local config, databases, signing material or build outputs.

## Sign-off (DCO)

Certify the [Developer Certificate of Origin](https://developercertificate.org/)
by signing off each commit: `git commit -s`, which adds
`Signed-off-by: Your Name <you@example.com>`.

By contributing you agree your work is licensed under Apache-2.0.
