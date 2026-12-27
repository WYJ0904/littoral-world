package dynamics;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import dynamics.rigid.RigidBody;
import dynamics.rigid.RigidBody.Part;
import java.util.*;
import java.util.function.Predicate;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.Identifier;
import net.minecraft.util.datafix.DataFixTypes;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaterniond;
import org.joml.Vector3d;
import org.joml.Vector3dc;

/** Owned by the dimension's SavedDataStorage. No entity, renderer or live chunk references here. */
final class BodyStore extends SavedData {
    static final int MAX_PARTS = 16;
    static final int HARD_LIMIT = 320;

    record Cell(long key, BlockPos source, BlockState state, boolean recoverable) {
        static final Codec<Cell> CODEC = RecordCodecBuilder.create(i -> i.group(
            Codec.LONG.fieldOf("key").forGetter(Cell::key),
            BlockPos.CODEC.fieldOf("source").forGetter(Cell::source),
            BlockState.CODEC.fieldOf("state").forGetter(Cell::state),
            Codec.BOOL.fieldOf("recoverable").forGetter(Cell::recoverable)
        ).apply(i, Cell::new));

        Part part() {
            var m = Material.of(state);
            return new Part(key, source.getX(), source.getY(), source.getZ(), m.mass(),
                m.friction(), m.restitution(), m.cohesion());
        }
    }

    /** No body still owns a pending drop. Delivery is retried until native entity admission succeeds. */
    record Drop(BlockState state, Vec3 point, Vec3 velocity) {
        static final Codec<Drop> CODEC = RecordCodecBuilder.create(i -> i.group(
            BlockState.CODEC.fieldOf("state").forGetter(Drop::state),
            Vec3.CODEC.fieldOf("point").forGetter(Drop::point),
            Vec3.CODEC.fieldOf("velocity").forGetter(Drop::velocity)
        ).apply(i, Drop::new));
    }

    private record Motion(List<Cell> cells, Vec3 position, List<Double> rotation,
                          Vec3 velocity, Vec3 spin, int age, int rest, int floatRest) {
        static final Codec<Motion> CODEC = RecordCodecBuilder.create(i -> i.group(
            Cell.CODEC.listOf(1, MAX_PARTS).fieldOf("cells").forGetter(Motion::cells),
            Vec3.CODEC.fieldOf("position").forGetter(Motion::position),
            Codec.DOUBLE.listOf(4, 4).fieldOf("rotation").forGetter(Motion::rotation),
            Vec3.CODEC.fieldOf("velocity").forGetter(Motion::velocity),
            Vec3.CODEC.fieldOf("spin").forGetter(Motion::spin),
            Codec.INT.fieldOf("age").forGetter(Motion::age),
            Codec.INT.fieldOf("rest").forGetter(Motion::rest),
            Codec.intRange(0, RigidBody.SLEEP_TICKS).optionalFieldOf("float_rest", 0).forGetter(Motion::floatRest)
        ).apply(i, Motion::new));

        RigidBody restore() {
            var b = new RigidBody(cells.stream().map(Cell::part).toList());
            var q = new Quaterniond(rotation.get(0), rotation.get(1), rotation.get(2), rotation.get(3));
            b.restore(vector(position), q, vector(velocity), vector(spin), age, rest);
            return b;
        }
    }

    private static final Codec<BodyStore> CODEC = RecordCodecBuilder.create(i -> i.group(
        Motion.CODEC.listOf(0, HARD_LIMIT).fieldOf("bodies").forGetter(BodyStore::motions),
        Drop.CODEC.listOf(0, HARD_LIMIT).fieldOf("pending").forGetter(s -> List.copyOf(s.pending))
    ).apply(i, BodyStore::new));

    // This MC version unconditionally invokes the data fixer. Use its unstructured storage type.
    static final SavedDataType<BodyStore> TYPE = new SavedDataType<>(
        Identifier.fromNamespaceAndPath("littoral_world", "rigid_bodies"),
        BodyStore::new, CODEC, DataFixTypes.SAVED_DATA_COMMAND_STORAGE);

