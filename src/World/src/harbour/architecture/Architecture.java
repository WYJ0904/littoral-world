package harbour.architecture;

import harbour.Site;
import harbour.Site.Kind;
import java.util.Random;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BedPart;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;

import static harbour.Site.Kind.*;
import static java.lang.Math.abs;
import static net.minecraft.core.Direction.NORTH;
import static net.minecraft.core.Direction.SOUTH;
import static net.minecraft.core.Direction.EAST;
import static net.minecraft.core.Direction.WEST;
import static net.minecraft.world.level.block.Blocks.*;
import static net.minecraft.world.level.block.state.properties.BlockStateProperties.*;

/** Seeded, local-space plans. All random draws must be independent of chunk clipping. */
public final class Architecture {
    private static final int[] SIDES = {-1, 1};
    private final Site out;
    private final Kind kind;
    private final Random rng;
    private final boolean cold, port, mountain, abandoned;
    private final Block frame, boards, masonry, accent, roof, ridge;

    private Architecture(Site out, Kind kind, long seed, boolean cold) {
        this.out = out;
        this.kind = kind;
        this.cold = cold;
        rng = new Random(seed);
        port = kind == PORT;
        mountain = kind == MOUNTAIN;
        abandoned = kind == DESERTED || kind == COTTAGE || kind == RUIN;
        boolean spruce = mountain || cold || port || rng.nextBoolean();
        frame = spruce ? STRIPPED_SPRUCE_LOG : STRIPPED_OAK_LOG;
        boards = spruce ? SPRUCE_PLANKS : OAK_PLANKS;
        masonry = port || mountain ? STONE_BRICKS : COBBLESTONE;
        accent = port ? DYED_TERRACOTTA.cyan() : mountain ? DYED_TERRACOTTA.red() : DYED_TERRACOTTA.yellow();
        roof = port || mountain ? DEEPSLATE_TILE_STAIRS : spruce ? SPRUCE_STAIRS : DARK_OAK_STAIRS;
        ridge = port || mountain ? DEEPSLATE_TILES : spruce ? SPRUCE_PLANKS : DARK_OAK_PLANKS;
    }

    public static void build(Site out, Kind kind, long seed, boolean cold) {
        var plan = new Architecture(out, kind, seed, cold);
        switch (kind) {
            case RUIN -> plan.ruin();
            case COTTAGE -> plan.house(0, 0, 3, 3, 6, null, true, 0);
            default -> plan.village();
        }
    }

    private void put(int x, int y, int z, Block b) {
        out.set(x, y, z, b.defaultBlockState());
    }

    private static BlockState facing(Block b, Direction d) {
        return b.defaultBlockState().setValue(HORIZONTAL_FACING, d);
    }

    private void pillar(int x, int bottom, int z, int top, Block b) {
        for (int y = bottom; y <= top; y++) put(x, y, z, b);
    }

    private void road(int x0, int z0, int x1, int z1) {
        for (int x = x0; x <= x1; x++) for (int z = z0; z <= z1; z++) {
            if (mountain && z >= -9 && z <= -7) {
                out.set(x, -7-z, z, facing(STONE_BRICK_STAIRS, NORTH));
                continue;
            }
            int y = mountain && z <= -10 ? 3 : 0;
            int roll = rng.nextInt(10);
            Block surface = port ? (roll < 7 ? ANDESITE : roll == 7 ? POLISHED_ANDESITE : STONE_BRICKS)
                    : mountain ? (roll < 7 ? COBBLESTONE : ANDESITE)
                    : (roll < 6 ? COARSE_DIRT : roll < 9 ? GRAVEL : COBBLESTONE);
            if (!abandoned || roll > 2) put(x, y, z, surface);
        }
    }

