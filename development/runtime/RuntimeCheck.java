package dynamics;

import dynamics.rigid.RigidBody;
import dynamics.rigid.RigidSolver;
import java.io.*;
import java.lang.reflect.Proxy;
import java.nio.file.*;
import java.util.*;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.*;
import net.minecraft.server.Bootstrap;
import net.minecraft.util.RandomSource;
import net.minecraft.util.datafix.DataFixers;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.RotatedPillarBlock;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.Half;
import net.minecraft.world.level.block.state.properties.StairsShape;
import net.minecraft.world.level.storage.SavedDataStorage;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaterniond;
import org.joml.Vector3d;

/** Isolated registry, NBT and kernel checks. Never opens or creates a Level, client, server or a world. */
public final class RuntimeCheck {
    private static int assertions;
    private static void check(boolean b, String reason) {
        assertions++;
        if (!b) throw new AssertionError(reason);
    }

    private static BodyStore copy(BodyStore original) throws IOException {
        var codec = BodyStore.TYPE.codec();
        var encoded = (CompoundTag) codec.encodeStart(NbtOps.INSTANCE, original).getOrThrow();
        var out = new ByteArrayOutputStream();
        NbtIo.writeCompressed(encoded, out);
        var decoded = NbtIo.readCompressed(new ByteArrayInputStream(out.toByteArray()), NbtAccounter.unlimitedHeap());
        var loaded = codec.parse(NbtOps.INSTANCE, decoded).getOrThrow();
        expectSame(original, loaded);
        return loaded;
    }

    private static void expectSame(BodyStore original, BodyStore loaded) {
        check(original.cells.equals(loaded.cells), "cell identity/state/ownership");
        check(List.copyOf(original.pending).equals(List.copyOf(loaded.pending)), "pending identity");
        check(original.bodies.size() == loaded.bodies.size(), "body count");
        for (int i=0; i<loaded.bodies.size(); i++) {
            var a = original.bodies.get(i);
            var b = loaded.bodies.get(i);
            check(a.parts().equals(b.parts()), "ordered parts, sources and masses");
            check(a.position().distance(b.position()) < 1e-8, "center");
            check(a.velocity().distance(b.velocity()) < 1e-10, "linear");
            check(a.angularVelocity().distance(b.angularVelocity()) < 1e-10, "angular");
            check(Math.abs(1 - a.rotation().dot(b.rotation())) < 1e-10, "quaternion");
            check(a.age() == b.age() && a.restTicks() == b.restTicks(), "age and rest");
            check(Objects.equals(original.floatRest.get(a), loaded.floatRest.get(b)), "wet rest counter");
            for (var p : a.parts()) check(a.center(p).distance(b.center(p)) < 1e-8, "oriented cell");
        }
    }

    private enum Fault { NONE, STALE, REJECT, CANCEL_AFTER_WRITE, REPLACED, EXCEPTION, RESTORE_REJECTED }

    private static void transactions(List<BodyStore.Cell> cells) throws Exception {
        var a = cells.getFirst();
        var b = cells.getLast();
        var obstacle = Blocks.CHEST.defaultBlockState();
        for (var fault : Fault.values()) {
            var data = new BodyStore();
            var grid = new HashMap<BlockPos, BlockState>();
            grid.put(a.source(), a.state());
            grid.put(b.source(), fault==Fault.STALE ? obstacle : b.state());
            var level = (LevelAccessor) Proxy.newProxyInstance(RuntimeCheck.class.getClassLoader(),
                new Class<?>[]{ LevelAccessor.class }, (proxy, method, args) -> {
                    var p = (BlockPos) args[0];
                    if (method.getName().equals("getBlockState")) return grid.get(p);
                    if (!method.getName().equals("setBlock")) throw new AssertionError(method);
                    var state = (BlockState)args[1];
                    int flags = (Integer)args[2];
                    check((flags & Block.UPDATE_NEIGHBORS) == 0 && (flags & Block.UPDATE_KNOWN_SHAPE) != 0,
                        "no neighbor writes before commit");
                    if (state.isAir() && p.equals(b.source())) {
                        if (fault == Fault.REJECT || fault == Fault.RESTORE_REJECTED) return false;
                        grid.put(p, fault==Fault.REPLACED ? obstacle : state);
                        if (fault == Fault.EXCEPTION) throw new IllegalStateException("test injected failure");
                        return fault != Fault.CANCEL_AFTER_WRITE;
                    }
                    if (!state.isAir() && fault == Fault.RESTORE_REJECTED) return false;
                    grid.put(p, state);
                    return true;
                });
            boolean ok = false;
            try {
                ok = BlockTransfer.take(level, data, cells, Vec3.ZERO, Vec3.ZERO, false);
            } catch (IllegalStateException ex) {
                check(fault == Fault.EXCEPTION && ex.getMessage().equals("test injected failure"), "unexpected failure");
            }
            if (fault == Fault.NONE) {
                check(ok && grid.values().stream().allMatch(BlockState::isAir), "commit clears exact sources");
                check(data.size()==2 && data.bodies.size()==1 && data.pending.isEmpty(), "one atomic owner");
                continue;
            }
            check(!ok && data.bodies.isEmpty() && data.cells.isEmpty(), "no partial owner "+fault);
            check(grid.get(a.source())==(fault==Fault.RESTORE_REJECTED ? Blocks.AIR.defaultBlockState() : a.state()),
                "restore prior writes "+fault);
            check(grid.get(b.source())==(fault==Fault.REPLACED || fault==Fault.STALE ? obstacle : b.state()),
                "do not overwrite other source "+fault);
            if (fault==Fault.REPLACED || fault==Fault.RESTORE_REJECTED) {
                var displaced = fault==Fault.REPLACED ? b : a;
                check(data.pending.size()==1 && data.pending.getFirst().state()==displaced.state()
                    && data.pending.getFirst().point().equals(Vec3.atCenterOf(displaced.source())), "exact rollback drop");
                copy(data);
            } else check(data.pending.isEmpty(), "no duplicate recovery");
        }
    }

