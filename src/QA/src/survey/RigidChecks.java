package survey;

import java.util.*;
import littoral.Config;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.gamerules.GameRules;
import survey.rigidcheck.Trial;

/** Disposable integrated-world QA. The client reads only the two volatile status values. */
public final class RigidChecks {
    private static final List<String> ALL = List.of("iron", "braced", "overload", "tnt", "safe", "creeper", "stress");
    private static volatile RigidChecks session;
    private static volatile String current = "";
    private final Queue<String> queue = new ArrayDeque<>();
    private final ServerPlayer owner;
    private final long started;
    private volatile Trial trial;
    private int wait, passed, failed;

    public static boolean busy() { return session != null; }
    public static String caseName() { return current; }
    public static void resetOnStop() { session = null; current = ""; }
    /** Real first charge only. The client can arm a timer without polling any server-owned entity. */
    public static int firstFuse() {
        var s=session;
        var t=s==null?null:s.trial;
        return t==null?-1:t.firstFuse();
    }
    public static boolean collapseReady() {
        var s=session;
        var t=s==null?null:s.trial;
        return t!=null && t.collapseReady();
    }
    public static void log(String message) { System.out.println("[RigidQA] " + message); }

    static {
        // Observe the native explosion BEFORE the production end-of-server-tick contact solve.
        ServerTickEvents.END_LEVEL_TICK.register(level -> {
            var s=session;
            if (s!=null && s.trial!=null) s.trial.endLevel(level);
        });
        ServerEntityEvents.ENTITY_UNLOAD.register((entity,level) -> {
            var s=session;
            if (s!=null && s.trial!=null && entity instanceof ItemEntity item) s.trial.discarded(level,item);
        });
    }

    private RigidChecks(ServerPlayer player, String command) {
        owner = player;
        started = player.level().getGameTime();
        queue.addAll(command.equals("all") ? ALL : List.of(command));
    }

    private static boolean eligible(ServerPlayer p) {
        var server = p.level().getServer();
        return Boolean.getBoolean("lw.disposable") && server.isSingleplayer() && !server.isPublished()
            && server.getPlayerCount() == 1 && p.isAlive() && p.gameMode() == GameType.SURVIVAL
            && Config.current().physics() > 0 && p.level().getGameRules().get(GameRules.BLOCK_DROPS);
    }

    public static void run(ServerPlayer p, String[] a) {
        if (session != null) { log("BUSY " + current); return; }
        if (a.length != 2 || !(a[1].equals("all") || a[1].equals("blast") || a[1].equals("tower") || ALL.contains(a[1]))) {
            log("usage rigid all|blast|tower|" + String.join("|", ALL));
            return;
        }
        if (!eligible(p)) { log("BLOCKED requires disposable single survival game with drops and physics enabled"); return; }
        session = new RigidChecks(p, a[1]);
        log("BEGIN " + a[1] + " t=" + session.started + " player=" + p.position() + " config=" + Config.current()
            + " automated positioning and survival useItemOn, real tools and native fuses");
    }

    public static void tick(ServerPlayer p) {
        RigidChecks checks = session;
        if (checks == null) return;
        try {
            if (checks.owner != p || !eligible(p)) throw new IllegalStateException("player or game changed");
            if (!p.level().getServer().isPaused() && p.level().getServer().tickRateManager().runsNormally())
                checks.step();
        } catch (RuntimeException ex) {
            log("ABORT " + current + " " + ex);
            ex.printStackTrace();
            if (checks.trial != null && checks.owner == p) checks.trial.restore();
            current = "";
            session = null;
        }
    }

    private void step() {
        if (trial == null) {
            if (queue.isEmpty()) {
                log("DONE passed=" + passed + " failed=" + failed + " ticks=" + (owner.level().getGameTime() - started));
                session = null;
                return;
            }
            if (!Trial.idle(owner.level())) {
                if (++wait > 400) throw new IllegalStateException("world not idle");
                return;
            }
            wait = 0;
            var next = queue.remove();
            trial = new Trial(owner, next, null);
            current = next;
        }
        if (!trial.tick()) return;
        trial.restore();
        if (trial.passed()) passed++; else failed++;
        if (current.equals("safe") && "creeper".equals(queue.peek()) && trial.passed()) {
            var next = queue.remove();
            trial = new Trial(owner, next, trial);
            current = next;
        } else {
            current = "";
            trial = null;
        }
    }
}
