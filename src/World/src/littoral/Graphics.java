package littoral;

import java.io.IOException;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.irisshaders.iris.Iris;
import net.irisshaders.iris.shaderpack.option.Profile;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.LoadingOverlay;
import net.minecraft.server.level.ParticleStatus;
import org.slf4j.LoggerFactory;

/** Client thread only. Respect external edits to graphics settings outside the changed controls. */
public final class Graphics {
    private static final String LOW = "file/Surface-2.5-64x.zip";
    private static final String HIGH = "file/Surface-2.5-128x.zip";
    private static final String PACK = "Littoral-World-3.0.zip";
    private static Pending pending;
    private static boolean watching;
    // Config is saved before apply. Retry only the settings that did not take effect this session.
    private static boolean retryShader, retrySurface, retryPreset;

    private Graphics() {}

    public static void apply(Config before, Config after, boolean explicitPreset, Consumer<String> notice) {
        var mc = Minecraft.getInstance();
        boolean preset = explicitPreset || retryPreset || before.profile() != after.profile();
        boolean shader = retryShader || preset || before.shader() != after.shader();
        boolean surface = retrySurface || preset || before.resolution() != after.resolution();
        boolean remesh=before.fluids()!=after.fluids();
        if(remesh && mc.level!=null)
            mc.levelRenderer.invalidateCompiledGeometry(mc.level,mc.options,mc.gameRenderer.mainCamera(),mc.getBlockColors());
        if (!shader && !surface) return;
        if (pending != null || mc.gui.overlay() instanceof LoadingOverlay) {
            retryPreset = preset;
            retryShader = shader;
            retrySurface = surface;
            notice.accept("资源加载中，请稍后再点应用");
            return;
        }
        if (preset) {
            int id = after.profile();
            mc.options.renderDistance().set(6 + 3 * id);
            mc.options.particles().set(id == 1 ? ParticleStatus.DECREASED : ParticleStatus.ALL);
            mc.options.save();
            retryPreset = false;
        }
        String warning = "";
        if (shader) {
            try {
                warning = changeShader(after.shader());
            } catch (Exception ex) {
                LoggerFactory.getLogger("Littoral").warn("Iris profile failed", ex);
                warning = "光影切换失败，请检查 Iris";
            }
            retryShader = !warning.isEmpty();
            if (retryShader) warning += "，再点应用";
        }
        if (surface) {
            try {
                boolean loading = changeSurface(mc, after.resolution() == 128 ? HIGH : LOW, notice, warning);
                retrySurface = false;
                if (loading) return;
            } catch (RuntimeException ex) {
                retrySurface = true;
                LoggerFactory.getLogger("Littoral").warn("Surface selection failed", ex);
                warning = join(warning, "Surface 不可用，请修复后再点应用");
            }
        }
        if (!warning.isEmpty()) notice.accept(warning);
    }

    private static String changeShader(int id) throws IOException {
        if (!PACK.equals(Iris.getCurrentPackName()) || Iris.getCurrentPack().isEmpty()
            || !Iris.getIrisConfig().areShadersEnabled()
            || !PACK.equals(Iris.getIrisConfig().getShaderPackName().orElse("")))
            return "未切换光影，请先在 Iris 启用 Littoral World 3.0";
        if (!Iris.getShaderPackOptionQueue().isEmpty() || Iris.shouldResetShaderPackOptionsOnNextReload())
            return "请先在 Iris 处理待保存的设置";
        var pack = Iris.getCurrentPack().orElseThrow();
        Map<String, Profile> profiles = new HashMap<>();
        pack.getMenuContainer().getProfiles().forEach(profiles::put);
        Profile profile = profiles.get(id == 1 ? "LOW" : id == 2 ? "MEDIUM" : "HIGH");
        if (profile == null || profile.optionValues.isEmpty()) return "光影包缺少所选预设";
        var old = pack.getShaderPackOptions();
        if (!Iris.isFallback() && profile.matches(old.getOptionSet(), old.getOptionValues())) return "";
        Map<String, String> previous = new HashMap<>();
        for (String key : profile.optionValues.keySet()) {
            previous.put(key, old.getOptionSet().isBooleanOption(key)
                ? Boolean.toString(old.getOptionValues().getBooleanValueOrDefault(key))
                : old.getOptionValues().getStringValueOrDefault(key));
        }
        try {
            Iris.queueShaderPackOptionsFromProfile(profile);
            Iris.reload();
            var active = Iris.getCurrentPack().orElseThrow().getShaderPackOptions();
            if (Iris.isFallback() || !profile.matches(active.getOptionSet(), active.getOptionValues()))
                throw new IOException("Iris did not activate " + profile.name);
            return "";
        } catch (IOException | RuntimeException ex) {
            LoggerFactory.getLogger("Littoral").warn("Restoring previous Iris options", ex);
            Iris.clearShaderPackOptionQueue();
            if (!PACK.equals(Iris.getIrisConfig().getShaderPackName().orElse(""))) throw ex;
            try {
                Iris.getShaderPackOptionQueue().putAll(previous);
                Iris.reload();
                if (Iris.isFallback() || !PACK.equals(Iris.getCurrentPackName())) throw ex;
                return "光影切换失败，已恢复原设置";
            } finally {
                Iris.clearShaderPackOptionQueue();
            }
        }
    }

