$ErrorActionPreference = 'Stop'
$bin = Join-Path $env:APPDATA '.minecraft/runtime/java-runtime-epsilon/bin'
$source = Join-Path $PSScriptRoot '../../src/World/src/dynamics/structure/Frame.java'
$out = Join-Path $PSScriptRoot 'kernel-classes'
& "$bin/javac.exe" --release 25 -proc:none -encoding UTF-8 -d $out $source "$PSScriptRoot/FrameTest.java" "$PSScriptRoot/PlanAudit.java" "$PSScriptRoot/Plans.java"
if ($LASTEXITCODE) { throw 'Frame compilation failed' }
& "$bin/java.exe" -cp $out FrameTest | Tee-Object -FilePath "$PSScriptRoot/frame-test.txt"
if ($LASTEXITCODE) { throw 'Frame checks failed' }
& "$bin/java.exe" -cp $out survey.rigidcheck.PlanAudit | Tee-Object -FilePath "$PSScriptRoot/plan-test.txt"
if ($LASTEXITCODE) { throw 'Plan checks failed' }
& py "$PSScriptRoot/bridge.py"
if ($LASTEXITCODE) { throw 'Bridge checks failed' }
