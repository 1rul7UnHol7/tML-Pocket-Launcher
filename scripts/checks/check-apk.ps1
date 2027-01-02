[CmdletBinding()]
param(
    [Parameter(Mandatory = $true)]
    [string]$ApkPath,
    [switch]$DeckOnDemand
)

$ErrorActionPreference = 'Stop'
if (-not (Test-Path -LiteralPath $ApkPath)) { throw "APK not found: $ApkPath" }

$jarCommand = Get-Command jar -ErrorAction SilentlyContinue
if ($null -ne $jarCommand) {
    $entries = @(& $jarCommand.Source tf $ApkPath)
    if ($LASTEXITCODE -ne 0) { throw 'jar could not inspect the APK' }
} else {
    Add-Type -AssemblyName System.IO.Compression.FileSystem
    $archive = [System.IO.Compression.ZipFile]::OpenRead((Resolve-Path -LiteralPath $ApkPath))
    try {
        $entries = @($archive.Entries | ForEach-Object { $_.FullName })
    } finally {
        $archive.Dispose()
    }
}

if ($entries -match '^assets/(steam/gamescope[^/]*\.tar\.(xz|sha256)|runtime/gamescope-.*\.pack)$') {
    throw 'The Linux runtime must be downloaded on demand'
}

if ($DeckOnDemand -or $entries -contains 'assets/steam/tool/launch') {
    if ($entries -match '^lib/arm64-v8a/lib(deck_turnip|deck_drm|gamescope_android|gamescope_reaper)\.so$') {
        throw 'Deck must use only the system Vulkan bridge and Xwayland'
    }
    foreach ($entry in @(
        'assets/steam/MaliBridge-LICENSE.txt', 'assets/steam/MaliBridge-NOTICE.txt',
        'assets/steam/Deck-Pocket-LICENSE.txt', 'assets/steam/tool/launch',
        'assets/steam/tool/compatibilitytool.vdf', 'assets/steam/tool/toolmanifest.vdf',
        'assets/wayland/keymap.xkb', 'assets/steam/libddnatv-hook.so',
        'assets/steam/libdeck_sysv.so', 'assets/steam/steam-lsof', 'assets/steam/taskset',
        'steam/1793740892.txt', 'steam/1793740892.manifest',
        'lib/arm64-v8a/libddexec.so', 'lib/arm64-v8a/libvkbridge_server.so',
        'lib/arm64-v8a/libdeck_glibc_loader.so', 'lib/arm64-v8a/libvulkan_droidbridge.so'
    )) {
        if ($entries -notcontains $entry) { throw "Missing Deck runtime dependency: $entry" }
    }
}

if ($entries -match '^assets/runtime/dotnet\.tar\.xz$') {
    throw 'APK contains a downloadable .NET 10 runtime archive'
}

if ($entries -match '^assets/runtime-arm64-net11/dotnet\.tar\.xz$') {
    throw 'APK contains a downloadable .NET 11 runtime archive'
}

if ($entries -match '^lib/[^/]+/lib(SDL2_native|FNA3D_sdl2|FAudio_sdl2)\.so$') {
    throw 'APK contains the retired native SDL2 backend'
}

if ($entries -match '^lib/[^/]+/libFNA3D_[0-9]+[.]so$') {
    throw 'APK contains a retired FNA3D engine'
}

$isArm32 = ($entries -contains 'lib/armeabi-v7a/libmain.so') -and -not ($entries -contains 'lib/arm64-v8a/libmain.so')
$abi = if ($isArm32) { 'armeabi-v7a' } else { 'arm64-v8a' }
$runtimeRequired = if ($isArm32) {
    @(
        'assets/runtime-arm32/dotnet.tar.xz',
        'assets/runtime-arm32/file-sha256.json'
    )
} else {
    @(
        'assets/runtime/file-sha256.json',
        'assets/runtime/libSystem.Security.Cryptography.Native.Android.so',
        'assets/runtime-arm64-net11/file-sha256.json'
    )
}

