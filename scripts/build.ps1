<#
Tests, builds and packages WarehouseCube for Windows. The release files are written to dist\release:

    WarehouseCube.exe              single-file executable (carries the program and its Java runtime)
    WarehouseCube-Portable.zip     the program folder, zipped: unzip anywhere and start WarehouseCube.exe
    WarehouseCube-Setup.exe        installer (desktop shortcut, Start Menu entry, .warehousecube files)
    WarehouseCube-Excel-Template.xlsx
    SHA256SUMS.txt

Usage (from the repository root):
    powershell -ExecutionPolicy Bypass -File scripts\build.ps1 [-SkipTests] [-JavaHome path] [-Maven path\to\mvn.cmd] [-Wix path\to\wix\bin]

Needs a JDK 21 or newer (JAVA_HOME or -JavaHome), Maven 3.9+ (on PATH or -Maven) and, for the
installer, the WiX Toolset 3.x (on PATH or -Wix). Every executable is run with --self-test
(import, optimize, pallets, save, reopen, export) before it is accepted.
#>
param(
    [string]$JavaHome = "",
    [string]$Maven = "",
    [string]$Wix = "",
    [switch]$SkipTests
)
$ErrorActionPreference = "Stop"
$root = Split-Path -Parent $PSScriptRoot
Set-Location $root

function Invoke-Step([string]$Name, [scriptblock]$Body) {
    Write-Host "`n=== $Name ===" -ForegroundColor Cyan
    & $Body
    if ($LASTEXITCODE -ne 0) { throw "$Name failed (exit code $LASTEXITCODE)" }
}

if ($JavaHome) { $env:JAVA_HOME = $JavaHome }
if (-not $env:JAVA_HOME) {
    $javac = Get-Command javac -ErrorAction SilentlyContinue
    if (-not $javac) { throw "No JDK found: set JAVA_HOME or pass -JavaHome." }
    $env:JAVA_HOME = Split-Path -Parent (Split-Path -Parent $javac.Source)
}
$java = Join-Path $env:JAVA_HOME "bin\java.exe"
$jpackage = Join-Path $env:JAVA_HOME "bin\jpackage.exe"
if (-not (Test-Path $jpackage)) { throw "jpackage.exe is not in $env:JAVA_HOME\bin: a full JDK 21 or newer is needed." }
$releaseLine = Get-Content (Join-Path $env:JAVA_HOME "release") | Where-Object { $_ -match '^JAVA_VERSION=' } | Select-Object -First 1
if (-not $releaseLine) { throw "The version of the JDK in $env:JAVA_HOME could not be read." }
$release = [int](($releaseLine -replace '^JAVA_VERSION="?', '').Split(".")[0].Trim('"'))
if ($release -lt 21) { throw "JDK $release found: JDK 21 or newer is needed." }
if (-not $Maven) {
    $cmd = Get-Command mvn -ErrorAction SilentlyContinue
    if (-not $cmd) { throw "Maven was not found: put mvn on PATH or pass -Maven." }
    $Maven = $cmd.Source
}
if ($Wix) { $env:PATH = "$Wix;$env:PATH" }

[xml]$pom = Get-Content pom.xml
$version = $pom.project.version
Write-Host "WarehouseCube $version  (JDK $release)"

if (Test-Path dist) { Remove-Item dist -Recurse -Force }
[string[]]$goal = if ($SkipTests) { "-DskipTests", "package" } else { , "package" }
Invoke-Step "Compile, test, package the program" { & $Maven -q -B clean @goal }

$app = "target\app"
Copy-Item "target\warehousecube-$version.jar" $app\
New-Item -ItemType Directory -Force "$app\examples" | Out-Null
Copy-Item examples\WarehouseCube-Excel-Template.xlsx, examples\example-freight.xlsx "$app\examples\"

$common = @("--name", "WarehouseCube", "--app-version", $version, "--vendor", "WarehouseCube",
            "--description", "Trailer cube optimization, pallet consolidation and load planning",
            "--icon", "packaging\icon.ico")