    private void village() {
        int hand = rng.nextBoolean() ? 1 : -1;
        int upper = mountain ? 3 : 0;
        road(-20, -12, 20, -10);
        road(-26, 3, 26, 5);
        road(-1, -10, 1, port ? 7 : 10);
        for (int s : SIDES) road(19*s-1, -10, 19*s+1, 3);

        // Five front doors share two parallel streets. Rear eaves leave the stairs clear.
        for (int i = -1; i <= 1; i++) {
            int x = i * hand * 12 + rng.nextInt(3)-1;
            int door = -14-rng.nextInt(2);
            road(x-1, door+1, x+1, -13);
            Block job = i == 0 ? CARTOGRAPHY_TABLE : i < 0 ? LOOM : mountain ? STONECUTTER : FLETCHING_TABLE;
            house(x, upper, door, i == 0 ? 4 : 3, 6+rng.nextInt(3), job, i == 0, i == 0 ? 2 : abandoned ? 0 : 1);
        }
        for (int s : SIDES) {
            int x = (12+rng.nextInt(2))*s;
            road(x-1, 2, x+1, 2);
            boolean store = s == hand;
            house(x, 0, 1, store ? 4 : 3, 6, store ? SMOKER : port ? BARREL : FLETCHING_TABLE,
                    store && port, abandoned ? 0 : 1);
        }
        farm(-hand * 25, -2);
        if (port) {
            watch(hand * 25, 0, true);
            waterfront(hand);
        } else if (!abandoned) {
            if (mountain) watch(hand * 25, 0, false);
            else mill(hand * 25);
            road(-8, 8, 8, 9);
            farm(6 * hand, 14);
            orchard(-hand * 7, 14);
        } else {
            orchard(hand * 24, -2);
        }
        if (!abandoned) {
            square(hand);
            for (int s : SIDES) {
                lamp(s*17, upper, -13);
                lamp(s*18, 0, 6);
                lamp(s*6, 0, 2);
                lamp(s*6, upper, -13);
            }
        }
    }

    private void door(int x, int y, int z) {
        // Facing into the room places the closed door flush with the street facade.
        var lower = facing(SPRUCE_DOOR, NORTH).setValue(DOUBLE_BLOCK_HALF, DoubleBlockHalf.LOWER);
        out.set(x, y+1, z, lower);
        out.set(x, y+2, z, lower.setValue(DOUBLE_BLOCK_HALF, DoubleBlockHalf.UPPER));
    }

    private void bed(int x, int y, int headZ, Block color) {
        var bed = facing(color, NORTH);
        out.set(x, y, headZ+1, bed.setValue(BED_PART, BedPart.FOOT));
        out.set(x, y, headZ, bed.setValue(BED_PART, BedPart.HEAD));
    }

    private void chest(int x, int y, int z) {
        out.set(x, y, z, facing(CHEST, SOUTH));
        out.loot(x, y, z);
    }