    private static void retry(BlockState state) throws IOException {
        var data = new BodyStore();
        for (int i=0; i<83; i++) data.pending.add(new BodyStore.Drop(state, new Vec3(i,87,0),Vec3.ZERO));
        var collected = new HashSet<Integer>();
        for (int n=0; n<3; n++) {
            var attempts = new HashSet<Integer>();
            int count = data.deliver(d -> {
                int id = (int)d.point().x;
                check(attempts.add(id), "once per pass");
                if (id % 3 == 0) return false;
                check(collected.add(id), "no duplicate delivery");
                return true;
            });
            check(count<=32 && attempts.size()<=32, "per tick item limit");
            check(collected.size()+data.size()==83, "conservation before reload");
        }
        data = copy(data);
        var before = data.pending.getFirst();
        try {
            data.deliver(d -> {throw new IllegalStateException("injected admission");});
            throw new AssertionError("exception not propagated");
        } catch (IllegalStateException ex) {
            check(data.pending.getFirst()==before, "failure retains payload");
        }
        while (!data.pending.isEmpty()) {
            int count = data.deliver(d -> {
                check(collected.add((int)d.point().x), "no second item after retry");
                return true;
            });
            check(count>0 && count<=32, "bounded retry");
        }
        check(collected.size()==83 && data.size()==0, "all items recovered");
    }

    private static void contactDirections() {
        var box = new AABB(-1,-2,-3,1,2,3);
        for (var dir : Direction.values()) {
            Vec3 ray = new Vec3(dir.getStepX(), dir.getStepY(), dir.getStepZ());
            var hit = actorContact(ray.scale(-4),ray.scale(4),0,0,box);
            check(hit!=null && hit.impulse().normalize().dot(ray)>.999999,"inward contact "+dir);
        }
        var side=new AABB(-.3,.1,.6,.3,1.9,1.2);
        Vec3 a=new Vec3(-1,1,0), b=new Vec3(1,1,0);
        double q=Math.PI/4;
        check(actorContact(a,b,q,q,side)!=null,"45-degree corner sweep");
        check(actorContact(a,b,0,0,side)==null,"aligned near miss");
        var at = new Vec3(.2,1,0);
        check(actorContact(at,at,0,q,side)!=null,"spin only");
        check(actorContact(at,at,0,0,side)==null,"stationary body does not push");
        var corner=new AABB(.45,.1,.45,1.05,1.9,1.05);
        Vec3 top=new Vec3(0,3.5,0), bottom=new Vec3(0,-.5,0);
        check(actorContact(top,bottom,q,q,corner)==null,"rotated empty corner not occupied");
        check(actorContact(top,bottom,0,0,corner)!=null,"solid corner hit");
        check(actorContact(a,b,0,0,new AABB(-.3,.1,-.3,.3,1.9,.3))!=null,"direct hit");
        System.out.println("PASS actors axes=6 geometry_cases=7");
    }

