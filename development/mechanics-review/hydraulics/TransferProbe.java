package tempest.disaster;
import java.util.*;
import dynamics.rigid.RigidBody;
import dynamics.structure.Frame;
import dynamics.structure.Frame.Member;
import dynamics.structure.Frame.Point;
import org.joml.Vector3d;
import tempest.disaster.DamageBudget.Kind;
import tempest.disaster.HydraulicStress.Material;

public final class TransferProbe {
    record Vec3(double x,double y,double z){
        static final Vec3 ZERO=new Vec3(0,0,0);
        static Vec3 atCenterOf(BlockPos p){return new Vec3(p.getX+.5,p.getY+.5,p.getZ+.5);}
        double distanceToSqr(Vec3 p){return subtract(p).dot(subtract(p));}
        Vec3 scale(double k){return new Vec3(x*k,y*k,z*k);}
        Vec3 add(double a,double b,double c){return new Vec3(x+a,y+b,z+c);}
        Vec3 subtract(Vec3 a){return add(-a.x,-a.y,-a.z);}
        Vec3 cross(Vec3 a){return new Vec3(y*a.z-z*a.y,z*a.x-x*a.z,x*a.y-y*a.x);}
        double dot(Vec3 a){return x*a.x+y*a.y+z*a.z;}
        boolean isFinite(){return Double.isFinite(x)&&Double.isFinite(y)&&Double.isFinite(z);}
    }
    record BlockPos(int getX,int getY,int getZ){
        BlockPos relative(Direction d,int n){return new BlockPos(getX+n*d.x,getY+n*d.y,getZ+n*d.z);}
        BlockPos relative(Direction d){return relative(d,1);}
        BlockPos below(){return relative(Direction.DOWN);} BlockPos above(){return relative(Direction.UP);}
        BlockPos immutable(){return this;}
        static long asLong(int x,int y,int z){return 0;}
        double distSqr(BlockPos p){return Math.pow(getX-p.getX,2)+Math.pow(getY-p.getY,2)+Math.pow(getZ-p.getZ,2);}
    }
    enum Direction {
        EAST(1,0,0),WEST(-1,0,0),NORTH(0,0,-1),SOUTH(0,0,1),UP(0,1,0),DOWN(0,-1,0);
        final int x,y,z;
        Direction(int x,int y,int z){this.x=x;this.y=y;this.z=z;}
        Direction getOpposite(){return values()[ordinal()^1];}
        int getStepX(){return x;}int getStepZ(){return z;}
        Direction getAxis(){return this;} boolean isHorizontal(){return y==0;}
    }
    static final Direction[] FACES=Direction.values();
    static final Direction[] SIDES={Direction.WEST,Direction.EAST,Direction.NORTH,Direction.SOUTH};
    static class Block {
        static final int UPDATE_ALL=3;
        Object asItem(){return this;}
        BlockState defaultBlockState(){return this==Blocks.AIR?AIR:TIMBER;}
        static BlockState pushEntitiesUp(BlockState a, BlockState b,ServerLevel l,BlockPos p){throw new AssertionError();}
    }
    interface BlockGetter{} static class StairBlock extends Block {static final int WATERLOGGED=0;}
    static class FallingBlock extends Block{}
    static final class Blocks {static final Block AIR=new Block(),WATER=new Block(),FARMLAND=new Block(),DIRT=new Block(),PLANK=new Block(),LAVA=new Block(),CHEST=new Block(),TNT=new Block(),NETHER_PORTAL=new Block(),REDSTONE_WIRE=new Block();}
    static final class Items {static final Object AIR=new Object();}
    enum BlockTags {PLANKS,LOGS,LEAVES,RAILS,BEDS,DOORS}
    enum Fluids {WATER,LAVA,EMPTY}
    enum FluidTags {WATER}
    record Fluid(Fluids kind) {
        boolean is(Fluids k){return kind==k;}boolean is(FluidTags t){return kind==Fluids.WATER;}
        boolean isEmpty(){return kind==Fluids.EMPTY;}
    }
    record BlockState(Block getBlock,Fluid getFluidState){
        boolean isAir(){return getBlock==Blocks.AIR;}
        boolean is(Block b){return getBlock==b;}
        boolean is(BlockTags t){return t==BlockTags.PLANKS&&getBlock==Blocks.PLANK;}
        boolean isSignalSource(){return false;}
        boolean hasBlockEntity(){return getBlock==Blocks.CHEST;}
        boolean getValue(int key){return false;} boolean isCollisionShapeFullBlock(BlockGetter l,BlockPos p){return getBlock==Blocks.PLANK;}
        boolean isFaceSturdy(ServerLevel l,BlockPos p,Direction d){return getBlock==Blocks.PLANK||getBlock==Blocks.DIRT;}
    }
    static final BlockState AIR=new BlockState(Blocks.AIR,new Fluid(Fluids.EMPTY)), TIMBER=new BlockState(Blocks.PLANK,new Fluid(Fluids.EMPTY)), WATER=new BlockState(Blocks.WATER,new Fluid(Fluids.WATER)), LAVA=new BlockState(Blocks.LAVA,new Fluid(Fluids.LAVA)), CHEST=new BlockState(Blocks.CHEST,new Fluid(Fluids.EMPTY));
    static final class GameRules {static final int BLOCK_DROPS=1,ENTITY_DROPS=2;boolean allowed=true;boolean get(int k){return allowed;}}
    static class LevelAccessor {
        final Map<BlockPos,BlockState> states=new HashMap<>();
        int writes,refuseAt=-1;
        BlockState getBlockState(BlockPos p){return states.getOrDefault(p,AIR);}
        boolean setBlock(BlockPos p,BlockState state,int flags){
            if(++writes==refuseAt)return false;
            states.put(p,state);return true;
        }
    }
    static final class ServerLevel extends LevelAccessor implements BlockGetter {
        final GameRules rules=new GameRules();final BodyStore data=new BodyStore();long tickNanos;
        boolean loaded=true;
        boolean isInsideBuildHeight(BlockPos p){return true;} GameRules getGameRules(){return rules;}
        Fluid getFluidState(BlockPos p){return getBlockState(p).getFluidState();}
        ServerLevel getDataStorage(){return this;} BodyStore computeIfAbsent(int ignored){return data;}
        ServerLevel getServer(){return this;} long getAverageTickTimeNanos(){return tickNanos;}
        List<ServerLevel> players(){return List.of(this);} double distanceToSqr(Vec3 p){return 0;}
        boolean setBlock(BlockPos p,BlockState state,int flags,int depth){throw new AssertionError();}
        boolean destroyBlock(BlockPos p,boolean drop,Object who,int depth){
            if(drop||getBlockState(p)!=FOOT)throw new AssertionError("unexpected destruction");
            return setBlock(p,AIR,3);
        }
    }
    record Config(int disaster,int physics,int radius,int maxBodies) {
        static Config cfg=new Config(3,2,48,192);static Config current(){return cfg;}
    }
    static final class Budget {
        record Limits(int tickScans,int eventScans,int tickBodies,int eventBodies){int chain(){return 24;} int eventRadius(){return 12;}}
        static Limits limits;
        static int reads,created,scannedLast,createdLast,peakScanned,peakCreated;
        static long totalCreated,totalLimited;
        final ServerLevel level;final Vec3 origin;final int bodyLimit;final boolean disaster;
        boolean hydraulic;int scanned,launched;double factor;
        static double scale(double rangeFraction, long nanos) {
        if (rangeFraction > 1 || nanos >= 100_000_000) return 0;
        double distance = rangeFraction > .75 ? .5 : rangeFraction > .5 ? .75 : 1;
        double load = nanos >= 65_000_000 ? .25 : nanos >= 45_000_000 ? .5 : nanos >= 35_000_000 ? .75 : 1;
        return distance * load;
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
        static void publish() {
        scannedLast = reads;
        createdLast = created;
        peakScanned = Math.max(peakScanned, reads);
        peakCreated = Math.max(peakCreated, created);
        reads = created = 0;
    }
    }
    static class BodyStore {
        static final int TYPE=1,MAX_PARTS=16,HARD_LIMIT=320;
        record Cell(long key,BlockPos source,BlockState state,boolean recoverable){
            RigidBody.Part part(){return new RigidBody.Part(key,source.getX,source.getY,source.getZ,1,.56,.17,.8);}
        }
        record Drop(BlockState state,Vec3 point,Vec3 velocity){}
        final List<RigidBody> bodies=new ArrayList<>();final Map<Long,Cell> cells=new HashMap<>();
        final ArrayDeque<Drop> pending=new ArrayDeque<>();
        static Vector3d vector(Vec3 a){return new Vector3d(a.x,a.y,a.z);}
        int size(){return cells.size()+pending.size();} int recovering(){return 0;}void setDirty(){}
    }
    static final BlockState FOOT=new BlockState(Blocks.DIRT,new Fluid(Fluids.EMPTY));
    static class BlockTransfer extends BodyStore {
        static final int QUIET=1;
        static boolean neighborsLoaded(ServerLevel l,BlockPos p){return l.loaded;}
        void notifyRemoved(List<Cell> cells){}
        static boolean take(LevelAccessor level, BodyStore data, List<Cell> cells, Vec3 velocity,
                        Vec3 spin, boolean alreadyCleared) {
        var body = new RigidBody(cells.stream().map(Cell::part).toList());
        body.restore(body.position(), body.rotation(), BodyStore.vector(velocity), BodyStore.vector(spin), 0, 0);
        var air = Blocks.AIR.defaultBlockState();
        int attempted = 0;
        boolean committed = false;
        try {
            if (!alreadyCleared) {
                for (var cell : cells) {
                    var p = cell.source();
                    if (level.getBlockState(p) != cell.state()) return false;
                    attempted++;
                    if (!level.setBlock(p, air, QUIET) || level.getBlockState(p) != air) return false;
                }
            }
            for (var cell : cells) data.cells.put(cell.key(), cell);
            data.bodies.add(body);
            data.setDirty();
            committed = true;
            return true;
        } finally {
            if (!committed) {
                for (int i = attempted - 1; i >= 0; i--) {
                    var cell = cells.get(i);
                    var p = cell.source();
                    if (level.getBlockState(p) == air) level.setBlock(p, cell.state(), QUIET);
                    // Never replace a third party's block if a write hook took the vacated spot.
                    if (level.getBlockState(p) != cell.state()) {
                        data.pending.addLast(new Drop(cell.state(), Vec3.atCenterOf(p), Vec3.ZERO));
                        data.setDirty();
                    }
                    // Quiet writes still schedule a vanilla block update. No direct packet went
                    // out during admission, so a rejected transaction never flashes a source hole.
                }
            }
        }
    }
        static boolean connected(Set<BlockPos> sources) {
        var unseen = new HashSet<>(sources);
        var queue = new ArrayDeque<BlockPos>();
        BlockPos first = sources.iterator().next();
        unseen.remove(first);
        queue.add(first);
        while (!queue.isEmpty()) {
            var p = queue.removeFirst();
            for (var d : Direction.values()) {
                var next = p.relative(d);
                if (unseen.remove(next)) queue.addLast(next);
            }
        }
        return unseen.isEmpty();
    }
    }
    static class MotionWorld {
        final BodyStore data;final BlockTransfer transfer=new BlockTransfer();
        MotionWorld(ServerLevel l,BodyStore data){this.data=data;}
    }
    static class WindLoad { record Gust(){Vec3 pressure(BlockPos p,Map<BlockPos,BlockState> a){return Vec3.ZERO;}}}
    static class Solver {
        static final Direction[] DIR=Direction.values();
        static boolean crafted(BlockState s){return s==TIMBER;}
        record Material(double mass,double cohesion){static Material of(BlockState state){return new Material(1,.8);}}
        private record Check(Budget budget, Map<BlockPos, BlockState> removed, BlockPos added, BlockState expected,
                         WindLoad.Gust gust, boolean deferred) {}
        private static final class Survey {
        private final Check job;
        private final Budget budget;
        private final ServerLevel level;
        private final Map<BlockPos, BlockState> live = new HashMap<>(), missing = new HashMap<>();
        private final Map<Point, Member> prior = new LinkedHashMap<>(), current = new LinkedHashMap<>();
        private final Map<Point, Double> bearings = new HashMap<>();
        private final Set<BlockPos> seen = new HashSet<>();
        private final Deque<BlockPos> todo = new ArrayDeque<>();
        private boolean oversized, local;

