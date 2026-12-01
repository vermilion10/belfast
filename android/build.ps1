<#
.SYNOPSIS
    Builds the Belfast Server Android app.

.DESCRIPTION
    1. Cross-compiles Belfast for Android (arm64) with the NDK, into
       app\src\main\jniLibs\arm64-v8a\libbelfast.so. The admin panel must
       already be built in the Belfast checkout (internal\admin\dist).
    2. Packs the EN game data into app\src\main\assets\data.zip, with a
       content hash in data.version so the app re-extracts it only when it
       changed.
    3. Builds the APK with Gradle (debug by default).

.EXAMPLE
    .\build.ps1

.EXAMPLE
    .\build.ps1 -Install
#>
[CmdletBinding()]
param(
    [string]$BelfastDir,
    [string]$NdkDir,
    [string]$Region = 'EN',
    [int]$MinApi = 26,
    [switch]$Release,
    [switch]$Install,
    [switch]$SkipServer
)

$ErrorActionPreference = 'Stop'

$projectDir = Split-Path -Parent $MyInvocation.MyCommand.Path
if (-not $BelfastDir) { $BelfastDir = Split-Path -Parent $projectDir }

function Write-Step([string]$Message) {
    Write-Host ""
    Write-Host "==> $Message" -ForegroundColor Cyan
}

function Invoke-Native([string]$What, [scriptblock]$Command) {
    & $Command
    if ($LASTEXITCODE -ne 0) {
        throw "$What failed (exit code $LASTEXITCODE)."
    }
}

if (-not (Test-Path (Join-Path $BelfastDir 'go.mod'))) {
    throw "No Belfast checkout at $BelfastDir. Pass -BelfastDir."
}
if (-not (Test-Path (Join-Path $BelfastDir 'internal\admin\dist\index.html'))) {
    throw 'The admin panel is not built. Run npm ci and npm run build in the admin folder first.'
}

if (-not $NdkDir) {
    $sdk = if ($env:ANDROID_HOME) { $env:ANDROID_HOME } else { Join-Path $env:LOCALAPPDATA 'Android\Sdk' }
    $ndkRoot = Join-Path $sdk 'ndk'
    if (-not (Test-Path $ndkRoot)) { throw "No NDK under $ndkRoot. Install it from the SDK Manager or pass -NdkDir." }
    $NdkDir = Get-ChildItem $ndkRoot -Directory | Sort-Object { [version]$_.Name } | Select-Object -Last 1 -ExpandProperty FullName
}
$clang = Join-Path $NdkDir "toolchains\llvm\prebuilt\windows-x86_64\bin\aarch64-linux-android$MinApi-clang.cmd"
if (-not (Test-Path $clang)) { throw "No NDK compiler at $clang." }

# 1. The server binary.
if (-not $SkipServer) {
    Write-Step 'Cross-compiling Belfast for Android arm64'
    $libDir = Join-Path $projectDir 'app\src\main\jniLibs\arm64-v8a'
    New-Item -ItemType Directory -Force $libDir | Out-Null
    $saved = @{ GOOS = $env:GOOS; GOARCH = $env:GOARCH; CGO_ENABLED = $env:CGO_ENABLED; CC = $env:CC }
    Push-Location $BelfastDir
    try {
        # cgo makes Go use Android's own DNS resolver.
        $env:GOOS = 'android'; $env:GOARCH = 'arm64'; $env:CGO_ENABLED = '1'; $env:CC = $clang
        Invoke-Native 'go build' { go build -trimpath -ldflags '-s -w' -o (Join-Path $libDir 'libbelfast.so') ./cmd/belfast }
    } finally {
        Pop-Location
        foreach ($name in $saved.Keys) { Set-Item "env:$name" $saved[$name] }
    }
}

# 2. The game data.
Write-Step "Packing the $Region game data"
$assets = Join-Path $projectDir 'app\src\main\assets'
New-Item -ItemType Directory -Force $assets | Out-Null
Invoke-Native 'packing data' { python (Join-Path $projectDir 'scripts\pack_data.py') $BelfastDir $assets $Region }

# 3. The APK.
$task = if ($Release) { 'assembleRelease' } else { 'assembleDebug' }
Write-Step "Building the APK ($task)"
Push-Location $projectDir
try {
    Invoke-Native 'gradle' { .\gradlew.bat $task --console=plain }
} finally {
    Pop-Location
}
$variant = if ($Release) { 'release' } else { 'debug' }
$apk = Join-Path $projectDir "app\build\outputs\apk\$variant\app-$variant.apk"
Write-Host "APK: $apk"

if ($Install) {
    Write-Step 'Installing with adb'
    Invoke-Native 'adb install' { adb install -r $apk }
}
