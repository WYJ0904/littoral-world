package dynamics;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.state.BlockState;
public class Dynamics {
    public static int checks,queued;
    public static int pending(){return queued;}
    public static int active(){return 0;}
    public static boolean supportLost(ServerLevel l,java.util.Map<BlockPos,BlockState> removed){
        if(removed.size()>3 || removed.isEmpty())throw new AssertionError("support batch size");
        for(BlockPos p:removed.keySet())if(!l.getBlockState(p).isAir())throw new AssertionError("uncleared support");
        checks+=removed.size();return true;
    }
}
