package dynamics.visual;

import com.mojang.math.Transformation;
import dynamics.Dynamics;
import dynamics.Dynamics.Pose;
import dynamics.Dynamics.Sample;
import java.util.ArrayList;
import java.util.List;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLevelEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.rendering.v1.FabricRenderState;
import net.fabricmc.fabric.api.client.rendering.v1.RenderStateDataKey;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelExtractionContext;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelExtractionEvents;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.block.BlockModelResolver;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.client.renderer.entity.DisplayRenderer;
import net.minecraft.client.renderer.entity.state.BlockDisplayEntityRenderState;
import net.minecraft.client.renderer.state.level.LevelRenderState;
import net.minecraft.core.BlockPos;
import net.minecraft.util.LightCoordsUtil;
import net.minecraft.world.entity.Display;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** A render state lasts one frame. No entity, inventory or chunk is created. */
public final class RigidView implements ClientModInitializer {
    public record Draw(long key, BlockState state, Pose pose, int light) {}
    public record Frame(long index, long gameTime, float alpha, int sampled, int overlap, List<Draw> draws) {}
    private record Batch(Frame frame, List<BlockDisplayEntityRenderState> casters) {}
    private static final RenderStateDataKey<Batch> BATCH = RenderStateDataKey.create();
    private static final Display.FloatInterpolator ZERO = Display.FloatInterpolator.constant(0);
    private static volatile Frame latest = new Frame(0, 0, 0, 0, 0, List.of());
    private final RigidMotion motion = new RigidMotion();
    private long frameIndex;

    /** Submitted main-view poses. Depth testing may still hide them behind terrain. */
    public static Frame lastFrame() { return latest; }

    @Override public void onInitializeClient() {
        ClientLevelEvents.AFTER_CLIENT_LEVEL_CHANGE.register((client, level) -> clear());
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> clear());
        LevelExtractionEvents.END_EXTRACTION.register(this::extract);
        LevelRenderEvents.COLLECT_SUBMITS.register(context -> {
            Batch batch = ((FabricRenderState) context.levelState()).getData(BATCH);
            if (batch != null) latest = batch.frame();
            else if (latest.sampled() != 0) latest = new Frame(latest.index() + 1,
                context.levelState().gameTime, 0, 0, 0, List.of());
        });
    }

    private void clear() {
        motion.reset();
        latest = new Frame(++frameIndex, 0, 0, 0, 0, List.of());
    }

    private void extract(LevelExtractionContext context) {
        Minecraft client = Minecraft.getInstance();
        var level = context.level();
        List<Sample> samples = client.hasSingleplayerServer()
            ? Dynamics.snapshot(level.dimension()) : List.of();
        ++frameIndex;
        if (samples.isEmpty()) {
            motion.reset();
            return;
        }
        var ticks = level.tickRateManager();
        float alpha = motion.advance(samples, Dynamics.publicationNanos(samples), System.nanoTime(),
            ticks.nanosecondsPerTick(), client.isPaused() || ticks.isFrozen());
        LevelRenderState view = context.levelState();
        Vec3 eye = context.camera().position();
        Frustum frustum = context.camera().getCullFrustum();
        double range = client.options.getEffectiveRenderDistance() * 16.0 + 1;
        var resolver = new BlockModelResolver(client.getModelManager());
        var casters = new ArrayList<BlockDisplayEntityRenderState>(samples.size());
        var submitted = new ArrayList<Draw>();
        int overlap = 0;
        for (Sample sample : samples) {
            Pose pose = motion.interpolate(sample, alpha);
            double distanceSq = eye.distanceToSqr(pose.x(), pose.y(), pose.z());
            if (distanceSq > range * range) continue;
            BlockPos pos = BlockPos.containing(pose.x(), pose.y(), pose.z());
            if (!level.isLoaded(pos)) continue;
            // A block-change packet can trail the first server sample or lead
            // the final one. Do not place a second model over the same grid cell.
            if ((onGrid(pose, pos) || onGrid(sample.previous(), pos))
                    && level.getBlockState(pos) == sample.state()) {
                overlap++;
                continue;
            }
            var display = new BlockDisplayEntityRenderState();
            resolver.update(display.blockModel, sample.state(), DisplayRenderer.BLOCK_DISPLAY_CONTEXT);
            if (!display.hasSubState()) continue;
            // Using the vanilla dispatcher also gives Iris the block_display ID
            // and the block atlas, including Surface's normal and specular maps.
            display.entityType = EntityTypes.BLOCK_DISPLAY;
            display.x = pose.x();
            display.y = pose.y();
            display.z = pose.z();
            display.distanceToCameraSq = distanceSq;
            display.lightCoords = LightCoordsUtil.max(LightCoordsUtil.getLightCoords(level, pos),
                display.blockModel.blockLightCoords);
            display.renderState = new Display.RenderState(
                Display.GenericInterpolator.constant(new Transformation(RigidMotion.modelTransform(pose))),
                Display.BillboardConstraints.FIXED, -1, ZERO, ZERO, -1);
            casters.add(display);
            if (visible(frustum, display)) {
                view.entityRenderStates.add(display);
                submitted.add(new Draw(sample.key(), sample.state(), pose, display.lightCoords));
            }
        }
        Frame frame = new Frame(frameIndex, view.gameTime, alpha, samples.size(), overlap, List.copyOf(submitted));
        ((FabricRenderState) view).setData(BATCH, new Batch(frame, casters));
    }

    static boolean onGrid(Pose pose, BlockPos pos) {
        double dx = pose.x() - (pos.getX() + .5);
        double dy = pose.y() - (pos.getY() + .5);
        double dz = pose.z() - (pos.getZ() + .5);
        return dx * dx + dy * dy + dz * dz < .03 * .03;
    }

    private static boolean visible(Frustum frustum, BlockDisplayEntityRenderState block) {
        // A unit cube at any rotation fits inside a sphere of radius sqrt(3)/2.
        double r = .867;
        return frustum.isVisible(new AABB(block.x - r, block.y - r, block.z - r,
            block.x + r, block.y + r, block.z + r));
    }

    /** Iris extracts its own entity list. Reuse the exact pose even for off-screen casters. */
    public static void addShadows(Frustum frustum, LevelRenderState shadow) {
        var main = Minecraft.getInstance().gameRenderer.gameRenderState().levelRenderState;
        Batch batch = ((FabricRenderState) main).getData(BATCH);
        if (batch == null || main == shadow) return;
        for (var block : batch.casters())
            if (visible(frustum, block)) shadow.entityRenderStates.add(block);
    }
}
