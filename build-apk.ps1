param(
    [Parameter(Mandatory = $true)][string]$Sdk,
    [Parameter(Mandatory = $true)][string]$Jdk,
    [string]$Output = (Join-Path (Split-Path -Parent $PSScriptRoot) 'HMS-Android-English.apk'),
    [string]$RuntimeAar,
    [string]$SigningKey
)
$ErrorActionPreference = 'Stop'

function Invoke-BuildTool {
    param([string]$File, [string[]]$Arguments)
    $quoted = $Arguments | ForEach-Object { '"' + $_.Replace('"', '\"') + '"' }
    $outLog = Join-Path $temp 'tool.stdout'
    $errLog = Join-Path $temp 'tool.stderr'
    $process = Start-Process -FilePath $File -ArgumentList ($quoted -join ' ') -Wait -PassThru `
        -WindowStyle Hidden -RedirectStandardOutput $outLog -RedirectStandardError $errLog
    Get-Content -LiteralPath $outLog, $errLog
    if ($process.ExitCode -ne 0) {
        throw "$File exited with code $($process.ExitCode)"
    }
}

$temp = Join-Path ([System.IO.Path]::GetTempPath()) ('hms-apk-' + [guid]::NewGuid().ToString('N'))
$classes = Join-Path $temp 'classes'
$generated = Join-Path $temp 'generated'
$dex = Join-Path $temp 'dex'
New-Item -ItemType Directory -Path $classes, $generated, $dex -Force | Out-Null
$runtime = Join-Path $temp 'runtime'
$package = Join-Path $temp 'package'
New-Item -ItemType Directory -Path $runtime, $package -Force | Out-Null
if (-not $RuntimeAar) {
    $RuntimeAar = Join-Path $temp 'onnxruntime-android.aar'
    $url = 'https://repo.maven.apache.org/maven2/com/microsoft/onnxruntime/onnxruntime-android/1.20.0/onnxruntime-android-1.20.0.aar'
    Invoke-WebRequest -UseBasicParsing -Uri $url -OutFile $RuntimeAar
}
if ((Get-FileHash -Algorithm SHA256 -LiteralPath $RuntimeAar).Hash -ne '07a8f71ef890afed8c6087a56220e6d558a492804276ee2dd7cb7f6262242027') {
    throw 'Unexpected ONNX Runtime AAR checksum.'
}
Add-Type -AssemblyName System.IO.Compression.FileSystem
[System.IO.Compression.ZipFile]::ExtractToDirectory($RuntimeAar, $runtime)
$runtimeJar = Join-Path $runtime 'classes.jar'
Copy-Item -LiteralPath (Join-Path $runtime 'jni') -Destination (Join-Path $package 'lib') -Recurse
$src = Join-Path $PSScriptRoot 'src/main'
$platform = Join-Path $Sdk 'platforms/android-35/android.jar'
$tools = Join-Path $Sdk 'build-tools/35.0.0'
$java = Join-Path $Jdk 'bin/java.exe'
$aapt = Join-Path $tools 'aapt2.exe'
$jar = Join-Path $Jdk 'bin/jar.exe'
$manifest = Join-Path $temp 'AndroidManifest.xml'
$resources = Join-Path $temp 'resources.zip'
$unsigned = Join-Path $temp 'unsigned.apk'
$aligned = Join-Path $temp 'aligned.apk'
$classJar = Join-Path $temp 'classes.jar'
$key = Join-Path $temp 'prototype.jks'
$signer = Join-Path $tools 'lib/apksigner.jar'

$manifestText = Get-Content -Raw -Encoding UTF8 -LiteralPath (Join-Path $src 'AndroidManifest.xml')
$manifestText.Replace('<manifest ', '<manifest package="org.hms.prototype" ') |
    Set-Content -Encoding UTF8 -LiteralPath $manifest

Invoke-BuildTool $aapt @('compile', '--dir', (Join-Path $src 'res'), '-o', $resources)
Invoke-BuildTool $aapt @('link', '-o', $unsigned, '-I', $platform, '--manifest', $manifest,
    '--java', $generated, '--min-sdk-version', '28', '--target-sdk-version', '34',
    '--version-code', '4', '--version-name', '0.4', '-A', (Join-Path $src 'assets'), $resources)
$sources = @(Get-ChildItem -Path (Join-Path $src 'java'), $generated -Recurse -Filter '*.java' |
    Select-Object -ExpandProperty FullName)
$javacArgs = @('-encoding', 'UTF-8', '--release', '17', '-classpath', "$platform;$runtimeJar", '-d', $classes)
Invoke-BuildTool (Join-Path $Jdk 'bin/javac.exe') ($javacArgs + $sources)
Invoke-BuildTool $jar @('--create', '--file', $classJar, '-C', $classes, '.')
Invoke-BuildTool $java @('-cp', (Join-Path $tools 'lib/d8.jar'), 'com.android.tools.r8.D8',
    '--min-api', '28', '--lib', $platform, '--output', $dex, $classJar, $runtimeJar)
Invoke-BuildTool $jar @('--update', '--file', $unsigned, '-C', $dex, 'classes.dex', '-C', $package, 'lib')
Invoke-BuildTool (Join-Path $tools 'zipalign.exe') @('-f', '4', $unsigned, $aligned)
if ($SigningKey) {
    $key = $SigningKey
} else {
    Invoke-BuildTool (Join-Path $Jdk 'bin/keytool.exe') @('-genkeypair', '-keystore', $key,
    '-storepass', 'android', '-keypass', 'android', '-alias', 'hmsprototype',
    '-dname', 'CN=HMS Android Prototype', '-keyalg', 'RSA', '-keysize', '2048', '-validity', '3650')
}
Invoke-BuildTool $java @('-jar', $signer, 'sign', '--ks', $key, '--ks-pass', 'pass:android',
    '--key-pass', 'pass:android', '--out', $Output, $aligned)
Invoke-BuildTool $java @('-jar', $signer, 'verify', '--verbose', $Output)
