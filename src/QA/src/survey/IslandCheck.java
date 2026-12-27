package survey;

import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.levelgen.Heightmap;
import tempest.Basin;
import tempest.Tempest;

/** A regression against the isolated, procedurally generated shoreline whose highest surface
 * was an island. No changes to the terrain or the solver, and no preset world coordinates. */
final class IslandCheck {
    private static final List<Column> sample=new ArrayList<>();
    private record Column(BlockPos upper,BlockState state,int lower,boolean originalWater){}
    private static final Set<BlockPos> reached=new HashSet<>();
    private static int observations,highWet,water,initial;
    private static double depth;
    private static int top(ServerLevel l,int x,int z){
        return l.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES,x,z);
    }
    static void start(ServerPlayer p){
        var l=p.level();
        var at=p.blockPosition();
        int sea=l.getSeaLevel();
        double best=Double.POSITIVE_INFINITY;
        Column inlet=null;
        initial=(int)dynamics.Dynamics.totalCreated();
        for(int dx=-38;dx<=38;dx++)for(int dz=-38;dz<=38;dz++){
            int x=at.getX()+dx,z=at.getZ()+dz;
            if(l.getChunkSource().getChunkNow(x>>4,z>>4)==null)continue;
            int highest=top(l,x,z);
            if(highest<sea+56)continue;
            int y=Basin.surface(l,x,z,sea);
            if(Math.abs(y-sea)>12)continue;
            var upper=new BlockPos(x,highest-1,z);
            var bed=new BlockPos(x,y-1,z);
            boolean wet=l.getBlockState(bed).is(Blocks.WATER)&&l.getFluidState(bed).isSource();
            if(wet)water++;
            var item=new Column(upper,l.getBlockState(upper),y,wet);
            sample.add(item);
            if(!wet || y!=sea || !l.getBlockState(bed.above()).isAir() || !l.getBlockState(bed.above(2)).isAir())continue;
            double dist=dx*dx+dz*dz;
            if(dist<best){best=dist;inlet=item;}
        }
        if(inlet==null)throw new IllegalStateException("no observed lower sea");
        Lab.log("BAND origin="+at+" surveyed="+sample.size()+" water="+water+" selected="+inlet);
        Lab.travel(p,inlet.upper.getX()+.5,inlet.lower+.12,inlet.upper.getZ()+.5,0,10);
    }
    static void step(ServerPlayer p){
        var s=Tempest.serverStorm();
        if(sample.isEmpty()||s==null||!s.hydraulic()||Tempest.serverAge()%8!=0)return;
        observations++;
        var f=s.basin().frame();
        for(var point:sample){
            int x=point.upper.getX(), z=point.upper.getZ();
            if(!f.wet(x,z))continue;
            if(f.bed(x,z)>=point.upper.getY()-4)highWet++;
            if(Math.abs(f.bed(x,z)-point.lower)<1.1){
                reached.add(point.upper);
                depth=Math.max(depth,f.depth(x,z));
            }
        }
    }
    static void finish(ServerPlayer p){
        var level=p.level();int changed=0,unloaded=0;
        for(var column:sample){
            var b=column.upper;
            if(level.getChunkSource().getChunkNow(b.getX()>>4,b.getZ()>>4)==null)unloaded++;
            else if(level.getBlockState(b)!=column.state)changed++;
        }
        var n=dynamics.Dynamics.totalCreated()-initial;
        Lab.log("BAND "+(observations>0 && reached.size()>0 && highWet==0 && changed==0 && n==0 && unloaded==0?"PASS":"FAIL")+
            " surveyed="+sample.size()+" sourceWater="+water+" samples="+observations+" reachedBelow="+reached.size()+
            " highWet="+highWet+" maxDepth="+depth+" changedTop="+changed+" unavailable="+unloaded+" customReleased="+n);
        sample.clear();
    }
}
