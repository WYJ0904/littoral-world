package dynamics;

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
}