Invoke-Step "Package: program folder with its own Java runtime" {
    & $jpackage --type app-image @common --input $app --main-jar "warehousecube-$version.jar" `
        --main-class com.warehousecube.app.Launcher --dest dist\image `
        --add-modules "java.base,java.desktop,java.logging,java.xml,java.naming,java.sql,java.management,java.scripting,jdk.unsupported,jdk.charsets,jdk.crypto.ec,jdk.zipfs,jdk.httpserver" `
        --java-options "-Xmx2g" --java-options "-Dfile.encoding=UTF-8" --java-options "-Dprism.dirtyopts=false"
}
$folderExe = "$root\dist\image\WarehouseCube\WarehouseCube.exe"
if (-not (Test-Path $folderExe)) { throw "The program folder has no WarehouseCube.exe" }
foreach ($needed in @("runtime\bin\java.dll", "app\warehousecube-$version.jar", "app\examples\WarehouseCube-Excel-Template.xlsx")) {
    if (-not (Test-Path (Join-Path "dist\image\WarehouseCube" $needed))) { throw "The build is missing $needed" }
}
Write-Host "Required files are present in the build."

# ---- each executable must work end to end
function Test-Exe([string]$Exe, [string]$Name) {
    $out = Join-Path $env:TEMP ("warehousecube-selftest-" + [guid]::NewGuid().ToString("N") + ".json")
    $p = Start-Process -FilePath $Exe -ArgumentList "--self-test", "`"$out`"" -Wait -PassThru
    if (-not (Test-Path $out)) { throw "$Exe wrote no self-test result (exit code $($p.ExitCode))" }
    $result = Get-Content $out -Raw | ConvertFrom-Json
    foreach ($s in $result.steps) { Write-Host ("  [{0}] {1} {2}" -f $(if ($s.ok) { "ok" } else { "FAILED" }), $s.step, $s.detail) }
    if ($p.ExitCode -ne 0 -or -not $result.ok) { throw "$Exe failed its self-test" }
    Copy-Item $out "dist\selftest-$Name.json" -Force
}
Write-Host "`n=== Self-test: program folder ===" -ForegroundColor Cyan
Test-Exe $folderExe "folder"

# ---- release files
$out = "dist\release"
New-Item -ItemType Directory -Force $out | Out-Null
Compress-Archive -Path dist\image\WarehouseCube -DestinationPath "$out\WarehouseCube-Portable.zip" -Force
Copy-Item examples\WarehouseCube-Excel-Template.xlsx $out\

Invoke-Step "Package: single-file executable" {
    $csc = Join-Path $env:WINDIR "Microsoft.NET\Framework64\v4.0.30319\csc.exe"
    if (-not (Test-Path $csc)) { throw "The .NET Framework compiler (csc.exe) was not found." }
    Compress-Archive -Path dist\image\WarehouseCube -DestinationPath dist\payload.zip -CompressionLevel Optimal -Force
    & $csc /nologo /target:winexe /optimize+ /platform:x64 "/out:$out\WarehouseCube.exe" /win32icon:packaging\icon.ico `
        "/resource:dist\payload.zip,payload.zip" /r:System.IO.Compression.dll /r:System.IO.Compression.FileSystem.dll `
        /r:System.Windows.Forms.dll packaging\SingleFile.cs
}
Write-Host "`n=== Self-test: single file ===" -ForegroundColor Cyan
Test-Exe "$root\$out\WarehouseCube.exe" "single-file"

if (Get-Command candle.exe -ErrorAction SilentlyContinue) {
    Invoke-Step "Package: installer" {
        & $jpackage --type exe @common --app-image dist\image\WarehouseCube --dest dist\installer `
            --win-shortcut --win-menu --win-menu-group "WarehouseCube" --win-per-user-install --win-dir-chooser `
            --win-upgrade-uuid "5d0f6b0e-3c1b-4a53-9f5e-7a8f1b9c2e41" --file-associations packaging\file-association.properties
    }
    Move-Item "dist\installer\WarehouseCube-$version.exe" "$out\WarehouseCube-Setup.exe" -Force
} else {
    Write-Warning "The WiX Toolset 3.x (candle.exe, light.exe) is not on PATH: WarehouseCube-Setup.exe was not built."
}

$lines = Get-ChildItem $out -File | Where-Object { $_.Name -ne "SHA256SUMS.txt" } | Sort-Object Name | ForEach-Object {
    "{0}  {1}" -f (Get-FileHash $_.FullName -Algorithm SHA256).Hash.ToLower(), $_.Name
}
[IO.File]::WriteAllText("$root\$out\SHA256SUMS.txt", ($lines -join "`n") + "`n", (New-Object Text.UTF8Encoding $false))
Write-Host "`n=== Release files ===" -ForegroundColor Green
Get-ChildItem $out | ForEach-Object { "{0,12:N0}  {1}" -f $_.Length, $_.Name }
Get-Content "$out\SHA256SUMS.txt"
