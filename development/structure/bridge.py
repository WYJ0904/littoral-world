"""Offline adapter for testing production event code. No game runtime or world IO."""
from pathlib import Path
import os, subprocess
here=Path(__file__).resolve().parent
game=here.parent.parent / 'src/World/src/dynamics'
classes=here/'bridge-classes'
src=here/'bridge-fixtures'
java=Path(os.environ['APPDATA'])/'.minecraft/runtime/java-runtime-epsilon/bin'
files=[]
def unit(name,body):
    fq=name.split('.')
    p=src.joinpath(*fq).with_suffix('.java')
    p.parent.mkdir(exist_ok=True,parents=True)
    p.write_text('package '+'.'.join(fq[:-1])+';\n'+body,encoding='utf8')
    files.append(str(p))
unit("net.minecraft.core.Direction","""
public enum Direction {
 DOWN(0,-1,0),UP(0,1,0),NORTH(0,0,-1),SOUTH(0,0,1),WEST(-1,0,0),EAST(1,0,0);
 final int x,y,z;
 Direction(int x,int y,int z) {this.x=x;this.y=y;this.z=z;}
}""")
unit("net.minecraft.core.BlockPos","""
public record BlockPos(int x,int y,int z) {
 public BlockPos relative(Direction d){return new BlockPos(x+d.x,y+d.y,z+d.z);}
 public int getX(){return x;} public int getY(){return y;} public int getZ(){return z;}
 public BlockPos immutable(){return this;}
 public BlockPos above(){return relative(Direction.UP);} public BlockPos below(){return relative(Direction.DOWN);}
 public BlockPos north(){return relative(Direction.NORTH);} public BlockPos south(){return relative(Direction.SOUTH);}
 public BlockPos west(){return relative(Direction.WEST);} public BlockPos east(){return relative(Direction.EAST);}
}""")
unit("net.minecraft.world.phys.Vec3","""
import net.minecraft.core.BlockPos;
public final class Vec3 {
 public static final Vec3 ZERO=new Vec3(0,0,0);
 public final double x,y,z;
 public Vec3(double x,double y,double z){ this.x=x; this.y=y; this.z=z; }
 public static Vec3 atCenterOf(BlockPos p){return new Vec3(p.x()+.5,p.y()+.5,p.z()+.5);}
 public double distanceToSqr(Vec3 v){return (x-v.x)*(x-v.x)+(y-v.y)*(y-v.y)+(z-v.z)*(z-v.z);}
}""")
unit("net.minecraft.tags.BlockTags","""
public final class BlockTags {public static final String LOGS="logs",LEAVES="leaves",STAIRS="stairs";}
""")
unit("net.minecraft.world.level.block.Block","""
public class Block {
 private final String id;
 public Block(String id){this.id=id;}
 public String id(){return id;}
 public boolean equals(Object o){return o instanceof Block b && b.id.equals(id);}
 public int hashCode(){return id.hashCode();}
}
""")
unit("net.minecraft.world.level.block.StairBlock","""
public class StairBlock extends Block{
 public static final String SHAPE="shape";
 public enum Shape{STRAIGHT,INNER_LEFT,INNER_RIGHT,OUTER_LEFT,OUTER_RIGHT}
 public StairBlock(String id){super(id);}
}
""")
unit("net.minecraft.world.level.block.RotatedPillarBlock","""
public class RotatedPillarBlock extends Block {public RotatedPillarBlock(String id){super(id);}}
""")
unit("net.minecraft.world.level.block.Blocks","""
public final class Blocks {public static final Block CALCITE=new Block("calcite"),WATER=new Block("water");}
""")
unit("net.minecraft.core.registries.BuiltInRegistries","""
import net.minecraft.world.level.block.Block;
public final class BuiltInRegistries {
 public static final BuiltInRegistries BLOCK=new BuiltInRegistries();
 public record Id(String getNamespace,String getPath){public Id withPath(String name){return new Id(getNamespace,name);}}
 public boolean containsKey(Id id){return java.util.Set.of("oak_planks","acacia_planks","spruce_planks").contains(id.getPath());}
 public Id getKey(Block block){return new Id("minecraft",block.id());}
}""")
unit("net.minecraft.world.level.block.state.BlockState","""
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.StairBlock;
public record BlockState(Block getBlock) {
 public StairBlock.Shape getValue(String key){return StairBlock.Shape.STRAIGHT;}
 public boolean isAir(){return getBlock.id().equals("air");}
 public boolean hasBlockEntity(){return java.util.Set.of("chest","barrel","smoker","bell").contains(getBlock.id())
     || getBlock.id().endsWith("_bed");}
 public record Fluid(boolean isEmpty){}
 public Fluid getFluidState(){return new Fluid(!getBlock.id().equals("water")&&!getBlock.id().startsWith("wet_"));}
 public boolean is(Object o){return o instanceof Block ? o.equals(getBlock) : switch(o.toString()){
  case "logs" -> getBlock.id().endsWith("_log");
  case "leaves" -> getBlock.id().endsWith("_leaves");
  case "stairs" -> getBlock.id().endsWith("_stairs");
  default ->false;};}
 public boolean isFaceSturdy(Object l,Object p,Object d){String name=getBlock.id();return !isAir()&&!name.equals("water")
   &&!name.endsWith("_door")&&!name.endsWith("_fence")&&!name.endsWith("_bed")&&!name.endsWith("_slab")
   &&!name.endsWith("_stairs")&&!name.equals("lantern");}
}""")
unit("net.minecraft.world.level.levelgen.Heightmap","""
public final class Heightmap {public enum Types {MOTION_BLOCKING_NO_LEAVES}}
""")
unit("net.minecraft.server.level.ServerLevel","""
import java.util.*;
import net.minecraft.core.*;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
public final class ServerLevel {
 public final Map<BlockPos, BlockState> m=new LinkedHashMap<>();
 public final Set<BlockPos> missing=new HashSet<>();
 public Vec3 player=Vec3.ZERO;
 public long duration=10_000_000;
 public int outside;
 public int reads;
 public final BlockState air=new BlockState(new Block("air"));
 public BlockState getBlockState(BlockPos p){reads++;if(missing.contains(p))throw new AssertionError("unloaded read");return m.getOrDefault(p,air);}
 public boolean isInsideBuildHeight(BlockPos p){return p.y()>=-64&&p.y()<320;}
 public int getHeight(Object t,int x,int z){return m.keySet().stream().filter(p->p.x()==x&&p.z()==z).mapToInt(BlockPos::y).max().orElse(-64)+1;}
 public List<Vec3> players(){return List.of(player);}
 public ServerLevel getServer(){return this;} public long getAverageTickTimeNanos(){return duration;}
 public ServerLevel getChunkSource(){return this;} public Object getChunkNow(int x,int z){return this;}
}""")
unit("littoral.Config","""
public record Config(int disaster) {
 public static Config cfg=new Config(2); public static Config current(){return cfg;}
 public int radius(){return 48;} public int physics(){return 2;}
 public int maxBodies(){return 112;} public int severity(){return 65;}
}""")
unit("net.fabricmc.loader.api.FabricLoader","""
public class FabricLoader {public static FabricLoader getInstance(){throw new AssertionError();}public java.nio.file.Path getConfigDir(){throw new AssertionError();}}
""")
unit("org.slf4j.LoggerFactory","""
public class LoggerFactory {public static LoggerFactory getLogger(String s){throw new AssertionError();}public void warn(String msg,Exception e){throw new AssertionError();}}
""")
unit("dynamics.BlastTransfer","""
class BlastTransfer {static int collapsed; static void collapsed(Budget b,int n){if(b.blast)collapsed+=n;}}
""")
unit("dynamics.Dynamics","""
import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.phys.Vec3;
class Dynamics {
 static Solver solver=new Solver();
 static Vec3 lastSpin=Vec3.ZERO;
 static boolean accept=true;
 static int active(){return (int)Budget.totalCreated;}
 static boolean enabled(ServerLevel l,Vec3 p){if(p.distanceToSqr(l.player)<=48*48)return true;l.outside++;return false;}
 static boolean available(ServerLevel l,BlockPos p){return !l.missing.contains(p) && l.isInsideBuildHeight(p);}
 static boolean release(Budget b,Map<BlockPos,BlockState> cells,Vec3 v,Vec3 spin){
  if(!accept)return false;
  if(cells.size()>16||cells.size()>b.slots())throw new AssertionError("over capacity");
  for(var e:cells.entrySet()){
   if(!b.scan())return false;
   if(b.level.getBlockState(e.getKey())!=e.getValue())throw new AssertionError("stale source");
   if(b.disaster) for(var d:net.minecraft.core.Direction.values()){
    var p=e.getKey().relative(d); if(!available(b.level,p)||!b.scan())return false;
    var neighbor=b.level.getBlockState(p);
    if(neighbor.hasBlockEntity()||(!neighbor.getFluidState().isEmpty()&&!(b.hydraulic&&neighbor.getBlock().id().equals("water")))
       ||d==net.minecraft.core.Direction.UP&&java.util.Set.of("sand","gravel").contains(neighbor.getBlock().id()))return false;
   }
  }
  lastSpin=spin;
  for(var p:cells.keySet()){b.level.m.remove(p);b.launched();}
  return true;
 }
}""")
unit('survey.rigidcheck.PlanBridge',"""
import java.util.*;
import net.minecraft.core.BlockPos;
public class PlanBridge {
 public static Map<BlockPos,String> house(){
  var m=new LinkedHashMap<BlockPos,String>();
  for(var c:Plans.build("tnt"))m.put(new BlockPos(c.x(),c.y(),c.z()),switch(c.material()){
   case TIMBER -> "stripped_spruce_log"; case PLANKS -> "oak_planks"; case MASONRY -> "stone_bricks";
   case GLASS -> "glass"; case IRON -> "iron_block";});
  return m;
 }
}""")
production=[game/name for name in ['Budget.java','Solver.java','Material.java','WindLoad.java','structure/Frame.java']]
classes.mkdir(exist_ok=True)
subprocess.run([java/'javac.exe','--release','25','-proc:none','-encoding','UTF-8','-d',classes,
                *production,*files,here/'BridgeTest.java',here/'Plans.java'],check=True)
result=subprocess.run([java/'java.exe','-cp',classes,'dynamics.BridgeTest'],stdout=subprocess.PIPE,text=True)
print(result.stdout)
(here/'bridge-test.txt').write_text(result.stdout,encoding='utf8')
result.check_returncode()
if (here/'port-baseline.csv').exists() and (here/'port-changes.csv').exists():
    subprocess.run([java/'javac.exe','--release','25','-proc:none','-encoding','UTF-8','-cp',classes,'-d',classes,
                    here/'PortTest.java'],check=True)
    result=subprocess.run([java/'java.exe','-cp',classes,'dynamics.PortTest',here],stdout=subprocess.PIPE,text=True)
    print(result.stdout)
    (here/'port-boundary.txt').write_text(result.stdout,encoding='utf8')
    result.check_returncode()
