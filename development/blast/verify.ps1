# Offline test fixtures only. This does not launch a game or read worlds.
$ErrorActionPreference='Stop'
Set-Location -LiteralPath $PSScriptRoot
$jdk=Join-Path $env:APPDATA '.minecraft/runtime/java-runtime-epsilon/bin'
$cp=(Get-Content ../cp/cp.txt -Raw).Trim()
$src='../../src/World/src/dynamics'
$prod=(Get-ChildItem $src -Filter '*.java' -Recurse).FullName
$classes=New-Item -ItemType Directory -Path classes -Force
& "$jdk/javac.exe" '-J-Duser.language=en' '@../cp/compile.args' -sourcepath '../../src/World/src' -d classes $prod 'BlastFieldCheck.java'
if ($LASTEXITCODE -ne 0) { throw "Production compile failed" }
"PASS production JDK25 compile ($($prod.Count) dynamics sources)"
& "$jdk/java.exe" '-Duser.language=en' -cp "classes;$cp" dynamics.BlastFieldCheck
if ($LASTEXITCODE -ne 0) { throw "Numerical checks failed" }
$bytecode=(& "$jdk/javap.exe" -c -p -classpath ($cp.Split(';')[0]) net.minecraft.world.level.ServerExplosion) -join "`n"
$mixin=Get-Content "$src/mixin/Blast.java" -Raw
$blockLoop=($bytecode.Split('private void interactWithBlocks(')[1].Split('private void createFire(')[0])
$targets=[regex]::Matches($mixin, 'target = "L([^;]+);(\w+)(\([^"]+)"')
if ($targets.Count -ne 2) { throw "Missing Mixin target" }
foreach ($target in $targets) {
    $ref=$target.Groups[1].Value+'.'+$target.Groups[2].Value+':'+$target.Groups[3].Value
    if ([regex]::Matches($blockLoop, [regex]::Escape($ref)).Count -ne 1) { throw "Target mismatch $ref" }
}
if ($blockLoop -notmatch '(?s)Util.shuffle:.*getBlockState:.*BlockState.onExplosionHit:.*Block.popResource:' -or
    $bytecode -notmatch '(?s)public int explode\(\);.*calculateExplodedPositions:.*hurtEntities:.*interactWithBlocks:.*createFire:') {
    throw "Explosion ordering mismatch"
}
"PASS 26.4.1 original server bytecode, both Mixin invocation descriptors and event order"