        Survey(Check job) {
            this.job = job;
            budget = job.budget;
            level = budget.level;
        }

        private BlockState read(BlockPos p) {
            var known = live.get(p);
            if (known != null) return known;
            if (!Dynamics.available(level, p) || !budget.scan()) return null;
            var state = level.getBlockState(p);
            live.put(p, state);
            return state;
        }

        private boolean add(BlockPos p) {
            if (seen.contains(p)) return true;
            var point = new Point(p.getX(), p.getY(), p.getZ());
            if (bearings.containsKey(point)) return true;
            var center = Vec3.atCenterOf(p);
            int range = Budget.limits.chain();
            if (!Dynamics.enabled(level, center)) {
                Budget.totalLimited++;
                return false;
            }
            if (center.distanceToSqr(budget.origin) > range * range) {
                oversized = true;
                return false;
            }
            // Preserve the joint to the actual floor, but do not traverse a street
            // through unchanged floor tiles resting directly on solid ground.
            if (!missing.containsKey(p) && !p.equals(job.added)) {
                var under = p.below();
                var below = read(under);
                if (below == null) return false;
                boolean fixed = !missing.containsKey(under) && !material(below) && support(level, under, below);
                if (fixed || local && intactColumn(p, range)) {
                    bearings.put(point, Material.of(live.get(p)).cohesion());
                    return true;
                }
            }
            if (seen.size() >= Frame.MAX_CELLS) {
                oversized = true;
                return false;
            }
            seen.add(p);
            todo.addLast(p);
            return true;
        }

