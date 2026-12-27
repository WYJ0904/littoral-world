package harbour;

import java.lang.ref.WeakReference;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.SplittableRandom;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.tags.BiomeTags;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.NoiseBiomeResolver;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.NoiseColumn;
import net.minecraft.world.level.levelgen.RandomState;

import harbour.Settlements.Found;
import harbour.Site.Kind;

/** Probe only generator columns. No access to neighboring chunks or mutable world state. */
final class Survey {
    // Vanilla tries the members of a structure set in weighted order. Reuse a single
    // terrain decision across those retries, without retaining worlds on worker threads.
    private record Last(WeakReference<RandomState> state, ChunkPos chunk, Optional<Found> found) {}
    private static final ThreadLocal<Last> LAST = new ThreadLocal<>();

    static Optional<Found> choose(ChunkGenerator generator, RandomState state, NoiseBiomeResolver biomes,
                                  LevelHeightAccessor bounds, long seed, ChunkPos chunk) {
        Last previous = LAST.get();
        if (previous != null && state == previous.state.get() && previous.chunk.equals(chunk)) {
            return previous.found;
        }
        var survey = new Survey(generator, state, biomes, bounds);
        var result = Optional.ofNullable(survey.search(seed, chunk));
        LAST.set(new Last(new WeakReference<>(state), chunk, result));
        return result;
    }

    private final ChunkGenerator generator;
    private final RandomState state;
    private final NoiseBiomeResolver biomes;
    private final LevelHeightAccessor bounds;
    private final int sea;
    private final Map<Long, NoiseColumn> samples = new HashMap<>();

    private Survey(ChunkGenerator generator, RandomState state, NoiseBiomeResolver biomes, LevelHeightAccessor bounds) {
        this.generator = generator;
        this.state = state;
        this.biomes = biomes;
        this.bounds = bounds;
        sea = generator.getSeaLevel();
    }

    private NoiseColumn at(int x, int z) {
        return samples.computeIfAbsent(ChunkPos.pack(x, z), key -> generator.getBaseColumn(x, z, bounds, state));
    }

    private int height(int x, int z) {
        return at(x, z).findTopSolidBlockY();
    }

    private Holder<Biome> biome(int x, int y, int z) {
        return biomes.getNoiseBiome(x >> 2, y >> 2, z >> 2);
    }

    private Found search(long seed, ChunkPos chunk) {
        int x = chunk.getMiddleBlockX(), z = chunk.getMiddleBlockZ();
        int y = height(x, z);
        if (y < sea-16 || y > sea+64 || bounds.isOutsideBuildHeight(y+40)) return null;
        var b = biome(x, Math.max(y, sea), z);
        if (!b.is(BiomeTags.IS_OVERWORLD) || b.is(BiomeTags.IS_CAVE)) return null;
        var random = new SplittableRandom(seed ^ chunk.x()*341873128712L ^ chunk.z()*132897987541L);
        long planSeed = random.nextLong();
        int first = random.nextInt(4);
        if (y <= sea+7) {
            for (int i = 0; i < 4; i++) {
                Rotation facing = Rotation.values()[(first+i)&3];
                Found port = coast(x, z, y, facing, planSeed);
                if (port != null) return port;
            }
        }
        if (y < sea || b.is(BiomeTags.IS_OCEAN) || b.is(BiomeTags.IS_RIVER)) return null;
        boolean cold = !b.value().warmEnoughToRain(new BlockPos(x, y, z), sea);
        boolean high = y >= sea+17 || (y >= sea+6 && (b.is(BiomeTags.IS_MOUNTAIN) || b.is(BiomeTags.IS_HILL)));
        boolean arid = b.value().getBaseTemperature() >= 1.7f || b.is(BiomeTags.IS_BADLANDS);
        int roll = random.nextInt(100);
        Rotation facing = Rotation.values()[first];
        if ((roll < 50 || roll < 80 && y >= sea+6) && !arid && !b.is(BiomeTags.IS_JUNGLE)) {
            int north = height(x,z-20), south = height(x,z+20), west = height(x-20,z), east = height(x+20,z);
            Rotation downhill = Math.abs(east-west) > Math.abs(north-south)
                ? (east > west ? Rotation.CLOCKWISE_90 : Rotation.COUNTERCLOCKWISE_90)
                : (north >= south ? Rotation.NONE : Rotation.CLOCKWISE_180);
            int sum = north+south+west+east+2*y;
            // Give existing flat sites and abandoned villages first refusal.
            if (roll < 10 || roll < 50 && !high) {
                Rotation orientation = high ? downhill : facing;
                int ground = fit(x, z, Math.max(sea, Math.round(sum/6f)), orientation, 0);
                if (ground >= sea) {
                    Kind kind = roll < 10 ? Kind.DESERTED : Kind.PLAIN;
                    return new Found(kind, new BlockPos(x, ground, z), orientation, planSeed, cold);
                }
            }
            int relief = Math.max(Math.max(north,south), Math.max(west,east))
                - Math.min(Math.min(north,south), Math.min(west,east));
            if (roll >= 10 && (high || y >= sea+6 && relief >= 3)) {
                int ground = fit(x, z, Math.round((sum-3)/6f), downhill, 3);
                if (ground >= sea && (high || nearRidge(x, y, z))) {
                    return new Found(Kind.MOUNTAIN, new BlockPos(x, ground, z), downhill, planSeed, cold);
                }
            }
        }
        // Smaller remnants can occupy ridgelines and dry country unsuitable for farms.
        if (roll >= 88) return null;
        for (int dx : new int[]{-7, 7}) for (int dz : new int[]{-7, 7}) {
            int h = height(x+dx, z+dz);
            if (h < sea-1 || Math.abs(h-y) > 4) return null;
        }
        Kind kind = arid || random.nextBoolean() ? Kind.RUIN : Kind.COTTAGE;
        return new Found(kind, new BlockPos(x, y, z), facing, planSeed, cold);
    }