    final List<RigidBody> bodies = new ArrayList<>();
    final Map<Long, Cell> cells = new HashMap<>();
    final Deque<Drop> pending = new ArrayDeque<>();
    final Map<RigidBody, Integer> floatRest = new IdentityHashMap<>();
    // Old files bounded the two record lists independently, not the total number of constituent
    // blocks. Keep excess groups in their original representation until there is delivery space.
    private final Deque<Motion> recovery = new ArrayDeque<>();
    private int recoveryCells;

    BodyStore() {}

    private BodyStore(List<Motion> motions, List<Drop> pending) {
        this.pending.addAll(pending);
        var keys = new HashSet<Long>();
        for (var motion : motions) {
            for (var c : motion.cells) {
                if (!keys.add(c.key)) throw new IllegalArgumentException("Duplicate body cell");
            }
            // Leave one saved motion slot per deferred group, even if every live bond fractures.
            // Also reserve enough item slots for immediate deactivation of every live block.
            int otherRecords = motions.size() - bodies.size() - 1;
            if (cells.size() + motion.cells.size() + Math.max(otherRecords, pending.size()) > HARD_LIMIT) {
                recovery.addLast(motion);
                recoveryCells += motion.cells.size();
                continue;
            }
            for (var c : motion.cells) cells.put(c.key, c);
            var body = motion.restore();
            bodies.add(body);
            if (motion.floatRest > 0) floatRest.put(body, motion.floatRest);
        }
    }

    int size() { return cells.size() + pending.size() + recoveryCells; }
    int recovering() { return recoveryCells; }

    long highestKey() {
        long highest = 0;
        for (long key : cells.keySet()) highest = Math.max(highest, key);
        for (var motion : recovery) for (var c : motion.cells) highest = Math.max(highest, c.key);
        return highest;
    }

    /** Count consecutive low-speed wet steps only. A dry or accelerated body must qualify again. */
    boolean floatingAtRest(RigidBody body, boolean wet) {
        if (!wet || body.velocity().length() + body.radius() * body.angularVelocity().length() >= .012) {
            floatRest.remove(body);
            return false;
        }
        return floatRest.merge(body, 1, Integer::sum) >= RigidBody.SLEEP_TICKS;
    }

    int deliver(Predicate<Drop> accept) {
        int room = Math.min(32, HARD_LIMIT - cells.size() - pending.size());
        while (!recovery.isEmpty() && recovery.getFirst().cells.size() <= room) {
            var motion = recovery.getFirst();
            var body = motion.restore();
            for (int i = 0; i < body.parts().size(); i++) {
                var cell = motion.cells.get(i);
                if (!cell.recoverable) continue;
                var center = point(body.center(body.parts().get(i)));
                pending.addLast(new Drop(cell.state, center, MotionWorld.velocity(body, center).scale(.35)));
            }
            recovery.removeFirst();
            recoveryCells -= motion.cells.size();
            room -= motion.cells.size();
            setDirty();
        }
        int delivered = 0;
        // Rotate failures, including unloaded locations. Never retry the same item twice in a tick.
        for (int i = Math.min(32, pending.size()); i > 0; i--) {
            var drop = pending.getFirst();
            if (accept.test(drop)) {
                pending.removeFirst();
                delivered++;
                setDirty();
            } else pending.addLast(pending.removeFirst());
        }
        return delivered;
    }

    private List<Motion> motions() {
        var records = new ArrayList<Motion>(bodies.size() + recovery.size());
        for (var b : bodies) {
            var q = b.rotation();
            records.add(new Motion(b.parts().stream().map(p -> cells.get(p.key())).toList(),
                point(b.position()), List.of(q.x(), q.y(), q.z(), q.w()),
                point(b.velocity()), point(b.angularVelocity()), b.age(), b.restTicks(), floatRest.getOrDefault(b, 0)));
        }
        records.addAll(recovery);
        return records;
    }

    static Vector3d vector(Vec3 v) { return new Vector3d(v.x, v.y, v.z); }
    static Vec3 point(Vector3dc v) { return new Vec3(v.x(), v.y(), v.z()); }
}
