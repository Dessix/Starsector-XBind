# Builds jars/XBind.jar with the Kotlin compiler unzipped in <game>/modding (override with $env:KOTLIN_HOME).
# Needs JDK 17: set $env:JAVA_HOME, e.g. 'C:\Program Files\Microsoft\jdk-17.0.4.8-hotspot'.
$ErrorActionPreference = 'Stop'
$mod = $PSScriptRoot
$mods = Split-Path $mod
$game = Split-Path $mods
$kotlinHome = $env:KOTLIN_HOME
if (-not $kotlinHome) {
    $kotlinHome = (Get-ChildItem "$game\modding" -Directory -Filter 'kotlin-compiler-*' -ErrorAction SilentlyContinue |
        Where-Object { Test-Path (Join-Path $_.FullName 'lib\kotlin-compiler-embeddable.jar') } | Select-Object -Last 1).FullName
}
if (-not $kotlinHome) { throw "No Kotlin compiler: unzip one into $game\modding or set `$env:KOTLIN_HOME" }
$java = if ($env:JAVA_HOME) { Join-Path $env:JAVA_HOME 'bin/java.exe' } else { 'java' }

function Latest($pattern, $jar) {
    $dir = Get-ChildItem $mods -Directory -Filter $pattern | Where-Object { Test-Path (Join-Path $_.FullName $jar) } |
        Sort-Object Name | Select-Object -Last 1
    if (-not $dir) { throw "No mod folder matching $pattern with $jar" }
    Join-Path $dir.FullName $jar
}
$core = "$game\starsector-core"
$cp = @(
    "$core\starfarer.api.jar", "$core\lwjgl.jar", "$core\log4j-1.2.9.jar",
    (Latest 'LazyLib-*' 'jars\LazyLib.jar'),
    (Latest 'LunaLib-*' 'jars\LunaLib.jar'),
    (Latest 'StarUILib-*' 'jars\StarUILib.jar'),
    (Latest '*PatchLib*' 'jars\PatchLibAPI.jar'),
    # PanelKeyPatch reaches into PatchLib's own panel and hotkey patch, and matches the game's BaseGameState.
    (Latest '*PatchLib*' 'jars\PatchLib.jar'),
    "$core\starfarer_obf.jar"
) -join ';'

# Compiled into out/ first: replacing a jar the running game has open can crash it.
$final = "$mod\jars\XBind.jar"
New-Item -ItemType Directory -Force "$mod\out", "$mod\jars" | Out-Null
$out = "$mod\out\XBind.jar"
Remove-Item $out -ErrorAction SilentlyContinue
# Runs the compiler on the JVM: the zip's native-image launcher fails to find its own resources.
# api-version 2.2 is the oldest this compiler accepts; the game runs on the Kotlin 2.1 runtime LazyLib ships.
& $java -cp "$kotlinHome\lib\*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -kotlin-home $kotlinHome -no-stdlib `
    -cp "$cp;$kotlinHome\lib\kotlin-stdlib.jar" -jvm-target 17 -api-version 2.2 -nowarn -d $out `
    (Get-ChildItem "$mod\src" -Recurse -Filter *.kt).FullName
if ($LASTEXITCODE -ne 0) { throw "kotlinc failed" }
$running = Get-Process java -ErrorAction SilentlyContinue | Where-Object { $_.Path -and $_.Path.StartsWith($game, [StringComparison]::OrdinalIgnoreCase) }
if ($running) {
    Write-Host "Built $out, NOT installed: Starsector is running. Close the game and run build.ps1 again (or copy it to $final)."
} else {
    Copy-Item $out $final -Force
    Write-Host "Built and installed $final"
}