    private void house(int x, int y, int front, int w, int depth, Block job, boolean cache, int tenants) {
        int rear = front-depth, h = w == 4 ? 5 : 4;
        int damagedSide = rng.nextBoolean() ? -1 : 1;
        Block plaster = port ? (rng.nextBoolean() ? CALCITE : DYED_TERRACOTTA.white())
                : mountain ? (rng.nextBoolean() ? ANDESITE : boards)
                : (rng.nextBoolean() ? BIRCH_PLANKS : DYED_TERRACOTTA.white());
        Block stair = port && job == BARREL ? ACACIA_STAIRS : roof;
        Block spine = stair == ACACIA_STAIRS ? ACACIA_PLANKS : ridge;
        for (int u = -w; u <= w; u++) for (int z = rear; z <= front; z++) {
            boolean side = abs(u) == w, end = z == rear || z == front;
            put(x+u, y, z, side || end ? masonry : abandoned && rng.nextInt(5)==0 ? MOSS_BLOCK : boards);
            if (!side && !end) continue;
            boolean post = side && (end || z == rear+depth/2);
            boolean window = side ? z == rear+2 || z == front-2 : abs(u)==w-1;
            int top = end ? h+w-abs(u) : h;
            if (abandoned && damagedSide*u > 0) top -= rng.nextInt(4);
            for (int j = 1; j <= top; j++) {
                if (z == front && u == 0 && j <= 2) continue;
                Block material = post || j == h || (u == 0 && j > h) ? frame
                        : j == 1 ? masonry : window && (j == 2 || j == 3) ? GLASS
                        : j > h && j == h+1 ? accent : plaster;
                if (abandoned && material == GLASS) {
                    if (rng.nextInt(4) != 0) continue;
                    material = COBWEB;
                }
                put(x+u, y+j, z, material);
            }
        }

        // A single broken slope collapses into the room rather than scattering floating debris.
        for (int z = rear-1; z <= front+1; z++) {
            for (int u = -w-1; u <= w+1; u++) {
                if (abandoned && damagedSide*u > 0) continue;
                int level = y+h+w+1-abs(u);
                if (u == 0) put(x, level, z, spine);
                else out.set(x+u, level, z, facing(stair, u < 0 ? EAST : WEST));
                if (abs(u) <= w && z > rear && z < front)
                    put(x+u, level-1, z, boards);
            }
        }

        if (abandoned) {
            for (int z = rear+1; z < front-1; z++) {
                put(x+damagedSide*(w-1), y+1, z, rng.nextBoolean() ? MOSSY_COBBLESTONE : SPRUCE_SLAB);
                if (rng.nextBoolean()) put(x+damagedSide*(w-2), y+1, z, MOSS_CARPET);
            }
            put(x, y+3, front, COBWEB);
            if (cache) chest(x-damagedSide*(w-1), y+1, rear+1);
        } else {
            door(x, y, front);
            for (int s : SIDES) {
                bed(x+s*(w-1), y+1, rear+1, port ? BED.cyan() : cold ? BED.red() : BED.white());
                pillar(x+s*2, y+1, front+1, y+2, SPRUCE_FENCE);
            }
            // Distinct shop fronts remain legible from the street without signs or item frames.
            for (int u = -2; u <= 2; u++) {
                if (job == LOOM || job == BARREL)
                    put(x+u, y+3, front+1, u%2 == 0 ? WOOL.white() : job == LOOM ? WOOL.red() : WOOL.cyan());
                else out.set(x+u, y+3, front+1, facing(stair, NORTH));
            }
            put(x, y+3, front, accent);
            for (int u = -w+1; u < w; u++)
                out.set(x+u, y+h, rear+depth/2, frame.defaultBlockState().setValue(AXIS, Direction.Axis.X));
            out.set(x, y+h-1, rear+depth/2, LANTERN.defaultBlockState().setValue(HANGING, true));
            put(x+2, y+1, front-1, job);
            if (cache) chest(x-2, y+1, front-1);
            else put(x-2, y+1, front-1, CRAFTING_TABLE);
            if (job == SMOKER) {
                for (int u = -1; u <= 1; u++) {
                    put(x+u, y+h+1, front, boards);
                    put(x+u, y+h+2, front, boards);
                    put(x+u, y+h, front+1, SPRUCE_SLAB);
                }
                out.set(x, y+h+3, front+1, frame.defaultBlockState().setValue(AXIS, Direction.Axis.Z));
                out.set(x, y+h+2, front+1, LANTERN.defaultBlockState().setValue(HANGING, true));
                pillar(x+2, y+2, front-1, y+h+w, BRICKS);
                put(x+2, y+h+w+1, front-1, BRICK_SLAB);
                put(x-3, y+1, rear+3, HAY_BLOCK);
                put(x-3, y+1, rear+4, HAY_BLOCK);
            }
            if (job == CARTOGRAPHY_TABLE) {
                for (int u = -2; u <= 2; u++)
                    put(x+u, y+h+1, front, abs(u)==2 ? frame : STAINED_GLASS.lightBlue());
                put(x, y+h+2, front, STAINED_GLASS.lightBlue());
                for (int s : SIDES) put(x+s*3, y+1, front+1, CHISELED_STONE_BRICKS);
                for (int i = -1; i <= 1; i++) put(x+i, y+1, rear+1, BOOKSHELF);
            }
        }
        for (int i = 0; i < tenants; i++) out.resident(x-i, y+1, front-2);
    }

    private void lamp(int x, int y, int z) {
        put(x, y, z, masonry);
        pillar(x, y+1, z, y+2, SPRUCE_FENCE);
        put(x, y+3, z, LANTERN);
    }

    private void square(int hand) {
        int x = hand * 4;
        road(x-2, -4, x+2, 2);
        road(-4, -2, 4, 0);
        for (int s : SIDES) pillar(x+s*2, 1, -2, 3, frame);
        for (int i = -2; i <= 2; i++) put(x+i, 4, -2, boards);
        put(x, 0, -2, STONE_BRICKS);
        put(x, 1, -2, BELL);
        out.set(x, 3, -2, LANTERN.defaultBlockState().setValue(HANGING, true));
        for (int i = -2; i <= 2; i++) for (int z = -3; z <= -1; z++)
            put(x+i, 5, z, i%2 == 0 ? WOOL.white() : port ? WOOL.cyan() : WOOL.red());
    }

    private void farm(int x, int z) {
        for (int i = -4; i <= 4; i++) for (int j = -4; j <= 4; j++) {
            if (abs(i)==4 || abs(j)==4) {
                put(x+i, 0, z+j, frame);
            } else if (i == 0 && j == 0) {
                // Covered irrigation stays liquid and leaves no open pit.
                out.set(x, 0, z, SPRUCE_SLAB.defaultBlockState().setValue(WATERLOGGED, true));
            } else if (!abandoned || rng.nextBoolean()) {
                out.set(x+i, 0, z+j, FARMLAND.defaultBlockState().setValue(MOISTURE, 7));
                Block crop = abandoned ? POTATOES : i < 0 ? CARROTS : WHEAT;
                out.set(x+i, 1, z+j, crop.defaultBlockState().setValue(AGE_7, 2+rng.nextInt(6)));
            } else put(x+i, 0, z+j, COARSE_DIRT);
        }
        if (!abandoned) {
            put(x, 1, z > 0 ? z-4 : z+4, COMPOSTER);
            for (int s : SIDES) lamp(x+s*4, 0, z-4);
        }
    }

