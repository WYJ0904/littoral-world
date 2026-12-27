package dynamics.visual.mixin;

import dynamics.Dynamics;
import dynamics.Dynamics.Sample;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import java.util.List;
import net.caffeinemc.mods.sodium.client.render.chunk.ChunkUpdateTypes;
import net.caffeinemc.mods.sodium.client.render.chunk.RenderSection;
import net.caffeinemc.mods.sodium.client.render.chunk.RenderSectionManager;
import net.caffeinemc.mods.sodium.client.render.chunk.compile.estimation.UploadResourceBudget;
import net.caffeinemc.mods.sodium.client.render.chunk.compile.executor.ChunkJobCollector;
import net.caffeinemc.mods.sodium.client.render.viewport.Viewport;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Promote just the dirty sections at a static-to-dynamic handoff, before Sodium submits terrain jobs. */
@Mixin(value = RenderSectionManager.class, remap = false)
abstract class RigidRebuild {
    @Shadow @Final private ClientLevel level;
    @Shadow private RenderSection getRenderSection(int x, int y, int z) { throw new AssertionError(); }
    @Shadow private void submitSectionTask(ChunkJobCollector jobs, RenderSection section, int type,
                                            UploadResourceBudget budget, boolean blocking) {
        throw new AssertionError();
    }

    @Unique private List<Sample> littoral$last = List.of();
    @Unique private LongOpenHashSet littoral$active = new LongOpenHashSet();
    @Unique private final Long2ObjectOpenHashMap<Sample> littoral$pending = new Long2ObjectOpenHashMap<>();

    @Inject(method = "submitSectionTasks", at = @At("HEAD"))
    private void littoral$releaseMeshes(ChunkJobCollector immediate, ChunkJobCollector next,
                                        ChunkJobCollector deferred, UploadResourceBudget budget,
                                        Viewport viewport, CallbackInfo ci) {
        List<Sample> samples = Dynamics.snapshot(level.dimension());
        if (samples != littoral$last) {
            // The server may publish before the client consumes its block-change
            // packets. Remember that first pose until the source actually clears.
            var active = new LongOpenHashSet(samples.size());
            for (Sample sample : samples) {
                active.add(sample.key());
                if (!littoral$active.contains(sample.key())) littoral$pending.put(sample.key(), sample);
            }
            littoral$pending.keySet().retainAll(active);
            littoral$active = active;
            littoral$last = samples;
        }
        if (littoral$pending.isEmpty()) return;

        int sections = 0;
        var it = littoral$pending.values().iterator();
        while (it.hasNext() && sections < 4 && budget.isAvailable() && immediate.hasBudgetRemaining()) {
            var sample = it.next();
            var p = sample.previous();
            BlockPos pos = BlockPos.containing(p.x(), p.y(), p.z());
            if (!pos.closerThan(viewport.getBlockCoord(), 32) || !level.isLoaded(pos)) {
                it.remove();
                continue;
            }
            if (level.getBlockState(pos) == sample.state()) continue;
            it.remove();
            var section = getRenderSection(pos.getX() >> 4, pos.getY() >> 4, pos.getZ() >> 4);
            if (section == null || !section.isBuilt() || section.isDisposed()) continue;
            int pending = section.getPendingUpdate();
            if (!ChunkUpdateTypes.isRebuild(pending) || ChunkUpdateTypes.isInitialBuild(pending)) continue;
            // This native submit consumes the existing pending flags, including
            // sorting, clears them once and charges the normal upload budget.
            submitSectionTask(immediate, section, ChunkUpdateTypes.join(pending, ChunkUpdateTypes.IMPORTANT),
                budget, true);
            ++sections;
        }
    }
}