foreach ($required in @(
    "lib/$abi/libmain.so",
    "lib/$abi/libtml_ui.so",
    'assets/launcher-strings.xz',
    'control-layout.json',
    'compact-art.json',
    'assets/mod-translation.html',
    'assets/translation/NOTICE.txt',
    'assets/translation/MPL-2.0',
    'assets/translation/engine/translator-worker.js',
    'assets/translation/engine/bergamot-translator-worker.js',
    'assets/translation/engine/bergamot-translator-worker.wasm',
    'i18n/gog-labels.json',
    'i18n/legacy.properties',
    'i18n/mod-headers.tsv',
    'i18n/retired-layouts.txt',
    'i18n/workshop-names.tsv',
    "lib/$abi/libtheorafile.so",
    "lib/$abi/libSDL3.so",
    "lib/$abi/libSDL2_compat.so",
    "lib/$abi/libFNA3D_sdl3.so",
    "lib/$abi/libFAudio_sdl3.so",
    "lib/$abi/libc++_shared.so",
    "lib/$abi/libterraria_converter.so",
    'assets/mobile-controls/control-sprites.json',
    'assets/mobile-controls/control-textures.json',
    'assets/mobile-controls/asset-aliases.json',
    'assets/launcher/manifest.json',
    'assets/launcher/touch-drawings.json',
    'assets/launcher/calamity-drawings.json',
    'assets/launcher/fargo-drawings.json',
    'assets/launcher/payload.tar.xz',
    'assets/patches/Game/manifest.json',
    'assets/patches/Mods/NoxusBoss/manifest.json',
    'assets/licenses/steamkit-license.txt',
    'assets/licenses/pixelarticons-license.txt',
    'assets/licenses/uigenerator-license.txt',
    'assets/licenses/liquidglass/LICENSE',
    'assets/licenses/liquidglass/NOTICE'
) + $runtimeRequired) {
    if (-not ($entries -contains $required)) { throw "APK is missing $required" }
    Write-Output "Found $required"
}

$gameEntries = @($entries | Where-Object {
    $_ -like 'assets/game/*' -or
    $_ -like '*/tModLoader.zip' -or
    $_ -like '*.rawimg' -or
    $_ -like 'assets/launcher/control-sprites/*' -or
    $_ -like '*/control-art.zip' -or
    $_ -like 'assets/launcher/BuiltinMods/*' -or
    $_ -match '(?i)(^|/)(tModLoader|FNA)\.dll$' -or
    $_ -match '(?i)^assets/(launcher/)?Content/'
})
if ($gameEntries.Count -gt 0) {
    throw "APK contains game resources: $($gameEntries -join ', ')"
}
$legacyProfileEntries = @($entries | Where-Object { $_ -match '^assets/mobile-terraria/.*\.(zip|png|xnb)$' })
if ($legacyProfileEntries.Count -gt 0) {
    throw "APK contains obsolete mobile Terraria files: $($legacyProfileEntries -join ', ')"
}
Write-Output 'Verified APK excludes the tModLoader release ZIP and game resources'
if (@($entries | Where-Object { $_ -like 'assets/ui/*' }).Count -gt 0) {
    throw 'APK contains obsolete WebView UI assets'
}

& python (Join-Path $PSScriptRoot 'check-runtime-assets.py') $ApkPath
if ($LASTEXITCODE -ne 0) { throw 'Packaged runtime and control artwork checks failed' }