    private void orchard(int x, int z) {
        for (int s : SIDES) for (int t : SIDES) {
            int a = x+3*s, b = z+3*t, h = 4+rng.nextInt(3);
            put(a, 0, b, ROOTED_DIRT);
            pillar(a, 1, b, h, OAK_LOG);
            for (int i = -2; i <= 2; i++) for (int j = -2; j <= 2; j++)
                for (int k = -2; k <= 1; k++) {
                    if ((i==0 && j==0 && k<=0) || i*i+j*j+(k+1)*(k+1) > 6) continue;
                    out.set(a+i, h+k, b+j, (cold ? SPRUCE_LEAVES : OAK_LEAVES)
                            .defaultBlockState().setValue(PERSISTENT, true));
                }
        }
    }


    private void watch(int x, int z, boolean light) {
        int height = light ? 16+rng.nextInt(3) : 10;
        int back = z-4;
        for (int i = -4; i <= 4; i++) for (int j = -4; j <= 4; j++) {
            int r = Math.max(abs(i), abs(j)), sum = abs(i)+abs(j);
            int a = x+i, b = z+j-1;
            if (r <= 3 && sum <= 5) {
                put(a, 0, b, masonry);
                if (r == 3 || sum == 5) {
                    for (int y = 1; y < height; y++) {
                        if (i == 0 && j == 3 && y <= 2) continue;
                        boolean slit = (i==0 && j==3 || j==0 && abs(i)==3) && (y%6 == 4 || y%6 == 5);
                        Block wall = y <= 2 || y==height-1 ? DEEPSLATE_BRICKS
                                : !light ? sum==5 ? frame : masonry
                                : y%8 < 3 ? DYED_TERRACOTTA.red() : CALCITE;
                        put(a, y, b, slit ? STAINED_GLASS.lightBlue() : wall);
                    }
                }
            }
            if (sum > 6) continue;
            if (!(i == 0 && j == -2)) put(a, height, b, DEEPSLATE_TILES);
            if (r == 4 || sum == 6) put(a, height+1, b, STONE_BRICK_SLAB);
            if (r <= 2 && sum < 4) {
                if (r == 2 || sum == 3) {
                    if (i != 0 || j != -2)
                        pillar(a, height+1, b, height+3, sum==3 ? frame : GLASS);
                }
                put(a, height+4, b, DYED_TERRACOTTA.cyan());
            }
            if (r == 3 && sum <= 4) put(a, height+4, b, DEEPSLATE_TILE_SLAB);
            if (r < 2) put(a, height+5, b, DEEPSLATE_TILES);
        }
        door(x, 0, z+2);
        for (int y = 1; y <= height; y++) out.set(x, y, back+1, facing(LADDER, SOUTH));
        put(x, 1, z-1, TORCH);
        put(x, height+1, z-1, masonry);
        for (int s : SIDES) {
            put(x+s, height+1, z-1, LANTERN);
            out.set(x, height+3, z-1+s, LANTERN.defaultBlockState().setValue(HANGING, true));
        }
        flag(x, height+6, z-1);
    }

    private void flag(int x, int y, int z) {
        pillar(x, y, z, y+3, SPRUCE_FENCE);
        for (int i = 1; i <= 3; i++) put(x+i, y+3, z, WOOL.red());
        put(x+1, y+2, z, WOOL.white());
        put(x+2, y+2, z, WOOL.red());
    }

    private void mill(int x) {
        road(x-1, 2, x+1, 2);
        house(x, 0, 1, 3, 6, LOOM, false, 0);
        for (int i = -2; i <= 2; i++) for (int j = -2; j <= 2; j++) {
            if (abs(i)+abs(j)>3) continue;
            if (abs(i)==2 || abs(j)==2 || abs(i)+abs(j)==3)
                pillar(x+i, 5, j-2, 10, abs(i)+abs(j)==3 ? frame : DYED_TERRACOTTA.white());
            put(x+i, 11, j-2, DARK_OAK_PLANKS);
            if (abs(i)<2 && abs(j)<2) put(x+i, 12, j-2, DARK_OAK_SLAB);
        }
        for (int z = 0; z <= 3; z++) out.set(x, 9, z, frame.defaultBlockState().setValue(AXIS, Direction.Axis.Z));
        // Quarter-turned canvas vanes on the same axle.
        for (int s : SIDES) for (int k = 1; k <= 5; k++) {
            put(x+k*s, 9, 3, boards);
            put(x, 9+k*s, 3, boards);
            if (k >= 2) {
                put(x+k*s, 9+s, 3, WOOL.white());
                put(x-s, 9+k*s, 3, WOOL.white());
            }
        }
    }