    private static ActorContacts.Hit actorContact(Vec3 a,Vec3 b,double yaw0,double yaw1,AABB box) {
        var part=new RigidBody.Part(1,0,0,0,1,.56,.17,.8);
        var body=new RigidBody(List.of(part));
        var initial=b.subtract(a);
        body.restore(BodyStore.vector(b),new Quaterniond().rotationY(yaw1),BodyStore.vector(initial),
                new Vector3d(0,yaw1-yaw0,0),0,0);
        var q = new Quaterniond().rotationY(yaw0);
        var path = ActorContacts.sweep(body,part,new Dynamics.Pose(a.x,a.y,a.z,q.x,q.y,q.z,q.w));
        if (path==null) return null;
        var hit = new ActorContacts().contact(path,box,Vec3.ZERO);
        if (hit!=null) {
            var j = hit.impulse();
            check(j.length()<=.28000001 && j.length()>0,"bounded contact");
            body.impulse(-j.x,-j.y,-j.z,hit.point().x,hit.point().y,hit.point().z);
            check(BodyStore.point(body.velocity()).subtract(initial).add(j).length()<1e-10,"action and reaction");
        }
        return hit;
    }

    private static void partialFlow() {
        var p = new BlockPos(1,2,3);
        for (var block : List.of(Blocks.OAK_PLANKS,Blocks.GOLD_BLOCK)) {
            var part = new BodyStore.Cell(129,p,block.defaultBlockState(),true).part();
            for (double depth : new double[]{.35,1}) {
                try {
                    Dynamics.setCurrent((level,point,v,mass)->{
                        check(point.equals(Vec3.atCenterOf(p)),"Basin receives geometric center");
                        double delta=.2-v.x;
                        return new Vec3(depth*(.14*mass*.2+delta*Math.min(.2*mass,.23*Math.abs(delta))),0,0);
                    });
                    var b = new RigidBody(List.of(part));
                    var at = Vec3.atCenterOf(p);
                    MotionWorld.waterForces(null,b,part,at,Vec3.ZERO,Vec3.ZERO,depth,1);
                    double expected=depth*(.14*part.mass()*.2+.2*.23*.2)/part.mass();
                    check(Math.abs(b.velocity().x()-expected)<1e-10,"water current linear force");
                    check(Math.abs(b.angularVelocity().z()-3*(1-depth)*expected)<1e-10,"partial immersion torque");
                    b.restore(b.position(),b.rotation(),new Vector3d(.2,0,0),new Vector3d(),1,0);
                    MotionWorld.waterForces(null,b,part,at,new Vec3(.2,0,0),Vec3.ZERO,depth,1);
                    check(Math.abs(b.velocity().x()-.2)<1e-12 && b.angularVelocity().length()<1e-12,
                            "no acceleration or torque at water velocity");
                    Dynamics.setCurrent((level,point,v,mass)->{
                        check(Math.abs(v.x-(.2+.025*(1-depth)))<1e-10,"contact point velocity");
                        return Vec3.ZERO;
                    });
                    MotionWorld.waterForces(null,b,part,at,new Vec3(.2,0,0),new Vec3(0,0,.05),depth,1);
                } finally {
                    Dynamics.setCurrent((l,c,v,m)->Vec3.ZERO);
                }
            }
        }
        System.out.println("PASS horizontal current torque and equal-speed invariants");
    }

