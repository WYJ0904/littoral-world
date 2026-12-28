param(
    [string]$JavaHome = (Join-Path $env:APPDATA '.minecraft/runtime/java-runtime-epsilon'),
    [string]$Joml = ''
)
$ErrorActionPreference = 'Stop'
$source = (Resolve-Path (Join-Path $PSScriptRoot '../../src/World/src/dynamics/rigid')).Path
$javac = Join-Path $JavaHome 'bin/javac.exe'
$java = Join-Path $JavaHome 'bin/java.exe'
if (-not $Joml) {
    $classpath = Get-Content (Join-Path $PSScriptRoot '../cp/cp.txt') -Raw
    $Joml = $classpath.Trim().Split(';') | Where-Object {
        [System.IO.Path]::GetFileName($_) -match '^joml-[0-9].*\.jar$'
    } | Select-Object -First 1
}
if (-not $Joml -or !(Test-Path -LiteralPath $Joml -PathType Leaf)) { throw 'Provide -Joml with the local JOML jar.' }
$sources = @((Get-ChildItem -LiteralPath $source -Filter '*.java' -File | Sort-Object Name).FullName)
$tests = 'Regression','RestWatch','ReplayCheck','Containment','Assembly','Pressure'
$sources += @($tests | ForEach-Object { Join-Path $PSScriptRoot "$_.java" })
$initial = @(Get-FileHash -LiteralPath $sources -Algorithm SHA256)
$log = Join-Path $PSScriptRoot 'results.txt'
$dest = Join-Path $PSScriptRoot ("check-" + [guid]::NewGuid().ToString('N'))
$null = New-Item -ItemType Directory -Path $dest
try {
    $version = & $javac '-version'
    "$version  $([System.IO.Path]::GetFileName($Joml))  offline / one solver thread" |
        Set-Content -LiteralPath $log -Encoding utf8
    $initial | ForEach-Object { "$($_.Hash)  $([System.IO.Path]::GetFileName($_.Path))" } |
        Add-Content -LiteralPath $log -Encoding utf8
    & $javac '-J-XX:ActiveProcessorCount=2' '-J-Xmx192m' '-encoding' 'UTF-8' '-Xlint:all,-classfile' '-Werror' '-proc:none' '-cp' $Joml '-d' $dest $sources
    if ($LASTEXITCODE -ne 0) { throw 'Compilation failed.' }
    foreach ($test in $tests) {
        $testArgs = @()
        if ($test -eq 'ReplayCheck') { $testArgs = @((Join-Path $PSScriptRoot 'stream-f.txt.gz'),'357','64') }
        $lines = & $java '-XX:ActiveProcessorCount=2' '-Xms32m' '-Xmx256m' '-cp' "$dest;$Joml" "dynamics.rigid.$test" @testArgs
        $result = $LASTEXITCODE
        $lines | Add-Content -LiteralPath $log -Encoding utf8
        $lines | Where-Object { $_ -match '^PASS' } | Write-Output
        if ($result -ne 0) { throw "$test failed." }
    }
    $final = @(Get-FileHash -LiteralPath $sources -Algorithm SHA256)
    if (Compare-Object -ReferenceObject $initial -DifferenceObject $final -Property Path,Hash) {
        throw 'Source changed during the run.'
    }
    'PASS source hashes unchanged' | Add-Content -LiteralPath $log -Encoding utf8
} finally {
    $verified = (Resolve-Path -LiteralPath $dest).Path
    if ([System.IO.Path]::GetDirectoryName($verified) -eq $PSScriptRoot -and
        [System.IO.Path]::GetFileName($verified) -match '^check-[0-9a-f]{32}$') {
        Remove-Item -LiteralPath $verified -Recurse -Force
    }
}
