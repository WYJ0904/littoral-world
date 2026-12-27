package survey.hydrocheck;

import java.io.*;
import java.util.*;
import net.minecraft.core.*;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.*;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.world.entity.*;
import net.minecraft.world.entity.item.*;
import net.minecraft.world.entity.vehicle.boat.AbstractBoat;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.*;
import tempest.*;

/** Ordinary living entities, plus a bounded sample of debris. No motion is written here. */
public final class Wildlife {
    private static final Map<UUID, String> stocked = new HashMap<>();
    private static final int[] DISTANCE = {5, 11, 18, 26, 32, 38};
    private final Map<Integer, Subject> subjects = new LinkedHashMap<>();
    private final ServerLevel level;
    private final Writer traces, roster;
    private final int x, base, z;
    private final AABB bounds;
    private boolean usedStock;
    private int debris, wetSubjects, wetTicks, eyeTicks, drownHits, fallingAir, stockWet;
    private double highestLift;

    private static final class Subject {
        final int id;
        final String type;
        final UUID uuid;
        final Vec3 initial;
        final boolean test;
        long first = -1, last = -1, lastSeen = -1;
        int samples, wet, eyes, underwater, streak, longest, airLow, hits, lastAir;
        boolean alive, wasDry;
        double contactY = Double.NaN, lift, lift20, lift100, drift, speed, deepest, lastHealth;
        Subject(Entity e) {
            id = e.getId();
            uuid = e.getUUID();
            type = BuiltInRegistries.ENTITY_TYPE.getKey(e.getType()).getPath();
            initial = e.position();
            test = stocked.containsKey(uuid);
            lastHealth = e instanceof LivingEntity l ? l.getHealth() : Double.NaN;
            airLow = lastAir = e.getAirSupply();
        }
    }
    public Wildlife(ServerLevel level, int x, int base, int z, Writer traces, Writer roster) throws IOException {
        this.level = level;
        this.traces = traces;
        this.roster = roster;
        this.x = x;
        this.base = base;
        this.z = z;
        bounds = new AABB(x-52, base-13, z-52, x+53, base+24, z+53);
        roster.write("tick,id,uuid,species,origin,x,y,z,maxAir,freeAI\n");
        traces.write("tick,age,id,species,test,x,y,z,eyeY,dx,dy,dz,onGround,jumping,swimming,passenger," +
                "bed,depth,surface,flowX,flowZ,floodFeet,floodEyes,floodBox,realFeet,realEyes,realBox," +
                "inWater,eyeWater,fluidHeight,air,health,lastDamage,alive,feetGroundGap,entityTick,entityTicking," +
                "cellSurface,cellDepth\n");
        discover("present");
    }
    private void register(Entity e, String origin) throws IOException {
        if (subjects.containsKey(e.getId())) return;
        if (e instanceof ItemEntity || e instanceof FallingBlockEntity) {
            if (debris >= 32) return;
            debris++;
        }
        var q = new Subject(e);
        subjects.put(q.id, q);
        roster.write(level.getGameTime() + "," + q.id + "," + q.uuid + "," + q.type + "," +
                stocked.getOrDefault(q.uuid, origin) + "," + e.getX() + "," + e.getY() + "," + e.getZ() +
                "," + e.getMaxAirSupply() + "," + (e instanceof Mob m && !m.isNoAi()) + "\n");
    }
    private void discover(String origin) throws IOException {
        for (var e : level.getEntities((Entity)null, bounds, a -> a instanceof LivingEntity || a instanceof ItemEntity ||
                a instanceof FallingBlockEntity || a instanceof AbstractBoat)) register(e, origin);
    }
    public String inventory() {
        var count = new TreeMap<String,Integer>();
        for (var q : subjects.values()) count.merge((q.test ? "stock-" : "") + q.type, 1, Integer::sum);
        return "subjects=" + count;
    }

