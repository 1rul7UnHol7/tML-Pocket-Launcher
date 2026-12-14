[CmdletBinding()]
param([switch]$Arm32)

$ErrorActionPreference = 'Stop'
$repoRoot = (Resolve-Path (Join-Path $PSScriptRoot '../..')).Path
$hostProject = Join-Path $repoRoot 'managed/MobileLauncher.Host/MobileLauncher.Host.csproj'
$publishRoot = Join-Path $repoRoot 'build/launcher-publish'
$assetParent = [IO.Path]::GetFullPath((Join-Path $repoRoot 'android/app/src/main/assets'))
$assetRoot = Join-Path $assetParent 'launcher'

# Both are generated directories with fixed names inside this checkout.
foreach ($generatedPath in @($publishRoot, $assetRoot, (Join-Path $assetParent 'game'))) {
    $resolvedPath = [IO.Path]::GetFullPath($generatedPath)
    if (-not $resolvedPath.StartsWith($repoRoot + [IO.Path]::DirectorySeparatorChar, [StringComparison]::OrdinalIgnoreCase)) {
        throw "Refusing to clean generated files outside the checkout: $resolvedPath"
    }
    if (Test-Path -LiteralPath $resolvedPath) {
        Remove-Item -LiteralPath $resolvedPath -Recurse -Force
    }
}

# Android starts both assemblies through CoreCLR in the current process.
dotnet publish $hostProject -c Release -p:UseAppHost=false --self-contained false -o $publishRoot
if ($LASTEXITCODE -ne 0) { throw "Launcher publish failed with exit code $LASTEXITCODE" }

dotnet publish (Join-Path $repoRoot 'managed/MobileLauncher.Stores/MobileLauncher.Stores.csproj') -c Release -p:UseAppHost=false --self-contained false -o (Join-Path $publishRoot 'Stores')
if ($LASTEXITCODE -ne 0) { throw "Store service publish failed with exit code $LASTEXITCODE" }

