package tempest.disaster;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.FallingBlock;
import net.minecraft.world.level.block.state.BlockState;
import tempest.disaster.DamageBudget.Kind;
import tempest.disaster.HydraulicStress.Material;

/** A small allowlist. Natural rock, ore, machinery and containers are never candidates. */
final class FloodMaterials {
    static final Direction[] SIDES = {Direction.NORTH, Direction.EAST, Direction.SOUTH, Direction.WEST};
    private static final Direction[] FACES = Direction.values();

    static Material soil(BlockState s) {
        if (s.is(Blocks.SAND) || s.is(Blocks.RED_SAND) || s.is(Blocks.GRAVEL)) return Material.LOOSE;
        if (s.is(Blocks.MUD) || s.is(Blocks.CLAY)) return Material.MUD;
        if (s.is(Blocks.DIRT) || s.is(Blocks.COARSE_DIRT) || s.is(Blocks.DIRT_PATH)) return Material.EARTH;
        if (s.is(Blocks.GRASS_BLOCK) || s.is(Blocks.ROOTED_DIRT) || s.is(Blocks.PODZOL)) return Material.ROOTED;
        if (s.is(Blocks.SANDSTONE) || s.is(Blocks.RED_SANDSTONE)) return Material.SANDSTONE;
        return null;
    }

    static boolean open(BlockState state) {
        return state.isAir() || state.is(Blocks.WATER) || state.is(Blocks.SHORT_GRASS)
                || state.is(Blocks.FERN) || state.is(Blocks.SNOW);
    }

    static boolean masonry(BlockState s) {
        return s.is(Blocks.COBBLESTONE) || s.is(Blocks.MOSSY_COBBLESTONE) || s.is(Blocks.STONE_BRICKS)
                || s.is(Blocks.MOSSY_STONE_BRICKS) || s.is(Blocks.BRICKS) || s.is(Blocks.MUD_BRICKS);
    }

    private static boolean lumber(BlockState s) {
        return s.is(BlockTags.PLANKS) || s.is(Blocks.STRIPPED_OAK_LOG) || s.is(Blocks.STRIPPED_SPRUCE_LOG);
    }

    /** Unstripped tree trunks need an adjacent beam, deck or pier cap. */
    static boolean timber(ServerLevel level, BlockPos p, BlockState state) {
        if (lumber(state)) return true;
        if (!state.is(BlockTags.LOGS)) return false;
        for (var side : FACES) {
            var q = p.relative(side);
            if (lumber(level.getBlockState(q))) return true;
        }
        var above = level.getBlockState(p.above());
        return above.is(BlockTags.LOGS) && lumber(level.getBlockState(p.above(2)));
    }

    static boolean built(ServerLevel level, BlockPos p, BlockState s) {
        return masonry(s) || timber(level, p, s);
    }

    private static boolean paving(BlockState s) {
        return s.is(Blocks.ANDESITE) || s.is(Blocks.POLISHED_ANDESITE) || masonry(s);
    }

    /** Recognise a road in the local grade, including the port's mixed andesite paving. */
    static Material road(ServerLevel level, BlockPos p, BlockState s) {
        if (s.is(Blocks.DIRT_PATH)) return Material.PATH;
        boolean dirt = s.is(Blocks.COARSE_DIRT) || s.is(Blocks.GRAVEL);
        if (!dirt && !paving(s)) return null;
        int connected = 0;
        boolean laid = masonry(s) || s.is(Blocks.POLISHED_ANDESITE);
        for (var side : SIDES) {
            var near = level.getBlockState(p.relative(side));
            if (near.is(Blocks.DIRT_PATH) || near.is(Blocks.COARSE_DIRT) || near.is(Blocks.GRAVEL)
                    || paving(near)) ++connected;
            if (near.is(Blocks.DIRT_PATH) || near.is(Blocks.COARSE_DIRT)
                    || near.is(Blocks.POLISHED_ANDESITE) || masonry(near)) laid = true;
        }
        if (connected < 2) return null;
        if (dirt) return laid ? Material.PATH : null;
        var subgrade = level.getBlockState(p.below());
        if (soil(subgrade) == null && !masonry(subgrade)) return null;
        return laid || subgrade.is(Blocks.SANDSTONE) ? Material.PAVING : null;
    }

    // A beach or dock normally touches water. Do not reject the entire coast because
    // of that. Refuse lava, a gravity stack, nearby sensitive blocks or a cave below.
    static boolean safe(ServerLevel level, BlockPos p, Kind kind) {
        // Cut sediment from the exposed top down. Never punch a void below
        // sand/gravel, or a buried cross-section through a bank of static soil.
        var cap = level.getBlockState(p.above());
        if (cap.getBlock() instanceof FallingBlock || kind == Kind.BANK && !open(cap)) return false;
        var bottom = p.below();
        var base = level.getBlockState(bottom);
        if (kind == Kind.CROP) {
            // Farmland is 15/16 high. Its upper face does not count as a full support.
            if (!base.is(Blocks.FARMLAND)) return false;
        } else if ((!kind.structural() || kind == Kind.FOOTING)
                && !base.isFaceSturdy(level, bottom, Direction.UP)) return false;
        for (var face : FACES) {
            var s = level.getBlockState(p.relative(face));
            if (s.hasBlockEntity() || s.isSignalSource() || s.is(BlockTags.RAILS)
                    || s.is(BlockTags.BEDS) || s.is(Blocks.TNT) || s.is(Blocks.NETHER_PORTAL)
                    || s.is(Blocks.REDSTONE_WIRE) || s.is(BlockTags.DOORS)
                    || !s.getFluidState().isEmpty() && !s.getFluidState().is(FluidTags.WATER)) return false;
        }
        return true;
    }

    private FloodMaterials() {}
}
