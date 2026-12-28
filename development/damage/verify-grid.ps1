$ErrorActionPreference='Stop'
Set-Location (Join-Path $PSScriptRoot '../..')
$s='src/World/src'
$j="$env:APPDATA/.minecraft/runtime/java-runtime-epsilon/bin"
$cp=(Get-Content -LiteralPath 'development/cp/cp.txt' -Raw).Trim()
$fastutil=($cp -split ';' | Where-Object { $_ -match 'fastutil' })
$p='development/damage'
$files = Get-ChildItem -Path "$s/tempest/disaster/*.java","$s/tempest/hydro/*.java","$p/grid/*.java" -Exclude 'VoxelTerrain.java' | ForEach-Object FullName
& "$j/javac.exe" '@development/cp/compile.args' '-J-Duser.language=en' '-J-XX:ActiveProcessorCount=1' -d "$p/grid-classes" $files
if ($LASTEXITCODE) {exit $LASTEXITCODE}
& "$j/java.exe" '-XX:ActiveProcessorCount=1' -ea -Xmx192m -classpath "$p/grid-classes;$fastutil" GridTest @args
if ($LASTEXITCODE) {exit $LASTEXITCODE}
