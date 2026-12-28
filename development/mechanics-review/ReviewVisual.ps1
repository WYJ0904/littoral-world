param(
    [ValidatePattern('^[a-zA-Z0-9-]{1,48}$')]
    [string]$EvidenceName = 'visual-rerun'
)
$ErrorActionPreference = 'Stop'
$review = $PSScriptRoot
$development = Split-Path -Parent $review
$src = Join-Path (Split-Path -Parent $development) 'src/World/src/dynamics'
$bin = Join-Path $env:APPDATA '.minecraft/runtime/java-runtime-epsilon/bin'
$cp = Get-Content -LiteralPath (Join-Path $development 'cp/compile.args') -Encoding UTF8
$joml = $cp[6].Trim('"').Split(';') | Where-Object { $_ -like '*/org/joml/joml/*jar' }
if (@($joml).Count -ne 1 -or !(Test-Path -LiteralPath $joml)) { throw 'Expected one JOML library.' }
$Suite = @('dynamics.visual.VisualReview')
$classes = Join-Path $review 'visual-classes'
$sources = @((Get-ChildItem -LiteralPath (Join-Path $src 'rigid') -Filter '*.java' -File).FullName)
$sources += Join-Path $src 'visual/RigidMotion.java'
$sources += (Get-ChildItem -LiteralPath (Join-Path $review 'visual-fixtures') -Filter '*.java' -File).FullName
function Get-ReviewHashes {
    foreach ($path in $sources) { (Split-Path -Leaf $path) + ' ' + (Get-FileHash -LiteralPath $path).Hash }
}
$before = Get-ReviewHashes
& (Join-Path $bin 'javac.exe') -J-XX:-UsePerfData -proc:none --release 25 -encoding UTF-8 -cp $joml -d $classes $sources
if ($LASTEXITCODE -ne 0) { throw 'Could not compile isolated checks.' }
if (Compare-Object $before (Get-ReviewHashes)) { throw 'Sources changed during compilation. Retry with a stable snapshot.' }
& {
    $before
    foreach ($test in $Suite) {
        Write-Output ('--- ' + $test)
        & (Join-Path $bin 'java.exe') -XX:-UsePerfData -Xms48m -Xmx320m -cp "$classes;$joml" $test
        if ($LASTEXITCODE -ne 0) { throw ('Test failed to run ' + $test) }
    }
} | Tee-Object -FilePath (Join-Path $review ($EvidenceName + '.txt'))
