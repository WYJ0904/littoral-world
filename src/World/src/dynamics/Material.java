package dynamics;

import java.util.IdentityHashMap;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.RotatedPillarBlock;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.state.BlockState;

/** Relative mass per cubic block, Coulomb friction, restitution, joint rupture speed. */
record Material(double mass, double friction, double restitution, double cohesion) {
    private static final IdentityHashMap<BlockState, Material> cache = new IdentityHashMap<>();
    private static final Material STONE = new Material(2.5, .73, .105, 1.2);
    private static final Material WOOD = new Material(1, .56, .17, .8);
    private static final Material GLASS = new Material(.95, .40, .07, .25);

    static Material of(BlockState state) {
        return cache.computeIfAbsent(state, s -> {
            Material base = bulk(s.getBlock());
            double fraction = volume(s);
            return fraction == 1 ? base : new Material(base.mass * fraction,
                    base.friction, base.restitution, base.cohesion);
        });
    }

    /** A stair has a half-height slab and one, two or three additional eighths. */
    static double volume(BlockState s) {
        if (!(s.getBlock() instanceof StairBlock)) return 1;
        return switch (s.getValue(StairBlock.SHAPE)) {
            case OUTER_LEFT, OUTER_RIGHT -> .625;
            case STRAIGHT -> .75;
            case INNER_LEFT, INNER_RIGHT -> .875;
        };
    }

    static boolean woodenPillar(BlockState s) {
        return s.getBlock() instanceof RotatedPillarBlock && of(s) == WOOD;
    }

    private static Material bulk(Block b) {
        var key = BuiltInRegistries.BLOCK.getKey(b);
        String id = key.getPath();
        if (b instanceof StairBlock && id.endsWith("_stairs")) {
            String base = id.substring(0, id.length() - "_stairs".length());
            if (base.equals("bamboo_mosaic") || BuiltInRegistries.BLOCK.containsKey(key.withPath(base + "_planks")))
                return WOOD;
            if (base.endsWith("_wool")) return new Material(.45, .8, .12, .4);
        }
        if (id.endsWith("_planks") || id.endsWith("_log") || id.endsWith("_wood")
                || id.endsWith("_stem") || id.endsWith("_hyphae")) return WOOD;
        if (id.endsWith("glass") || id.endsWith("glass_pane") || id.equals("sea_lantern")
                || id.endsWith("froglight")) return GLASS;
        if (id.contains("copper")) return new Material(8.9, .48, .14, 2.3);
        return switch (id) {
            case "iron_block" -> new Material(7.8, .49, .21, 2.5);
            case "gold_block" -> new Material(19.3, .46, .09, 1.8);
            case "ice", "packed_ice", "blue_ice", "frosted_ice", "packed_ice_brick_stairs" ->
                new Material(.92, .035, .09, .32);
            case "slime_block" -> new Material(1.2, .9, .92, .4);
            case "honey_block" -> new Material(1.4, 1.4, .005, .35);
            case "sand", "red_sand", "gravel", "dirt", "grass_block", "mud" ->
                new Material(1.65, .86, .025, .34);
            default -> STONE;
        };
    }
}
