$ErrorActionPreference = 'Stop'
$jdk = Join-Path $env:APPDATA '.minecraft/runtime/java-runtime-epsilon/bin'
$classes = Join-Path $PSScriptRoot 'offline'
$null = New-Item -ItemType Directory -Force -Path $classes
Push-Location -LiteralPath $PSScriptRoot
try {
    $src = '../../src/World/src/tempest'
    $files = @("$src/WeatherView.java","$src/Basin.java","$src/Wind.java","$src/Storm.java","$src/Tempest.java") +
        (Get-ChildItem "$src/../dynamics/blast/*.java").FullName +
        (Get-ChildItem "$src/hydro/*.java").FullName + (Get-ChildItem "$src/hydroview/*.java").FullName +
        (Get-ChildItem './*.java').FullName
    & "$jdk/javac.exe" '-J-XX:ActiveProcessorCount=2' '-J-Xmx256m' '@../cp/compile.args' -sourcepath "$src/.." -d $classes @files
    if ($LASTEXITCODE) { throw 'Compilation failed' }
    $cp=(Get-Content -LiteralPath '../cp/cp.txt' -Raw).Trim()
    foreach ($name in 'tempest.hydroview.MeshCheck','ShaderCheck','tempest.FailureCheck') {
        & "$jdk/java.exe" '-XX:ActiveProcessorCount=2' '-Xmx192m' '--enable-native-access=ALL-UNNAMED' '-cp' "$classes;$cp" $name
        if ($LASTEXITCODE) { throw "$name failed" }
    }
} finally { Pop-Location }