New-Item -ItemType Directory -Path $assetRoot -Force | Out-Null
Copy-Item -Path (Join-Path $publishRoot '*') -Destination $assetRoot -Recurse -Force
$unusedMonomod = @('MonoMod.Iced.dll', 'Mono.Cecil.Mdb.dll', 'Mono.Cecil.Pdb.dll')
$compatDirectory = if ($Arm32) { 'MonoMod.Android' } else { 'MonoMod.Android11' }
$compat11 = New-Item -ItemType Directory -Force -Path (Join-Path $assetRoot $compatDirectory)
Get-ChildItem (Join-Path $repoRoot 'external/monomod-arm32/*.dll') | Where-Object { $unusedMonomod -notcontains $_.Name -and $_.Name -ne 'System.IO.Hashing.dll' } | Copy-Item -Destination $compat11 -Force
Copy-Item (Join-Path $repoRoot 'external/monomod-arm32/LICENSE') -Destination $compat11 -Force
foreach ($unused in $unusedMonomod) {
    $candidate = Join-Path $assetRoot "MonoMod.Android/$unused"
    if (Test-Path -LiteralPath $candidate) { Remove-Item -LiteralPath $candidate -Force }
}
$steamkitDll = Join-Path $assetRoot 'Stores/SteamKit2.dll'
$storesDll = Join-Path $assetRoot 'Stores/MobileLauncher.Stores.dll'
if ((Test-Path -LiteralPath $steamkitDll) -and (Test-Path -LiteralPath $storesDll)) {
    $trimmedTmp = Join-Path $assetRoot 'Stores/SteamKit2.trimmed.dll'
    dotnet run --project (Join-Path $repoRoot 'scripts/build/steamkit-trimmer/SteamKitTrimmer.csproj') -c Release -- $storesDll $steamkitDll $trimmedTmp
    if ($LASTEXITCODE -ne 0) { throw 'SteamKit2 trimming failed' }
    Move-Item -LiteralPath $trimmedTmp -Destination $steamkitDll -Force
}
if (-not $Arm32) {
    & (Join-Path $PSScriptRoot 'prepare-monomod-jit.ps1') -Dotnet11 -Destination (Join-Path $compat11 'MonoMod.Core.dll')
    & (Join-Path $PSScriptRoot 'prepare-monomod-jit.ps1') -Destination (Join-Path $assetRoot 'MonoMod.Android/MonoMod.Core.dll')
}
python (Join-Path $PSScriptRoot 'draw-control-art.py') (Join-Path $assetRoot 'touch-drawings.json')
if ($LASTEXITCODE -ne 0) { throw 'Touch drawing compilation failed' }
& (Join-Path $PSScriptRoot 'prepare-game-references.ps1')
# Default to pure TieredPGO JIT (opt-in via TML_ENABLE_R2R=1): ARMv8.0 R2R slows splash startup
# and inserts cross-assembly stubs on MobileLauncher.Patches calls into tModLoader/FNA.
$useArm64R2R = (-not $Arm32) -and ($env:TML_ENABLE_R2R -eq '1')
if ($useArm64R2R) {
    $r2rGameplayOut = Join-Path $publishRoot 'r2r-gameplay'
    dotnet publish (Join-Path $repoRoot 'managed/MobileLauncher.Gameplay/MobileLauncher.Gameplay.csproj') -c Release -r linux-bionic-arm64 -p:UseAppHost=false -p:PublishReadyToRun=true -p:PublishReadyToRunComposite=false "-p:PublishReadyToRunCrossgen2ExtraArgs=--instruction-set:base" --self-contained false -o $r2rGameplayOut --nologo
    if ($LASTEXITCODE -ne 0) { throw 'Built-in gameplay R2R publish failed' }
    Copy-Item -LiteralPath (Join-Path $r2rGameplayOut 'MobileLauncher.Gameplay.dll') -Destination $assetRoot -Force

    $r2rPatchesOut = Join-Path $publishRoot 'r2r-patches'
    dotnet publish (Join-Path $repoRoot 'external/tML-Pocket-Patches/MobileLauncher.Patches.csproj') -c Release -r linux-bionic-arm64 -p:UseAppHost=false -p:PublishReadyToRun=true -p:PublishReadyToRunComposite=false "-p:PublishReadyToRunCrossgen2ExtraArgs=--instruction-set:base" --self-contained false `
        "-p:LauncherRoot=$repoRoot" "-p:DirectoryBuildPropsPath=$(Join-Path $repoRoot 'managed/Directory.Build.props')" -o $r2rPatchesOut --nologo
    if ($LASTEXITCODE -ne 0) { throw 'Built-in patches R2R publish failed' }
    Copy-Item -LiteralPath (Join-Path $r2rPatchesOut 'MobileLauncher.Patches.dll') -Destination $assetRoot -Force
    Copy-Item -LiteralPath (Join-Path $r2rPatchesOut 'Pocket.Patches.Abstractions.dll') -Destination $assetRoot -Force
} else {
    dotnet build (Join-Path $repoRoot 'managed/MobileLauncher.Gameplay/MobileLauncher.Gameplay.csproj') -c Release --nologo
    if ($LASTEXITCODE -ne 0) { throw 'Built-in gameplay patch build failed' }
    Copy-Item -LiteralPath (Join-Path $repoRoot 'managed/MobileLauncher.Gameplay/bin/Release/net10.0/MobileLauncher.Gameplay.dll') -Destination $assetRoot -Force
    dotnet build (Join-Path $repoRoot 'external/tML-Pocket-Patches/MobileLauncher.Patches.csproj') -c Release --nologo `
        "-p:LauncherRoot=$repoRoot" "-p:DirectoryBuildPropsPath=$(Join-Path $repoRoot 'managed/Directory.Build.props')"
    if ($LASTEXITCODE -ne 0) { throw 'Built-in patches build failed' }
    Copy-Item -LiteralPath (Join-Path $repoRoot 'external/tML-Pocket-Patches/bin/Release/net10.0/MobileLauncher.Patches.dll') -Destination $assetRoot -Force
    Copy-Item -LiteralPath (Join-Path $repoRoot 'external/tML-Pocket-Patches/bin/Release/net10.0/Pocket.Patches.Abstractions.dll') -Destination $assetRoot -Force
}
Copy-Item -LiteralPath (Join-Path $repoRoot 'external/tML-Pocket-Patches/LICENSE') -Destination (Join-Path $assetRoot 'RotatingartLauncher-LICENSE.txt') -Force
$hashes = [ordered]@{}
Get-ChildItem -LiteralPath $assetRoot -Recurse -File | Where-Object { $_.Name -ne 'touch-drawings.json' } | ForEach-Object {
    $relative = $_.FullName.Substring($assetRoot.Length + 1).Replace('\', '/')
    $stream = [IO.File]::OpenRead($_.FullName)
    $sha256 = [Security.Cryptography.SHA256]::Create()
    try {
        $hashes[$relative] = [BitConverter]::ToString($sha256.ComputeHash($stream)).Replace('-', '').ToLowerInvariant()
    } finally {
        $sha256.Dispose()
        $stream.Dispose()
    }
}
foreach ($required in @('MobileLauncher.Host.dll', 'MobileLauncher.Host.deps.json', 'MobileLauncher.Host.runtimeconfig.json', 'MobileLauncher.Bootstrap.dll', 'MobileLauncher.Patches.dll', 'MobileLauncher.Gameplay.dll')) {
    if (-not $hashes.Contains($required)) { throw "Launcher publish is missing $required" }
}
python -c "import io, lzma, pathlib, tarfile; root = pathlib.Path(r'$assetRoot'); files = sorted([(p.relative_to(root).as_posix(), p) for p in root.rglob('*') if p.is_file() and p.name != 'touch-drawings.json'], key=lambda x: (pathlib.Path(x[0]).suffix.lower(), pathlib.Path(x[0]).name.lower(), x[0])); buf = io.BytesIO(); tf = tarfile.open(fileobj=buf, mode='w', format=tarfile.USTAR_FORMAT); [tf.addfile(type('T', (), {})() if False else (lambda ti: (setattr(ti, 'size', len(d)), setattr(ti, 'mtime', 0), setattr(ti, 'mode', 0o644), ti)[-1])(tarfile.TarInfo(r)), io.BytesIO(d)) for r, p in files for d in [p.read_bytes()]]; tf.close(); (root / 'payload.tar.xz').write_bytes(lzma.compress(buf.getvalue(), format=lzma.FORMAT_XZ, check=lzma.CHECK_CRC64, filters=[{'id': lzma.FILTER_LZMA2, 'preset': 9 | lzma.PRESET_EXTREME, 'dict_size': 8*1024*1024}])); [p.unlink() for _, p in files]"
if ($LASTEXITCODE -ne 0) { throw 'Launcher payload archiving failed' }
Get-ChildItem -LiteralPath $assetRoot -Recurse -Directory | Sort-Object { $_.FullName.Length } -Descending | Where-Object { -not (Get-ChildItem -LiteralPath $_.FullName -Force) } | Remove-Item -Force
$runtimeVersion = if ($Arm32) { '11.0.0' } else { [IO.File]::ReadAllText((Join-Path $repoRoot 'android/runtime/runtime-version.txt')).Trim() }
@{ formatVersion = 3; assembly = 'MobileLauncher.Host.dll'; runtime = $runtimeVersion; supportedRuntimes = @($runtimeVersion, '11.0.0' | Select-Object -Unique); payload = 'payload.tar.xz'; files = $hashes } |
    ConvertTo-Json -Depth 4 -Compress | Set-Content -LiteralPath (Join-Path $assetRoot 'manifest.json') -Encoding utf8
Write-Output 'Prepared launcher-only assets. tML, FNA.dll and Terraria Content are supplied by imported packages.'
