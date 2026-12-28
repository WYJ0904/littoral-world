$ErrorActionPreference='Stop'
Set-Location (Join-Path $PSScriptRoot '../..')
$s='src/World/src'
$j="$env:APPDATA/.minecraft/runtime/java-runtime-epsilon/bin"
$cp=(Get-Content -LiteralPath 'development/cp/cp.txt' -Raw).Trim()
$p='development/damage'
$api='src/build/Littoral-World-3.0.0.jar'
$files = Get-ChildItem -Path "$s/tempest/disaster/*.java","$s/tempest/shelter/*.java","$s/dynamics/Budget.java","$s/dynamics/HydraulicLoad.java","$s/dynamics/Dynamics.java","$s/dynamics/BodyStore.java","$p/PressureTest.java" | ForEach-Object FullName
& "$j/javac.exe" '@development/cp/compile.args' '-J-Duser.language=en' '-J-XX:ActiveProcessorCount=1' -classpath "$api;$cp" -d "$p/checked" $files
if ($LASTEXITCODE) {exit $LASTEXITCODE}
if(Test-Path -LiteralPath "$p/PressureTest.java"){
  & "$j/java.exe" '-XX:ActiveProcessorCount=1' -ea -Xmx96m -classpath "$p/checked" tempest.disaster.PressureTest
  if ($LASTEXITCODE) {exit $LASTEXITCODE}
}
