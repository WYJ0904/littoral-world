package survey.rigidcheck;

import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** Independent material count across player inventory, native drops, source area and tracked landing cells. */
final class Ledger {
    private static final List<Block> TYPES=List.of(Blocks.IRON_BLOCK, Blocks.SPRUCE_PLANKS,
        Blocks.STRIPPED_OAK_LOG, Blocks.STONE_BRICKS, Blocks.GLASS);
    private final ServerPlayer player;
    private final AABB previousArea;
    private final Map<BlockPos,Block> before=new HashMap<>();
    private final Map<BlockPos,Block> priorWave=new HashMap<>();
    private final int[] oldItems, extra=new int[TYPES.size()];
    private final int[] victims=new int[TYPES.size()];
    private final int[] outside=new int[TYPES.size()];
    private final List<Discard> removals=new ArrayList<>();
    private record Discard(long tick,Vec3 point,ItemStack stack) {}
    private int nativeLoss, glassLoss, itemEntities, stackedUnits;

    Ledger(ServerPlayer player,BlockPos base) {
        this.player=player;
        previousArea=new AABB(base).inflate(64);
        // Only once at the start. Landings beyond this envelope extend the ledger as they travel.
        for (var p: BlockPos.betweenClosed(base.offset(-6,-1,-6),base.offset(6,9,6))) watch(p.immutable());
        oldItems=items();
    }

    void watch(BlockPos p) {
        if (!before.containsKey(p) && player.level().isLoaded(p)) before.put(p,player.level().getBlockState(p).getBlock());
    }
    void extraIron() { extra[0]++; }
    void startWave() {
        priorWave.clear();
        for (var p:before.keySet()) {
            if (!player.level().isLoaded(p)) throw new IllegalStateException("unloaded pre-blast cell "+p);
            var b=player.level().getBlockState(p).getBlock();
            if (TYPES.contains(b)) priorWave.put(p,b);
        }
    }
    boolean present(BlockPos p,Block block) { return priorWave.get(p)==block; }
    void discarded(ItemEntity item) {
        var reason=item.getRemovalReason();
        if ((reason==Entity.RemovalReason.DISCARDED || reason==Entity.RemovalReason.KILLED)
                && material(item.getItem())>=0)
            removals.add(new Discard(player.level().getGameTime(),item.position(),item.getItem().copy()));
    }
    private static int material(ItemStack stack) {
        if (!stack.isEmpty()) for (int i=0;i<TYPES.size();i++) if (stack.is(TYPES.get(i).asItem())) return i;
        return -1;
    }
    private static void add(int[] counts, ItemStack stack) {
        int index=material(stack);
        if (index>=0) counts[index]+=stack.getCount();
    }
    private int[] items() {
        int[] result=new int[TYPES.size()];
        var inventory=player.getInventory();
        for (int i=0;i<inventory.getContainerSize();i++) add(result,inventory.getItem(i));
        // A body at the simulation limit can still launch a native item beyond it. At these few
        // checkpoints enumerate the level's existing live entities, without requesting any chunks.
        // A merged donor disappears. Its surviving recipient is counted once at its actual stack size.
        Arrays.fill(outside,0);
        itemEntities=stackedUnits=0;
        var seen=new HashSet<UUID>();
        for (var entity:player.level().getAllEntities()) {
            if (!(entity instanceof ItemEntity item) || item.isRemoved()) continue;
            var stack=item.getItem();
            int type=material(stack);
            if (type<0) continue;
            if (!seen.add(item.getUUID())) throw new IllegalStateException("duplicate live item "+item.getUUID());
            itemEntities++;
            stackedUnits+=stack.getCount()-1;
            result[type]+=stack.getCount();
            if (!previousArea.intersects(item.getBoundingBox())) outside[type]+=stack.getCount();
        }
        return result;
    }
    private int[] balance() {
        int[] delta=items();
        for (int i=0;i<TYPES.size();i++) delta[i]-=oldItems[i]+extra[i];
        for (var e:before.entrySet()) {
            if (!player.level().isLoaded(e.getKey())) throw new IllegalStateException("unloaded audit cell "+e.getKey());
            var now=player.level().getBlockState(e.getKey()).getBlock();
            if (now==e.getValue()) continue;
            int was=TYPES.indexOf(e.getValue()), became=TYPES.indexOf(now);
            if (was>=0) delta[was]--;
            if (became>=0) delta[became]++;
        }
        return delta;
    }

    // Native loot decay is stochastic. Freeze its deficit at the first post-blast tick, before any settlement.
    void blast(long held, long fragments, int missing, boolean decay, Set<String> errors) {
        int[] delta=balance();
        nativeLoss=(int)(-Arrays.stream(delta).sum()-held);
        if (nativeLoss<fragments || nativeLoss>missing) errors.add("blast-accounting");
        if (!decay && nativeLoss>Math.max(0,-delta[4])) errors.add("blast-loss-without-decay");
    }

    void chainWave(List<Vec3> points,long held,long fragments,boolean decay,Set<String> errors) {
        // Count only non-empty native item removals in the damage radius on the exact blast tick.
        // An item merge transfers the stack, leaving its former entity empty.
        long now=player.level().getGameTime();
        int previousLoss=nativeLoss;
        for (var drop:removals) if (drop.tick==now && points.stream().anyMatch(p -> p.distanceToSqr(drop.point)<=81))
            add(victims,drop.stack);
        removals.clear();
        for (var e:priorWave.entrySet()) if (e.getValue()==Blocks.GLASS
                && !player.level().getBlockState(e.getKey()).is(Blocks.GLASS)) glassLoss++;
        int[] delta=balance();
        nativeLoss=(int)(-Arrays.stream(delta).sum()-held);
        int destroyed=Arrays.stream(victims).sum();
        if (nativeLoss<previousLoss || nativeLoss<fragments || !decay && nativeLoss!=destroyed+glassLoss)
            errors.add("chain-loss");
        survey.RigidChecks.log("blast LEDGER t="+now+" held="+held+" delta="+Arrays.toString(delta)
            +" removedItems="+Arrays.toString(victims)+" brokenGlass="+glassLoss+" cumulativeLoss="+nativeLoss);
    }

    String finish(boolean decay, Set<String> errors) {
        int[] delta=balance();
        for (int i=0;i<delta.length;i++) {
            if (delta[i]+victims[i]>0) errors.add("duplicate-"+TYPES.get(i));
            if (delta[i]+victims[i]<0 && !decay && i!=4) errors.add("missing-"+TYPES.get(i));
        }
        if (Arrays.stream(delta).sum()!=-nativeLoss) errors.add("material-balance");
        return "delta[iron,wood,log,stone,glass]="+Arrays.toString(delta)+" nativeLoss="+nativeLoss
            +" loadedItemEntities="+itemEntities+" extraStackUnits="+stackedUnits+" beyondOldBox="+Arrays.toString(outside);
    }
}
