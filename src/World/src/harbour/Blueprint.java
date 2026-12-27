package harbour;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.state.BlockState;

import harbour.Settlements.Found;
import harbour.Site.Kind;
import harbour.architecture.Architecture;

/** Built once for the structure start. Each parcel belongs to exactly one chunk. */
final class Blueprint implements Site {
    static final int RADIUS = 46;
    private static final int SIDE = 2*RADIUS+1;
    record Grade(BlockPos surface, int distance, boolean water) {}

    static final class Parcel {
        final List<Grade> grades = new ArrayList<>();
        final Map<BlockPos, BlockState> supports = new LinkedHashMap<>();
        final Map<BlockPos, BlockState> blocks = new LinkedHashMap<>();
        final List<BlockPos> chests = new ArrayList<>();
        final List<BlockPos> spawns = new ArrayList<>();
    }

    private final Found site;
    private final Map<Long, Parcel> parcels = new HashMap<>();
    private final byte[] distance = new byte[SIDE*SIDE];

    Blueprint(Found site) {
        this.site = site;
        java.util.Arrays.fill(distance, (byte) 7);
        Architecture.build(this, site.kind(), site.seed(), site.cold());
        for (int z = -RADIUS; z <= RADIUS; z++) for (int x = -RADIUS; x <= RADIUS; x++) {
            int d = distance[index(x,z)];
            if (d > 6) continue;
            boolean water = site.kind() == Kind.PORT && z >= 8;
            int y = site.kind() == Kind.MOUNTAIN ? Math.clamp(-7-z, 0, 3) : water ? -1 : 0;
            BlockPos pos = pos(x,y,z);
            parcel(pos).grades.add(new Grade(pos, d, water));
        }
    }

    Parcel chunk(ChunkPos chunk) { return parcels.get(chunk.pack()); }

    private Parcel parcel(BlockPos pos) {
        return parcels.computeIfAbsent(ChunkPos.pack(pos), k -> new Parcel());
    }

    private static int index(int x, int z) { return (z+RADIUS)*SIDE+x+RADIUS; }

    private BlockPos pos(int x, int y, int z) {
        return site.center().offset(new BlockPos(x,y,z).rotate(site.rotation()));
    }

    @Override public void set(int x, int y, int z, BlockState state) {
        BlockPos pos = pos(x,y,z);
        parcel(pos).blocks.put(pos, state.rotate(site.rotation()));
        if (distance[index(x,z)] == 0) return;
        for (int dz = -6; dz <= 6; dz++) for (int dx = -6; dx <= 6; dx++) {
            int i = index(x+dx,z+dz);
            int d = Math.max(Math.abs(dx),Math.abs(dz));
            if (d < distance[i]) distance[i] = (byte)d;
        }
    }

    @Override public void resident(int x, int y, int z) {
        BlockPos p = pos(x,y,z);
        parcel(p).spawns.add(p);
    }

    @Override public void loot(int x, int y, int z) {
        BlockPos p = pos(x,y,z);
        parcel(p).chests.add(p);
    }

    @Override public void base(int x, int y, int z, BlockState state) {
        BlockPos p = pos(x,y,z);
        parcel(p).supports.put(p, state.rotate(site.rotation()));
    }
}