        /** Only cut a large, connected district at a verified load-bearing column.
         * Never treat an unexplored or unloaded continuation as air or as a support. */
        private boolean intactColumn(BlockPos p, int range) {
            int margin = Math.max(4, Budget.limits.eventRadius() / 2);
            double dx = p.getX() + .5 - budget.origin.x, dz = p.getZ() + .5 - budget.origin.z;
            if (dx * dx + dz * dz < margin * margin) return false;
            for (int step = 0; step <= Math.min(range, 12); step++, p = p.below()) {
                if (missing.containsKey(p) || p.equals(job.added) || seen.contains(p)) return false;
                var center = Vec3.atCenterOf(p);
                if (center.distanceToSqr(budget.origin) > range * range || !Dynamics.enabled(level, center)) return false;
                var state = read(p);
                if (state == null || state.hasBlockEntity() || !state.getFluidState().isEmpty()) return false;
                if (!material(state)) return support(level, p, state);
                if (state.getBlock() instanceof StairBlock || !crafted(state)
                        || Material.of(state).cohesion() < .75) return false;
            }
            return false;
        }

        boolean collect() {
            if (traverse()) return true;
            if (!oversized) return false;
            Budget.totalLimited++;
            // Reuse every sampled state and the same read budget. A second overflow
            // or an unprovable boundary leaves all sources in the world.
            local = true;
            prior.clear();
            current.clear();
            bearings.clear();
            seen.clear();
            todo.clear();
            return traverse();
        }