    private void deck(int x0, int z0, int x1, int z1) {
        for (int x = x0; x <= x1; x++) for (int z = z0; z <= z1; z++) {
            boolean edge = x == x0 || x == x1 || z == z0 || z == z1;
            put(x, 0, z, edge ? frame : boards);
            if (edge && ((x-x0)%4==0 || x == x1) && ((z-z0)%4==0 || z == z1))
                out.base(x, -1, z, SPRUCE_LOG.defaultBlockState());
        }
    }

    private void waterfront(int hand) {
        road(-20, 6, 20, 7);
        deck(-20, 8, 20, 10);
        int tip = 23+rng.nextInt(4);
        deck(-2, 10, 2, tip);
        deck(-6, tip-3, 6, tip);
        for (int s : SIDES) {
            int x = 13*s;
            deck(x-2, 10, x+2, 19);
            for (int z = 12; z < tip-3; z += 4) lamp(2*s, 0, z);
            for (int a : SIDES) {
                put(x+a*2, 1, 19, SPRUCE_LOG);
                if (a == s) put(x+a*2, 2, 19, LANTERN);
            }
            lamp(6*s, 0, tip);
            lamp(20*s, 0, 10);
        }

        // Shoreward fish stalls under a striped canopy.
        int market = -hand*13;
        for (int i = -3; i <= 3; i++) for (int z = 6; z <= 10; z++) {
            if (abs(i)==2 && (z==7 || z==10)) pillar(market+i, 1, z, 3, SPRUCE_FENCE);
            put(market+i, 4, z, i%2==0 ? WOOL.white() : WOOL.cyan());
        }
        for (int i : SIDES) {
            put(market+i*2, 1, 8, BARREL);
            put(market+i*2, 1, 9, boards);
            put(market+i*2, 2, 9, LANTERN);
        }
        flag(0, 1, tip);
        int crane = hand * 13;
        pillar(crane, 1, 17, 7, frame);
        for (int i = -2; i <= 5; i++) {
            out.set(crane+i*hand, 6, 17, frame.defaultBlockState().setValue(AXIS, Direction.Axis.X));
            if (i>0 && i<=3) put(crane+i*hand, 2+i, 17, boards);
        }
        put(crane-hand*2, 5, 17, ANDESITE);
        pillar(crane+hand*5, 3, 17, 5, SPRUCE_FENCE);
        put(crane+hand*5, 2, 17, STRIPPED_OAK_WOOD);
        put(crane, 8, 17, LANTERN);
    }

    private void ruin() {
        int high = rng.nextBoolean() ? 1 : -1;
        for (int i = -6; i <= 6; i++) for (int j = -7; j <= 7; j++) {
            if (rng.nextInt(4)!=0) put(i, 0, j, rng.nextBoolean() ? MOSSY_STONE_BRICKS : CRACKED_STONE_BRICKS);
            if ((abs(i)==6 || abs(j)==7) && (abs(i)>1 || j<0))
                pillar(i, 1, j, rng.nextInt(4), rng.nextBoolean() ? MOSSY_COBBLESTONE : STONE_BRICKS);
        }
        for (int z : new int[]{-5,0,5}) {
            for (int s : SIDES) {
                int h = z==-5 || s==high ? 5 : 1+rng.nextInt(3);
                put(4*s, 0, z, STONE_BRICKS);
                pillar(4*s, 1, z, h, STONE_BRICKS);
                put(4*s, h+1, z, CHISELED_STONE_BRICKS);
                if (h == 5) {
                    put(3*s, 6, z, MOSSY_STONE_BRICKS);
                    put(3*s, 7, z, STONE_BRICKS);
                    if (z==-5) put(2*s, 7, z, CRACKED_STONE_BRICKS);
                }
            }
        }
        for (int i = -2; i <= 2; i++) put(i, 8, -5, i==0 ? CHISELED_STONE_BRICKS : STONE_BRICKS);
        put(0, 1, -5, CHISELED_STONE_BRICKS);
        chest(0, 2, -5);
        put(3*high, 5, 0, COBWEB);
    }
}
