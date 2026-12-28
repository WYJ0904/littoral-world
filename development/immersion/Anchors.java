package tempest.immersion;

import java.io.IOException;
import java.io.InputStream;
import java.util.Arrays;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;

/** Read actual game bytecode. Does not start Fabric, transform classes or initialize the game. */
public class Anchors {
    private static int checks;
    static ClassNode read(String name) throws IOException {
        var result=new ClassNode();
        String path=name.startsWith("/") ? name : "/net/minecraft/world/entity/"+name;
        try(InputStream in=Anchors.class.getResourceAsStream(path+".class")) {
            if(in==null) throw new IOException(name);
            new ClassReader(in).accept(result,ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
        }
        return result;
    }
    static void expect(boolean pass,String why) {
        checks++;
        if(!pass) throw new AssertionError(why);
    }
    static void field(ClassNode c, String name, String descriptor) {
        expect(c.fields.stream().anyMatch(f->f.name.equals(name) && f.desc.equals(descriptor)),c.name+"."+name);
    }
    static MethodNode method(ClassNode c,String name,String descriptor) {
        var found=c.methods.stream().filter(m->m.name.equals(name) && m.desc.equals(descriptor)).toList();
        expect(found.size()==1,c.name+"."+name);
        return found.getFirst();
    }
    static void calls(MethodNode m,String owner,String name,String descriptor) {
        long hits=Arrays.stream(m.instructions.toArray()).filter(i->i instanceof MethodInsnNode mi &&
            mi.owner.equals(owner) && mi.name.equals(name) && mi.desc.equals(descriptor)).count();
        expect(hits==1,m.name+" -> "+owner+"."+name+" ("+hits+")");
    }
    static int invocation(MethodNode m,String owner,String name) {
        for (int i=0;i<m.instructions.size();i++) {
            if(m.instructions.get(i) instanceof MethodInsnNode mi && mi.owner.equals(owner) && mi.name.equals(name))
                return i;
        }
        throw new AssertionError("missing "+owner+"."+name);
    }
    public static void main(String[] args) throws Exception {
        var entity=read("Entity");
        var fluid=read("EntityFluidInteraction");
        var tracker=read("EntityFluidInteraction$Tracker");
        var player=read("player/Player");
        var living=read("LivingEntity");
        var boat=read("vehicle/boat/AbstractBoat");
        String level="net/minecraft/world/level/Level", pos="Lnet/minecraft/core/BlockPos;";
        String water="Lnet/minecraft/world/level/material/FluidState;";
        String vec="Lnet/minecraft/world/phys/Vec3;", tag="Lnet/minecraft/tags/TagKey;";
        String e="L"+entity.name+";",fluidRef="L"+fluid.name+";";
        field(entity,"fluidInteraction",fluidRef);
        field(fluid,"fluidTrackers","Ljava/util/List;");
        field(tracker,"fluidType","Lnet/minecraft/core/Holder;");
        field(tracker,"height","D");
        field(tracker,"pos",pos);
        field(tracker,"eyesInside","Z");
        method(fluid,"update","("+e+"Z)Z");
        method(fluid,"visitedFluidDuringMovement","(Lnet/minecraft/world/level/material/Fluid;)V");
        method(entity,"updateFallDistanceAndCheckFallDamage","(DZLnet/minecraft/world/level/block/state/BlockState;"+pos+")V");
        calls(method(entity,"collide","("+vec+")"+vec),entity.name,"collideBoundingBox",
            "("+e+vec+"Lnet/minecraft/world/phys/AABB;L"+level+";Ljava/util/List;)"+vec);
        var client=read("/net/minecraft/client/Minecraft");
        var cl=read("/net/minecraft/client/multiplayer/ClientLevel");
        var clientStep=method(client,"tick","()V");
        expect(invocation(clientStep,cl.name,"tickEntities")<invocation(clientStep,cl.name,"tick"),
                "client clock order changed");
        calls(method(cl,"tick","(Ljava/util/function/BooleanSupplier;)V"),cl.name,"tickTime","()V");
        calls(method(entity,"updateSwimming","()V"),level,"getFluidState","("+pos+")"+water);
        calls(method(player,"travel","("+vec+")V"),level,"getFluidState","("+pos+")"+water);
        calls(method(entity,"doWaterSplashEffect","()V"),"net/minecraft/world/level/material/FluidState",
              "getHeight","(Lnet/minecraft/world/level/BlockGetter;"+pos+")F");
        var breathe=method(living,"baseTick","()V");
        calls(breathe,living.name,"isEyeInFluid","("+tag+")Z");
        calls(breathe,living.name,"decreaseAirSupply","(I)I");
        calls(breathe,living.name,"shouldTakeDrowningDamage","()Z");
        field(boat,"waterLevel","D");
        field(boat,"deltaRotation","F");
        field(boat,"status","L"+boat.name+"$Status;");
        method(boat,"canAddPassenger","("+e+")Z");
        method(boat,"getPaddleSound","()Lnet/minecraft/sounds/SoundEvent;");
        method(boat,"floatBoat","()V");
        var tick=method(boat,"tick","()V");
        calls(tick,boat.name,"floatBoat","()V");
        calls(tick,boat.name,"move","(Lnet/minecraft/world/entity/MoverType;"+vec+")V");
        expect(Arrays.stream(tick.instructions.toArray()).anyMatch(i->i instanceof FieldInsnNode f &&
            f.getOpcode()==Opcodes.PUTFIELD && f.owner.equals(boat.name) && f.name.equals("status")),"boat status write");
        System.out.println("OK "+checks+" bytecode anchors");
    }
}