    // Search loaded dry surface cells in deterministic order. Spawn once through the vanilla command path.
    private BlockPos find(int ring, int side) {
        int radius = DISTANCE[ring];
        for (int step = 0; step < 32; step++) {
            int delta = step % 2 == 0 ? step / 2 : -(step + 1) / 2;
            double angle = (delta + ring * 8) * Math.TAU / 32.;
            for (int shift : new int[]{0, 1, -1, 2, -2}) {
                int px = x + (int)Math.round((radius+shift)*Math.cos(angle) - side*1.5*Math.sin(angle));
                int pz = z + (int)Math.round((radius+shift)*Math.sin(angle) + side*1.5*Math.cos(angle));
                var chunk = level.getChunkSource().getChunkNow(px >> 4, pz >> 4);
                if (chunk == null) continue;
                int y = chunk.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, px, pz) + 1;
                if (Math.abs(y-base) > 3) continue;
                var pos = new BlockPos(px, y, pz);
                if (!level.isPositionEntityTicking(pos) || !level.getWorldBorder().isWithinBounds(pos)) continue;
                var state = chunk.getBlockState(pos.below());
                if (!(state.is(Blocks.GRASS_BLOCK) || state.is(Blocks.DIRT) || state.is(Blocks.SAND) ||
                        state.is(Blocks.COARSE_DIRT) || state.is(Blocks.GRAVEL) || state.is(Blocks.SANDSTONE) ||
                        state.is(Blocks.ANDESITE) || state.is(Blocks.POLISHED_ANDESITE) || state.is(Blocks.STONE_BRICKS) ||
                        state.is(Blocks.STONE) || state.is(BlockTags.PLANKS))) continue;
                if (!chunk.getBlockState(pos).isAir() || !chunk.getBlockState(pos.above()).isAir()) continue;
                if (!level.getEntities(null, new AABB(pos).inflate(.8, .45, .8)).isEmpty()) continue;
                return pos;
            }
        }
        return null;
    }
    public String stock(int count) throws IOException {
        if (usedStock || Tempest.serverStorm() != null || count < 1 || count > DISTANCE.length)
            throw new IllegalArgumentException("stock 1..6 once per capture before weather starts");
        usedStock = true;
        var result = new StringBuilder("STOCK");
        for (int ring = 0; ring < count; ring++) for (int side : new int[]{-1,1}) {
            var where = find(ring, side);
            EntityType<? extends Mob> type = side == -1 ? EntityTypes.SHEEP : EntityTypes.COW;
            var mob = where == null ? null : type.spawn(level, where, EntitySpawnReason.COMMAND);
            if (mob == null) {
                result.append(" unplaced=").append(type).append("@").append(DISTANCE[ring]);
                continue;
            }
            String origin = "stock-r" + DISTANCE[ring];
            stocked.put(mob.getUUID(), origin);
            register(mob, origin);
            result.append(' ').append(subjects.get(mob.getId()).type).append('#').append(mob.getId())
                    .append('@').append(where.toShortString());
        }
        return result + " " + inventory();
    }

    private boolean physicalWater(int x, double y, int z) {
        var c = level.getChunkSource().getChunkNow(x >> 4, z >> 4);
        if (c == null) return false;
        int cell = (int)Math.floor(y);
        var state = c.getFluidState(x, cell, z);
        if (!state.is(FluidTags.WATER)) return false;
        var above = c.getFluidState(x, cell+1, z);
        return above.is(FluidTags.WATER) || y < cell + state.getOwnHeight();
    }
    private boolean physicalBox(AABB box) {
        for (int x = (int)Math.floor(box.minX); x < box.maxX; x++)
            for (int z = (int)Math.floor(box.minZ); z < box.maxZ; z++)
                for (double y = box.minY; y < box.maxY; y = Math.floor(y) + 1)
                    if (physicalWater(x, y, z)) return true;
        return false;
    }
    private static boolean floodBox(Basin.Frame frame, AABB box) {
        if (frame == null) return false;
        for (int x = (int)Math.floor(box.minX); x < box.maxX; x++)
            for (int z = (int)Math.floor(box.minZ); z < box.maxZ; z++)
                if (frame.wet(x,z) && box.minY < frame.surface(x,z) && box.maxY > frame.bed(x,z)) return true;
        return false;
    }
    public void observe(int age, Basin.Frame f) throws IOException {
        long tick = level.getGameTime();
        discover("entered");
        for (var q : subjects.values()) {
            var e = level.getEntity(q.id);
            if (e == null || !e.getUUID().equals(q.uuid)) continue;
            int x = e.getBlockX(), z = e.getBlockZ();
            var c = level.getChunkSource().getChunkNow(x >> 4, z >> 4);
            if (c == null) continue;
            double y = e.getY(), eye = e.getEyeY();
            boolean wet = f != null && f.wet(x,z);
            float bottom = f != null ? f.bed(x,z) : Float.NaN;
            // Query the same sub-cell location used by the live contact and rendering code.
            // Preserve the independent cell-centre readings alongside it for older captures.
            var column = wet ? Basin.column(level, e.getX(), e.getZ()) : null;
            double depth = column == null ? 0 : column.depth();
            double top = column == null ? Double.NaN : column.surface();
            float vx = wet ? f.flowX(x,z) : 0, vz = wet ? f.flowZ(x,z) : 0;
            boolean feet = y >= bottom && y < top, eyes = eye >= bottom && eye < top;
            boolean box = floodBox(f, e.getBoundingBox());
            boolean real = physicalBox(e.getBoundingBox());
            var v = e.getDeltaMovement();
            var body = e instanceof LivingEntity l ? l : null;
            double hp = body == null ? Double.NaN : body.getHealth();
            var damage = body == null ? null : body.getLastDamageSource();
            int air = e.getAirSupply();
            boolean actualEye = e.isEyeInFluid(FluidTags.WATER);
            double gap = y - (c.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z) + 1);
            traces.write(tick + "," + age + "," + q.id + "," + q.type + "," + q.test + "," +
                    e.getX() + "," + y + "," + e.getZ() + "," + eye + "," + v.x + "," + v.y + "," + v.z +
                    "," + e.onGround() + "," + (body != null && body.isJumping()) + "," + e.isSwimming() +
                    "," + e.isPassenger() + "," + bottom + "," + depth + "," + top + "," + vx + "," + vz +
                    "," + feet + "," + eyes + "," + box + "," + physicalWater(x, y, z) + "," +
                    physicalWater(x, eye, z) + "," + real + "," + e.isInWater() + "," + actualEye + "," +
                    e.getFluidHeight(FluidTags.WATER) + "," + air + "," + hp + "," +
                    (damage == null ? "-" : damage.getMsgId()) + "," + e.isAlive() + "," + gap + "," +
                    e.tickCount + "," + level.isPositionEntityTicking(e.blockPosition()) + "," +
                    (wet ? f.surface(x,z) : Float.NaN) + "," + (wet ? f.depth(x,z) : 0) + "\n");
            if (feet) {
                if (q.first < 0) {
                    wetSubjects++;
                    if (q.test) stockWet++;
                    q.first = tick;
                    q.contactY = y;
                    q.wasDry = q.lastSeen == tick - 1;
                }
                q.last = tick;
                q.wet++;
                wetTicks++;
                double lift = y - q.contactY;
                q.lift = Math.max(q.lift, lift);
                highestLift = Math.max(highestLift, lift);
                if (tick - q.first < 20) q.lift20 = Math.max(q.lift20, lift);
                if (tick - q.first < 100) q.lift100 = Math.max(q.lift100, lift);
                q.speed = Math.max(q.speed, Math.hypot(vx,vz));
                q.deepest = Math.max(q.deepest, top - y);
            }
            if (eyes) {
                q.eyes++;
                eyeTicks++;
                if (air < q.lastAir) fallingAir++;
            }
            if (actualEye) q.underwater++;
            if (q.lastSeen + 1 != tick || !eyes) q.streak = 0;
            if (eyes) q.longest = Math.max(q.longest, ++q.streak);
            if (hp < q.lastHealth && damage != null && damage.is(DamageTypes.DROWN)) {
                q.hits++;
                drownHits++;
            }
            q.samples++;
            q.alive = e.isAlive();
            q.lastSeen = tick;
            q.drift = Math.max(q.drift, Math.hypot(e.getX() - q.initial.x, e.getZ() - q.initial.z));
            q.airLow = Math.min(q.airLow, air);
            q.lastAir = air;
            q.lastHealth = hp;
        }
    }
    public String summary() {
        return "tracked=" + subjects.size() + " wetSubjects=" + wetSubjects + " stockWet=" + stockWet +
                " wetFeetTicks=" + wetTicks + " wetEyeTicks=" + eyeTicks + " airDrops=" + fallingAir +
                " drownHits=" + drownHits + " peakWetLift=" + highestLift;
    }
    public void finish(Writer out) throws IOException {
        out.write("id,species,test,samples,firstWet,lastWet,priorDryFeet,wetTicks,floodEyeTicks,eyeWaterTicks," +
                "maxWetEyeStreak,minAir,drownHits,maxImmersion,maxFieldSpeed,wetLift20,wetLift100,wetLift," +
                "maxHorizontalTravel,lastSeen,lastAlive,lastHealth,status\n");
        for (var q : subjects.values()) {
            String status = q.lastSeen < 0 ? "unsampled" : !q.alive ? "dead" :
                    q.lastSeen + 1 < level.getGameTime() ? "missing" : "observed";
            out.write(q.id + "," + q.type + "," + q.test + "," + q.samples + "," + q.first + "," + q.last +
                    "," + q.wasDry + "," + q.wet + "," + q.eyes + "," + q.underwater + "," + q.longest +
                    "," + q.airLow + "," + q.hits + "," + q.deepest + "," + q.speed + "," + q.lift20 +
                    "," + q.lift100 + "," + q.lift + "," + q.drift + "," + q.lastSeen + "," + q.alive +
                    "," + q.lastHealth + "," + status + "\n");
        }
    }
}