    private static boolean isSurface(String id) {
        return LOW.equals(id) || HIGH.equals(id);
    }

    // Keep the higher-priority position if both editions were enabled.
    static List<String> replaceSurface(Collection<String> ids, String target) {
        List<String> result = new ArrayList<>();
        int slot = -1;
        for (String id : ids) {
            if (isSurface(id)) slot = result.size();
            else result.add(id);
        }
        if (target != null) result.add(slot < 0 ? result.size() : slot, target);
        return result;
    }

    private static boolean changeSurface(Minecraft mc, String target, Consumer<String> notice, String warning) {
        var repo = mc.getResourcePackRepository();
        if (retrySurface) repo.reload(); // Rescan for a pack repaired outside Minecraft.
        var pack = repo.getPack(target);
        if (pack == null || !pack.getCompatibility().isCompatible()) throw new IllegalStateException(target);
        var old = new Selection(List.copyOf(repo.getSelectedIds()), List.copyOf(mc.options.resourcePacks),
            List.copyOf(mc.options.incompatibleResourcePacks));
        var next = replaceSurface(old.active, target);
        if (old.active.equals(next)) return false;
        if (!watching) {
            ClientTickEvents.END_CLIENT_TICK.register(Graphics::checkReload);
            watching = true;
        }
        try {
            repo.setSelected(next);
            // Persist user packs only. The repository can also contain server and forced packs.
            mc.options.resourcePacks = replaceSurface(old.saved, target);
            mc.options.incompatibleResourcePacks = replaceSurface(old.incompatible, null);
            pending = new Pending(old, target, mc.reloadResourcePacks(), notice, warning);
        } catch (RuntimeException ex) {
            old.restore(mc);
            throw ex;
        }
        notice.accept(join(warning, "正在加载 Surface…"));
        return true;
    }

    private record Selection(List<String> active, List<String> saved, List<String> incompatible) {
        void restore(Minecraft mc) {
            mc.getResourcePackRepository().setSelected(active);
            mc.options.resourcePacks = new ArrayList<>(saved);
            mc.options.incompatibleResourcePacks = new ArrayList<>(incompatible);
            mc.options.save();
        }
    }
    private record Pending(Selection old, String target, CompletableFuture<Void> future,
                           Consumer<String> notice, String warning) {}

    // In 26.4.1 vanilla can clear all selections during recovery and never complete the original future.
    private static void checkReload(Minecraft mc) {
        var job = pending;
        if (job == null || mc.gui.overlay() instanceof LoadingOverlay) return;
        pending = null;
        boolean ok = job.future.state() == java.util.concurrent.Future.State.SUCCESS
            && mc.getResourceManager().listPacks().anyMatch(p -> job.target.equals(p.packId()))
            && mc.getResourcePackRepository().getSelectedIds().containsAll(replaceSurface(job.old.active, job.target));
        if (ok) mc.options.save();
        else {
            retrySurface = true;
            job.old.restore(mc);
        }
        job.notice.accept(join(job.warning, ok ? "Surface 已加载" : "重载失败，已恢复原选择，请修复后再点应用"));
    }

    private static String join(String warning, String status) {
        return warning.isEmpty() ? status : warning + " · " + status;
    }
}
