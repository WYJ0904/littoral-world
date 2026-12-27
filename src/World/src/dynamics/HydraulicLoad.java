package dynamics;

import java.util.Map;
import littoral.Config;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

/** A timber joint has failed under measured shear. Transfer ownership instead of
 * destroying the member and spawning an unrelated particle or a second item. */
public final class HydraulicLoad {
    // One short-lived instance per locally correlated failure batch. Its structural
    // aftermath inherits all charges including scans and already admitted members.
    private Budget shared;

    public boolean allows(ServerLevel level,BlockPos pos){
        var cfg=Config.current();
        if(cfg.disaster()<2)return false;
        Vec3 point=Vec3.atCenterOf(pos);
        if(!Dynamics.enabled(level,point) || !Dynamics.available(level,pos))return false;
        if(shared==null){
            shared=new Budget(level,point,cfg.disaster()==3?64:32,true);
            shared.hydraulic=true;
        }
        // A first rejected transfer has already spent reads. Keep that same
        // local origin so a remote footing cannot be charged to this patch.
        return shared.level==level && shared.origin.distanceToSqr(point)<=64 && shared.slots()>0;
    }

    public boolean supportLost(ServerLevel level, Map<BlockPos,BlockState> removed) {
        return shared==null ? Dynamics.supportLost(level,removed) : Dynamics.supportLost(level,removed,shared);
    }

    public boolean detach(ServerLevel level, BlockPos pos, BlockState state,
                                 double vx, double vz, double depth, Direction face) {
        Config cfg=Config.current();
        if(cfg.disaster()<2 || !Double.isFinite(vx+vz+depth) || depth<=0
                || !(state.is(BlockTags.PLANKS) || state.is(BlockTags.LOGS)))return false;
        if(!allows(level,pos))return false;
        Budget load=shared;
        // A slab of water incident on the exposed face transfers momentum to the
        // timber. Its centre of pressure lies below the face centre in partial flow.
        double wet=Math.clamp(depth,0,1), mass=Material.of(state).mass();
        double waterMass=wet*1.15, fraction=waterMass/(waterMass+mass);
        Vec3 v=new Vec3(vx,0,vz).scale(fraction);
        Vec3 r;
        if(face!=null){
            var normal=new Vec3(face.getStepX(),0,face.getStepZ());
            double normalSpeed=v.dot(normal);
            // At a wall the local normal flow may already have stagnated.
            if(normalSpeed<0)v=v.subtract(normal.scale(normalSpeed));
            // Integral of the triangular (or, once submerged, trapezoidal) pressure profile.
            double pressureY=depth<=1 ? wet/3.-.5 : -1/(12*(depth-.5));
            r=normal.scale(-.5).add(0,pressureY,0);
        }else r=new Vec3(0,.5,0);
        // For a unit cube I=mass/6. A complete, submerged section will keep
        // receiving the actual current through the regular per-cell force field.
        Vec3 omega=r.cross(v).scale(6);
        return Dynamics.release(load,Map.of(pos.immutable(),state),v,omega);
    }
}
