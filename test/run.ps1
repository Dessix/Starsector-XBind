# Runs the real PatchLib agent on the real game jars outside the game and checks TabKeyPatch (see Harness.java).
# Needs JDK 17 in $env:JAVA_HOME and a built out/XBind.jar. Writes only to %TEMP%\xbind-test.
$ErrorActionPreference = 'Stop'
$mod = Split-Path $PSScriptRoot
$mods = Split-Path $mod
$game = Split-Path $mods
$core = "$game\starsector-core"
$kotlin = (Get-ChildItem "$game\modding" -Directory -Filter 'kotlin-compiler-*' | Select-Object -Last 1).FullName
$agent = Join-Path (Get-ChildItem $mods -Directory -Filter '*PatchLib*' | Sort-Object Name | Select-Object -Last 1).FullName 'jars\PatchLibAgent.jar'
$work = Join-Path $env:TEMP 'xbind-test'
# PatchLib takes the game jars from the working folder, so the three it needs are copied to one of our own.
New-Item -ItemType Directory -Force "$work\core", "$work\classes" | Out-Null
$gameJars = 'starfarer_obf.jar', 'fs.common_obf.jar', 'starfarer.api.jar'
$gameJars | ForEach-Object { Copy-Item "$core\$_" "$work\core\$_" -Force }
$cp = (($gameJars | ForEach-Object { "$work\core\$_" }) +
    ('log4j-1.2.9.jar', 'lwjgl.jar', 'lwjgl_util.jar', 'json.jar', 'xstream-1.4.10.jar' | ForEach-Object { "$core\$_" }) + $agent) -join ';'
& "$env:JAVA_HOME\bin\javac.exe" -encoding UTF-8 -nowarn -cp $cp -d "$work\classes" "$PSScriptRoot\Harness.java"
if ($LASTEXITCODE -ne 0) { throw 'javac failed' }
Push-Location "$work\core"
# -noverify as the game runs: its obfuscated member names are not legal Java names.
# The log4j error about \starsector.log at the start is the game's logging configuration failing to open its file; harmless.
try { & "$env:JAVA_HOME\bin\java.exe" -noverify "-javaagent:$agent" -cp "$work\classes;$cp" Harness $mod 'out/XBind.jar' "$kotlin\lib\kotlin-stdlib.jar" }
finally { Pop-Location }
if ($LASTEXITCODE -ne 0) { throw 'harness failed' }