    private boolean nearRidge(int x, int y, int z) {
        for (int d : new int[]{72, -72, 128, -128}) {
            if (at(x+d,z).isSolid(y+24) || at(x,z+d).isSolid(y+24)) return true;
        }
        return false;
    }

    private int fit(int x, int z, int y, Rotation facing, int terrace) {
        // Intersect permissible floor heights. Only terraced plans may shift their datum.
        int low = terrace == 0 ? y : sea;
        int high = terrace == 0 ? y : sea+64;
        int tolerance = terrace == 0 ? 5 : 6;
        for (int dz : new int[]{-21, 0, 18}) for (int dx : new int[]{-24, 0, 24}) {
            var p = new BlockPos(dx, 0, dz).rotate(facing);
            int h = height(x+p.getX(), z+p.getZ());
            if (h < sea-1) return sea-1;
            int adjusted = h - (dz < 0 ? terrace : 0);
            low = Math.max(low, adjusted-tolerance);
            high = Math.min(high, adjusted+tolerance);
            if (low > high) return sea-1;
        }
        return Math.clamp(y, low, high);
    }

    private boolean water(int x, int z) {
        NoiseColumn column = at(x,z);
        return column.findTopSolidBlockY() <= sea-3 && column.getBlock(sea-1).is(Blocks.WATER);
    }

    private Found coast(int x, int z, int y, Rotation facing, long seed) {
        BlockPos axis = new BlockPos(0,0,1).rotate(facing);
        int dx = axis.getX(), dz = axis.getZ();
        if (!water(x+dx*28,z+dz*28)) return null;
        int inland = height(x-dx*24,z-dz*24);
        if (inland < sea-1 || inland > sea+8) return null;
        // Shift the quay inside the starting chunk's reference radius, toward the tidal edge.
        for (int slide : y < sea ? new int[]{-16,-8,0} : new int[]{0,8,16,-8,-16}) {
            int cx = x+dx*slide, cz = z+dz*slide;
            int ground = height(cx,cz);
            if (ground < sea-1 || ground > sea+4 || !water(cx+dx*18, cz+dz*18)) continue;
            if (!water(cx+dx*26, cz+dz*26)) continue;
            int bays = 0;
            boolean flat = true;
            for (int side : new int[]{-20, 20}) {
                int sx = cx+dz*side, sz = cz-dx*side;
                int hill = height(sx-dx*18, sz-dz*18);
                int edge = height(sx, sz);
                if (hill < sea-2 || hill > sea+7 || edge < sea-6 || edge > sea+5) flat = false;
                if (water(sx+dx*18,sz+dz*18)) bays++;
            }
            if (!flat || bays == 0) continue;
            var b = biome(cx,sea,cz);
            var center = new BlockPos(cx,sea,cz);
            if (b.is(BiomeTags.IS_OVERWORLD) && !b.is(BiomeTags.IS_CAVE) && !b.is(BiomeTags.IS_DEEP_OCEAN)
                    && b.value().warmEnoughToRain(center, sea)) {
                return new Found(Kind.PORT, center, facing, seed, b.value().getBaseTemperature() < 0.4f);
            }
        }
        return null;
    }
}