# Ownership fixtures model callbacks with deterministic field samples. Real transfer
# and rigid parts run here. Actual voxel traversal is exercised above in its own JVM.
$stubs=Join-Path $PSScriptRoot 'fixtures'
New-Item -ItemType Directory -Path $stubs -Force | Out-Null
function Set-FixtureSource([string] $qualifiedName, [string] $source) {
    $dot=$qualifiedName.LastIndexOf('.')
    $name=$qualifiedName.Substring($dot+1)
    $package=$qualifiedName.Substring(0,$dot)
    Set-Content -LiteralPath (Join-Path $stubs ($name+'.java')) -Value "package $package;`n$source" -Encoding utf8NoBOM
}
Set-FixtureSource 'net.minecraft.world.level.block.Blocks' @'
public enum Blocks { AIR, WOOD, LOG, CALCITE, TNT, CHEST, WATER, ROCK, GLASS;
    public float getExplosionResistance() { return 3; }
}
'@
Set-FixtureSource 'net.minecraft.tags.BlockTags' @'
import net.minecraft.world.level.block.Blocks;
public class BlockTags { public static final Blocks LOGS = Blocks.LOG; }
'@
Set-FixtureSource 'net.minecraft.world.item.ItemStack' @'
import net.minecraft.world.level.block.Blocks;
public record ItemStack(Blocks block, int count) {
    public ItemStack(Blocks b) { this(b, 1); }
    public static boolean matches(ItemStack a, ItemStack b) { return a.equals(b); }
}
'@
Set-FixtureSource 'net.minecraft.world.level.gamerules.GameRules' @'
public class GameRules { public static final int BLOCK_DROPS=0; }
'@
Set-FixtureSource 'net.minecraft.world.level.Explosion' @'
public class Explosion { public enum BlockInteraction { KEEP, TRIGGER_BLOCK, DESTROY, DESTROY_WITH_DECAY } }
'@
Set-FixtureSource 'net.minecraft.world.level.ServerExplosion' @'
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.phys.Vec3;
public class ServerExplosion extends Explosion {
    public ServerLevel level = new ServerLevel();
    public BlockInteraction mode = BlockInteraction.DESTROY;
    public BlockInteraction getBlockInteraction() { return mode; }
    public float radius() { return 4; }
    public Vec3 center() { return new Vec3(.5, .5, .5); }
    public ServerLevel level() { return level; }
}
'@
Set-FixtureSource 'net.minecraft.server.level.ServerLevel' @'
import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
public class ServerLevel {
    public final Map<BlockPos, BlockState> map = new HashMap<>();
    public final Set<BlockPos> missing = new HashSet<>();
    public final BlockState air = new BlockState(Blocks.AIR, 0);
    public int tick=5, calls, chains;
    public boolean drops=true, enabled=true, reject=false;
    public ServerLevel getServer() { return this; }
    public int getTickCount() { return tick; }
    public ServerLevel getGameRules() { return this; }
    public boolean get(int key) { return drops; }
    public BlockState getBlockState(BlockPos pos) {
        if (missing.contains(pos)) throw new AssertionError("unloaded read");
        return map.getOrDefault(pos, air);
    }
}
'@
Set-FixtureSource 'net.minecraft.world.level.block.state.BlockState' @'
import java.util.function.BiConsumer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Explosion;
public record BlockState(Blocks block, int loot) {
    public record Shape(boolean isEmpty) {}
    public boolean hasBlockEntity() { return block == Blocks.CHEST; }
    public boolean isAir() { return block == Blocks.AIR; }
    public boolean is(Blocks b) { return block == b; }
    public Blocks getBlock() { return block; }
    public Shape getFluidState() { return new Shape(block != Blocks.WATER); }
    public Shape getCollisionShape(ServerLevel l, BlockPos p) { return new Shape(isAir()); }
    public boolean isCollisionShapeFullBlock(ServerLevel l, BlockPos p) { return !isAir(); }
    public void onExplosionHit(ServerLevel level, BlockPos p, Explosion e, BiConsumer<ItemStack,BlockPos> drops) {
        level.calls++;
        if (loot == -1) return;
        if (block == Blocks.TNT) level.chains++;
        if (loot == 3) drops.accept(new ItemStack(Blocks.ROCK), p);
        else if (loot == 4) drops.accept(new ItemStack(block, 2), p);
        else for (int i=0; i<loot; i++) drops.accept(new ItemStack(block), p);
        level.map.remove(p);
    }
}
'@
Set-FixtureSource 'dynamics.Dynamics' @'
import java.util.*;
import dynamics.rigid.RigidBody;
import net.minecraft.core.*;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.phys.Vec3;
class BlastField {
    record Hit(Vec3 velocity, Vec3 spin, Vec3 point, double exposure) {}
    final double reach;
    BlastField(Vec3 origin, double range, java.util.function.ToDoubleFunction<BlockPos> sample) { reach=range; }
    Hit sample(Vec3 p, double mass, double cohesion, org.joml.Quaterniondc pose) {
        return new Hit(new Vec3(1,0,0), new Vec3(0,.1,0), p, 1);
    }
}
class Material {
    static Material of(BlockState state) { return new Material(); }
    double mass() { return 1; }
    double cohesion() { return .8; }
}
class Budget {
    record Limits(int blasts, int eventRadius) {}
    static final Limits limits = new Limits(2, 12);
    static long totalLimited;
    static int capacity=16;
    boolean blast;
    Vec3 origin;
    ServerLevel level;
    Budget(ServerLevel l, Vec3 c) { origin=c; level=l; }
    int slots() { return capacity; }
    boolean scan() { return true; }
}
class Solver {
    static boolean material(BlockState state) {
        return switch (state.block()) { case WOOD, LOG, CALCITE, GLASS -> true; default -> false; };
    }
    static boolean crafted(BlockState state) {
        return material(state) && !state.is(Blocks.LOG) && !state.is(Blocks.CALCITE);
    }
    static boolean support(ServerLevel l, BlockPos p, BlockState s) { return !s.isAir(); }
    boolean check(Budget b, Map<BlockPos,BlockState> removed) {
        for (var p : removed.keySet()) if (!b.level.getBlockState(p).isAir()) throw new AssertionError("not missing");
        return !removed.isEmpty() && b.blast;
    }
}
class Dynamics {
    static Solver solver = new Solver();
    static List<RigidBody> moving = List.of();
    static Iterable<RigidBody> bodies(ServerLevel l) { return moving; }
    static boolean enabled(ServerLevel l, Vec3 p) { return l.enabled; }
    static boolean available(ServerLevel l, BlockPos p) { return !l.missing.contains(p); }
    static boolean safeToExpose(Budget b, BlockPos p, int count) {
        for (var d : Direction.values()) {
            var q = p.relative(d);
            if (!available(b.level,q)) return false;
            var s = b.level.getBlockState(q);
            if (s.hasBlockEntity() || !s.getFluidState().isEmpty()) return false;
        }
        return true;
    }
    static boolean debris(Budget b, BlockPos p, BlockState s, Vec3 v, Vec3 w, boolean recover) {
        return !b.level.reject && b.level.getBlockState(p).isAir() && v.length() > 0;
    }
}
'@
$fixtureFiles=(Get-ChildItem $stubs -Filter '*.java').FullName
New-Item -ItemType Directory -Path sim -Force | Out-Null
& "$jdk/javac.exe" '-J-Duser.language=en' -proc:none --release 25 -encoding UTF-8 -cp "classes;$cp" -d sim $fixtureFiles "$src/blast/BlastTransfer.java" 'BlastTransferCheck.java'
if ($LASTEXITCODE -ne 0) { throw 'Fixture compile failed' }
& "$jdk/java.exe" '-Duser.language=en' -cp "sim;classes;$cp" dynamics.BlastTransferCheck
if ($LASTEXITCODE -ne 0) { throw 'Fixture tests failed' }
