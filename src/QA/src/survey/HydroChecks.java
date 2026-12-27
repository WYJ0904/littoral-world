package survey;

import harbour.Settlements;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import littoral.Config;
import net.minecraft.core.*;
import net.minecraft.server.level.*;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.levelgen.Heightmap;
import survey.hydrocheck.*;
import tempest.Tempest;
import tempest.disaster.FloodDamage;
import tempest.shelter.Refuge;

/** Private integrated-server observer. Only explicit fixture commands alter the QA world. */
public final class HydroChecks {
    private static HydroChecks active;
    private static final List<LandSurvey.Checkpoint> sealed = new ArrayList<>();
    private final String label;
    private final ServerLevel world;
    private final Path dir;
    private final long start;
    private final int cx, cz, base;
    private final ArrayList<BufferedWriter> files = new ArrayList<>();
    private final BufferedWriter events;
    private final LandSurvey terrain;
    private final Wildlife animals;
    private final Gauges gauges;
    private Barrier dam;
    private BarrierInteraction dock;
    private String phase = "";
    private long lastTick = -1, ticks, skipped, nanos, peakNanos;

    private static void log(String s) { System.out.println("[HydroQA] " + s); }
    private BufferedWriter open(String name) throws IOException {
        var out = Files.newBufferedWriter(dir.resolve(name + ".csv"), StandardOpenOption.CREATE_NEW);
        files.add(out);
        return out;
    }
    private void note(String s) throws IOException {
        long t = world.getGameTime();
        log(label + " tick=" + t + " " + s);
        events.write(t + "," + world.getServer().getTickCount() + "," + Tempest.serverAge() + ",\"" +
                s.replace("\"", "\"\"") + "\"\n");
        events.flush();
    }
    private HydroChecks(ServerPlayer p, String[] a) throws IOException {
        if ((a.length != 3 && a.length != 5) || !a[2].matches("[A-Za-z0-9_-]{1,48}"))
            throw new IllegalArgumentException("hydro start LABEL [X Z]");
        label = a[2];
        world = p.level();
        start = world.getGameTime();
        cx = a.length == 5 ? Integer.parseInt(a[3]) : p.getBlockX();
        cz = a.length == 5 ? Integer.parseInt(a[4]) : p.getBlockZ();
        if (Math.hypot(cx - p.getX(), cz - p.getZ()) > 100 || !world.hasChunkAt(cx, cz))
            throw new IllegalArgumentException("centre must be loaded and nearby");
        var port = nearestPort(cx, cz);
        int surface = world.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, cx, cz);
        base = port == null ? surface : port.center().getY() + 1;
        dir = Files.createDirectory(Lab.dir.resolve("hydro-" + label));
        try {
            events = open("events");
            events.write("gameTick,serverTick,stormAge,event\n");
            note("START seed=" + world.getSeed() + " centre=" + cx + "," + cz + " base=" + base +
                    " surface=" + surface + " nearbySurveyPort=" + port + " " + Config.current());
            if (port != null) note(coast(world, port));
            terrain = new LandSurvey(world, cx, base, cz, port, open("changes"));
            animals = new Wildlife(world, cx, base, cz, open("entities"), open("subjects"));
            gauges = new Gauges(world, cx, cz, open("frames"), open("gauges"));
            note("BASELINE " + terrain.baseline() + " " + animals.inventory());
        } catch (IOException | RuntimeException ex) {
            close();
            throw ex;
        }
    }
    private static Settlements.Found nearestPort(int x, int z) {
        return Lab.found.getOrDefault("PORT", List.of()).stream().filter(site ->
                Math.hypot(site.center().getX() - x, site.center().getZ() - z) <= 63)
                .min(Comparator.comparingDouble(site -> Math.hypot(site.center().getX() - x,
                        site.center().getZ() - z))).orElse(null);
    }
    private static String coast(ServerLevel w, Settlements.Found port) {
        var sea = port.rotation().rotate(Direction.SOUTH);
        var text = new StringBuilder("COAST shoreward=").append(sea.getOpposite().getName());
        int found = 0;
        for (int offset : new int[]{7,-7,8,-8,6,-6}) for (int d : new int[]{14,16,18}) {
            var q = port.center().relative(sea,d).relative(sea.getCounterClockWise(),offset);
            int count = 0;
            for (int x = q.getX()-2; x <= q.getX()+2; x++) for (int z = q.getZ()-2; z <= q.getZ()+2; z++) {
                var chunk = w.getChunkSource().getChunkNow(x >> 4, z >> 4);
                if (chunk == null) continue;
                int y = chunk.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z);
                if (Math.abs(y + 1 - w.getSeaLevel()) > 1) continue;
                var b = chunk.getBlockState(new BlockPos(x,y,z));
                if (b.is(Blocks.WATER) && b.getFluidState().isSource()) count++;
            }
            if (count != 25) continue;
            text.append(" open5x5=").append(q.getX()).append(',').append(q.getZ());
            if (++found == 2) return text.toString();
            break;
        }
        return text.toString();
    }
    private void close() {
        if (dock != null) {
            log(dock.release());
            dock = null;
        }
        for (var file : files) try { file.close(); }
        catch (IOException ex) { log("CLOSE_FAILED " + label + " " + ex); }
    }
    private void observe(ServerPlayer p) throws IOException {
        long t = world.getGameTime();
        if (t == lastTick) return;
        if (lastTick >= 0 && t > lastTick + 1) skipped += t - lastTick - 1;
        lastTick = t;
        long begin = System.nanoTime();
        var s = Tempest.serverStorm();
        int age = Tempest.serverAge();
        if (s != null && (s.kind() != 4 || s.basin() == null)) s = null;
        var frame = s == null ? null : s.basin().frame();
        String next = s == null ? "idle" : s.draining() ? "drain" : age < s.warningTicks() ? "warning" : "active";
        if (!phase.equals(next)) {
            phase = next;
            note("PHASE " + next + (s == null ? "" : " id=" + s.basin().id() + " origin=" + s.x() + "," +
                    s.y() + "," + s.z() + " duration=" + s.duration() + " strength=" + s.strength() +
                    " rise=" + s.rise() + " compound=" + s.compound() + " source=" + s.basin().source() + " inlet=" +
                    s.basin().originX() + "," + s.basin().originY() + "," + s.basin().originZ()) + " " + Config.current());
        }
        gauges.observe(s, age, frame, dam);
        animals.observe(age, frame);
        terrain.observe(frame);
        if ((t - start) % 100 == 0) {
            note("PULSE " + gauges.summary() + " " + animals.summary() + " " +
                    FloodDamage.diagnostics() + " " + Refuge.diagnostics() +
                    (s == null ? "" : " " + s.basin().diagnostics()));
            for (var f : files) f.flush();
        }
        // A stroke follows this tick's readings. The next committed frame can then be
        // compared directly against the previous world height and the action receipt.
        if (dock != null) {
            String receipt = dock.tick(p);
            if (receipt != null) note(receipt);
        }
        long dt = System.nanoTime() - begin;
        ticks++;
        nanos += dt;
        peakNanos = Math.max(peakNanos, dt);
    }
    private void undock() throws IOException {
        if (dock == null) return;
        String result = dock.release();
        dock = null;
        note(result);
    }
    private void sample(boolean stop) throws IOException {
        if (stop) undock();
        if (stop && dam != null && dam.remaining() != 0) note(dam.restore());
        var checkpoint = terrain.checkpoint(label, dir, stop);
        note((stop ? "STOP " : "SAMPLE ") + "ticks=" + ticks + " skipped=" + skipped +
                " meanObserverMs=" + nanos * 1e-6 / Math.max(ticks, 1) + " maxObserverMs=" + peakNanos * 1e-6 +
                " " + gauges.summary() + " " + animals.summary() + " " + checkpoint.summary() +
                " config=" + Config.current() + " " + Tempest.diagnostics());
        if (stop) {
            animals.finish(open("outcomes"));
            sealed.add(checkpoint);
        }
        for (var f : files) f.flush();
        if (stop) {
            close();
            active = null;
        }
    }
    private static boolean eligible(ServerPlayer p) {
        var level = p.level();
        var server = level.getServer();
        return Boolean.getBoolean("lw.disposable") && server.isSingleplayer() && !server.isPublished() &&
                server.getPlayerCount() == 1 && level.dimension() == Level.OVERWORLD &&
                server.overworld() == level && server.isSameThread();
    }
    public static void run(ServerPlayer p, String[] a) {
        try {
            if (!eligible(p)) throw new IllegalStateException("private disposable integrated overworld only");
            if (a.length < 2) throw new IllegalArgumentException("coast|start|stock|sample|dam|dock|wall|raise|dig|undock|breach|restore|stop|verify");
            if (a[1].equals("coast")) {
                var port = nearestPort(p.getBlockX(), p.getBlockZ());
                log(port == null ? "COAST no nearby survey port" : coast(p.level(), port));
                return;
            }
            if (a[1].equals("verify")) {
                if (sealed.isEmpty()) log("VERIFY no sealed observation in this process");
                for (var item : sealed) log("VERIFY " + item.verify(p.level()));
                return;
            }
            if (a[1].equals("start")) {
                if (active != null) throw new IllegalStateException("stop previous observation first");
                active = new HydroChecks(p, a);
                return;
            }
            var c = active;
            if (c == null || c.world != p.level()) throw new IllegalStateException("no active observation");
            switch (a[1]) {
                case "stock" -> c.note(c.animals.stock(a.length > 2 ? Integer.parseInt(a[2]) : 4));
                case "dam" -> {
                    if (c.dam != null) throw new IllegalStateException("one barrier per observation");
                    if (a.length > 4 || a.length == 4 && !a[3].equals("low"))
                        throw new IllegalArgumentException("dam [direction] [low]");
                    c.dam = Barrier.place(c.world, c.cx, c.base, c.cz, a.length > 2 ? a[2] : "auto", a.length == 4);
                    c.gauges.addBarrier(c.dam);
                    c.note(c.dam.summary());
                }
                case "wall" -> {
                    if (c.dam == null) throw new IllegalStateException("no test barrier");
                    c.note(c.dam.report());
                }
                case "dock" -> {
                    if (c.dam == null || c.dock != null) throw new IllegalStateException("need a barrier and no active dock");
                    var dock = new BarrierInteraction(p, c.dam);
                    var pos = dock.pose();
                    Lab.travel(p, pos.x, pos.y, pos.z, dock.yaw(), 90);
                    c.dock = dock;
                    c.note(dock.arm());
                }
                case "raise", "dig" -> {
                    if (c.dock == null) throw new IllegalStateException("hydro dock first");
                    c.note(c.dock.queue(a[1].equals("raise"), a.length > 2 ? Integer.parseInt(a[2]) : 1));
                }
                case "undock" -> c.undock();
                case "breach", "restore" -> {
                    if (c.dam == null) throw new IllegalStateException("no test barrier");
                    c.undock();
                    c.note(a[1].equals("restore") ? c.dam.restore() :
                            c.dam.breach(a.length > 2 ? Integer.parseInt(a[2]) : 3));
                }
                case "sample" -> c.sample(false);
                case "stop" -> c.sample(true);
                default -> throw new IllegalArgumentException("unknown hydro subcommand " + a[1]);
            }
        } catch (IOException | RuntimeException ex) {
            log("COMMAND_FAILED " + Arrays.toString(a) + " " + ex);
            ex.printStackTrace();
        }
    }
    public static void tick(ServerPlayer p) {
        var c = active;
        if (c == null) return;
        try {
            if (!eligible(p) || p.level() != c.world) throw new IllegalStateException("world changed");
            c.observe(p);
        } catch (IOException | RuntimeException ex) {
            log("OBSERVER_FAILED " + c.label + " " + ex);
            ex.printStackTrace();
            c.close();
            active = null;
        }
    }
}
