package dynamics;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.state.BlockState;
import static net.minecraft.world.level.block.Blocks.AIR;
import net.minecraft.tags.BlockTags;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import tempest.Basin;

/** Simulates admission only. The rigid-body runtime has its own in-game acceptance. */
public final class HydraulicLoad {
    public static int admitted,rejected,retried,corrected,clipped;
    public static Basin.Frame frame;
    public static boolean block;
    public static final Set<BlockPos> held=new HashSet<>();
    private static Basin.Frame lastFrame;
    private final Basin.Frame atCreation=frame;
    private final Set<BlockPos> detached=new HashSet<>();
    private boolean closed;
    public HydraulicLoad(){
        if(lastFrame==frame)throw new AssertionError("multiple event budgets for one tick");
        lastFrame=frame;
    }
    private void validate(){
        if(closed || frame!=atCreation)throw new AssertionError("reused event budget");
    }
    private BlockPos first;
    public boolean allows(ServerLevel level, BlockPos pos) {
        if(first==null) first=pos.immutable();
        return pos.distSqr(first)<=64;
    }
    public boolean supportLost(ServerLevel level,Map<BlockPos,BlockState> supports){
        validate();
        if(!supports.keySet().containsAll(detached))throw new AssertionError("missing detached support");
        for(var entry:supports.entrySet()){
            var state=entry.getValue();
            if((state.is(BlockTags.PLANKS)||state.is(BlockTags.LOGS))!=detached.contains(entry.getKey()))
                throw new AssertionError("uncounted transfer");
        }
        closed=true;
        return Dynamics.supportLost(level,supports);
    }
    private static void verifyLoad(BlockPos p,double vx,double vz,double depth,Direction face){
        if(face==null){
            int x=p.getX(),z=p.getZ();
            if(frame.flowX(x,z)!=vx || frame.flowZ(x,z)!=vz || frame.depth(x,z)!=depth)
                throw new AssertionError("incorrect top load");
            return;
        }
        int dx=face.getStepX(),dz=face.getStepZ();
        if(vx*dz!=vz*dx || vx*dx+vz*dz<=0)throw new AssertionError("side impact not normal");
        for(int n=1;n<=3;n++){
            int x=p.getX()-dx*n,z=p.getZ()-dz*n;
            int u=x-dx,v=z-dz;
            double h=Math.min(frame.depth(x,z),frame.surface(x,z)-p.getY());
            double local=frame.flowX(x,z)*dx+frame.flowZ(x,z)*dz;
            double speed=local;
            if(local>=-.004 && frame.wet(u,v) && frame.surface(u,v)>frame.bed(x,z)
                    && frame.surface(x,z)>frame.bed(u,v))
                speed=Math.max(local,.72*(frame.flowX(u,v)*dx+frame.flowZ(u,v)*dz));
            if(h>0 && Math.abs(h-depth)<1e-6 && Math.abs(speed-(vx*dx+vz*dz))<1e-6){
                if(speed>local)corrected++;
                if(depth<frame.depth(x,z))clipped++;
                return;
            }
        }
        throw new AssertionError("no source matches measured face");
    }
    public boolean detach(ServerLevel level,BlockPos pos,BlockState state,
                                 double vx,double vz,double depth,Direction face){
        validate();
        if(level.getBlockState(pos)!=state || state.hasBlockEntity() || !state.getFluidState().isEmpty()
                || !(state.is(BlockTags.PLANKS)||state.is(BlockTags.LOGS))
                || !Double.isFinite(vx+vz+depth) || depth<=.04)throw new AssertionError("invalid transfer");
        verifyLoad(pos,vx,vz,depth,face);
        if(block){held.add(pos);rejected++;return false;}
        if(held.remove(pos))retried++;
        if(!detached.add(pos))throw new AssertionError("duplicate transfer");
        admitted++;
        return level.setBlock(pos,AIR.defaultBlockState(),3,2);
    }
}
