package survey.rigidcheck;

import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.AABB;
import static survey.RigidChecks.log;

/** Only level air above nearby loaded terrain. Never clear a tree, existing block or previous house. */
final class Site {
    private static final Set<Block> BUILT = Set.of(Blocks.SPRUCE_PLANKS, Blocks.STRIPPED_OAK_LOG, Blocks.GLASS,
        Blocks.STONE_BRICKS, Blocks.IRON_BLOCK);

    static BlockPos prepare(ServerPlayer player, boolean large, boolean chain, boolean seam) {
        ServerLevel world=player.level();
        var anchor=player.blockPosition();
        int half=large?6:5, front=large?12:8, rear=large?5:3;
        BlockPos chosen=null;
        int best=Integer.MAX_VALUE;
        for (int r=0;r<=32;r+=4) {
            for (int i=-r;i<=r;i+=4) for (int j=-r;j<=r;j+=4) {
                if (Math.max(Math.abs(i),Math.abs(j))!=r) continue;
                var at=anchor.offset(i,0,j);
                if (seam) at=at.atY(anchor.getY()).offset(8-Math.floorMod(at.getX()+8,16),0,0);
                if (Math.abs(at.getX()-anchor.getX())<=half+1 && j>=-rear-1 && j<=front+1) continue;
                int low=Integer.MAX_VALUE, high=Integer.MIN_VALUE;
                boolean good=true;
                area: for (int x=-half;x<=half;x++) for (int z=-front;z<=rear;z++) {
                    var p=at.offset(x,0,z);
                    if (!world.isLoaded(p) || !world.isPositionEntityTicking(p)
                            || !world.getWorldBorder().isWithinBounds(p)) { good=false; break area; }
                    var top=world.getHeightmapPos(Heightmap.Types.WORLD_SURFACE,p);
                    if (!world.isInWorldBounds(top.above(12)) || Math.abs(top.getY()-anchor.getY())>24
                            || BUILT.contains(world.getBlockState(top.below()).getBlock())) { good=false; break area; }
                    low=Math.min(low,top.getY());
                    high=Math.max(high,top.getY());
                    if (high-low>13) { good=false; break area; }
                }
                if (!good || r+3*(high-low)>=best) continue;
                // A slightly deeper terrace keeps the follow-up charges out of shallow surface water.
                var o=at.atY(high+(chain?4:1));
                if (!world.getEntities(null,new AABB(o).inflate(half,10,front)
                        .move(0,9,0)).isEmpty()) continue;
                chosen=o;
                best=r+3*(high-low);
            }
            if (best<=r+4) break;
        }
        if (chosen==null) throw new IllegalStateException("no nearby unobstructed ticking terrain at "+anchor);
        // Backfill only the earth. None of the test materials or explosives is put into the world this way.
        int soil=0;
        for (int x=-half;x<=half;x++) for (int z=-front;z<=rear;z++) {
            var surface=chosen.offset(x,-1,z);
            int from=world.getHeightmapPos(Heightmap.Types.WORLD_SURFACE,surface).getY();
            for (int y=from;y<=surface.getY();y++) {
                var q=surface.atY(y);
                if (!world.getBlockState(q).isAir() || !world.setBlock(q,Blocks.DIRT.defaultBlockState(),
                        Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE))
                    throw new IllegalStateException("terrain changed "+q);
                soil++;
            }
        }
        log("terrain player="+anchor+" site="+chosen+" soil="+soil);
        return chosen;
    }
}
