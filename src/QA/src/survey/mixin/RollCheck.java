package survey.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import tempest.boats.BoatContacts;
import tempest.boats.Hull;
import net.minecraft.world.entity.vehicle.boat.AbstractBoat;

/** Observe the returned stability result before BoatMotion ejects the rider. */
@Mixin(value=BoatContacts.class,remap=false)
abstract class RollCheck {
    @org.spongepowered.asm.mixin.Unique private static int survey$tipped=-1;
    @Inject(method="advance",at=@At("RETURN"))
    private static void survey$roll(AbstractBoat b,Hull.Surface water,Hull.Stability model,
                                     CallbackInfoReturnable<Hull.Stability.Event> ci){
        if(b.level().isClientSide())return;
        if(ci.getReturnValue()==Hull.Stability.Event.CAPSIZE)survey$tipped=b.getId();
        if(b.getId()==survey$tipped && !model.recovering()){
            System.out.println("[RollQA] RIGHTED t="+b.level().getGameTime()+" id="+b.getId()+" heel="+model.heel()+" speed="+model.angularVelocity());
            survey$tipped=-1;
        }
        if(ci.getReturnValue()!=Hull.Stability.Event.NONE)
            System.out.println("[RollQA] "+ci.getReturnValue()+" t="+b.level().getGameTime()+" id="+b.getId()+
                " operator="+b.isVehicle()+" yaw="+b.getYRot()+" angle="+model.heel()+" rate="+model.angularVelocity()+
                " flow="+water.cross(b.getYRot())+" flood="+water.flood());
    }
}