        private boolean traverse() {
            if (job.added != null) {
                if (read(job.added) != job.expected || !add(job.added)) return false;
            }
            for (var entry : job.removed.entrySet()) {
                var p = entry.getKey();
                var state = read(p);
                if (state == null) return false;
                // A surge may refill a broken footing before the queued pass.
                // Waterlogged blocks and replacement solids are still occupied.
                var former = entry.getValue();
                if ((state.isAir() || budget.hydraulic && state.is(Blocks.WATER))
                        && former.getFluidState().isEmpty() && !former.hasBlockEntity()) missing.put(p, former);
            }
            for (var p : job.removed.keySet()) {
                var original = missing.get(p);
                if (original == null) continue;
                if (material(original)) {
                    if (!add(p)) return false;
                } else if (support(level, p, original)) {
                    var above = p.above();
                    var top = read(above);
                    if (top == null || material(missing.getOrDefault(above, top)) && !add(above)) return false;
                }
            }
            boolean built = false;
            while (!todo.isEmpty()) {
                var p = todo.removeFirst();
                var state = missing.getOrDefault(p, live.get(p));
                boolean present = !missing.containsKey(p);
                boolean existed = job.gust != null || !p.equals(job.added);
                var under = p.below();
                var below = read(under);
                if (below == null) return false;
                var oldBelow = missing.getOrDefault(under, below);
                boolean base = !material(below) && support(level, under, below);
                boolean wasBase = !material(oldBelow) && support(level, under, oldBelow);
                // No force is transmitted farther through a verified, unchanged footing.
                boolean terminal = base && wasBase && present;
                boolean log = state.is(BlockTags.LOGS) && !crafted(state), foliage = false;
                if (!terminal) {
                    for (var d : DIR) {
                        var q = p.relative(d);
                        if (!level.isInsideBuildHeight(q)) continue;
                        var neighbor = read(q);
                        if (neighbor == null) return false;
                        if (log && neighbor.is(BlockTags.LEAVES)) foliage = true;
                        if (material(missing.getOrDefault(q, neighbor)) && !add(q)) return false;
                    }
                }
                var material = Material.of(state);
                var key = new Point(p.getX(), p.getY(), p.getZ());
                if (existed) prior.put(key, new Member(material.mass(), material.cohesion(), wasBase || foliage, 0, 0));
                if (!present) continue;
                built |= crafted(state);
                Vec3 wind = job.gust == null || terminal ? Vec3.ZERO : job.gust.pressure(p, live);
                current.put(key, new Member(material.mass(), material.cohesion(), base || foliage, wind.x, wind.z));
            }
            return built;
        }
    }
        static boolean material(BlockState s){return s==TIMBER;}
        static boolean support(ServerLevel l,BlockPos p,BlockState s){return s==TIMBER||s==FOOT;}
        int queued=0;Budget accepted;
        boolean check(Budget b,Map<BlockPos,BlockState> map){queued+=map.size();accepted=b;return true;}
    }
    static class Dynamics {
        static final Map<ServerLevel,MotionWorld> worlds=new IdentityHashMap<>();
        static int active,peakActive,recovering;static long sequence,debris;static boolean committing;
        static final Solver solver=new Solver();
        static int active(){return active;}static int pending(){return 0;}
        static boolean enabled(ServerLevel l,Vec3 v){return Config.current().physics()>0;}
        static boolean available(ServerLevel l,BlockPos p){return l.loaded;}
        static boolean safeToExpose(Budget budget, BlockPos pos, int minimumOpenSides) {
        var level = budget.level;
        int open = 0;
        for (var direction : Direction.values()) {
            var side = pos.relative(direction);
            if (!level.isInsideBuildHeight(side)) continue;
            if (!available(level, side) || !budget.scan()) return false;
            var state = level.getBlockState(side);
            if (!exposable(state, budget.hydraulic)
                    || direction == Direction.UP && state.getBlock() instanceof FallingBlock) return false;
            if (direction.getAxis().isHorizontal() && state.isAir()) open++;
        }
        return open >= minimumOpenSides;
    }
        static boolean exposable(BlockState state, boolean hydraulic) {
        if (state.hasBlockEntity()) return false;
        var fluid = state.getFluidState();
        return fluid.isEmpty() || hydraulic && state.is(Blocks.WATER) && fluid.is(Fluids.WATER);
    }
        static boolean movableShape(BlockGetter level, BlockPos p, BlockState state, boolean allowStairs) {
        if (state.hasBlockEntity() || !state.getFluidState().isEmpty()) return false;
        // Dry stairs retain their real render shape, mass and displacement. The dynamic collider
        // is their conservative outer unit cube. Explosions still require a full collision shape.
        return state.isCollisionShapeFullBlock(level, p)
            || allowStairs && state.getBlock() instanceof StairBlock && !state.getValue(StairBlock.WATERLOGGED);
    }
        static boolean release(Budget budget, Map<BlockPos, BlockState> sources, Vec3 velocity, Vec3 spin) {
        return admit(budget, sources, velocity, spin, false, true);
    }
        private static boolean admit(Budget budget, Map<BlockPos, BlockState> sources,
                                 Vec3 velocity, Vec3 spin, boolean cleared, boolean recoverable) {
        int n = sources.size();
        if (committing || n == 0 || n > BodyStore.MAX_PARTS || n > budget.slots()
                || active + n > BodyStore.HARD_LIMIT || !velocity.isFinite() || !spin.isFinite()) return false;
        var level = budget.level;
        // Do not take custody if world rules would preclude the fallback to an owned item.
        // For explosion hits, vanilla's actual loot callback already decided recoverability.
        if (!cleared && (!level.getGameRules().get(GameRules.BLOCK_DROPS)
                || !level.getGameRules().get(GameRules.ENTITY_DROPS))) return false;
        var cells = new ArrayList<BodyStore.Cell>(n);
        for (var e : sources.entrySet()) {
            var p = e.getKey().immutable();
            var state = e.getValue();
            if (!enabled(level, Vec3.atCenterOf(p)) || !available(level, p)
                    || !Solver.material(state) || !budget.scan()
                    || !(cleared ? level.getBlockState(p).isAir() : level.getBlockState(p) == state)
                    || !movableShape(level, p, state, !cleared)
                    || recoverable && state.getBlock().asItem() == Items.AIR
                    || !cleared && !BlockTransfer.neighborsLoaded(level, p)
                    || !cleared && budget.disaster && !safeToExpose(budget, p, 0)) return false;
            cells.add(new BodyStore.Cell(++sequence, p, state, recoverable));
        }
        if (n > 1 && !BlockTransfer.connected(sources.keySet())) return false;

        var world = worlds.computeIfAbsent(level, l ->
            new MotionWorld(l, l.getDataStorage().computeIfAbsent(BodyStore.TYPE)));
        // Recheck permission and capacity at the ownership boundary, including nested write hooks.
        if (n > budget.slots() || !enabled(level, budget.origin)) return false;
        committing = true;
        try {
            if (!BlockTransfer.take(level, world.data, cells, velocity, spin, cleared)) return false;
            for (int i = 0; i < n; i++) budget.launched();
            if (!recoverable) debris += n;
        } finally {
            committing = false;
            recount();
        }
        if (!cleared) world.transfer.notifyRemoved(cells);
        return true;
    }
        private static void recount() {
        int count = 0, reserved = 0;
        for (var world : worlds.values()) {
            count += world.data.size();
            reserved += world.data.recovering();
        }
        recovering = reserved;
        active = Math.min(BodyStore.HARD_LIMIT, count);
        peakActive = Math.max(peakActive, active);
    }
        public static boolean supportLost(ServerLevel level, Map<BlockPos, BlockState> removed) {
        if (Config.current().disaster() < 2 || removed.isEmpty() || removed.size() > 3) return false;
        var center = Vec3.atCenterOf(removed.keySet().iterator().next());
        var budget = new Budget(level, center, Config.current().disaster() == 3 ? 64 : 32, true);
        budget.hydraulic = true;
        return supportLost(level, removed, budget);
    }
        static boolean supportLost(ServerLevel level, Map<BlockPos, BlockState> removed, Budget budget) {
        if (Config.current().disaster() < 2 || removed.isEmpty() || removed.size() > 3
                || budget.level != level || !budget.disaster || !budget.hydraulic
                || !enabled(level, budget.origin)) return false;
        // The caller has just completed the removals. Solver.Survey rechecks every missing cell
        // against the live world under its own tick budget, including any intervening repairs.
        var affected = new LinkedHashMap<BlockPos, BlockState>();
        for (var e : removed.entrySet()) {
            var p = e.getKey();
            if (available(level, p) && enabled(level, Vec3.atCenterOf(p))
                    && Solver.support(level, p, e.getValue())) affected.put(p.immutable(), e.getValue());
        }
        return !affected.isEmpty() && solver.check(budget, affected);
    }
    }
    static class HydraulicLoad {
        record Material(double mass){static Material of(BlockState s){return new Material(1);}}
        Budget shared;
        public boolean allows(ServerLevel level,BlockPos pos){
        var cfg=Config.current();
        if(cfg.disaster()<2)return false;
        Vec3 point=Vec3.atCenterOf(pos);
        if(!Dynamics.enabled(level,point) || !Dynamics.available(level,pos))return false;
        if(shared==null){
            shared=new Budget(level,point,cfg.disaster()==3?64:32,true);
            shared.hydraulic=true;
        }
        // A first rejected transfer has already spent reads. Keep that same
        // local origin so a remote footing cannot be charged to this patch.
        return shared.level==level && shared.origin.distanceToSqr(point)<=64 && shared.slots()>0;
    }
        public boolean supportLost(ServerLevel level, Map<BlockPos,BlockState> removed) {
        return shared==null ? Dynamics.supportLost(level,removed) : Dynamics.supportLost(level,removed,shared);
    }
        public boolean detach(ServerLevel level, BlockPos pos, BlockState state,
                                 double vx, double vz, double depth, Direction face) {
        Config cfg=Config.current();
        if(cfg.disaster()<2 || !Double.isFinite(vx+vz+depth) || depth<=0
                || !(state.is(BlockTags.PLANKS) || state.is(BlockTags.LOGS)))return false;
        if(!allows(level,pos))return false;
        Budget load=shared;
        // A slab of water incident on the exposed face transfers momentum to the
        // timber. Its centre of pressure lies below the face centre in partial flow.
        double wet=Math.clamp(depth,0,1), mass=Material.of(state).mass();
        double waterMass=wet*1.15, fraction=waterMass/(waterMass+mass);
        Vec3 v=new Vec3(vx,0,vz).scale(fraction);
        Vec3 r;
        if(face!=null){
            var normal=new Vec3(face.getStepX(),0,face.getStepZ());
            double normalSpeed=v.dot(normal);
            // At a wall the local normal flow may already have stagnated.
            if(normalSpeed<0)v=v.subtract(normal.scale(normalSpeed));
            // Integral of the triangular (or, once submerged, trapezoidal) pressure profile.
            double pressureY=depth<=1 ? wet/3.-.5 : -1/(12*(depth-.5));
            r=normal.scale(-.5).add(0,pressureY,0);
        }else r=new Vec3(0,.5,0);
        // For a unit cube I=mass/6. A complete, submerged section will keep
        // receiving the actual current through the regular per-cell force field.
        Vec3 omega=r.cross(v).scale(6);
        return Dynamics.release(load,Map.of(pos.immutable(),state),v,omega);
    }
    }
    static final class Basin {
        record Frame(double bed,double depth,double local,double upstream,double t){
            double flowX(int x,int z){return x<0?upstream:local;}
            double flowZ(int x,int z){return t;}
            boolean wet(int x,int z){return true;}
            double surface(int x,int z){return bed+depth;}
            double depth(int x,int z){return depth;}
            double bed(int x,int z){return bed;}
        }
        int changes;void changed(BlockPos p){changes++;}
    }
    HydraulicLoad batch;
    final Basin basin=new Basin();final DamageBudget budget=new DamageBudget();
    final Map<BlockPos,BlockState> supports=new LinkedHashMap<>();
    final Map<Long,Integer> lowest=new HashMap<>();
    int mode=3,severity=100,lastAge,readings,refused,driftAttempts,driftDeferred,drift,coast,recuts;
    static boolean margin(ServerLevel l,int x,int z,int pad){return l.loaded;}
    static boolean local(ServerLevel l,BlockPos p){return l.loaded;}
    static boolean canReach(ServerLevel l,BlockPos p,Config c){return true;}
    static boolean safe(ServerLevel level, BlockPos p, Kind kind) {
        // Cut sediment from the exposed top down. Never punch a void below
        // sand/gravel, or a buried cross-section through a bank of static soil.
        var cap = level.getBlockState(p.above());
        if (cap.getBlock() instanceof FallingBlock || kind == Kind.BANK && !open(cap)) return false;
        var bottom = p.below();
        var base = level.getBlockState(bottom);
        if (kind == Kind.CROP) {
            // Farmland is 15/16 high. Its upper face does not count as a full support.
            if (!base.is(Blocks.FARMLAND)) return false;
        } else if ((!kind.structural() || kind == Kind.FOOTING)
                && !base.isFaceSturdy(level, bottom, Direction.UP)) return false;
        for (var face : FACES) {
            var s = level.getBlockState(p.relative(face));
            if (s.hasBlockEntity() || s.isSignalSource() || s.is(BlockTags.RAILS)
                    || s.is(BlockTags.BEDS) || s.is(Blocks.TNT) || s.is(Blocks.NETHER_PORTAL)
                    || s.is(Blocks.REDSTONE_WIRE) || s.is(BlockTags.DOORS)
                    || !s.getFluidState().isEmpty() && !s.getFluidState().is(FluidTags.WATER)) return false;
        }
        return true;
    }
    static boolean open(BlockState s){return s==AIR||s==WATER;}
    private static final class Contact {
        final Kind kind;
        final BlockPos pos, source;
        final BlockState before, above;
        final Material material;
        final Direction face;
        final HydraulicStress stress = new HydraulicStress();
        int sampled;
        double incidentX, incidentZ, impactDepth;

