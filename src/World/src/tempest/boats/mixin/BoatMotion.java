package tempest.boats.mixin;

import littoral.Config;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.vehicle.boat.AbstractBoat;
import net.minecraft.world.entity.vehicle.boat.AbstractBoat.Status;
import org.objectweb.asm.Opcodes;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import tempest.boats.BoatContacts;
import tempest.boats.Hull;
import tempest.boats.Swell;

@Mixin(AbstractBoat.class)
abstract class BoatMotion implements Swell.View {
    @Shadow private float deltaRotation;
    @Shadow private Status status;
    @Shadow private double waterLevel;
    @Unique private Hull.Surface littoral$water, littoral$prior;
    @Unique private boolean littoral$native;
    @Unique private final Hull.Stability littoral$stability = new Hull.Stability();
    @Unique private Swell.State littoral$now = Swell.State.DRY;
    @Unique private Swell.State littoral$last = Swell.State.DRY;

    @Override public Swell.State littoral$current() { return littoral$now; }
    @Override public Swell.State littoral$previous() { return littoral$last; }

    // Sample once on both sides. getStatus() itself can also run for paddle sounds.
    @Inject(method="tick", at=@At(value="FIELD", opcode=Opcodes.PUTFIELD,
        target="Lnet/minecraft/world/entity/vehicle/boat/AbstractBoat;status:Lnet/minecraft/world/entity/vehicle/boat/AbstractBoat$Status;",
        ordinal=0, shift=At.Shift.AFTER))
    private void littoral$surface(CallbackInfo ci) {
        var boat = (AbstractBoat)(Object)this;
        littoral$last = littoral$now;
        littoral$prior = littoral$water;
        littoral$native = status==Status.IN_WATER;
        littoral$water = Swell.sample(boat,status);
        var event=BoatContacts.advance(boat,littoral$water,littoral$stability);
        littoral$water=littoral$stability.deck(littoral$water);
        littoral$now = littoral$water==null ? Swell.State.dry(littoral$stability) : Swell.State.of(littoral$water,null);
        if (littoral$water!=null && !littoral$water.river()) {
            if(littoral$water.flood() && !boat.level().isClientSide()){
                tempest.FloatSafety.held(boat);
                for(var passenger:boat.getPassengers())tempest.FloatSafety.held(passenger);
            }
            if (!boat.level().isClientSide()) {
                if (event==Hull.Stability.Event.WARN && boat.getControllingPassenger() instanceof ServerPlayer p)
                    p.sendOverlayMessage(Component.translatable("tempest.boat_warning"));
                if (event==Hull.Stability.Event.CAPSIZE) {
                    boat.ejectPassengers();
                    boat.playSound(SoundEvents.GENERIC_SPLASH,1f,.78f);
                }
            }
            waterLevel = littoral$water.y();
            status = littoral$water.flood() && waterLevel>boat.getBoundingBox().maxY
                ? Status.UNDER_FLOWING_WATER : Status.IN_WATER;
            boat.resetFallDistance();
        }
    }

    @Inject(method="canAddPassenger",at=@At("HEAD"),cancellable=true)
    private void littoral$righting(Entity rider, CallbackInfoReturnable<Boolean> ci) {
        if (littoral$stability.recovering()) ci.setReturnValue(false);
    }

    @Inject(method="getPaddleSound",at=@At("HEAD"),cancellable=true)
    private void littoral$paddle(CallbackInfoReturnable<SoundEvent> ci) {
        if (littoral$water!=null && littoral$water.flood()) ci.setReturnValue(SoundEvents.BOAT_PADDLE_WATER);
    }

    // Vanilla gates this call with isLocalInstanceAuthoritative(). Preserve controlBoat,
    // move(SELF), entity interpolation, paddles, collision and vehicle packets.
    @Inject(method="floatBoat", at=@At("HEAD"), cancellable=true)
    private void littoral$float(CallbackInfo ci) {
        if (littoral$water==null || littoral$water.river()) return;
        var boat = (AbstractBoat)(Object)this;
        var v = boat.getDeltaMovement();
        var step = Hull.step(littoral$water,littoral$prior,boat.getY(),v.y,boat.getYRot(),Config.current().difficulty(),
            boat.isVehicle(),boat.isLeashed());
        if (littoral$water.flood() && littoral$native)
            step = new Hull.Motion(0,step.vertical(),0,step.rudder());
        step=littoral$stability.rightingDrag(step,v.x,v.z);
        if (littoral$water.flood() && Swell.exposedEdge(boat,v.x*.9+step.impulseX(),v.z*.9+step.impulseZ()))
            step = new Hull.Motion(-.4*v.x,step.vertical(),-.4*v.z,0);
        deltaRotation = deltaRotation*.9f + (float)step.rudder();
        boat.setDeltaMovement(v.x*.9+step.impulseX(),step.vertical(),v.z*.9+step.impulseZ());
        littoral$now = Swell.State.of(littoral$water,step);
        ci.cancel();
    }

    @Inject(method="floatBoat", at=@At("RETURN"))
    private void littoral$river(CallbackInfo ci) {
        if (littoral$water==null || !littoral$water.river()) return;
        var boat = (AbstractBoat)(Object)this;
        double helm = boat.isVehicle() && !boat.isLeashed()
            ? -.24*littoral$water.shear()*Hull.difficulty(Config.current().difficulty()) : 0;
        deltaRotation += (float)helm;
        littoral$now = Swell.State.of(littoral$water,new Hull.Motion(0,boat.getDeltaMovement().y,0,helm));
    }
}
