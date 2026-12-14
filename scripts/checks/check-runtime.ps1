[CmdletBinding()]
param(
    [string]$ArchivePath
)

$ErrorActionPreference = 'Stop'
$repoRoot = (Resolve-Path (Join-Path $PSScriptRoot '../..')).Path
$version = [IO.File]::ReadAllText((Join-Path $repoRoot 'android/runtime/runtime-version.txt')).Trim()
$manifestPath = Join-Path $repoRoot 'android/app/src/main/assets/runtime/file-sha256.json'
$manifest = Get-Content -LiteralPath $manifestPath -Raw | ConvertFrom-Json
$prefix = "shared/Microsoft.NETCore.App/$version/"
foreach ($name in @('libcoreclr.so', 'libclrjit.so', 'System.Private.CoreLib.dll', 'libSystem.Security.Cryptography.Native.Android.so')) {
    if ($manifest."$prefix$name" -notmatch '^[0-9a-f]{64}$') {
        throw "Runtime manifest is missing a digest for $prefix$name"
    }
}
Write-Output "Verified .NET $version runtime metadata"

if ($ArchivePath) {
    $archive = if ([IO.Path]::IsPathRooted($ArchivePath)) { $ArchivePath } else { Join-Path $repoRoot $ArchivePath }
    $entries = tar -tf $archive
    if ($LASTEXITCODE -ne 0) { throw 'tar could not read the runtime archive' }
    $entries = @($entries | ForEach-Object { $_ -replace '^\./', '' -replace '^dotnet/', '' })
    foreach ($relative in $manifest.PSObject.Properties.Name) {
        $entry = $relative
        if ($archive -like '*.nupkg' -and $relative.StartsWith($prefix)) {
            $folder = if ($relative -match '\.(dll|json)$') { 'lib/net10.0' } else { 'native' }
            $entry = "runtimes/android-arm64/$folder/$([IO.Path]::GetFileName($relative))"
        }
        if ($entries -cnotcontains $entry) { throw "Runtime archive is missing $entry" }
    }
    Write-Output "Verified runtime archive entries in $archive"
}
