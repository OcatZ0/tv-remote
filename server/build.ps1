$ErrorActionPreference = 'Stop'
$root = $PSScriptRoot
$sdk = "$env:LOCALAPPDATA\Android\Sdk"
$bt = "$sdk\build-tools\36.0.0"
$androidJar = "$sdk\platforms\android-36\android.jar"
$jdk = "C:\Program Files\Android\Android Studio\jbr\bin"
$out = "$root\build"
if (Test-Path $out) { Remove-Item $out -Recurse -Force }
New-Item -ItemType Directory -Force "$out\classes", "$out\dex" | Out-Null
& "$jdk\javac.exe" -source 11 -target 11 -nowarn -classpath $androidJar -d "$out\classes" "$root\src\Server.java"
if ($LASTEXITCODE) { throw "javac failed" }
$classes = @(Get-ChildItem "$out\classes" -Recurse -Filter *.class | ForEach-Object FullName)
& "$bt\d8.bat" --lib $androidJar --min-api 26 --output "$out\dex" @classes
if ($LASTEXITCODE) { throw "d8 failed" }
Add-Type -AssemblyName System.IO.Compression.FileSystem
$jar = "$out\tvremote-server.jar"
$zip = [System.IO.Compression.ZipFile]::Open($jar, 'Create')
[System.IO.Compression.ZipFileExtensions]::CreateEntryFromFile($zip, "$out\dex\classes.dex", 'classes.dex') | Out-Null
$zip.Dispose()
"Built $jar"

Copy-Item $jar "$root\..\app\src\main\assets\tvremote-server.jar" -Force
