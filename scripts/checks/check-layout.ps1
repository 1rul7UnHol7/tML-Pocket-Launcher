[CmdletBinding()]
param()

$ErrorActionPreference = 'Stop'
$repoRoot = (Resolve-Path (Join-Path $PSScriptRoot '../..')).Path
foreach ($required in @('android/settings.gradle.kts', 'MobileLauncher.slnx', 'managed/Directory.Build.props', '.editorconfig', '.gitattributes', 'docs/architecture.md', 'docs/code-style.md', 'AGENTS.md', 'skills/project-source-placement/SKILL.md')) {
    if (-not (Test-Path -LiteralPath (Join-Path $repoRoot $required))) { throw "Missing project entry: $required" }
}
& python (Join-Path $PSScriptRoot 'check_source_language.py')
if ($LASTEXITCODE -ne 0) { throw 'Source language check failed' }
& python (Join-Path $repoRoot 'scripts/build/launcher_strings.py')
if ($LASTEXITCODE -ne 0) { throw 'Launcher translation catalog check failed' }
& python (Join-Path $PSScriptRoot 'check_feature_boundaries.py')
if ($LASTEXITCODE -ne 0) { throw 'Installation or release dependency check failed' }
$proguard = [IO.File]::ReadAllText((Join-Path $repoRoot 'android/app/proguard-rules.pro')) -replace '(?m)#.*$', ''
$proguard = $proguard -replace '\s+', ' '
$converter = 'app.com.tmlpocket.feature.installation.MobileTerrariaConverter'
$progress = 'app.com.tmlpocket.feature.installation.platform.MobileTerrariaPackage$Progress'
foreach ($rule in @("-keep class $converter { *; }", "-keep interface $progress { *; }", "-keep class * implements $progress { boolean update(java.lang.String, int, int); }")) {
    if (-not $proguard.Contains($rule)) { throw "Missing PE converter JNI keep rule: $rule" }
}
& python (Join-Path $PSScriptRoot 'check_source_placement.py')
if ($LASTEXITCODE -ne 0) { throw 'Source or test placement check failed' }
$patchRoot = Join-Path $repoRoot 'external/tML-Pocket-Patches'
if (Test-Path -LiteralPath (Join-Path $patchRoot '.git')) {
    & python (Join-Path $patchRoot 'scripts/checks/check_patch_layout.py')
    if ($LASTEXITCODE -ne 0) { throw 'Patch checkout layout failed' }
} else {
    Write-Warning 'Patch checkout unavailable. Only launcher placement was checked.'
}
$gradle = [IO.File]::ReadAllText((Join-Path $repoRoot 'android/app/build.gradle.kts'))
if ($gradle -match 'build-tmodloader|prepare-game|FnaTemplate\.csproj') { throw 'Retired source-build dependency remains active' }
if ($gradle -notmatch 'applicationId\s*=\s*"app\.com\.tmlpocket"' -or $gradle -notmatch 'namespace\s*=\s*"app\.com\.tmlpocket"') {
    throw 'Application ID and source namespace must both be app.com.tmlpocket'
}
$native = [IO.File]::ReadAllText((Join-Path $repoRoot 'android/native/src/dotnet/dotnet_launcher.cpp'))
if ($native -notmatch 'Java_app_com_tmlpocket_core_platform_NativeCoreClr_nativeLaunch') { throw 'JNI names do not match the Kotlin source namespace' }
Write-Output 'PASS: project entries, package/namespace directories, feature boundaries, JNI namespace and launcher-only build'
