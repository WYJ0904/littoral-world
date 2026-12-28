param([switch]$Stress)
$ErrorActionPreference = 'Stop'
$v3 = (Resolve-Path -LiteralPath (Join-Path $PSScriptRoot '../..')).Path
$source = Join-Path $v3 'src/World/src/tempest'
$shader = Join-Path $v3 'src/World/resources/assets/tempest/shaders/core/flood.vsh'
$jdk = Join-Path $env:APPDATA '.minecraft/runtime/java-runtime-epsilon/bin'
$fastutil = (Get-Content -LiteralPath "$v3/development/cp/compile.args")[6].Trim('"').Split(';') | Where-Object { $_ -match '/fastutil-[0-9.]+\.jar$' }
if (!$fastutil -or !(Test-Path -LiteralPath $fastutil)) {throw 'Missing fastutil in development class path'}
$bin = Join-Path $PSScriptRoot 'bin'
$tests = Get-ChildItem -LiteralPath $PSScriptRoot -Filter '*.java' | ForEach-Object { $_.FullName }
$pure = 'hydro/Grid.java','hydro/Inflow.java','hydro/Runoff.java','hydro/Snapshot.java','hydroview/WaterMesh.java','boats/Hull.java','disaster/HydraulicStress.java','disaster/DamageBudget.java' | ForEach-Object {Join-Path $source $_}
& "$jdk/javac.exe" -proc:none --release 25 -encoding UTF-8 -d $bin -cp $fastutil @pure @tests
if ($LASTEXITCODE) {throw "Pure test compilation failed $LASTEXITCODE"}
$suite = 'hydro.FloodReview','hydro.GateReview','hydro.EditReview','hydro.SurfaceReview','hydroview.MeshReview','disaster.EffectsReview','hydro.QualityReview','boats.HullReview'
if ($Stress) {$suite += 'hydro.StressReview'}
foreach ($case in $suite) {
    $argumentsForTest = @()
    if ($case -eq 'hydroview.MeshReview') {$argumentsForTest += $shader}
    & "$jdk/java.exe" -Xmx96m '-XX:ActiveProcessorCount=2' -cp "$bin;$fastutil" "tempest.$case" @argumentsForTest
    if ($LASTEXITCODE) {throw "Test failed $case"}
}
& "$PSScriptRoot/contacts/probe.ps1"
if ($Stress) {
    & "$jdk/java.exe" -Xmx96m '-XX:ActiveProcessorCount=2' -cp "$bin;$fastutil" tempest.hydro.StressReview budget
    if ($LASTEXITCODE) {throw 'Budget test failed'}
}
