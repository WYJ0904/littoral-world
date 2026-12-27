package tempest;

import java.util.IdentityHashMap;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.vehicle.boat.AbstractBoat;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.material.Fluids;
import tempest.boats.BoatContacts;

/** A temporary wave isn't part of the save. Protect the first descent of entities it actually held up. */
public final class FloatSafety {
    private static final String TAG="littoral_temporary_buoyancy";
    private static final int GRACE=36;
    private static final IdentityHashMap<Entity,Integer> afloat=new IdentityHashMap<>();
    private FloatSafety() {}
    public static void held(Entity entity) {
        if(!(entity.level() instanceof ServerLevel level) || level.dimension()!=Level.OVERWORLD ||
           !level.getServer().isSameThread() || entity.onGround() || entity.isSpectator() ||
           !(entity instanceof LivingEntity || entity instanceof AbstractBoat))return;
        if(afloat.put(entity,GRACE)==null)entity.addTag(TAG);
        entity.resetFallDistance();
    }
    static void init(){
        BoatContacts.init();
        ServerEntityEvents.ENTITY_LOAD.register((e,l)->{
            if(e.entityTags().contains(TAG)){
                held(e);
                if(!afloat.containsKey(e))e.removeTag(TAG);
            }
        });
        ServerEntityEvents.ENTITY_UNLOAD.register((e,l)->afloat.remove(e));
        ServerLifecycleEvents.SERVER_STOPPED.register(s->afloat.clear());
        ServerTickEvents.END_SERVER_TICK.register(s->{
            var it=afloat.entrySet().iterator();
            while(it.hasNext()){
                var entry=it.next();
                var e=entry.getKey();
                if(e.isRemoved()){it.remove();continue;}
                // isInWater also covers the overlay, including for one tick after it recedes.
                // Retire the tag only on actual landing or immersion in persistent water.
                var level=e.level();
                var pos=e.blockPosition();
                boolean water=e.isInWater() && level.isLoaded(pos)
                        && level.getFluidState(pos).getType()==Fluids.WATER;
                if(e.onGround() || water || level.dimension()!=Level.OVERWORLD || entry.getValue()<=0){
                    e.removeTag(TAG); it.remove();continue;
                }
                e.resetFallDistance();
                entry.setValue(entry.getValue()-1);
            }
        });
    }
}