# The stores host loads libmain directly, without the game's SDL preloads.
# Validate its transitive DT_NEEDED entries against actual APK filenames.
Add-Type -AssemblyName System.IO.Compression.FileSystem
$archive = [System.IO.Compression.ZipFile]::OpenRead((Resolve-Path -LiteralPath $ApkPath))
try {
    $prefix = "lib/$abi/"
    $expectedElfClass = if ($isArm32) { 1 } else { 2 }
    $systemLibraries = @('libc.so', 'libm.so', 'libdl.so', 'liblog.so', 'libandroid.so', 'libOpenSLES.so', 'libGLESv1_CM.so', 'libGLESv2.so', 'libGLESv3.so', 'libEGL.so', 'libvulkan.so', 'libz.so', 'libjnigraphics.so', 'libaaudio.so')
    $pending = [Collections.Generic.Queue[string]]::new()
    $visited = [Collections.Generic.HashSet[string]]::new([StringComparer]::Ordinal)
    $pending.Enqueue('libmain.so')
    $pending.Enqueue('libtheorafile.so')
    $pending.Enqueue('libterraria_converter.so')
    while ($pending.Count -gt 0) {
        $name = $pending.Dequeue()
        if (-not $visited.Add($name)) { continue }
        $entry = $archive.GetEntry($prefix + $name)
        if ($null -eq $entry) { throw "APK is missing native dependency $name" }
        $stream = $entry.Open()
        $memory = [IO.MemoryStream]::new()
        try {
            $stream.CopyTo($memory)
            $elf = $memory.ToArray()
        } finally {
            $memory.Dispose()
            $stream.Dispose()
        }
        $minHeader = if ($isArm32) { 52 } else { 64 }
        if ($elf.Length -lt $minHeader -or [BitConverter]::ToUInt32($elf, 0) -ne 0x464c457f -or $elf[4] -ne $expectedElfClass -or $elf[5] -ne 1) {
            throw "Expected a little-endian ELF$(if ($isArm32) { 32 } else { 64 }) native library: $name"
        }
        $sectionOffset = if ($isArm32) { [uint64][BitConverter]::ToUInt32($elf, 32) } else { [BitConverter]::ToUInt64($elf, 40) }
        $sectionSize = [BitConverter]::ToUInt16($elf, $(if ($isArm32) { 46 } else { 58 }))
        $sectionCount = [BitConverter]::ToUInt16($elf, $(if ($isArm32) { 48 } else { 60 }))
        $minSectionSize = if ($isArm32) { 40 } else { 64 }
        if ($sectionSize -lt $minSectionSize -or $sectionCount -eq 0 -or $sectionOffset + $sectionSize * $sectionCount -gt $elf.Length) {
            throw "Invalid ELF section headers: $name"
        }
        $foundDynamic = $false
        for ($index = 0; $index -lt $sectionCount; $index++) {
            $section = [int]($sectionOffset + $index * $sectionSize)
            if ([BitConverter]::ToUInt32($elf, $section + 4) -ne 6) { continue } # SHT_DYNAMIC
            $foundDynamic = $true
            $offset = if ($isArm32) { [uint64][BitConverter]::ToUInt32($elf, $section + 16) } else { [BitConverter]::ToUInt64($elf, $section + 24) }
            $size = if ($isArm32) { [uint64][BitConverter]::ToUInt32($elf, $section + 20) } else { [BitConverter]::ToUInt64($elf, $section + 32) }
            $link = [BitConverter]::ToUInt32($elf, $section + $(if ($isArm32) { 24 } else { 40 }))
            $stride = if ($isArm32) { [uint64][BitConverter]::ToUInt32($elf, $section + 36) } else { [BitConverter]::ToUInt64($elf, $section + 56) }
            $entryWidth = if ($isArm32) { 8 } else { 16 }
            if ($link -ge $sectionCount -or $stride -lt $entryWidth -or $offset + $size -gt $elf.Length) { throw "Invalid ELF dynamic table: $name" }
            $strings = [int]($sectionOffset + $link * $sectionSize)
            $stringOffset = if ($isArm32) { [uint64][BitConverter]::ToUInt32($elf, $strings + 16) } else { [BitConverter]::ToUInt64($elf, $strings + 24) }
            $stringSize = if ($isArm32) { [uint64][BitConverter]::ToUInt32($elf, $strings + 20) } else { [BitConverter]::ToUInt64($elf, $strings + 32) }
            if ($stringOffset + $stringSize -gt $elf.Length) { throw "Invalid ELF string table: $name" }
            for ($position = $offset; $position + $entryWidth -le $offset + $size; $position += $stride) {
                $tag = if ($isArm32) { [int64][BitConverter]::ToInt32($elf, [int]$position) } else { [BitConverter]::ToInt64($elf, [int]$position) }
                if ($tag -eq 0) { break } # DT_NULL
                if ($tag -ne 1) { continue } # DT_NEEDED
                $value = if ($isArm32) { [uint64][BitConverter]::ToUInt32($elf, [int]($position + 4)) } else { [BitConverter]::ToUInt64($elf, [int]($position + 8)) }
                if ($value -ge $stringSize) { throw "Invalid ELF dependency name: $name" }
                $start = [int]($stringOffset + $value)
                $end = $start
                while ($end -lt $stringOffset + $stringSize -and $elf[$end] -ne 0) { $end++ }
                if ($end -eq $stringOffset + $stringSize) { throw "Unterminated ELF dependency name: $name" }
                $needed = [Text.Encoding]::UTF8.GetString($elf, $start, $end - $start)
                if ($systemLibraries -ccontains $needed) { continue }
                if ($null -eq $archive.GetEntry($prefix + $needed)) {
                    throw "APK cannot load $name directly: dependency $needed is not packaged (game preloading must not be required by the stores host)"
                }
                $pending.Enqueue($needed)
            }
        }
        if (-not $foundDynamic) { throw "ELF dynamic table not found: $name" }
    }
    Write-Output 'Verified libmain and Terraria converter native dependency closure without game preloads'
} finally {
    $archive.Dispose()
}