    private static void stairs() throws IOException {
        var air = Blocks.AIR.defaultBlockState();
        var grid = new HashMap<BlockPos,BlockState>();
        var random = RandomSource.create(8372663);
        var level = (LevelAccessor) Proxy.newProxyInstance(RuntimeCheck.class.getClassLoader(),
            new Class<?>[]{LevelAccessor.class}, (proxy, method, args) -> switch (method.getName()) {
                case "getBlockState" -> grid.getOrDefault((BlockPos)args[0],air);
                case "getRandom" -> random;
                case "setBlock" -> {
                    grid.put((BlockPos)args[0],(BlockState)args[1]);
                    yield true;
                }
                default -> throw new AssertionError(method);
            });
        var p = new BlockPos(6,93,-52);
        int states=0;
        for (var direction:List.of(Direction.NORTH, Direction.EAST, Direction.SOUTH, Direction.WEST))
            for (var half:Half.values()) for (var shape:StairsShape.values()) {
                var state = Blocks.OAK_STAIRS.defaultBlockState().setValue(StairBlock.FACING,direction)
                    .setValue(StairBlock.HALF,half).setValue(StairBlock.SHAPE,shape);
                var stone = Blocks.STONE_STAIRS.defaultBlockState().setValue(StairBlock.FACING,direction)
                    .setValue(StairBlock.HALF,half).setValue(StairBlock.SHAPE,shape);
                var wet = state.setValue(StairBlock.WATERLOGGED,true);
                double volume = state.getCollisionShape(level,p).toAabbs().stream()
                    .mapToDouble(b -> (b.maxX-b.minX)*(b.maxY-b.minY)*(b.maxZ-b.minZ)).sum();
                check(Material.volume(state)==volume,"actual shape mass fraction "+shape);
                check(Material.of(state).mass()==volume && Material.of(stone).mass()==2.5*volume,
                        "wood and masonry stair masses");
                check(Solver.material(state) && !Solver.material(wet),"stair structural whitelist");
                check(Dynamics.movableShape(level,p,state,true) && !Dynamics.movableShape(level,p,state,false),
                        "dry stair, no direct explosive transfer");
                check(!Dynamics.movableShape(level,p,wet,true) && !Dynamics.exposable(wet,true),"submerged state rejected");
                check(BlockTransfer.landingState(level,p,wet,new Quaterniond())==null,"never inject a water source");
                check(!state.isCollisionShapeFullBlock(level,p),"stationary envelope is the actual stair");
                var cell = new BodyStore.Cell(++states,p,state,true);
                var data = new BodyStore();
                grid.put(p,state);
                check(BlockTransfer.take(level,data,List.of(cell),Vec3.ZERO,Vec3.ZERO,false) && grid.get(p).isAir(),
                        "true source handoff");
                var loaded = copy(data);
                check(loaded.cells.get(cell.key()).state()==state,"stair properties persisted");
                var body = loaded.bodies.getFirst();
                check(body.overlaps(p.getX(),p.getY(),p.getZ(),.003),"conservative cube occupancy");
                MotionWorld.waterForces(null,body,body.parts().getFirst(),BodyStore.point(body.position()),
                    Vec3.ZERO,Vec3.ZERO,1,volume);
                check(Math.abs(body.velocity().y()-.046)<1e-9,"volume scales buoyancy and mass together");
                var upright = BlockTransfer.landingState(level,p,state,new Quaterniond());
                check(upright.getValue(StairBlock.FACING)==direction && upright.getValue(StairBlock.HALF)==half
                    && upright.getValue(StairBlock.SHAPE)==StairsShape.STRAIGHT,"upright stair adapts to neighbors");
                var turn = BlockTransfer.landingState(level,p,state,new Quaterniond().rotationY(1.31));
                check(turn.getValue(StairBlock.FACING)==direction.getCounterClockWise()
                    && turn.getValue(StairBlock.HALF)==half,"horizontal yaw follows the body");
                var flip = BlockTransfer.landingState(level,p,state,new Quaterniond().rotationX(Math.PI));
                check(flip.getValue(StairBlock.HALF)!=half && flip.getValue(StairBlock.FACING)==
                        (direction.getAxis()==Direction.Axis.Z?direction.getOpposite():direction),"inverted stair");
                check(BlockTransfer.landingState(level,p,state,new Quaterniond().rotationZ(Math.PI/2))==null,
                        "unrepresentable side-lying stair");
                new BlockTransfer(null,loaded).finish(body,false);
                check(loaded.pending.size()==1 && loaded.deliver(d -> d.state()==state)==1 && loaded.size()==0,
                        "one owned stair, once");
            }
        check(states==40,"all 40 states");
        var north = Blocks.OAK_STAIRS.defaultBlockState().setValue(StairBlock.FACING,Direction.NORTH);
        grid.put(p.north(),north.setValue(StairBlock.FACING,Direction.WEST));
        check(BlockTransfer.landingState(level,p,north,new Quaterniond()).getValue(StairBlock.SHAPE)
            == StairsShape.OUTER_LEFT,"native corner recalculated");
        var upright = Blocks.OAK_LOG.defaultBlockState().setValue(RotatedPillarBlock.AXIS,Direction.Axis.Y);
        var log = BlockTransfer.landingState(level,p,upright,new Quaterniond().rotationZ(1.4));
        check(log.getValue(RotatedPillarBlock.AXIS)==Direction.Axis.X,"nearest principal log axis");
        var quartz = Blocks.QUARTZ_PILLAR.defaultBlockState();
        check(BlockTransfer.landingState(level,p,quartz,new Quaterniond().rotationZ(1.4))==quartz,
                "unrelated properties intact");
        check(!Dynamics.movableShape(level,p,Blocks.OAK_SLAB.defaultBlockState(),true),"slabs excluded");
        check(!Dynamics.movableShape(level,p,Blocks.CHEST.defaultBlockState(),true),"block entities excluded");
        System.out.println("PASS stair states="+states+" waterlogged_rejections="+states+" native_neighbor_corner=true");
    }

