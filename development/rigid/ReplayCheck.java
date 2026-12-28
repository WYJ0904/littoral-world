package dynamics.rigid;

import java.io.IOException;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.zip.GZIPInputStream;
import org.joml.Quaterniond;
import org.joml.Vector3d;

/** Read complete QA records only. No game or saved data dependency. */
public final class ReplayCheck {
    record Cell(int x,int y,int z) {}
    record Box(double x0,double y0,double z0,double x1,double y1,double z1,double f,double e) {}
    record State(long key,int age,int rest,Vector3d p,Quaterniond q,Vector3d v,Vector3d w,boolean grounded) {
        State(String[] f) {
            this(Long.parseLong(f[1]),Integer.parseInt(f[3]),Integer.parseInt(f[4]),v(f,5),
                 new Quaterniond(d(f,8),d(f,9),d(f,10),d(f,11)),v(f,12),v(f,15),Boolean.parseBoolean(f[18]));
        }
        static Vector3d v(String[] f,int i) { return new Vector3d(d(f,i),d(f,i+1),d(f,i+2)); }
    }
    static double d(String[] f,int i) { return Double.parseDouble(f[i]); }
    static class Record implements RigidSolver.World {
        int seq,age;
        final List<State> before = new ArrayList<>();
        final Map<Long,State> after = new HashMap<>();
        final Map<Long,List<RigidBody.Part>> members = new HashMap<>();
        final Map<Cell,List<Box>> boxes = new HashMap<>();
        final Set<Cell> missing = new HashSet<>();
        List<RigidBody> bodies() {
            var active = new ArrayList<RigidBody>();
            for (State state:before) {
                var body = new RigidBody(members.get(state.key));
                body.restore(state.p,state.q,state.v,state.w,state.age,state.rest);
                active.add(body);
            }
            return active;
        }
        public void boxes(int x,int y,int z,RigidSolver.Sink out) {
            var key = new Cell(x,y,z);
            List<Box> stored = boxes.get(key);
            if (stored==null) { missing.add(key);return; }
            for (Box b:stored) out.box(b.x0,b.y0,b.z0,b.x1,b.y1,b.z1,b.f,b.e);
        }
    }
    static List<Record> read(Path file, int limit) throws IOException {
        var frames = new ArrayList<Record>();
        var current = new Record();
        List<Box> shapes = new ArrayList<>();
        List<RigidBody.Part> cells = new ArrayList<>();
        try (var stream = Files.newInputStream(file);
             var in = new BufferedReader(new InputStreamReader(file.toString().endsWith(".gz")
                     ? new GZIPInputStream(stream) : stream, StandardCharsets.UTF_8))) {
            for (String line; (line=in.readLine()) != null;) {
                String[] f=line.split(" ");
                if (f[0].equals("T") && Integer.parseInt(f[1])>limit) break;
                switch (f[0]) {
                    case "T" -> { current=new Record(); current.seq=Integer.parseInt(f[1]); current.age=Integer.parseInt(f[2]); }
                    case "B" -> {
                        var state = new State(f); current.before.add(state);
                        cells = new ArrayList<>(); current.members.put(state.key,cells);
                    }
                    case "P" -> cells.add(new RigidBody.Part(Long.parseLong(f[1]),Integer.parseInt(f[2]),
                        Integer.parseInt(f[3]),Integer.parseInt(f[4]),d(f,5),d(f,6),d(f,7),d(f,8)));
                    case "C" -> {
                        shapes = new ArrayList<>(); current.boxes.put(new Cell(Integer.parseInt(f[1]),
                            Integer.parseInt(f[2]),Integer.parseInt(f[3])),shapes);
                    }
                    case "X" -> shapes.add(new Box(d(f,1),d(f,2),d(f,3),d(f,4),d(f,5),d(f,6),d(f,7),d(f,8)));
                    case "A" -> { var state=new State(f); current.after.put(state.key,state); }
                    case "E" -> {
                        if (current.boxes.size()!=Integer.parseInt(f[3])) throw new AssertionError("incomplete collider cache");
                        frames.add(current);
                    }
                    default -> throw new AssertionError("Invalid replay record "+f[0]);
                }
            }
        }
        return frames;
    }
    static void compare(List<Record> frames,long target) {
        int total=0,same=0,unknown=0,missed=0,pressure=0,deep=0,fast=0,grounded=0;
        double maxDiff=0,meanSpeed=0,meanPen=0;
        for (Record record:frames) {
            record.missing.clear();
            var bodies=record.bodies();
            var solver=new RigidSolver();
            bodies.addAll(solver.step(bodies,record));
            boolean equal=true;
            for (var b:bodies) {
                State a=record.after.get(b.parts().getFirst().key());
                if (a==null) { ++missed; equal=false; continue; }
                double diff=Math.max(b.position.distance(a.p),Math.max(b.velocity.distance(a.v),b.omega.distance(a.w)));
                maxDiff=Math.max(maxDiff,diff);
                if (diff>1e-7 || b.grounded()!=a.grounded || b.restTicks()!=a.rest) equal=false;
                if(a.key==target) {
                    ++total;
                    if (b.grounded()) ++grounded;
                    if (b.speed()>=.012) ++fast;
                    if (b.penetration>=.004) ++deep;
                    if (b.restTicks()>0) ++pressure;
                    meanSpeed+=b.speed();meanPen+=b.penetration;
                }
            }
            if (!record.missing.isEmpty()) ++unknown;
            if (equal) ++same;
        }
        System.out.printf("oneStep frames=%d match=%d maxStateDiff=%.9g missingGeometryFrames=%d missingIDs=%d target=%d samples=%d grounded=%d speedReset=%d depthReset=%d restProgress=%d meanSpeed=%.8f meanDepth=%.8f%n",
            frames.size(),same,maxDiff,unknown,missed,target,total,grounded,fast,deep,pressure,meanSpeed/total,meanPen/total);
        if (unknown!=0 || missed!=0 || total==0 || !Double.isFinite(maxDiff))
            throw new AssertionError("incomplete replay");
    }
    static void forward(List<Record> frames,long target) {
        var floor=new Record();
        var starts=new ArrayList<Record>();
        for (var frame:frames) {
            if (frame.before.size()!=1 || frame.before.getFirst().key!=target) continue;
            for (var e:frame.boxes.entrySet()) {
                var prior=floor.boxes.putIfAbsent(e.getKey(),e.getValue());
                if (prior!=null && !prior.equals(e.getValue())) throw new AssertionError("geometry changed at "+e.getKey());
            }
            starts.add(frame);
        }
        int rested=0,max=0,steps=0,uncovered=0;
        for (var record:starts) {
            var bodies=record.bodies();
            var b=bodies.getFirst(); var solver=new RigidSolver();
            int fast=0,deep=0,air=0,t=0;
            Vector3d start=new Vector3d(b.position);
            floor.missing.clear();
            while (t<180 && !b.sleeping()) {
                if (!solver.step(bodies,floor).isEmpty()) throw new AssertionError("unexpected split");
                ++t;
                if (b.speed()>=.012) ++fast;
                if (b.penetration>=.004) ++deep;
                if (!b.grounded()) ++air;
            }
            if (b.sleeping()) ++rested;
            if (!floor.missing.isEmpty()) ++uncovered;
            steps+=t;max=Math.max(max,t);
            System.out.printf("forward seq=%d age=%d steps=%d sleep=%b fast=%d deep=%d air=%d displacement=%.8f missingCells=%d%n",
                record.seq,record.age,t,b.sleeping(),fast,deep,air,start.distance(b.position),floor.missing.size());
        }
        if (starts.isEmpty() || rested!=starts.size() || uncovered!=0) throw new AssertionError("incomplete continuation");
        System.out.printf("PASS forward totalSteps=%d maxSteps=%d slept=%d uncovered=%d distinctCells=%d%n",steps,max,rested,uncovered,floor.boxes.size());
    }
    public static void main(String[] args) throws IOException {
        Locale.setDefault(Locale.ROOT);
        var records=read(Path.of(args[0]),Integer.parseInt(args[1]));
        long target=Long.parseLong(args[2]);
        compare(records,target);
        forward(records,target);
    }
}
