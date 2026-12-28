. (Join-Path $PSScriptRoot 'Harness.ps1')
$methods=@{
    displaced=@('tempest/Tempest','private static double displaced(')
    currentForce=@('tempest/Tempest','private Vec3 currentForce(')
    setCurrent=@('dynamics/Dynamics','public static void setCurrent(')
    bodyForce=@('tempest/Tempest','private Vec3 bodyForce(')
    setInundation=@('dynamics/Dynamics','public static void setInundation(')
    submerged=@('dynamics/Dynamics','static double submerged(')
    immersedFraction=@('dynamics/MotionWorld','static double immersedFraction(')
    waterForces=@('dynamics/MotionWorld','static void waterForces(')
    occupied=@('dynamics/BlockTransfer','static boolean occupied(')
}
Invoke-ReviewProbe 'WaterProbe' $methods @()
