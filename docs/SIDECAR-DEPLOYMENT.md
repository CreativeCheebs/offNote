# AFFiNE sidecar source sync and deployment

Maintain source in `connectors/affine-sidecar/`. The Linux copy is
`<server-path>/affine-sidecar` on `<sidecar-host>`, managed by
`systemctl --user ... offnote-sidecar.service`.

The local-only `tools/ship/send.py` provides authenticated file upload and command
execution on port 8765. It reads the shared token from its environment or token
file; never print it. `tools/README.md` was copied from JitterBug: its JitterBug
deployment commands are unrelated to Offnote and must not be used here.

From the Offnote root, download and compare source before changing the server:

```powershell
python tools/ship/affine_sync.py pull
```

Snapshots land under `tools/ship/out/affine-remote-<UTC timestamp>/`. Compare them
with `connectors/affine-sidecar/`, preserve remote-only changes, edit locally,
then run `npm test` from the source folder. Only after a user requests deployment:

```powershell
python tools/ship/affine_sync.py deploy --snapshot tools/ship/out/affine-remote-<UTC timestamp>
```

The helper rejects concurrent remote source changes and dependency changes,
stages an explicit list of source files, runs syntax and offline test checks,
backs up existing source under `<server-path>/offnote-sidecar-backups/`,
installs the update, and restarts only the sidecar service. It verifies health,
authentication rejection, authenticated invalid-date rejection, exact source
hashes, and unchanged private configuration. Validation never appends a note.
On failure it restores source and restarts the previous service.

No `.env`, `connectors.json`, node_modules, databases, or server data are
downloaded or uploaded. Private config is read internally on Linux for checks;
its contents are never printed. The source-only backup manifest records which
files existed before the update. For manual rollback, restore those backed-up
files, remove only newly introduced source files identified by null manifest
entries, restart the user service, and check `/health`.

The sync helper and ship token remain ignored, local tools. A different machine
needs its own authorized ship setup; this document does not contain credentials.
