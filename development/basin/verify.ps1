$ErrorActionPreference = 'Stop'
$root = (Resolve-Path "$PSScriptRoot/../..").Path
$bin = Join-Path $env:APPDATA '.minecraft/runtime/java-runtime-epsilon/bin'
$classes = Join-Path $PSScriptRoot 'classes'
$src = Join-Path $root 'src/World/src/tempest'
$files = @("$src/Basin.java","$src/Storm.java","$src/Wind.java") + (Get-ChildItem "$src/hydro/*.java").FullName + (Get-ChildItem "$PSScriptRoot/fixtures/*.java").FullName + (Get-ChildItem "$PSScriptRoot/*.java").FullName
& "$bin/javac.exe" "@$root/development/cp/compile.args" -d $classes @files
if ($LASTEXITCODE) { throw 'Compilation failed.' }
if (Test-Path "$PSScriptRoot/Check.java") {
    $cp = (Get-Content -LiteralPath "$root/development/cp/cp.txt" -Raw).Trim()
    if ($args.Count -gt 0 -and $args[0] -eq 'strait') {
        & "$bin/java.exe" -Xms128m -Xmx384m -cp "$classes;$cp" tempest.hydro.StraitCheck "$PSScriptRoot/strait-columns.bin"
    } else {
        & "$bin/java.exe" -Xms128m -Xmx384m -cp "$classes;$cp" tempest.hydro.Check @args
    }
    if ($LASTEXITCODE) { throw 'Hydrodynamics checks failed.' }
}