    private static void waterBoundaries() {
        var liquid = Blocks.WATER.defaultBlockState();
        var lava = Blocks.LAVA.defaultBlockState();
        var slab = Blocks.OAK_SLAB.defaultBlockState().setValue(BlockStateProperties.WATERLOGGED,true);
        var chest = Blocks.CHEST.defaultBlockState();
        check(Dynamics.exposable(liquid,true) && !Dynamics.exposable(liquid,false),"water-only exception");
        check(!Dynamics.exposable(lava,true) && !Dynamics.exposable(lava,false),"lava protected");
        check(!Dynamics.exposable(slab,true) && !Dynamics.exposable(slab,false),"waterlogged protected");
        check(!Dynamics.exposable(chest,true) && !Dynamics.exposable(chest,false),"inventory protected");
        check(Dynamics.submerged(null,Vec3.ZERO,.25)==.25,"normal field");
        try {
            Dynamics.setInundation((l,p) -> p.x);
            check(Dynamics.submerged(null,new Vec3(.375,0,0),.25)==.625,"additional water volume");
            check(Dynamics.submerged(null,new Vec3(1,0,0),.25)==1,"clamp overlaps");
            check(Dynamics.submerged(null,new Vec3(-1,0,0),.25)==.25,"negative extra discarded");
            check(Dynamics.submerged(null,new Vec3(Double.NaN,0,0),.25)==.25,"NaN discarded");
        } finally {
            Dynamics.setInundation((l,p) -> 0);
        }
    }

    private static void occupied(BlockState wood) {
        var data = new BodyStore();
        var p = new BlockPos(0,1,0);
        for (int i=0;i<120;i++) {
            var q = p.offset(i%6,(i/6)%5,i/30);
            var cell = new BodyStore.Cell(i+1,q,wood,true);
            var b = new RigidBody(List.of(cell.part()));
            var x = q.getX()+.5-(i%2)*.0009;
            b.restore(new Vector3d(x,q.getY()+.5,q.getZ()+.5),new Quaterniond(),new Vector3d(),
                    new Vector3d(),0,0);
            data.cells.put(cell.key(),cell);
            data.bodies.add(b);
        }
        for (var b : data.bodies) {
            var c = data.cells.get(b.parts().getFirst().key());
            check(!BlockTransfer.occupied(data,b,c.source()),"aligned stack tolerance and owner exclusion");
        }
        var owner = data.bodies.getFirst();
        var next = data.bodies.get(1);
        next.restore(new Vector3d(1.5-.0029,1.5,.5),new Quaterniond(),new Vector3d(),new Vector3d(),0,0);
        check(!BlockTransfer.occupied(data,owner,p),"harmless contact");
        next.restore(new Vector3d(1.5-.0031,1.5,.5),new Quaterniond(),new Vector3d(),new Vector3d(),0,12);
        var floor = (RigidSolver.World)(x,y,z,out) -> {
            if (y==0) out.box(x,0,z,x+1,1,z+1,.5,.1);
        };
        new RigidSolver().step(List.of(next),floor);
        check(next.sleeping() && BlockTransfer.occupied(data,owner,p),"sleeping bodies still reserve space");
        next.restore(new Vector3d(1.65,1.5,.5),new Quaterniond().rotationY(Math.PI/4),
            new Vector3d(.2,0,0),new Vector3d(),0,0);
        check(BlockTransfer.occupied(data,owner,p),"turned moving corner");
        check(!BlockTransfer.occupied(new BodyStore(),owner,p),"independent dimensions");
        data.bodies.remove(next);
        check(!BlockTransfer.occupied(data,owner,p),"former owner no longer blocks");
    }

    private static BodyStore reload(BodyStore source) {
        var codec = BodyStore.TYPE.codec();
        var tag = codec.encodeStart(NbtOps.INSTANCE,source).getOrThrow();
        var loaded = codec.parse(NbtOps.INSTANCE,tag).getOrThrow();
        check(source.size()==loaded.size(),"recovery inventory before/after NBT");
        check(loaded.cells.size()+loaded.pending.size()<=BodyStore.HARD_LIMIT,"bounded resident slots");
        return loaded;
    }

