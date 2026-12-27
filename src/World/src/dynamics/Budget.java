package dynamics;

import java.io.IOException;
import java.nio.file.*;
import java.util.Properties;
import littoral.Config;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.phys.Vec3;
import org.slf4j.LoggerFactory;

/** All mutable counters are owned by the integrated server. Only published samples cross threads. */
final class Budget {
    record Limits(int eventRadius, int chain, int eventScans, int eventBodies,
                  int tickScans, int tickBodies, int queue, int blasts) {
        private static int read(Properties p, String key, int fallback, int max) {
            try { return Math.clamp(Integer.parseInt(p.getProperty(key, "").strip()), 1, max); }
            catch (NumberFormatException ignored) { return fallback; }
        }

        static Limits parse(Properties p) {
            return new Limits(read(p, "eventRadius", 12, 32), read(p, "maxChainDistance", 24, 64),
                read(p, "maxScanPerEvent", 8192, 32768), read(p, "maxBodiesPerEvent", 96, 320),
                read(p, "maxScanPerTick", 2048, 8192), read(p, "maxBodiesPerTick", 24, 64),
                read(p, "maxQueuedEvents", 12, 32), read(p, "maxBlastsPerTick", 2, 8));
        }

        static Limits load() {
            Path file = FabricLoader.getInstance().getConfigDir().resolve("littoral-physics.properties");
            var p = new Properties();
            try {
                if (Files.notExists(file)) {
                    Files.createDirectories(file.getParent());
                    Files.writeString(file, """
                        # Littoral World 3.0 - integrated server structural budgets. Restart to reload.
                        # World body limit, player range and quality use littoral-world.properties.
                        eventRadius=12
                        maxChainDistance=24
                        maxScanPerEvent=8192
                        maxBodiesPerEvent=96
                        maxScanPerTick=2048
                        maxBodiesPerTick=24
                        maxQueuedEvents=12
                        maxBlastsPerTick=2
                        """, StandardOpenOption.CREATE_NEW);
                }
                try (var in = Files.newBufferedReader(file)) { p.load(in); }
            } catch (IOException | IllegalArgumentException ex) {
                p.clear();
                LoggerFactory.getLogger("Littoral").warn("Using default physics budgets", ex);
            }
            return parse(p);
        }
    }

    static Limits limits;
    private static int reads, created;
    static volatile int scannedLast, createdLast, peakScanned, peakCreated;
    static volatile long totalCreated, totalBlocked, totalLimited;

    static boolean busyTick() { return reads > 0 || created > 0; }

    static void publish() {
        scannedLast = reads;
        createdLast = created;
        peakScanned = Math.max(peakScanned, reads);
        peakCreated = Math.max(peakCreated, created);
        reads = created = 0;
    }

    static void clear() {
        reads = created = scannedLast = createdLast = peakScanned = peakCreated = 0;
        totalCreated = totalBlocked = totalLimited = 0;
    }

    static double scale(double rangeFraction, long nanos) {
        if (rangeFraction > 1 || nanos >= 100_000_000) return 0;
        double distance = rangeFraction > .75 ? .5 : rangeFraction > .5 ? .75 : 1;
        double load = nanos >= 65_000_000 ? .25 : nanos >= 45_000_000 ? .5 : nanos >= 35_000_000 ? .75 : 1;
        return distance * load;
    }

    final ServerLevel level;
    final Vec3 origin;
    final int bodyLimit;
    final boolean disaster;
    boolean blast;
    boolean hydraulic;
    private int scanned, launched;
    private double factor;

    Budget(ServerLevel level, Vec3 origin) {
        this(level, origin, limits.eventBodies, false);
    }

    Budget(ServerLevel level, Vec3 origin, int bodyLimit, boolean disaster) {
        this.level = level;
        this.origin = origin;
        this.bodyLimit = Math.min(bodyLimit, limits.eventBodies);
        this.disaster = disaster;
        refresh();
    }

    void refresh() {
        double nearest = Double.POSITIVE_INFINITY;
        for (var player : level.players()) nearest = Math.min(nearest, player.distanceToSqr(origin));
        factor = scale(Math.sqrt(nearest) / Config.current().radius(), level.getServer().getAverageTickTimeNanos());
    }

    boolean scan() {
        if (reads >= limits.tickScans * factor || scanned >= limits.eventScans * factor) {
            totalLimited++;
            return false;
        }
        reads++;
        scanned++;
        return true;
    }

    int slots() {
        var cfg = Config.current();
        if (disaster && cfg.disaster() < 2) return 0;
        int perTick = (int)(Math.min(8 * cfg.physics(), limits.tickBodies) * factor);
        int perEvent = (int)(bodyLimit * factor);
        int world = (int)(cfg.maxBodies() * factor);
        return Math.max(0, Math.min(Math.min(perTick - created, perEvent - launched), world - Dynamics.active()));
    }

    void launched() {
        launched++;
        created++;
        totalCreated++;
    }
}
