[CmdletBinding()]
param(
    [switch]$Android,
    [switch]$Assemble
)

$ErrorActionPreference = 'Stop'
$repoRoot = (Resolve-Path (Join-Path $PSScriptRoot '../..')).Path
Push-Location $repoRoot
try {
    & (Join-Path $PSScriptRoot 'check-layout.ps1')
    & python -m unittest discover -s $PSScriptRoot -p 'test_*.py'
    if ($LASTEXITCODE -ne 0) { throw 'Architecture checker tests failed' }
    $patchChecks = Join-Path $repoRoot 'external/tML-Pocket-Patches/scripts/checks'
    & python -m unittest discover -s $patchChecks -p 'test_*.py'
    if ($LASTEXITCODE -ne 0) { throw 'Patch checker tests failed' }
    # The external patch project shares the launcher framework but lives outside managed/.
    $previousProps = $env:DirectoryBuildPropsPath
    try {
        $env:DirectoryBuildPropsPath = Join-Path $repoRoot 'managed/Directory.Build.props'
        dotnet build MobileLauncher.slnx -c Release
        if ($LASTEXITCODE -ne 0) { throw 'Managed build failed' }
    } finally { $env:DirectoryBuildPropsPath = $previousProps }
    foreach ($suite in @('scripts/checks/StoreCatalog', 'scripts/checks/SteamCloudRoutes', 'scripts/checks/SaveCore',
            'scripts/checks/ControlLayers', 'scripts/checks/InventoryEquipment', 'scripts/checks/ExternalUiTransform',
            'scripts/checks/GameplayInput', 'scripts/checks/PeTextures', 'scripts/checks/ModCompatibility', 'scripts/checks/ModConfigRegression',
            'external/tML-Pocket-Patches/Tests')) {
        dotnet run --project $suite -c Release
        if ($LASTEXITCODE -ne 0) { throw "Managed regression failed in $suite" }
    }
    if ($Android -or $Assemble) {
        & (Join-Path $PSScriptRoot 'check-runtime.ps1')
        cargo test --manifest-path android/native/perf-rs/Cargo.toml -p tml-launcher-ui-rs
        if ($LASTEXITCODE -ne 0) { throw 'Rust launcher UI tests failed' }
        Push-Location (Join-Path $repoRoot 'android')
        try {
            $tasks = @('--console=plain', ':app:testDebugUnitTest')
            if ($Assemble) { $tasks += ':app:assembleDebug' }
            & .\gradlew.bat @tasks
            if ($LASTEXITCODE -ne 0) { throw 'Android checks failed' }
        } finally { Pop-Location }
    }
    if ($Assemble) {
        & (Join-Path $PSScriptRoot 'check-apk.ps1') -ApkPath (Join-Path $repoRoot 'android/app/build/outputs/apk/debug/app-arm64-v8a-debug.apk')
    }
} finally { Pop-Location }
