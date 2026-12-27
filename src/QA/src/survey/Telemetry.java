package survey;

import com.google.gson.GsonBuilder;
import com.mojang.blaze3d.systems.RenderSystem;
import littoral.Config;
import net.irisshaders.iris.Iris;
import net.irisshaders.iris.api.v0.IrisApi;
import net.minecraft.client.Minecraft;
import net.minecraft.client.server.IntegratedServer;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Map;

/** QA-only observation of the isolated integrated server and submitted frames.
 * No file I/O, formatting, or per-frame allocations inside the sampling hooks. */
public final class Telemetry {
    private Telemetry() {}

    // start/stop, present and frame run on the renderer. Only the server and
    // window boundaries take the lock. An open tick is kept even across a boundary.
    private static Window active;
    private static long tickStart;
    private static boolean ticking;

    private record Clock(long monoNs, long epochNs, long uncertaintyNs) {
        static Clock now() {
            long a = System.nanoTime();
            var instant = Instant.now();
            long b = System.nanoTime();
            return new Clock(a + (b-a)/2, instant.getEpochSecond()*1_000_000_000L + instant.getNano(), b-a);
        }
    }
    private record Mark(String label, long elapsedNs) {}

    private static final class Window {
        final String name;
        final Path folder;
        final Map<String, Object> before;
        final ArrayList<Mark> marks = new ArrayList<>();
        final long[] presents = new long[65536], loops = new long[65536];
        final long[] starts = new long[8192], ends = new long[8192], budgets = new long[8192];
        final int[] ids = new int[8192];
        final boolean[] paused = new boolean[8192];
        final int[] rigid = new int[8192], launches=new int[8192], wet=new int[8192], age=new int[8192], kind=new int[8192];
        final long[] rigidNanos=new long[8192], explosions=new long[8192], totalBorn=new long[8192];
        Clock first, last;
        int submitted, returned, ticks, droppedFrames, droppedTicks, interrupted;
        boolean open;
        long openStart;
        Window(String name, Path folder, Minecraft m) {
            this.name = name;
            this.folder = folder;
            before = settings(m);
        }

        void save(Minecraft m) throws IOException {
            var info = new LinkedHashMap<String, Object>();
            info.put("scene", name);
            info.put("pid", ProcessHandle.current().pid());
            info.put("begin", first);
            info.put("end", last);
            info.put("startSettings", before);
            info.put("endSettings", settings(m));
            info.put("marks", marks);
            info.put("dropped", droppedFrames + droppedTicks);
            info.put("interruptedLoops", interrupted);
            info.put("presents", submitted);
            info.put("loops", returned);
            info.put("ticks", ticks);
            info.put("openTick", open);
            String file = "perf-" + name;
            long zero = first.monoNs();
            // The JSON sidecar is written last and certifies a completed CSV.
            try (var out = Files.newBufferedWriter(folder.resolve(file+".csv"), StandardOpenOption.CREATE_NEW)) {
                out.write("kind,start_ns,end_ns,tick,budget_ns,paused\n");
                for (int i=0; i<submitted; i++) out.write("present,"+(presents[i]-zero)+",,,,\n");
                for (int i=0; i<returned; i++) out.write("loop,"+(loops[i]-zero)+",,,,\n");
                for (int i=0; i<ticks; i++) {
                    out.write("tick,"+(starts[i]-zero)+","+(ends[i]-zero)+","+ids[i]+","+budgets[i]+","+paused[i]+"\n");
                }
                if (open) out.write("open_tick,"+(openStart-zero)+",,,,\n");
            }
            try(var extra=Files.newBufferedWriter(folder.resolve("activity-"+name+".csv"),StandardOpenOption.CREATE_NEW)){
                extra.write("tick,startNs,endNs,rigidObjects,newCells,rigidStepNs,totalCells,totalExplosions,weatherKind,weatherAge,wetColumns\n");
                for(int i=0;i<ticks;i++)extra.write(ids[i]+","+(starts[i]-zero)+","+(ends[i]-zero)+","+rigid[i]+","+launches[i]+","+rigidNanos[i]+","+totalBorn[i]+","+explosions[i]+","+kind[i]+","+age[i]+","+wet[i]+"\n");
            }
            var json = new GsonBuilder().setPrettyPrinting().create().toJson(info);
            Files.writeString(folder.resolve(file+".json"), json+"\n", StandardOpenOption.CREATE_NEW);
            System.out.println("[LW-PERF] "+name+" present="+submitted+" loops="+returned+" ticks="+ticks+" dropped="+(droppedFrames+droppedTicks));
        }
    }

