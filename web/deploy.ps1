[CmdletBinding(SupportsShouldProcess)]
param(
    [Parameter(Mandatory)]
    [ValidatePattern('^(?:[A-Za-z0-9._-]+@)?[A-Za-z0-9.-]+$')]
    [string] $SshTarget,

    [Parameter(Mandatory)]
    [ValidatePattern('^/[A-Za-z0-9._/-]+$')]
    [string] $RemoteDir,

    [string] $ReleaseDirectory = (Join-Path $PSScriptRoot 'release')
)

$ErrorActionPreference = 'Stop'
if (($RemoteDir.Substring(1) -split '/') | Where-Object { $_ -in @('', '.', '..') }) {
    throw 'RemoteDir must be a normalized absolute path without empty, dot, or parent segments.'
}
$release = (Resolve-Path $ReleaseDirectory).Path
foreach ($name in @('offnote-web', 'Dockerfile', 'compose.yaml')) {
    if (-not (Test-Path -LiteralPath (Join-Path $release $name) -PathType Leaf)) {
        throw "Missing release artifact: $name. Run .\build.ps1 first."
    }
}

$stageName = ".release-stage-$([guid]::NewGuid().ToString('N'))"
$remoteStage = "$RemoteDir/$stageName"
$remoteScript = @'
set -u
target=$1
stage=$2
cd "$target" || exit 10
if ! mkdir .offnote-deploy.lock 2>/dev/null; then
  echo "Another deployment is already running" >&2
  exit 11
fi
cleanup() {
  rm -f "$stage/offnote-web" "$stage/Dockerfile" "$stage/compose.yaml"
  rmdir "$stage" 2>/dev/null || true
  rmdir .offnote-deploy.lock 2>/dev/null || true
}
mutation_started=0
rollback() {
  [ "$mutation_started" -eq 1 ] || return 0
  trap '' HUP INT TERM
  echo "Restoring previous deployment files" >&2
  docker compose down || true
  for f in offnote-web Dockerfile compose.yaml; do
    if [ -f "$backup/$f" ]; then cp -f "$backup/$f" "$f" || true; else rm -f "$f"; fi
  done
  if [ -f "$backup/offnote-web" ]; then chmod +x offnote-web || true; fi
  docker compose up --build -d || true
  mutation_started=0
  echo "Rollback attempted; named data volume preserved" >&2
}
on_signal() {
  signal=$1
  trap - HUP INT TERM
  rollback
  exit "$signal"
}
trap cleanup EXIT
trap 'on_signal 129' HUP
trap 'on_signal 130' INT
trap 'on_signal 143' TERM
stamp=$(date -u +%Y%m%dT%H%M%SZ)
backup=$(mktemp -d ".rollback-$stamp-XXXXXX")
if [ -z "$backup" ] || [ ! -d "$backup" ]; then
  echo "Could not create rollback directory" >&2
  exit 12
fi
old_mount=$(docker inspect --format '{{range .Mounts}}{{if eq .Destination "/data"}}{{.Type}}:{{.Name}}{{end}}{{end}}' offnote-web 2>/dev/null || true)
restore_required=0
for f in offnote-web Dockerfile compose.yaml; do
  if [ -f "$target/$f" ]; then cp -p "$target/$f" "$backup/$f" || exit 12; fi
done
mutation_started=1
for f in offnote-web Dockerfile compose.yaml; do
  if ! cp -f "$stage/$f" "$target/$f"; then restore_required=1; break; fi
done
if [ "$restore_required" -eq 0 ] && chmod +x offnote-web; then
  docker compose up --build -d
  up_status=$?
else
  up_status=1
fi
healthy=0
health=not-started
if [ "$up_status" -eq 0 ]; then
  i=0
  while [ "$i" -le 120 ]; do
    health=$(docker inspect --format '{{.State.Health.Status}}' offnote-web 2>/dev/null || true)
    if [ "$health" = healthy ]; then healthy=1; break; fi
    if [ "$health" = unhealthy ]; then break; fi
    if [ "$i" -eq 120 ]; then break; fi
    sleep 1
    i=$((i + 1))
  done
  new_mount=$(docker inspect --format '{{range .Mounts}}{{if eq .Destination "/data"}}{{.Type}}:{{.Name}}{{end}}{{end}}' offnote-web 2>/dev/null || true)
  new_type=${new_mount%%:*}
  new_volume=${new_mount#*:}
  volume_key=$(docker volume inspect --format '{{index .Labels "com.docker.compose.volume"}}' "$new_volume" 2>/dev/null || true)
  volume_project=$(docker volume inspect --format '{{index .Labels "com.docker.compose.project"}}' "$new_volume" 2>/dev/null || true)
  container_project=$(docker inspect --format '{{index .Config.Labels "com.docker.compose.project"}}' offnote-web 2>/dev/null || true)
  if [ -n "$old_mount" ]; then
    volume_ok=0
    [ "$old_mount" = "$new_mount" ] && volume_ok=1
  else
    volume_ok=0
    if [ "$new_type" = volume ] && [ "$volume_key" = offnote-web-data ] && [ -n "$container_project" ] && [ "$volume_project" = "$container_project" ]; then volume_ok=1; fi
  fi
  if [ "$volume_ok" -ne 1 ]; then
    echo "The /data mount does not match the existing or expected Compose data volume" >&2
    healthy=0
  fi
fi
if [ "$healthy" -eq 1 ]; then
  echo "Deployment healthy; previous files kept in $backup"
  exit 0
fi
echo "Deployment or health check failed after ${i:-0}s (candidate health: $health); restoring previous deployment" >&2
rollback
exit 1
'@

if ($PSCmdlet.ShouldProcess("$SshTarget`:$RemoteDir", 'Upload release, rebuild container, and health-check')) {
    & ssh $SshTarget "mkdir -p '$remoteStage'"
    if ($LASTEXITCODE -ne 0) { throw "Could not create remote staging directory (ssh exit $LASTEXITCODE)" }
    & scp (Join-Path $release 'offnote-web') (Join-Path $release 'Dockerfile') (Join-Path $release 'compose.yaml') "${SshTarget}:$remoteStage/"
    if ($LASTEXITCODE -ne 0) { throw "Release upload failed (scp exit $LASTEXITCODE)" }
    $encoded = [Convert]::ToBase64String([Text.Encoding]::UTF8.GetBytes($remoteScript))
    $command = "echo '$encoded' | base64 -d | sh -s -- '$RemoteDir' '$stageName'"
    & ssh $SshTarget $command
    if ($LASTEXITCODE -ne 0) { throw "Remote deploy or health check failed (ssh exit $LASTEXITCODE)" }
}