    private static void excess(BlockState wood, int groups, int pending) {
        var raw = new BodyStore();
        var expected = new HashSet<Vec3>();
        for (int g=0; g<groups; g++) {
            var parts = new ArrayList<RigidBody.Part>();
            for (int i=0; i<16; i++) {
                long key=1+g*16+i;
                var c = new BodyStore.Cell(key,new BlockPos(i+g*16,63,0),wood,key%17!=0);
                raw.cells.put(c.key(),c);
                parts.add(c.part());
            }
            var b = new RigidBody(parts);
            b.restore(new Vector3d(b.position()).add(.25,2.5,1),new Quaterniond(),
                new Vector3d(.25,.5,.25),new Vector3d(),1,0);
            for (var part:parts) if (raw.cells.get(part.key()).recoverable())
                check(expected.add(BodyStore.point(b.center(part))),"unique current position");
            raw.bodies.add(b);
        }
        for (int i=0; i<pending; i++) {
            var point = new Vec3(-1000-i,55,10);
            raw.pending.add(new BodyStore.Drop(wood,point,Vec3.ZERO));
            check(expected.add(point),"unique pending");
        }
        var d = reload(raw);
        check(d.highestKey()==groups*16 && d.recovering()>0,"deferred keys counted");
        int total = expected.size();
        int before = d.size();
        check(d.deliver(drop -> false)==0,"no admission");
        check(d.size()<=before && d.cells.size()+d.pending.size()<=320,"blocked recovery bounded");
        d = reload(d);
        // Even a fracture of every live group must leave enough motion records for frozen holdings.
        for (var b : List.copyOf(d.bodies)) {
            d.bodies.remove(b);
            for (var part : b.parts()) {
                var single = new RigidBody(List.of(part));
                single.restore(b.center(part),b.rotation(),b.velocity(),b.angularVelocity(),b.age(),b.restTicks());
                d.bodies.add(single);
            }
        }
        d = reload(d);
        int passes=0;
        while (d.size()>0 && passes++<500) {
            var transfer = new BlockTransfer(null,d);
            for (var body:List.copyOf(d.bodies)) transfer.finish(body,false);
            check(d.pending.size()<=320,"disabled backlog is encodable");
            int delivered=d.deliver(drop -> {
                check(expected.remove(drop.point()),"source, spent, or duplicate drop");
                return true;
            });
            check(delivered<=32,"rate-limited overflow delivery");
            if (passes%31==0) d=reload(d);
        }
        check(d.size()==0 && expected.isEmpty(),"every owned block released exactly once");
        System.out.println("PASS recovery units="+raw.size()+" items="+total+" passes="+passes);
    }

