$ErrorActionPreference = 'Stop'
$h = $PSScriptRoot
$review = Split-Path -Parent $h
$development=Split-Path -Parent $review
$src=Join-Path (Split-Path -Parent $development) 'src/World/src'
$bin=Join-Path $env:APPDATA '.minecraft/runtime/java-runtime-epsilon/bin'
$cp=Get-Content -LiteralPath (Join-Path $development 'cp/compile.args') -Encoding UTF8
$joml = $cp[6].Trim('"').Split(';') | Where-Object { $_ -like '*/org/joml/joml/*jar' }
$sh=[System.Diagnostics.Process]::GetCurrentProcess()
$mask=$sh.ProcessorAffinity.ToInt64()
$lo=$mask -band (-$mask)
$remain=$mask -bxor $lo
$twoMask=[IntPtr]($lo -bor ($remain -band (-$remain)))
function Read-ProductionMethod([string]$name,[string]$startText){
    $path = Join-Path $src ($name+'.java')
    $s = Get-Content -LiteralPath $path -Raw -Encoding UTF8
    $start=$s.IndexOf($startText,[System.StringComparison]::Ordinal)
    if ($start -lt 0){ throw "Missing $name / $startText" }
    $offset=$s.IndexOf('{',$start)
    $inside=1
    while($inside -gt 0 -and ++$offset -lt $s.Length){
        if($s[$offset] -eq '{'){$inside++}
        if($s[$offset] -eq '}'){$inside--}
    }
    if ($inside -ne 0){ throw "Unbalanced $name / $startText" }
    return $s.Substring($start,$offset-$start+1)
}
function Invoke-LimitedProbe([string]$name,[hashtable]$methods,[string[]]$extra){
    $template=Get-Content -LiteralPath (Join-Path $h ($name+'.template')) -Raw -Encoding UTF8
    $paths = @((Get-ChildItem -LiteralPath "$src/dynamics/rigid" -File -Filter '*.java').FullName)
    $paths += $extra
    $referenced=@($methods.Values | ForEach-Object {Join-Path $src ($_[0]+'.java')} | Sort-Object -Unique)
    $refs = @($paths + $referenced | Sort-Object -Unique)
    $hash = @($refs | ForEach-Object {(Split-Path -Leaf $_) + ' ' + (Get-FileHash -LiteralPath $_).Hash})
    foreach($item in $methods.GetEnumerator()){
        $method=Read-ProductionMethod $item.Value[0] $item.Value[1]
        $template=$template.Replace('@@'+$item.Key+'@@',$method)
    }
    $compiled=Join-Path $h ($name+'.java')
    [System.IO.File]::WriteAllText($compiled,$template,[System.Text.UTF8Encoding]::new($false))
    $paths += $compiled
    $classes=Join-Path $h 'classes'
    & (Join-Path $bin 'javac.exe') -J-XX:-UsePerfData -J-XX:ActiveProcessorCount=2 -J-XX:+UseSerialGC -J-Xmx128m -proc:none --release 25 -encoding UTF-8 -cp $joml -d $classes $paths
    if($LASTEXITCODE -ne 0){ throw 'compile failed' }
    $after = @($refs | ForEach-Object {(Split-Path -Leaf $_) + ' ' + (Get-FileHash -LiteralPath $_).Hash})
    if(Compare-Object $hash $after){throw 'Production source changed while compiling.'}
    & {
        $hash
        $name+'.java '+(Get-FileHash -LiteralPath $compiled).Hash
        'cpuMask='+$sh.ProcessorAffinity.ToInt64()
        & (Join-Path $bin 'java.exe') -XX:-UsePerfData -XX:ActiveProcessorCount=2 -XX:+UseSerialGC -Xms16m -Xmx96m -cp "$classes;$joml" ('tempest.disaster.'+$name)
        if($LASTEXITCODE -ne 0){throw 'probe failed'}
    } | Tee-Object -FilePath (Join-Path $h ($name+'.txt'))
}
function Invoke-ReviewProbe([string]$name,[hashtable]$methods,[string[]]$extra){
    $original=$sh.ProcessorAffinity
    try {
        $sh.ProcessorAffinity=$twoMask
        Invoke-LimitedProbe $name $methods $extra
    } finally {
        $sh.ProcessorAffinity=$original
    }
}
