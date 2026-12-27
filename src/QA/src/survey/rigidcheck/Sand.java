package survey.rigidcheck;

import dynamics.Dynamics;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import static survey.RigidChecks.log;

/** Mine one block below six normally placed vanilla sand blocks. Measure only added rigid work. */
public final class Sand {
    private final Builder builder;
    private final BlockPos origin;
    private final long before;
    private int steps,removed,stable,maxReads;
    private static volatile Sand test;
    private Sand(ServerPlayer p){
        builder=new Builder(p);
        before=Dynamics.totalCreated();
        origin=Site.prepare(p,false,false,false);
    }
    public static void start(ServerPlayer p){
        if(!Boolean.getBoolean("lw.disposable") || p.gameMode()!=GameType.SURVIVAL || test!=null ||
                !Trial.idle(p.level()))throw new IllegalStateException("need idle disposable site");
        test=new Sand(p);
    }
    public static boolean busy(){return test!=null;}
    public static void step(ServerPlayer p){
        if(test==null)return;
        try{if(!test.advance(p))return;}
        catch(RuntimeException ex){log("SAND ABORT "+ex);ex.printStackTrace();}
        test.builder.restore();
        test=null;
    }
    private boolean advance(ServerPlayer p){
        int i=steps++;
        maxReads=Math.max(maxReads,Dynamics.scanned());
        if(i<7)builder.place(origin.above(i),Blocks.SAND);
        else if(i==7){
            builder.face(origin.north(3),Vec3.atCenterOf(origin));
            builder.startBreak(origin);
        }else if(removed==0){if(builder.mined())removed=steps;}
        else if(steps-removed>60){
            var l=p.level();
            int n=0;
            for(int y=0;y<7;y++)if(l.getBlockState(origin.above(y)).is(Blocks.SAND))n++;
            long released=Dynamics.totalCreated()-before;
            log("SAND "+(released==0 && n==6?"PASS":"FAIL")+" initial=7 mined=1 static="+n+
                " addedDynamic="+released+" addedPeakScans="+maxReads+" steps="+steps+" "+builder.stats());
            return true;
        }
        if(steps>200)throw new IllegalStateException("mining time");
        return false;
    }
}