    private static void water(BlockState wood) throws Exception {
        check(Math.abs(MotionWorld.immersedFraction(.99977,0,8./9)-8./9)<1e-12,
            "water layer above a dry floor");
        check(MotionWorld.immersedFraction(.8,0,0)==0, "no phantom water");
        check(MotionWorld.immersedFraction(.7,1,1)==1, "full immersion");
        var cell = new BodyStore.Cell(1,new BlockPos(6,62,-60),wood,true);
        var spin = new Vec3(.69,.22,-.11);
        var test = new RigidBody(List.of(cell.part()));
        test.restore(test.position(), new Quaterniond(), new Vector3d(), BodyStore.vector(spin),0,0);
        MotionWorld.waterForces(null, test, test.parts().getFirst(), BodyStore.point(test.position()), Vec3.ZERO, spin, 1, 1);
        check(test.angularVelocity().distance(BodyStore.vector(spin.scale(.86)))<1e-10, "spin damping by cube inertia");
        check(test.velocity().distance(new Vector3d(0,.046,0))<1e-10, "angular drag contributes no linear motion");

        var reset = new BodyStore();
        var probe = new RigidBody(List.of(cell.part()));
        for (int i=0;i<11;i++) check(!reset.floatingAtRest(probe,true), "not before full dwell");
        check(!reset.floatingAtRest(probe,false) && reset.floatRest.isEmpty(), "dewatering resets timer");
        for (int i=0;i<11;i++) check(!reset.floatingAtRest(probe,true), "not before second dwell");
        probe.impulse(.2,0,0,probe.position().x(),probe.position().y(),probe.position().z());
        check(!reset.floatingAtRest(probe,true) && reset.floatRest.isEmpty(), "new impulse interrupts dwell");
        for (int scenario=0;scenario<3;scenario++) {
            var data = new BodyStore();
            double y = scenario==0 ? 62.499777 : scenario==1 ? 59.0 : 63.42;
            var solver = new RigidSolver();
            int floor = scenario==0 ? 61 : 48;
            var world = (RigidSolver.World)(x,by,z,out) -> {
                if (by==floor) out.box(x,by,z,x+1,by+1,z+1,.73,.105);
            };
            var b = new RigidBody(List.of(cell.part()));
            b.restore(new Vector3d(6.38424,y,-59.1765), new Quaterniond().rotationX(.16),
                new Vector3d(0,scenario==2?-.784:0,0), BodyStore.vector(spin),0,0);
            data.bodies.add(b);
            data.cells.put(cell.key(),cell);
            boolean saved=false, returned=false;
            for (int t=1;t<=260;t++) {
                var center = BodyStore.point(b.position());
                double bottom = center.y - .5;
                int lo = (int)Math.floor(bottom);
                double lower = lo<=floor || lo>62 ? 0 : lo==62 ? 8./9 : 1;
                double upper = lo+1<=floor || lo+1>62 ? 0 : lo+1==62 ? 8./9 : 1;
                double depth = MotionWorld.immersedFraction(bottom-lo,lower,upper);
                if (depth>0) MotionWorld.waterForces(null,b,b.parts().getFirst(),center,
                    BodyStore.point(b.velocity()),BodyStore.point(b.angularVelocity()),depth,1);
                solver.step(List.of(b),world);
                if (data.floatingAtRest(b,depth>.08)) {
                    check(saved,"reload before passive recovery");
                    check(b.velocity().length()+b.radius()*b.angularVelocity().length()<.012,"actually quiet");
                    new BlockTransfer(null,data).finish(b,false);
                    check(data.pending.size()==1 && data.cells.isEmpty() && data.floatRest.isEmpty(),"one float item");
                    check(data.deliver(d -> d.state()==wood)==1 && data.size()==0,"return to native handoff");
                    System.out.println("PASS float scenario="+scenario+" tick="+t+" speed="+b.velocity().length()
                            +" omega="+b.angularVelocity().length()+" y="+b.position().y());
                    returned=true;
                    break;
                }
                if (!saved && data.floatRest.getOrDefault(b,0)==7) {
                    data=copy(data);
                    b=data.bodies.getFirst();
                    saved=true;
                }
            }
            check(returned,"passive water did not keep a body until the 600-tick safeguard");
        }
    }

    public static void main(String[] args) throws Exception {
        try {
            run();
        } finally {
            net.minecraft.util.Util.shutdownExecutors();
        }
    }

