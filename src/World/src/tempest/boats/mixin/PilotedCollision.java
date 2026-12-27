package tempest.boats.mixin;

import java.util.List;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.vehicle.boat.AbstractBoat;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import tempest.boats.BoatContacts;

@Mixin(Entity.class)
abstract class PilotedCollision {
    // Supply a missing collider to vanilla's existing displacement solve, after the oars
    // and buoyancy have run. Keep move(), axis clipping, collision response and packets.
    @ModifyArg(method="collide",at=@At(value="INVOKE",
            target="Lnet/minecraft/world/entity/Entity;collideBoundingBox(Lnet/minecraft/world/entity/Entity;Lnet/minecraft/world/phys/Vec3;Lnet/minecraft/world/phys/AABB;Lnet/minecraft/world/level/Level;Ljava/util/List;)Lnet/minecraft/world/phys/Vec3;"),index=4)
    private List<VoxelShape> littoral$contacts(Entity entity, Vec3 move, AABB box, Level level, List<VoxelShape> local) {
        return entity instanceof AbstractBoat boat && level.isClientSide()
                ? BoatContacts.include(boat,move,box,local) : local;
    }
}
