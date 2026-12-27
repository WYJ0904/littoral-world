package survey.hydrocheck;

import java.io.*;
import java.util.*;
import littoral.Config;
import net.minecraft.core.*;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.levelgen.Heightmap;
import tempest.*;

/** Fixed physical coordinates. Solver bed and actual world heights are recorded independently. */
public final class Gauges {
    private record Gauge(String name, int x, int z) {}
    private final List<Gauge> probes = new ArrayList<>();
    private final ServerLevel level;
    private final Writer frames, readings;
    private int maxWet, wet, wentWet;
    private float maxDepth, maxSpeed, right, left, upstream, downstream, gap;
    private long firstWet = -1, lastWet = -1;
    private String stage = "natural";
    public Gauges(ServerLevel level, int x, int z, Writer frames, Writer readings) throws IOException {
        this.level = level;
        this.frames = frames;
        this.readings = readings;
        frames.write("tick,serverTick,eventId,age,warning,draining,disaster,physics,severity,revision,frameAge,wetColumns,stage,upstreamDepth,gapDepth,downstreamDepth,leftDepth,rightDepth,serverMeanMs,sourceType,volume,residual,maxDepth,minX,maxX,minZ,maxZ\n");
        readings.write("tick,age,stage,probe,x,z,worldTop,bed,wet,surface,depth,flowX,flowZ,normalFlow\n");
        probes.add(new Gauge("centre", x, z));
        for (var d : Direction.Plane.HORIZONTAL) {
            for (int r : new int[]{3, 6, 9, 12, 18, 24, 32, 40, 47})
                probes.add(new Gauge(d.getName() + r, x + r * d.getStepX(), z + r * d.getStepZ()));
        }
    }
    public void addBarrier(Barrier dam) {
        int side = dam.half + 1;
        add(dam, "fore", -3, 0);
        add(dam, "up", -1, 0);
        add(dam, "gap", 0, 0);
        add(dam, "down", 1, 0);
        add(dam, "tail", 3, 0);
        add(dam, "far", 6, 0);
        for (int i : new int[]{-1,1}) {
            String sign = i < 0 ? "left" : "right";
            add(dam, sign + "Crest", 0, i * dam.half);
            add(dam, sign + "Front", -1, i * side);
            add(dam, sign, 0, i * side);
            add(dam, sign + "Back", 1, i * side);
            add(dam, sign + "Return", 2, i * (dam.half - 1));
        }
    }
    private void add(Barrier dam, String name, int along, int across) {
        var p = dam.point(along, across);
        probes.add(new Gauge(name, p.getX(), p.getZ()));
    }
    public void observe(Storm s, int age, Basin.Frame f, Barrier dam) throws IOException {
        long tick = level.getGameTime();
        stage = dam == null ? "natural" : dam.stage();
        wet = f == null ? 0 : f.wetCount();
        if (wet > 0) {
            if (firstWet < 0) firstWet = tick;
            lastWet = tick;
            maxWet = Math.max(maxWet, wet);
        }
        String prefix = tick + "," + age + "," + stage + ",";
        for (int i = 0; i < probes.size() + (s == null ? 0 : 1); i++) {
            var g = i < probes.size() ? probes.get(i) : new Gauge("inlet", s.basin().originX(), s.basin().originZ());
            int x = g.x, z = g.z;
            var chunk = level.getChunkSource().getChunkNow(x >> 4, z >> 4);
            double top = chunk == null ? Double.NaN : chunk.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z) + 1;
            boolean w = f != null && f.wet(x, z);
            float bed = f == null ? Float.NaN : f.bed(x, z);
            float depth = f == null ? 0 : f.depth(x, z);
            float surface = w ? f.surface(x, z) : Float.NaN;
            float vx = w ? f.flowX(x, z) : 0, vz = w ? f.flowZ(x, z) : 0;
            float normal = dam == null ? Float.NaN : vx * dam.face.getStepX() + vz * dam.face.getStepZ();
            if (w) {
                wentWet++;
                maxDepth = Math.max(depth, maxDepth);
                maxSpeed = Math.max(maxSpeed, (float) Math.hypot(vx, vz));
            }
            readings.write(prefix + g.name + "," + x + "," + z + "," + top + "," + bed + "," + w + "," +
                    surface + "," + depth + "," + vx + "," + vz + "," + normal + "\n");
            switch (g.name) {
                case "up" -> upstream = depth;
                case "gap" -> gap = depth;
                case "down" -> downstream = depth;
                case "right" -> right = depth;
                case "left" -> left = depth;
            }
        }
        var c = Config.current();
        var server = level.getServer();
        frames.write(tick + "," + server.getTickCount() + "," + (s == null ? -1 : s.basin().id()) + "," + age +
                "," + (s != null && age < s.warningTicks()) + "," + (s != null && s.draining()) + "," +
                c.disaster() + "," + c.physics() + "," + c.severity() + "," + (f == null ? -1 : f.revision()) +
                "," + (f == null ? -1 : f.age()) + "," + wet + "," + stage + "," + upstream + "," + gap +
                "," + downstream + "," + left + "," + right + "," + server.getAverageTickTimeNanos() * 1e-6 +
                (f == null ? ",idle,0,0,0,,,,": "," + s.basin().source() + "," + f.volume() + "," + f.residual() +
                    "," + f.maxDepth() + "," + f.minX() + "," + f.maxX() + "," + f.minZ() + "," + f.maxZ()) + "\n");
    }
    public String summary() {
        return "stage=" + stage + " wetColumns=" + wet + " peakWetColumns=" + maxWet + " firstWet=" + firstWet +
                " lastWet=" + lastWet + " wetProbeTicks=" + wentWet + " probePeakDepth=" + maxDepth +
                " probePeakSpeed=" + maxSpeed + (stage.equals("natural") ? "" :
                " dam[up,gap,down,left,right]=" + upstream + "," + gap + "," + downstream + "," + left + "," + right);
    }
}