        Contact(Kind kind, BlockPos pos, BlockState before, BlockState above, Material material,
                BlockPos source, Direction face) {
            this.kind = kind;
            this.pos = pos;
            this.before = before;
            this.above = above;
            this.material = material;
            this.source = source;
            this.face = face;
        }
    }
    private static double incident(Basin.Frame f, int x, int z, int dx, int dz, double vx, double vz) {
        double local = vx * dx + vz * dz;
        int u = x - dx, v = z - dz;
        if (local < -.004 || !f.wet(u, v) || f.surface(u, v) <= f.bed(x, z)
                || f.surface(x, z) <= f.bed(u, v)) return local;
        return Math.max(local, .72 * (f.flowX(u, v) * dx + f.flowZ(u, v) * dz));
    }
    private boolean load(ServerLevel level, Basin.Frame f, Contact c) {
        int x = c.source.getX(), z = c.source.getZ(), dx = 0, dz = 0;
        double vx = f.flowX(x, z), vz = f.flowZ(x, z);
        double depth = f.depth(x, z);
        double resistance = 1;
        if (c.face != null) {
            dx = c.face.getStepX();
            dz = c.face.getStepZ();
            double forward = incident(f, x, z, dx, dz, vx, vz);
            vx = forward * dx;
            vz = forward * dz;
            depth = Math.min(depth, f.surface(x, z) - c.source.getY());
        } else {
            // Bed drag is concentrated at steps and channels. Momentum at the
            // sea floor falls off with the intervening vanilla water depth.
            double bed = f.bed(x, z);
            for (var side : SIDES) {
                int nx = x + side.getStepX(), nz = z + side.getStepZ();
                if (f.wet(nx, nz)) resistance -= .075 * Math.min(1, Math.abs(bed - f.bed(nx, nz)));
            }
            resistance *= 1 + .48 * Math.max(0, bed - c.pos.getY() - 1);
        }
        if (c.kind.structural()) {
            int braces = 0;
            for (var side : SIDES) {
                var q = c.pos.relative(side);
                if (level.getBlockState(q).isFaceSturdy(level, q, side.getOpposite())) ++braces;
            }
            resistance *= HydraulicStress.footingResistance(c.material, braces);
        }
        ++readings;
        c.sampled = lastAge;
        if (!c.stress.sample(lastAge, depth, vx, vz, dx, dz, c.material, resistance, mode, severity)) return false;
        // Retain this measurement only. A side hit transfers the incident normal
        // component at the elevation of the face, a top hit the full bed current.
        c.incidentX = vx;
        c.incidentZ = vz;
        c.impactDepth = depth;
        return true;
    }
    private static boolean exposed(ServerLevel level, Basin.Frame f, Contact c) {
        int x = c.source.getX(), z = c.source.getZ();
        if (!f.wet(x, z) || f.depth(x, z) <= .04 || f.surface(x, z) <= c.source.getY()) return false;
        int y = (int)Math.ceil(f.bed(x, z));
        if (c.face == null && y != c.source.getY()) return false;
        if (c.source.getY() < y && (y != c.source.getY() + 1
                || !level.getBlockState(c.source).is(Blocks.WATER))) return false;
        if (c.source.getY() > y + 2) return false;
        if (c.kind == Kind.CROP) return level.getBlockState(c.pos.below()).is(Blocks.FARMLAND);
        if (c.face == null) {
            for (int h = c.pos.getY() + 1; h <= y; ++h)
                if (!open(level.getBlockState(new BlockPos(x, h, z)))) return false;
            return true;
        }
        int length = Math.abs(c.pos.getX() - x) + Math.abs(c.pos.getZ() - z);
        for (int n = 0; n < Math.max(1, length); ++n)
            if (!open(level.getBlockState(c.source.relative(c.face, n)))) return false;
        return true;
    }
    private boolean measure(ServerLevel level, Basin.Frame f, Config cfg, Contact c) {
        var p = c.pos;
        if (!margin(level, c.source.getX(), c.source.getZ(), 4) || !local(level, p)
                || !local(level, c.source) || level.getBlockState(p) != c.before
                || level.getBlockState(p.above()) != c.above || !exposed(level, f, c)) return false;
        if (!load(level, f, c)) return c.stress.stressedSince(lastAge - 36);
        if (budget.remaining <= 0) return true;
        if (c.kind.structural()) {
            if (!canReach(level, p, cfg)) return false;
            if (Dynamics.pending() > 0 || Dynamics.active() >= cfg.maxBodies() || supports.size() >= 3
                    || !supports.isEmpty() && supports.keySet().iterator().next().distSqr(p) > 64) return true;
        }
        if (!margin(level, p.getX(), p.getZ(), 2) || !safe(level, p, c.kind)) {
            ++refused;
            return false;
        }
        boolean shore = false;
        for (var face : SIDES)
            if (level.getFluidState(p.relative(face)).is(FluidTags.WATER)) shore = true;
        if (level.getFluidState(p.above()).is(FluidTags.WATER)) shore = true;
        if (Config.current() != cfg) return false;
        // One event budget covers both this tick's timber transfers and the
        // consequent support check, including stone and soil footings.
        if (c.kind.structural()) {
            if (batch == null) batch = new HydraulicLoad();
            if (!batch.allows(level, p)) return true;
        }
        if (mode == 1 && c.kind == Kind.FIELD) {
            var dirt = Block.pushEntitiesUp(c.before, Blocks.DIRT.defaultBlockState(), level, p);
            if (!level.setBlock(p, dirt, Block.UPDATE_ALL, 1)) return false;
        } else if (c.kind == Kind.PIER || c.kind == Kind.DECK) {
            // Transfer the original block exactly once. A refused admission leaves the
            // static structure intact and must pass a fresh load/geometry check later.
            if (driftAttempts >= 3) return true;
            if (c.before.hasBlockEntity() || !c.before.getFluidState().isEmpty()
                    || !c.before.isCollisionShapeFullBlock(level, p)
                    || !(c.before.is(BlockTags.PLANKS) || c.before.is(BlockTags.LOGS))) return false;
            ++driftAttempts;
            if (!batch.detach(level, p, c.before, c.incidentX, c.incidentZ, c.impactDepth, c.face)) {
                ++driftDeferred;
                return true;
            }
            ++drift;
        } else {
            // Use normal world updates, but only the crop harvest spawns item stacks.
            if (!level.destroyBlock(p, c.kind == Kind.CROP, null, 2)) return false;
        }
        if (c.kind.structural()) supports.put(p, c.before);
        basin.changed(p);
        if (shore) ++coast;
        if (c.kind.terrain()) {
            long column = BlockPos.asLong(p.getX(), 0, p.getZ());
            int previous = lowest.get(column);
            if (p.getY() < previous) {
                if (previous != Integer.MAX_VALUE) ++recuts;
                lowest.put(column, p.getY());
            }
        }
        budget.record(c.kind);
        return false;
    }
    static ServerLevel fresh(int tickScans,int tickBodies,int eventBodies){
        Budget.publish();Budget.limits=new Budget.Limits(tickScans,8192,tickBodies,eventBodies);
        Dynamics.worlds.clear();Dynamics.recount();Dynamics.solver.queued=0;
        return new ServerLevel();
    }
    static void flood(int tickScans,int tickBodies,int eventBodies,int count,boolean shearOnly){
        var world=fresh(tickScans,tickBodies,eventBodies);var flood=new TransferProbe();
        var f=new Basin.Frame(0,1.40,0,.4,.17);
        var cs=new ArrayList<Contact>();
        for(int i=0;i<count;i++){
            var p=new BlockPos(shearOnly?0:1,shearOnly?-1:1,i);
            world.states.put(p,TIMBER);
            cs.add(new Contact(shearOnly?Kind.DECK:Kind.PIER,p,TIMBER,AIR,shearOnly?Material.PLANK:Material.TIMBER,new BlockPos(0,shearOnly?0:1,i),shearOnly?null:Direction.EAST));
        }
        for(int age=0;age<200&&flood.drift==0;age+=5){
            Budget.publish();flood.batch=null;flood.lastAge=age;
            flood.budget.begin(3,age,0);flood.driftAttempts=0;
            for(var c:cs)flood.measure(world,f,Config.current(),c);
        }
        boolean support= !flood.supports.isEmpty() && flood.batch.supportLost(world,flood.supports);
        int owned=world.data.size();
        long blocks=world.states.values().stream().filter(s->s==TIMBER).count();
        var b=owned==0?null:world.data.bodies.getFirst();
        System.out.printf("measure shear=%s tickScanLimit=%d tickBodyLimit=%d eventLimit=%d input=%d owned=%d left=%d writes=%d committed=%d deferred=%d queued=%d support=%s scans=%d vx=%.8f vz=%.8f wx=%.8f wz=%.8f%n",
            shearOnly,tickScans,tickBodies,eventBodies,count,owned,blocks,world.writes,flood.budget.total,flood.driftDeferred,Dynamics.solver.queued,support,Budget.reads,b==null?0:b.velocity().x(),b==null?0:b.velocity().z(),b==null?0:b.angularVelocity().x(),b==null?0:b.angularVelocity().z());
        if(blocks+owned!=count || owned!=flood.budget.total||Budget.reads>tickScans||owned>tickBodies||owned>eventBodies||Dynamics.solver.queued!=owned)throw new AssertionError("custody or tick cap mismatch");
    }
    static void detach(String label,BlockState neighbor,boolean game,boolean loaded,boolean reject,long nanos){
        var world=fresh(2048,24,96);var p=new BlockPos(1,1,0);world.states.put(p,TIMBER);
        world.states.put(p.relative(Direction.EAST),neighbor);world.rules.allowed=game;world.loaded=loaded;world.tickNanos=nanos;
        if(reject)world.refuseAt=1;
        var batch=new HydraulicLoad();
        boolean first=batch.detach(world,p,TIMBER,.24,0,.4,Direction.EAST);
        boolean second=batch.detach(world,p,TIMBER,.24,0,.4,Direction.EAST);
        System.out.printf("detach case=%s first=%s second=%s calls=%d owned=%d left=%s scans=%d%n",label,first,second,world.writes,world.data.size(),world.getBlockState(p)==TIMBER,Budget.reads);
        if((first&&second)||world.data.size()+(world.getBlockState(p)==TIMBER?1:0)!=1)throw new AssertionError("item conservation");
    }
    static void torque(double head){
        var world=fresh(2048,24,96);var p=new BlockPos(1,0,0);world.states.put(p,TIMBER);
        if(!new HydraulicLoad().detach(world,p,TIMBER,.24,0,head,Direction.EAST))throw new AssertionError("detachment");
        var b=world.data.bodies.getFirst();
        double inferred=b.angularVelocity().z()/(6*b.velocity().x());
        double expected=head<=1?.5-head/3.:1./(12*(head-.5));
        if(Math.abs(inferred-expected)>1e-10)throw new AssertionError("pressure center mismatch");
        System.out.printf("pressure head=%.2f inferredArm=%.7f hydrostaticArm=%.7f ratio=%.6f%n",head,inferred,expected,inferred/expected);
    }
    static void refill(String label,BlockState replacement,boolean hydraulic){
        var world=fresh(2048,24,96);var p=new BlockPos(1,0,0);
        world.states.put(p.below(),FOOT);world.states.put(p.above(),TIMBER);world.states.put(p,replacement);
        var b=new Budget(world,Vec3.atCenterOf(p),64,true);b.hydraulic=hydraulic;
        var survey=new Solver.Survey(new Solver.Check(b,Map.of(p,TIMBER),null,null,null,false));
        boolean ok=survey.collect();
        var result=Frame.solve(survey.prior,survey.current,survey.bearings,b.slots());
        int released=result.fragments().stream().mapToInt(f->f.cells().size()).sum();
        if(released!=((replacement==AIR||hydraulic&&replacement==WATER)?1:0))throw new AssertionError("refill");
        System.out.printf("refill=%s hydraulic=%s collect=%s missing=%d releasedPlanks=%d%n",label,hydraulic,ok,survey.missing.size(),released);
    }
    static void refusedScans(){
        var world=fresh(2048,24,96);Budget.limits=new Budget.Limits(2048,7,24,96);
        var p=new BlockPos(1,0,0);world.states.put(p,TIMBER);world.refuseAt=1;
        var batch=new HydraulicLoad();
        boolean first=batch.detach(world,p,TIMBER,.24,0,.4,Direction.EAST);
        boolean second=batch.detach(world,p,TIMBER,.24,0,.4,Direction.EAST);
        if(first||second||Budget.reads!=7||batch.shared.scanned!=7||world.getBlockState(p)!=TIMBER)throw new AssertionError("failed scan accounting");
        System.out.printf("failedFirst eventScanLimit=7 globalReads=%d chargedBatchReads=%d first=%s second=%s owned=%d%n",
            Budget.reads,batch.shared==null?0:batch.shared.scanned,first,second,world.data.size());
    }
    static void mixedFailure(int distance){
        var world=fresh(2048,24,96);var flood=new TransferProbe();var f=new Basin.Frame(0,1.4,0,.4,.17);
        var near=new BlockPos(1,1,0);var far=new BlockPos(1,1,distance);
        world.states.put(near,TIMBER);world.states.put(near.relative(Direction.EAST),new BlockState(new StairBlock(),new Fluid(Fluids.WATER)));
        world.states.put(far,FOOT);world.states.put(far.above(),TIMBER);world.states.put(far.below(),FOOT);
        flood.lowest.put(0L,Integer.MAX_VALUE);
        var refused=new Contact(Kind.PIER,near,TIMBER,AIR,Material.TIMBER,new BlockPos(0,1,0),Direction.EAST);
        var footing=new Contact(Kind.FOOTING,far,FOOT,TIMBER,Material.EARTH,new BlockPos(0,1,distance),Direction.EAST);
        for(int age=0;age<180;age+=5){
            flood.lastAge=age;flood.load(world,f,refused);flood.load(world,f,footing);
        }
        flood.lastAge=180;flood.budget.begin(3,180,0);
        boolean retryA=flood.measure(world,f,Config.current(),refused);
        boolean retryB=flood.measure(world,f,Config.current(),footing);
        boolean admitted=!flood.supports.isEmpty()&&flood.batch.supportLost(world,flood.supports);
        boolean ok=false;int released=0;
        if(admitted){
            var b=Dynamics.solver.accepted;Budget.publish();b.refresh();
            var survey=new Solver.Survey(new Solver.Check(b,Map.copyOf(flood.supports),null,null,null,false));
            ok=survey.collect();
            if(ok)released=Frame.solve(survey.prior,survey.current,survey.bearings,b.slots()).fragments().stream().mapToInt(g->g.cells().size()).sum();
        }
        System.out.printf("mixedFailure distance=%d pierDeferred=%s footingDeferred=%s footingRemoved=%s supportSubmitted=%s surveyed=%s beamReleased=%d%n",distance,retryA,retryB,world.getBlockState(far).isAir(),admitted,ok,released);
        if(distance<=8){
            if(!ok||released!=1||retryB)throw new AssertionError("near floor did not propagate");
        }else{
            if(!retryB||admitted||world.getBlockState(far)!=FOOT)throw new AssertionError("remote floor modified by near batch");
            Budget.publish();flood.batch=null;flood.lastAge=185;flood.budget.begin(3,185,0);flood.driftAttempts=0;
            boolean waiting=flood.measure(world,f,Config.current(),footing);
            boolean next=!flood.supports.isEmpty()&&flood.batch.supportLost(world,flood.supports);
            if(!next||waiting)throw new AssertionError("remote floor unable to retry");
            var budget2=Dynamics.solver.accepted;Budget.publish();budget2.refresh();
            var survey=new Solver.Survey(new Solver.Check(budget2,Map.copyOf(flood.supports),null,null,null,false));
            boolean collected=survey.collect();
            int freed=collected ? Frame.solve(survey.prior,survey.current,survey.bearings,budget2.slots()).fragments().stream().mapToInt(g->g.cells().size()).sum():0;
            System.out.printf("mixedRetry distance=%d newOriginZ=%.1f removed=%s survey=%s released=%d%n",distance,budget2.origin.z,world.getBlockState(far).isAir(),collected,freed);
            if(freed!=1||!world.getBlockState(far).isAir())throw new AssertionError("deferred floor did not propagate");
        }
    }
    static void mixedCall(){
        var world=fresh(2048,24,4);var sub=new HydraulicLoad();var accepted=new LinkedHashMap<BlockPos,BlockState>();
        var far=new BlockPos(10,0,0);world.states.put(far,TIMBER);
        for(int i=0;i<3;i++){
            var p=new BlockPos(0,0,i);world.states.put(p,TIMBER);
            if(!sub.detach(world,p,TIMBER,.24,0,.4,Direction.EAST))throw new AssertionError("three adjacent admissions");
            accepted.put(p,TIMBER);
        }
        boolean distant=sub.detach(world,far,TIMBER,.24,0,.4,Direction.EAST);
        if(distant || !sub.supportLost(world,accepted))throw new AssertionError("invalid event radius or missing support");
        int scans=sub.shared.scanned;
        Budget.publish();sub.shared.refresh();
        System.out.printf("batch direct=3 eventLimit=4 distant=%s eventReads=%d nextTickSlots=%d nextTickReads=%d%n",distant,scans,sub.shared.slots(),Budget.reads);
        if(sub.shared.slots()!=1 || Budget.reads!=0 || scans!=21)throw new AssertionError("budget reset");
    }
    public static void main(String[] args){
        mixedCall();mixedFailure(3);mixedFailure(8);mixedFailure(9);mixedFailure(30);
        refill("air",AIR,true);refill("water",WATER,true);refill("solid",TIMBER,true);refill("waterlogged",new BlockState(new StairBlock(),new Fluid(Fluids.WATER)),true);refill("lava",LAVA,true);refill("water",WATER,false);refusedScans();
        Locale.setDefault(Locale.ROOT);
        System.out.println("availableProcessors="+Runtime.getRuntime().availableProcessors());
        flood(2048,24,96,1,false);flood(2048,24,96,1,true);
        flood(2048,24,96,4,false);flood(2048,2,96,3,false);flood(2048,24,1,3,false);
        for(int scans:new int[]{6,7,8,14,15,21,22,23,24})flood(scans,24,96,3,false);
        detach("normal",AIR,true,true,false,0);
        detach("water",WATER,true,true,false,0);
        detach("lava",LAVA,true,true,false,0);
        detach("chest",CHEST,true,true,false,0);
        detach("rules",AIR,false,true,false,0);
        detach("unloaded",AIR,true,false,false,0);
        detach("refusedWrite",AIR,true,true,true,0);
        detach("overload",AIR,true,true,false,100000000L);
        for(double h:new double[]{.25,.5,1,1.5,2,3,6})torque(h);
    }
}
