package dynamics;

import java.util.*;
import dynamics.rigid.RigidBody;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.ServerExplosion;
import net.minecraft.world.level.Explosion.BlockInteraction;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

/** Synthetic event fixture. No server, client, registries, or world files. */
public final class BlastTransferCheck {
    static final BlockPos P = new BlockPos(2, 1, 0);
    static int cases;

    static void check(boolean ok, String name) {
        if (!ok) throw new AssertionError(name + " " + BlastTransfer.stats());
        cases++;
    }
    static ServerExplosion event(Blocks block, int loot) {
        BlastTransfer.reset();
        var b = new ServerExplosion();
        b.level.map.put(P, new BlockState(block, loot));
        return b;
    }
    static BlastTransfer.Stats hit(ServerExplosion b, int expectedDrops) {
        var transfer = BlastTransfer.begin(b, List.of(P));
        return apply(transfer, b, expectedDrops);
    }
    static BlastTransfer.Stats apply(BlastTransfer t, ServerExplosion b, int expectedDrops) {
        int[] drops = {0};
        t.hit(b.level.getBlockState(P), P, b, (stack, p) -> drops[0] += stack.count());
        t.finish();
        var stats = BlastTransfer.stats();
        if (drops[0] != expectedDrops || b.level.calls != 1 || stats.admitted() != stats.recoverable() + stats.fragments())
            throw new AssertionError("loot=" + drops[0] + ", calls=" + b.level.calls + ", stats=" + stats);
        return stats;
    }
    public static void main(String[] args) {
        var s = hit(event(Blocks.WOOD, 1), 0);
        check(s.admitted() == 1 && s.recoverable() == 1 && s.secondary() == 1 && s.spinning() == 1, "admitted");
        s = hit(event(Blocks.GLASS, 0), 0);
        check(s.fragments() == 1 && s.recoverable() == 0, "no-drop shard");
        var b = event(Blocks.WOOD, 0);
        b.mode = BlockInteraction.DESTROY_WITH_DECAY;
        check(hit(b, 0).fragments() == 1, "decayed loot");
        b = event(Blocks.WOOD, 1);
        b.level.drops = false;
        check(hit(b, 0).fragments() == 1, "block drops disabled");
        b = event(Blocks.WOOD, 1);
        b.level.reject = true;
        s = hit(b, 1);
        check(s.fallback() == 1 && s.admitted() == 0, "failed admission restores the original loot");
        for (int loot : new int[]{2, 3, 4}) {
            s = hit(event(Blocks.WOOD, loot), loot == 3 ? 1 : 2);
            check(s.admitted() == 0 && s.fallback() == 1, "multi/custom loot");
        }
        s = hit(event(Blocks.WOOD, -1), 0);
        check(s.admitted() == 0 && s.secondary() == 0, "vetoed removal");
        for (var forbidden : List.of(Blocks.CHEST, Blocks.WATER, Blocks.LOG, Blocks.CALCITE)) {
            s = hit(event(forbidden, 1), 1);
            check(s.candidates() == 0 && s.admitted() == 0, "protected " + forbidden);
        }
        for (var unsafe : List.of(Blocks.CHEST, Blocks.WATER)) {
            b = event(Blocks.WOOD, 1);
            b.level.map.put(P.above(), new BlockState(unsafe, 0));
            check(hit(b, 1).admitted() == 0, "neighbor " + unsafe);
        }
        b = event(Blocks.WOOD, 1);
        b.level.missing.add(P.above());
        check(hit(b, 1).admitted() == 0, "unloaded neighbor");
        b = event(Blocks.WOOD, 1);
        b.level.missing.add(P);
        BlastTransfer.begin(b, List.of(P)).finish();
        check(BlastTransfer.stats().candidates() == 0, "unloaded position never sampled");
        b = event(Blocks.LOG, 1);
        b.level.map.put(P.above(), new BlockState(Blocks.WOOD, 1));
        check(hit(b, 0).recoverable() == 1, "log with construction");
        b = event(Blocks.TNT, 0);
        check(hit(b, 0).admitted() == 0 && b.level.chains == 1, "TNT chain passes through");
        b = event(Blocks.WOOD, 1);
        var t = BlastTransfer.begin(b, List.of());
        check(apply(t, b, 1).admitted() == 0, "position absent from approved list");
        b = event(Blocks.WOOD, 1);
        t = BlastTransfer.begin(b, List.of(P));
        b.level.map.put(P, new BlockState(Blocks.GLASS, 1));
        check(apply(t, b, 1).admitted() == 0, "source changed after classification");
        for (var mode : List.of(BlockInteraction.KEEP, BlockInteraction.TRIGGER_BLOCK)) {
            b = event(Blocks.WOOD, 1);
            b.mode = mode;
            check(BlastTransfer.begin(b, List.of(P)) == null, "non-destructive " + mode);
        }
        b = event(Blocks.WOOD, 1);
        b.level.enabled = false;
        check(BlastTransfer.begin(b, List.of(P)) == null, "disabled");
        b = event(Blocks.WOOD, 1);
        for (int i=0; i<2; i++) BlastTransfer.begin(b, List.of()).finish();
        check(BlastTransfer.begin(b, List.of()) == null, "blast cap");
        b.level.tick++;
        BlastTransfer.begin(b, List.of()).finish();
        check(BlastTransfer.stats().events() == 3, "next tick reopens");
        b = event(Blocks.WOOD, 1);
        var batch = new ArrayList<BlockPos>();
        for (int x=1; x<=5; x++) for (int z=0; z<6; z++) {
            var pos = new BlockPos(x, 1, z);
            batch.add(pos);
            b.level.map.put(pos, new BlockState(Blocks.WOOD, 1));
        }
        var many = BlastTransfer.begin(b, List.copyOf(batch));
        int[] delivered = {0};
        for (var pos : batch)
            many.hit(b.level.getBlockState(pos), pos, b, (stack, at) -> delivered[0] += stack.count());
        many.finish();
        check(BlastTransfer.stats().admitted() == 12 && delivered[0] == 18 && b.level.calls == 30
            && BlastTransfer.stats().secondary() == 1, "capacity and vanilla fallback partition");
        b = event(Blocks.WOOD, 1);
        var body = new RigidBody(List.of(new RigidBody.Part(1, 1, 0, 0, 1, .56, .17, .8)));
        Dynamics.moving = List.of(body);
        Budget.capacity = 0;
        BlastTransfer.begin(b, List.of()).finish();
        check(BlastTransfer.stats().impulse() == 1 && body.velocity().x() > 0, "existing impulse at full capacity");
        var budget = new Budget(b.level, b.center());
        BlastTransfer.collapsed(budget, 3);
        check(BlastTransfer.stats().collapsed() == 0, "non-blast collapse excluded");
        budget.blast = true;
        BlastTransfer.collapsed(budget, 2);
        check(BlastTransfer.stats().collapsed() == 2, "blast collapse attribution");
        BlastTransfer.reset();
        check(BlastTransfer.stats().events() == 0 && BlastTransfer.stats().collapsed() == 0, "session reset");
        System.out.printf("PASS simulated callbacks: %d checks, single-hit and loot accounting assertions%n", cases);
    }
}
