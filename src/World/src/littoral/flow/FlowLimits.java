package littoral.flow;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Properties;
import net.fabricmc.loader.api.FabricLoader;
import org.slf4j.LoggerFactory;

record FlowLimits(int radius, int updates, int cells, int queue, int wakes, int contacts, int samples, int idle) {
    private static int read(Properties p, String key, int fallback, int min, int max) {
        try { return Math.clamp(Integer.parseInt(p.getProperty(key, "").strip()), min, max); }
        catch (NumberFormatException ex) { return fallback; }
    }

    static FlowLimits parse(Properties p) {
        return new FlowLimits(read(p, "radius", 40, 4, 64),
            read(p, "maxUpdatesPerTick", 240, 4, 512),
            read(p, "maxActiveCells", 1536, 16, 4096),
            read(p, "maxQueuedCells", 768, 16, 2048),
            read(p, "maxWakesPerTick", 96, 1, 256),
            read(p, "maxContactsPerTick", 512, 1, 2048),
            read(p, "maxBoatSamplesPerTick", 96, 1, 256),
            read(p, "idleTicks", 120, 10, 600));
    }

    static FlowLimits load() {
        Path file = FabricLoader.getInstance().getConfigDir().resolve("littoral-flow.properties");
        var p = new Properties();
        try {
            if (Files.notExists(file)) {
                Files.createDirectories(file.getParent());
                Files.writeString(file, """
                    # Littoral World 3.0 - water and lava. Restart to reload.
                    # fluids=0 disables the overlay. Profiles limit radius and work further.
                    radius=40
                    maxUpdatesPerTick=240
                    maxActiveCells=1536
                    maxQueuedCells=768
                    maxWakesPerTick=96
                    maxContactsPerTick=512
                    maxBoatSamplesPerTick=96
                    idleTicks=120
                    """, StandardOpenOption.CREATE_NEW);
            }
            try (var input = Files.newBufferedReader(file)) { p.load(input); }
        } catch (IOException | IllegalArgumentException ex) {
            p.clear();
            LoggerFactory.getLogger("Littoral").warn("Using default water and lava budgets", ex);
        }
        return parse(p);
    }

    int range(int quality) {
        return quality <= 0 ? 0 : Math.max(4, radius * (1 + 3 * quality) / 10);
    }

    int budget(int quality, long nanos) {
        if (quality <= 0 || nanos >= 100_000_000) return 0;
        int work = Math.max(1, updates * quality / 3);
        if (nanos >= 65_000_000) return Math.max(1, work / 4);
        if (nanos >= 45_000_000) return Math.max(1, work / 2);
        if (nanos >= 35_000_000) return Math.max(1, work * 3 / 4);
        return work;
    }
}
