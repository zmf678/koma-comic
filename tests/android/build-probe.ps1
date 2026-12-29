param(
    [string]$Sdk = $env:ANDROID_HOME,
    [string]$BuildTools = '36.0.0',
    [string]$DebugStore = "$env:USERPROFILE\.android\debug.keystore"
)
$ErrorActionPreference = 'Stop'
if (-not $Sdk) { $Sdk = $env:ANDROID_SDK_ROOT }
if (-not $Sdk) { throw 'Set ANDROID_HOME or pass -Sdk.' }
$root = (Resolve-Path "$PSScriptRoot\..\..").Path
$build = Join-Path $root 'build\reader-test'
$work = Join-Path $build ([guid]::NewGuid().ToString('N'))
$android = Join-Path $Sdk 'platforms\android-34\android.jar'
$tools = Join-Path $Sdk "build-tools\$BuildTools"
$classes = Join-Path $root 'app\build\tmp\kotlin-classes\debug'
$cache = if ($env:GRADLE_USER_HOME) { $env:GRADLE_USER_HOME } else { "$env:USERPROFILE\.gradle" }
$kotlin = (Get-Item "$cache\caches\modules-2\files-2.1\org.jetbrains.kotlin\kotlin-stdlib\1.9.24\*\*.jar" | Select-Object -First 1).FullName
if (!(Test-Path "$classes\com\arkreader\comic\ArkReaderApp.class") -or !$kotlin) { throw 'Run gradle assembleDebug first.' }
New-Item -ItemType Directory -Path "$work\classes", "$work\dex" -Force | Out-Null
function Invoke-ProbeCompiler {
    param([string]$Program)
    & $Program @args
    if ($LASTEXITCODE -ne 0) { throw "$Program failed with $LASTEXITCODE" }
}
Push-Location $work
try {
    Invoke-ProbeCompiler 'javac' '-proc:none' '-Xlint:-options' --release 8 -encoding UTF-8 -d classes -classpath "$android;$classes;$kotlin" "$PSScriptRoot\Probe.java" "$PSScriptRoot\GlassProbe.java"
    Invoke-ProbeCompiler 'jar' cf probe.jar -C classes .
    Invoke-ProbeCompiler "$tools\d8.bat" --min-api 28 --lib $android --output dex probe.jar
    Invoke-ProbeCompiler "$tools\aapt.exe" package -f -M "$PSScriptRoot\AndroidManifest.xml" -I $android -F raw.apk dex
    Invoke-ProbeCompiler "$tools\zipalign.exe" -f 4 raw.apk aligned.apk
    Invoke-ProbeCompiler "$tools\apksigner.bat" sign --ks $DebugStore --ks-key-alias androiddebugkey --ks-pass pass:android --key-pass pass:android --out "$build\probe.apk" aligned.apk
    Write-Host "$build\probe.apk"
} finally {
    Pop-Location
}
