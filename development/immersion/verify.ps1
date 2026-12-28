$ErrorActionPreference='Stop'
Push-Location -LiteralPath $PSScriptRoot
try {
    $bin="$env:APPDATA\.minecraft\runtime\java-runtime-epsilon\bin"
    $src='../../src/World/src'
    # The local build supplies external entry points. Basin, Config, Storm and this module compile from source.
    $cp=(Get-Content -Path ../cp/cp.txt -Raw -Encoding utf8).Trim().Replace('\','/')+';../../src/build/Littoral-World-3.0.0.jar'
    $classes=(New-Item -ItemType Directory -Force -Path 'classes').FullName
    $files=@("$src/tempest/Flow.java","$src/tempest/FloatSafety.java","$src/tempest/Basin.java","$src/tempest/Storm.java","$src/tempest/Wind.java","$src/littoral/Config.java")
    $files+=(Get-ChildItem -Path "$src/tempest/boats","$src/tempest/immersion","$src/tempest/hydro" -Recurse -File -Filter '*.java').FullName
    $files+=(Get-ChildItem -File -Filter '*.java').FullName
    $line=@('-Xlint:deprecation','-proc:none','--release','25','-encoding','UTF-8','-cp',('"' + $cp + '"'),'-d',('"' + $classes.Replace('\','/') + '"'))
    foreach($f in $files){$line+=('"' + $f.Replace('\','/') + '"')}
    [IO.File]::WriteAllLines((Join-Path (Get-Location) 'probe.args'),$line,[Text.UTF8Encoding]::new($false))
    & "$bin\javac.exe" '-J-Duser.language=en' '-J-Duser.country=US' '@probe.args'
    if ($LASTEXITCODE -ne 0) { throw 'javac failed' }
    "selected source files: $($files.Count)";"class files: $((Get-ChildItem -Path $classes -Recurse -File -Filter '*.class').Count)"
    [IO.File]::WriteAllLines((Join-Path (Get-Location) 'probe-run.args'),@('-cp',('"classes;'+$cp+'"'),'tempest.immersion.Probe'),[Text.UTF8Encoding]::new($false))
    & "$bin\java.exe" '@probe-run.args'
    if ($LASTEXITCODE -ne 0) { throw 'probe failed' }
    & "$bin\java.exe" -cp "classes;$cp" tempest.immersion.Anchors
    if ($LASTEXITCODE -ne 0) { throw 'anchors failed' }
    & "$bin\java.exe" -cp classes WaveProbe
    if ($LASTEXITCODE -ne 0) { throw 'waves failed' }
    & "$bin\java.exe" -cp "classes;$cp" tempest.immersion.RollProbe
    if ($LASTEXITCODE -ne 0) { throw 'roll stability failed' }
    $trace='../../lab/Stream30/observations/run01'
    if (Test-Path -LiteralPath "$trace/hydro-firstport/entities.csv") {
        & "$bin\java.exe" -cp classes TraceProbe $trace
        if ($LASTEXITCODE -ne 0) { throw 'fixed trajectory failed' }
    }
    $delta='../../lab/StreamD/observations/delta'
    if (Test-Path -LiteralPath "$delta/hydro-helm/entities.csv") {
        & "$bin\java.exe" -cp "classes;$cp" tempest.boats.ContactProbe $delta
        if ($LASTEXITCODE -ne 0) { throw 'entity contacts failed' }
    }
} finally {
    Pop-Location
}
