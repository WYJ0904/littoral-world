$ErrorActionPreference='Stop'
$jdk=Join-Path $env:APPDATA '.minecraft/runtime/java-runtime-epsilon/bin'
$v3=(Resolve-Path -LiteralPath "$PSScriptRoot/../../..").Path
$src=Join-Path $v3 'src/World/src/tempest/boats'
$boat=Get-Content -LiteralPath "$src/BoatContacts.java" -Raw -Encoding UTF8
$swell=Get-Content -LiteralPath "$src/Swell.java" -Raw -Encoding UTF8
$fixture=Get-Content -LiteralPath "$PSScriptRoot/Probe.java" -Raw -Encoding UTF8
$class=$boat.Substring($boat.IndexOf('public final class BoatContacts')).Replace('public final class BoatContacts','static final class BoatContacts')
$method=[regex]::Match($swell,'(?ms)^    public static boolean canCapsize\(.*?^    \}').Value
if(!$method){throw 'Cannot isolate Swell.canCapsize'}
$generated=$fixture.Replace('// INSERT_PERMISSION',$method).Replace('// INSERT_CONTACTS',$class)
$path=Join-Path $PSScriptRoot 'bin'
New-Item -ItemType Directory -Path $path -Force | Out-Null
$generated|Set-Content -LiteralPath "$path/Probe.java" -Encoding ASCII
& "$jdk/javac.exe" --release 25 -proc:none -d $path "$path/Probe.java" "$src/Hull.java"
if($LASTEXITCODE){throw "probe compile failed $LASTEXITCODE"}
Remove-Item -LiteralPath "$path/Probe.java"
& "$jdk/java.exe" -Xmx48m '-XX:ActiveProcessorCount=2' -cp $path tempest.boats.Probe
if($LASTEXITCODE){throw "probe failed $LASTEXITCODE"}
