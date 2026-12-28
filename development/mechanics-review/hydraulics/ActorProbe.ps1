. (Join-Path $PSScriptRoot 'Harness.ps1')
$methods=@{
    velocity=@('dynamics/MotionWorld','static Vec3 velocity(')
    contacts=@('dynamics/ActorContacts','final class ActorContacts')
}
Invoke-ReviewProbe 'ActorProbe' $methods @()
