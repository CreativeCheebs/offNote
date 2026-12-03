# Offnote workspace handoff

Updated 2026-11-29. This is the combined workspace at the repository root.

- `qt-offnote/` is the Windows Qt 6 Widgets client.
- `Android/` is the imported Android project, previously developed separately.
  Read its `AGENTS.md`, `CLAUDE.md` and `PROJECT-STATUS.md` before Android work.
  Its working-tree build declares 1.4.0, versionCode 6, but its git HEAD is "Release 1.3.0" (versionCode 5) and the 1.4.0 changes are uncommitted; Android is a nested repo not yet merged into this one. Room is version 3 (schema exports, forward migrations). Historical phone checks are recorded there.
- `connectors/affine-sidecar/` is the maintained Linux sidecar source.
- Root Codex skills and Claude skills include both clients. Android keeps its
  scoped instructions, skills, signing configuration and release workflow.
  Its nested `.git/` history remains intact; no histories were rewritten or
  commits made. Treat it as its own repository when reviewing/staging Android
  changes; do not accidentally stage the directory as a Git submodule.

## Latest Qt changes and checks

Recognized hashtags share one teal highlight using the routing parser. New
text deliveries use `- HH:mm:ss note text` with indented continuation lines;
the updated sidecar creates native AFFiNE bullets. Existing entries stay intact.
Qt build and both CTest targets passed with scratch APPDATA and a local sidecar
stub; the three offline sidecar tests passed. No desktop visual check was run.

## Remaining Android parity work

Android's text delivery still uses timestamp headings for Markdown and its older
timestamp text for AFFiNE. Align it with the Qt timestamped bullets in a separate
Android behavior change, with tests and a semantic version bump. Importing the
workspace did not change Android behavior or run builds/device tests.

## Linux operations

See `docs/SIDECAR-DEPLOYMENT.md`. Ship credentials and downloaded source snapshots
are local-only under ignored `tools/`. Never copy server credentials or data into
the maintained source tree. Deploy only when requested; source backups and
health checks support rollback. No test note is needed for a deployment check.

Deployment on 2026-11-22 passed all three sidecar tests on Linux, service health,
authentication rejection, authenticated invalid-date rejection, source hash
verification and unchanged credential-file hashes. Backup:
`<server-path>/offnote-sidecar-backups/20261121T191703Z`.
