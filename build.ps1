# Builds out\duet-key.apk without Gradle. ASCII only: Windows PowerShell 5.1 misreads UTF-8 without BOM.
#
#   .\build.ps1                                   uses ANDROID_HOME and JAVA_HOME
#   .\build.ps1 -BuildTools <dir> -AndroidJar <android.jar> -Jdk <dir>
#
# Needs: JDK 17+, Android SDK build-tools, and the android-36 platform (android.jar).
param(
    [string]$BuildTools,
    [string]$AndroidJar,
    [string]$Jdk = $env:JAVA_HOME
)
$ErrorActionPreference = 'Stop'
Set-Location $PSScriptRoot

$sdk = $env:ANDROID_HOME
if (-not $sdk) { $sdk = $env:ANDROID_SDK_ROOT }
if (-not $BuildTools -and $sdk) {
    $BuildTools = Get-ChildItem "$sdk\build-tools" -Directory |
        Where-Object { $_.Name -match '^\d+\.\d+\.\d+$' } |
        Sort-Object { [version]$_.Name } | Select-Object -Last 1 -ExpandProperty FullName
}
if (-not $AndroidJar -and $sdk) { $AndroidJar = "$sdk\platforms\android-36\android.jar" }
if (-not $BuildTools -or -not (Test-Path "$BuildTools\aapt2.exe")) { throw 'build-tools not found: set ANDROID_HOME or pass -BuildTools' }
if (-not $AndroidJar -or -not (Test-Path $AndroidJar)) { throw 'android.jar (API 36) not found: set ANDROID_HOME or pass -AndroidJar' }
if (-not $Jdk -or -not (Test-Path "$Jdk\bin\javac.exe")) { throw 'JDK not found: set JAVA_HOME or pass -Jdk' }
$java = "$Jdk\bin\java.exe"

function Invoke-Step([string]$name, [scriptblock]$cmd) {
    $script:ErrorActionPreference = 'Continue'
    & $cmd
    $code = $LASTEXITCODE
    $script:ErrorActionPreference = 'Stop'
    if ($code -ne 0) { throw "$name failed (exit $code)" }
    "ok: $name"
}

if (Test-Path out) { Remove-Item out -Recurse -Force -Confirm:$false }
New-Item -ItemType Directory out\classes, out\dex | Out-Null

Invoke-Step 'compile resources' { & "$BuildTools\aapt2.exe" compile --dir res -o out\res.zip }
Invoke-Step 'link' { & "$BuildTools\aapt2.exe" link -I $AndroidJar --manifest AndroidManifest.xml -o out\base.apk out\res.zip }

$src = Get-ChildItem src -Recurse -Filter *.java | ForEach-Object { Resolve-Path $_.FullName -Relative }
Invoke-Step 'javac' { & "$Jdk\bin\javac.exe" -encoding UTF-8 -Xlint:all -Xlint:-options -source 11 -target 11 -classpath $AndroidJar -d out\classes $src }

$cls = Get-ChildItem out\classes -Recurse -Filter *.class | ForEach-Object { Resolve-Path $_.FullName -Relative }
Invoke-Step 'd8' { & $java -cp "$BuildTools\lib\d8.jar" com.android.tools.r8.D8 --release --min-api 33 --lib $AndroidJar --output out\dex $cls }

Add-Type -AssemblyName System.IO.Compression, System.IO.Compression.FileSystem
$zip = [IO.Compression.ZipFile]::Open("$PSScriptRoot\out\base.apk", 'Update')
try { [void][IO.Compression.ZipFileExtensions]::CreateEntryFromFile($zip, "$PSScriptRoot\out\dex\classes.dex", 'classes.dex') }
finally { $zip.Dispose() }

Invoke-Step 'zipalign' { & "$BuildTools\zipalign.exe" -f 4 out\base.apk out\aligned.apk }

# Your own local signing key, created on first build. Keep it (never commit it):
# Android only installs an update over the old version if both use the same key.
if (-not (Test-Path signing.jks)) {
    Invoke-Step 'create key' { & "$Jdk\bin\keytool.exe" -genkeypair -keystore signing.jks -storepass android -keypass android -alias duetkey -keyalg RSA -keysize 2048 -validity 10000 -dname 'CN=Duet Key Local' }
}
Invoke-Step 'sign' { & $java -jar "$BuildTools\lib\apksigner.jar" sign --ks signing.jks --ks-pass pass:android --out out\duet-key.apk out\aligned.apk }
Invoke-Step 'verify' { & $java -jar "$BuildTools\lib\apksigner.jar" verify out\duet-key.apk }