    private static Map<String,Object> settings(Minecraft m) {
        var extra = new LinkedHashMap<String,Object>();
        var surface = m.gameRenderer.mainRenderTarget();
        var gpu = RenderSystem.getDevice().getDeviceInfo();
        extra.put("width", surface.width);
        extra.put("height", surface.height);
        extra.put("gpu", gpu.name());
        extra.put("gpuDriver", gpu.driverInfo());
        extra.put("backend", gpu.backendName());
        extra.put("view", m.options.renderDistance().get());
        extra.put("effectiveView", m.options.getEffectiveRenderDistance());
        extra.put("simulation", m.options.simulationDistance().get());
        extra.put("fpsLimit", m.options.framerateLimit().get());
        extra.put("activeFpsLimit", m.getFramerateLimitTracker().getFramerateLimit());
        extra.put("vsync", m.options.enableVsync().get());
        extra.put("gameMode", m.gameMode == null ? "unknown" : m.gameMode.getPlayerMode().name());
        extra.put("config", Config.current());
        extra.put("resources", new ArrayList<>(m.getResourcePackRepository().getSelectedIds()));
        extra.put("shaderActive", IrisApi.getInstance().isShaderPackInUse());
        extra.put("shaderPack", Iris.getCurrentPackName());
        extra.put("java", Runtime.version().toString());
        extra.put("maxHeapMiB", Runtime.getRuntime().maxMemory()/1048576);
        extra.put("processors", Runtime.getRuntime().availableProcessors());
        return extra;
    }

    public static void present() {
        var w = active;
        if (w == null) return;
        if (w.submitted < w.presents.length) w.presents[w.submitted++] = System.nanoTime();
        else w.droppedFrames++;
    }

    public static void frame() {
        var w = active;
        if (w == null) return;
        if (w.returned < w.loops.length) w.loops[w.returned++] = System.nanoTime();
        else w.droppedFrames++;
        var m = Minecraft.getInstance();
        if (m.player == null || m.level == null || m.isPaused() || m.gui.overlay() != null || m.gui.screen() != null) {
            w.interrupted++;
        }
    }

    public static synchronized void tickHead() {
        ticking = true;
        tickStart = System.nanoTime();
    }

    public static synchronized void tickReturn(IntegratedServer server) {
        long end = System.nanoTime();
        ticking = false;
        var w = active;
        if (w == null) return;
        if (w.ticks == w.starts.length) {
            w.droppedTicks++;
            return;
        }
        int i = w.ticks++;
        w.starts[i] = tickStart;
        w.ends[i] = end;
        w.ids[i] = server.getTickCount();
        w.budgets[i] = server.tickRateManager().nanosecondsPerTick();
        w.paused[i] = server.isPaused();
        w.rigid[i]=dynamics.Dynamics.moving();
        w.launches[i]=dynamics.Dynamics.created();
        w.rigidNanos[i]=dynamics.Dynamics.lastStepNanos();
        w.totalBorn[i]=dynamics.Dynamics.totalCreated();
        w.explosions[i]=dynamics.BlastTransfer.stats().events();
        var s=tempest.Tempest.serverStorm();
        w.age[i]=tempest.Tempest.serverAge();
        w.kind[i]=s==null?0:s.kind();
        w.wet[i]=s!=null && s.hydraulic()?s.basin().frame().wetCount():0;
    }

    public static void command(Minecraft m, String[] args, Path folder) throws IOException {
        if (!Boolean.getBoolean("lw.disposable")) throw new IllegalStateException("isolated QA only");
        switch (args[1]) {
            case "start" -> {
                if (active != null) throw new IllegalStateException("finish current perf window first");
                if (m.getSingleplayerServer() == null || m.player == null || m.isPaused()) {
                    throw new IllegalStateException("perf start requires active single-player world");
                }
                String name = args[2];
                if (name.equalsIgnoreCase("summary") || !name.matches("[a-zA-Z0-9_-]{1,60}"))
                    throw new IllegalArgumentException("invalid scene");
                if (Files.exists(folder.resolve("perf-"+name+".csv")) || Files.exists(folder.resolve("perf-"+name+".json"))) {
                    throw new IllegalStateException("scene already exists: "+name);
                }
                var window = new Window(name,folder,m);
                Clock.now(); // load timing classes outside the window
                synchronized (Telemetry.class) {
                    window.first = Clock.now();
                    active = window;
                }
            }
            case "mark" -> {
                if (active == null) throw new IllegalStateException("no active perf window");
                active.marks.add(new Mark(args[2],System.nanoTime()-active.first.monoNs()));
            }
            case "stop" -> {
                Window window;
                synchronized (Telemetry.class) {
                    if (active == null) throw new IllegalStateException("no active perf window");
                    window = active;
                    window.last = Clock.now();
                    active = null;
                    window.open = ticking;
                    window.openStart = tickStart;
                }
                window.save(m);
            }
            default -> throw new IllegalArgumentException("perf start <scene> | mark <event> | stop");
        }
    }
}