    private static void run() throws Exception {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        var axis = Blocks.OAK_LOG.defaultBlockState().setValue(RotatedPillarBlock.AXIS, Direction.Axis.X);
        var iron = Blocks.IRON_BLOCK.defaultBlockState();
        var glass = Blocks.GLASS.defaultBlockState();
        var p = new BlockPos(-111, 80, 902);
        check(Solver.material(axis) && Solver.material(iron) && Solver.material(glass), "material");
        check(!Solver.material(Blocks.CHEST.defaultBlockState()) && !Solver.material(Blocks.STONE.defaultBlockState())
            && !Solver.material(Blocks.SAND.defaultBlockState()) && !Solver.material(Blocks.TNT.defaultBlockState()), "protected");
        check(Material.of(axis).mass() == 1 && Material.of(iron).mass() == 7.8, "relative mass");
        check(BlockTransfer.connected(Set.of(p, p.east(), p.east().above())), "face connection");
        check(!BlockTransfer.connected(Set.of(p, p.east().above())), "diagonal");
        check(Budget.scale(1.1, 0) == 0 && Budget.scale(.25, 100_000_000)==0, "admission stops");
        check(Budget.scale(.25, 46_000_000) < Budget.scale(.25, 20_000_000), "adaptive admission");

        var state = new BodyStore();
        copy(state);
        var cells = List.of(new BodyStore.Cell(1171, p, axis, true), new BodyStore.Cell(1172, p.east(), iron, true));
        transactions(cells);
        retry(iron);
        contactDirections();
        waterBoundaries();
        partialFlow();
        stairs();
        occupied(axis);
        excess(axis,30,20);
        excess(axis,320,320);
        water(axis);
        check(BlockTransfer.take(null, state, cells, new Vec3(-.125, .21, .31), new Vec3(.08, -.03, .07), true),
            "resume admission");
        var body = state.bodies.getFirst();
        var solver = new RigidSolver();
        var sky = (RigidSolver.World)(x, y, z, out) -> {};
        for (int i=0; i<9; i++) state.bodies.addAll(solver.step(state.bodies, sky));
        check(body.age() == 9 && body.position().y() != p.getY()+.5, "physical integration");
        var other = List.of(new BodyStore.Cell(1173, p.above(4), glass, false));
        check(BlockTransfer.take(null, state, other, new Vec3(.1, .5, -.17), new Vec3(.13, 0, 0), true), "non recoverable admission");
        state.pending.add(new BodyStore.Drop(iron, new Vec3(1.2, 33, 1.8), new Vec3(.01, .2, .3)));
        var loaded = copy(state);
        check(loaded.size() == 4 && loaded.cells.get(1171L).state() == axis, "axis and pending retained");
        check(!loaded.cells.get(1173L).recoverable(), "no-drop retained");

        var registries = RegistryAccess.fromRegistryOfRegistries(BuiltInRegistries.REGISTRY);
        var folder = Files.createTempDirectory(Path.of("."), "data-roundtrip-");
        try (var storage = new SavedDataStorage(folder, DataFixers.getDataFixer(), registries)) {
            storage.set(BodyStore.TYPE, state);
            storage.saveAndJoin();
            check(!state.isDirty(), "storage dirtiness cleared");
        }
        try (var storage = new SavedDataStorage(folder, DataFixers.getDataFixer(), registries)) {
            var restored = storage.get(BodyStore.TYPE);
            check(restored != null, "native SavedDataStorage re-open");
            expectSame(state, restored);
            var resume = new RigidSolver();
            for (int i=0; i<5; i++) {
                state.bodies.addAll(solver.step(state.bodies, sky));
                restored.bodies.addAll(resume.step(restored.bodies, sky));
                expectSame(state, restored);
            }
            var release = new BlockTransfer(null, restored);
            for (var b : List.copyOf(restored.bodies)) release.finish(b, false);
            check(restored.pending.size()==3 && restored.cells.isEmpty() && restored.bodies.isEmpty(), "exact owned count");
            check(restored.pending.stream().noneMatch(d -> d.state()==glass), "non-recoverable created no loot");
            check(restored.isDirty(), "ownership changed");
            storage.saveAndJoin();
            copy(restored);
        }
        try (var storage = new SavedDataStorage(folder, DataFixers.getDataFixer(), registries)) {
            var queue = storage.get(BodyStore.TYPE);
            check(queue != null && queue.pending.size()==3 && queue.bodies.isEmpty(), "pending drops survive close");
        }

        var asleep = new BodyStore();
        var single = new BodyStore.Cell(42, p, axis, true);
        var sleeper = new RigidBody(List.of(single.part()));
        sleeper.restore(sleeper.position(), new Quaterniond(), new Vector3d(), new Vector3d(), 120, 12);
        asleep.bodies.add(sleeper);
        asleep.cells.put(single.key(), single);
        var reloaded = copy(asleep).bodies.getFirst();
        check(!reloaded.sleeping() && !reloaded.grounded(), "support not assumed from save");
        solver.step(List.of(reloaded), sky);
        check(!reloaded.sleeping() && reloaded.velocity().y() < -.0399, "removed floor revalidated");

        var fractured = new BodyStore();
        BlockTransfer.take(null, fractured, cells, Vec3.ZERO, Vec3.ZERO, true);
        var beam = fractured.bodies.getFirst();
        var contact = beam.center(beam.parts().getFirst());
        beam.impulse(0, 2.5, 0, contact.x, contact.y, contact.z);
        check(beam.angularVelocity().length() > .05, "off-center torque");
        fractured.bodies.addAll(solver.step(fractured.bodies, sky));
        check(fractured.bodies.size()==2 && fractured.cells.size()==2, "two shards preserve cargo");
        fractured = copy(fractured);
        var handoff = new BlockTransfer(null, fractured);
        for (var b : List.copyOf(fractured.bodies)) handoff.finish(b, false);
        check(fractured.bodies.isEmpty() && fractured.cells.isEmpty() && fractured.pending.size()==2,
              "fracture handoff");

        var maximum = new BodyStore();
        for (int i=0; i<BodyStore.HARD_LIMIT; i++) {
            var cargo = new BodyStore.Cell(1000 + i, p.offset(i, 0, 0), axis, i%2 == 0);
            check(BlockTransfer.take(null, maximum, List.of(cargo), Vec3.ZERO, Vec3.ZERO, true), "max population");
        }
        check(copy(maximum).size() == BodyStore.HARD_LIMIT, "maximum save");
        System.out.println("PASS RuntimeCheck assertions="+assertions+" native_storage_roundtrips=2 max_cells="+BodyStore.HARD_LIMIT);
    }
}
