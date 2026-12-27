package tempest;

import littoral.Config;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.material.Fluids;
import tempest.immersion.Immersion;

/** Forces for physical entities only. Never place water, remove ground or force a chunk load. */
final class Flow {
    static final int WIND=1, FLOOD=2, SWELL=4;
    static double amplitude(Level level,Storm s,double age,double ticks,int quality,double x,double z){
        double storm=s==null?0:s.seaPower(x,z,age);
        double amp=Wind.amplitude(quality>0?3:0,ticks,level.getRainLevel(1),level.getThunderLevel(1),storm);
        // Preserve the ocean phase shared by boat motion and the shader. Avoid swamping a vanilla boat.
        return s!=null && s.compound() && quality>0?Math.min(.68,amp+.22*storm):amp;
    }

    static boolean wet(Storm s,int age,Entity e){
        return s!=null && s.hydraulic() && e.level().dimension()==Level.OVERWORLD
                && Immersion.contact(e,s.basin().frame())!=null;
    }

    static boolean douse(Storm s,int age,Entity e){
        if(!e.isOnFire() || s==null || !s.thunder() || s.power(age)<=.05 || e.isSpectator()
                || Math.hypot(e.getX()-s.x(),e.getZ()-s.z())>s.radius()
                || !e.level().isLoaded(e.blockPosition())
                || !e.level().canSeeSky(e.blockPosition().above()))return false;
        e.extinguishFire();
        return true;
    }

    static boolean atSea(Entity e){
        var level=e.level();
        if(Math.abs(e.getY()-level.getSeaLevel())>=1.15)return false;
        var pos=new BlockPos(e.getBlockX(),level.getSeaLevel()-1,e.getBlockZ());
        return level.isLoaded(pos) && level.getFluidState(pos).getType()==Fluids.WATER && level.canSeeSky(pos.above());
    }

    static int apply(Entity e,Storm s,int age,Wind wind,int quality){
        if(e.isPassenger() || e.isNoGravity() || e.isSpectator() || !e.isAlive() ||
                e instanceof Player p && p.isCreative())return 0;
        Level level=e.level();
        double ex=e.getX(),ey=e.getY(),ez=e.getZ();
        var v=e.getDeltaMovement();
        int flags=0;
        double ax=0,ay=0,az=0;
        boolean item=e instanceof ItemEntity;
        if(!level.isLoaded(e.blockPosition()))return 0;
        if(wet(s,age,e)){
            // The fluid tracker applies the current once during baseTick, before movement.
            flags=FLOOD;
        }else if(quality>0 && item && atSea(e)){
            long ticks=level.getGameTime();
            double amp=amplitude(level,s,age,ticks,quality,ex,ez);
            double crest=wind.height(ex,ez,ticks,amp);
            double forward=amp*.012+crest*.038;
            ax=wind.x()*forward;
            az=wind.z()*forward;
            ay=Math.clamp(crest*.09-v.y*.06,-.022,.047);
            flags=SWELL;
        }
        if(s!=null && (s.kind()!=4 || s.tornado()) && s.power(age)>0){
            double t=age*.05,dx=s.x()+s.driftX(t)-ex,dz=s.z()+s.driftZ(t)-ez;
            double d=Math.max(1,Math.hypot(dx,dz));
            double radius=s.tornado()?38:s.radius();
            if(d<radius && Math.abs(ey-s.y())<60 && level.canSeeSky(e.blockPosition().above())){
                double difficulty=switch(Config.current().difficulty()){case 1->.52;case 3->1.25;default->1;};
                double f=difficulty*s.power(age)*(1-d/radius)*(e.isShiftKeyDown()?.23:1);
                if(s.tornado()){
                    double mass=e instanceof Player?.45:1;
                    double drive=f*mass*((flags&FLOOD)==0?1:.45);
                    ax+=(.117*dx-.123*dz)*drive/d-v.x*drive*.16;
                    az+=(.123*dx+.117*dz)*drive/d-v.z*drive*.16;
                    // Keep living targets near the ground. Loose objects may enter the visible funnel.
                    double cap=item?s.y()+14:level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES,
                            e.getBlockX(),e.getBlockZ())+1.3;
                    if(ey<cap && (flags&FLOOD)==0)ay+=Math.min(Math.max(0,.30-v.y),drive*(item?.15:.118));
                }else{
                    double gust=f*(.025+.016*Math.sin(2*t+dz*.07))*(e instanceof Player?.48:1);
                    ax+=wind.x()*gust;
                    az+=wind.z()*gust;
                }
                flags|=WIND;
            }
        }
        if((flags&(WIND|SWELL))!=0 && e.isLocalInstanceAuthoritative()){
            double horizontal=Math.hypot(v.x+ax,v.z+az);
            double limit=Math.max(.68,Math.hypot(v.x,v.z));
            if(horizontal>limit){
                ax=(v.x+ax)*limit/horizontal-v.x;
                az=(v.z+az)*limit/horizontal-v.z;
            }
            e.push(ax,ay,az);
            e.syncVelocity=true;
        }
        return flags;
    }
}
