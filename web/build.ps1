[CmdletBinding()]
param(
    [string] $OutputDirectory = (Join-Path $PSScriptRoot 'release'),
    [switch] $BuildImage
)

$ErrorActionPreference = 'Stop'
$root = (Resolve-Path $PSScriptRoot).Path
$originalLocation = (Get-Location).Path
$outputPath = if ([System.IO.Path]::IsPathRooted($OutputDirectory)) { $OutputDirectory } else { Join-Path $root $OutputDirectory }
$output = [System.IO.Path]::GetFullPath($outputPath)
if (-not $output.StartsWith($root + [System.IO.Path]::DirectorySeparatorChar, [StringComparison]::OrdinalIgnoreCase)) {
    throw "OutputDirectory must be inside the web project: $root"
}
if (-not [String]::Equals([System.IO.Path]::GetDirectoryName($output).TrimEnd('\'), $root.TrimEnd('\'), [StringComparison]::OrdinalIgnoreCase)) {
    throw 'OutputDirectory must be a direct child of the web project.'
}
if (Test-Path -LiteralPath $output) {
    $outputItem = Get-Item -Force -LiteralPath $output
    if (($outputItem.Attributes -band [IO.FileAttributes]::ReparsePoint) -ne 0) {
        throw 'OutputDirectory cannot be a symbolic link or junction.'
    }
    $resolvedOutput = (Resolve-Path -LiteralPath $output).Path
    if (-not $resolvedOutput.StartsWith($root + [System.IO.Path]::DirectorySeparatorChar, [StringComparison]::OrdinalIgnoreCase)) {
        throw 'Resolved OutputDirectory must stay inside the web project.'
    }
}

New-Item -ItemType Directory -Force -Path $output | Out-Null
$binary = Join-Path $output 'offnote-web'
$oldGoos = $env:GOOS
$oldGoarch = $env:GOARCH
$oldCgo = $env:CGO_ENABLED
$env:GOOS = 'linux'
$env:GOARCH = 'amd64'
$env:CGO_ENABLED = '0'
try {
    Push-Location $root
    go build -trimpath -ldflags '-s -w' -o $binary ./cmd/web
    if ($LASTEXITCODE -ne 0) { throw "Go build failed with exit code $LASTEXITCODE" }
    Copy-Item -LiteralPath (Join-Path $root 'Dockerfile'), (Join-Path $root 'compose.yaml') -Destination $output -Force
    if ($BuildImage) {
        Push-Location $output
        docker build --tag offnote-web:release .
        if ($LASTEXITCODE -ne 0) { throw "Docker build failed with exit code $LASTEXITCODE" }
    }
}
finally {
    while ((Get-Location).Path -ne $originalLocation) { Pop-Location }
    if ($null -eq $oldGoos) { Remove-Item Env:GOOS -ErrorAction SilentlyContinue } else { Set-Item Env:GOOS $oldGoos }
    if ($null -eq $oldGoarch) { Remove-Item Env:GOARCH -ErrorAction SilentlyContinue } else { Set-Item Env:GOARCH $oldGoarch }
    if ($null -eq $oldCgo) { Remove-Item Env:CGO_ENABLED -ErrorAction SilentlyContinue } else { Set-Item Env:CGO_ENABLED $oldCgo }
}

Write-Host "Linux release bundle ready in $output"
