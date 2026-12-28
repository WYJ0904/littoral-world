package tempest.boats;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import net.minecraft.core.Direction;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.Shapes;

/** Fixed, observed positions only. No level access, server packets or game startup. */
public class ContactProbe {
    static Vec3 position(String[] a,int k) {
        return new Vec3(Double.parseDouble(a[k]),Double.parseDouble(a[k+1]),Double.parseDouble(a[k+2]));
    }
    static AABB body(Vec3 pos, float width, float height) {
        double h=width*.5;
        return new AABB(pos.x-h,pos.y,pos.z-h,pos.x+h,pos.y+height,pos.z+h);
    }
    record Pose(int tick, Vec3 position) {}
    static List<Pose> boats(Path file, boolean piloted) throws IOException {
        var result=new ArrayList<Pose>();
        try (var in=Files.newBufferedReader(file)) {
            in.readLine();
            String row;
            while((row=in.readLine())!=null) {
                var a=row.split(",");
                if(!a[1].equals("699") || piloted && !(a[11].equals("true") && a[12].equals("true"))) continue;
                result.add(new Pose(Integer.parseInt(a[0]),position(a,3)));
            }
        }
        return result;
    }
    public static void main(String[] args) throws IOException {
        Path root=Path.of(args[0]);
        var client=boats(root.resolve("boat-client.csv"),true);
        var server=new HashMap<Integer,Vec3>();
        for(var sample:boats(root.resolve("boat-server.csv"),false)) server.put(sample.tick(),sample.position());
        var mob=new HashMap<Integer,Vec3>();
        try (var in=Files.newBufferedReader(root.resolve("hydro-helm/entities.csv"))) {
            String line;
            while((line=in.readLine())!=null) {
                if(!line.contains(",423,villager,")) continue;
                String[] a=line.split(",");
                if(a[15].equals("false") && a[33].equals("true"))
                    mob.put(Integer.parseInt(a[0]),position(a,5));
            }
        }
        int checked=0,hits=0,misses=0;
        double maxResidual=0;
        for (Pose sample:client) {
            int tick=sample.tick();
            var at=server.get(tick);
            var who=mob.get(tick);
            if(at==null || who==null) continue;
            var target=sample.position();
            var move=target.subtract(at);
            var hull=body(at,1.375f,.5625f);
            var other=body(who,.6f,1.95f);
            checked++;
            boolean enters=BoatContacts.enters(hull,hull.move(move),other);
            if (!enters) {
                if (tick>=1567 && tick<=1571) misses++;
                continue;
            }
            if (tick<1567 || tick>1571) throw new AssertionError("unexpected contact "+tick);
            var shapes=List.of(Shapes.create(other));
            Vec3 actual=Vec3.ZERO;
            for(var axis:Direction.axisStepOrder(move)) {
                double delta=Shapes.collide(axis,hull.move(actual),shapes,move.get(axis));
                actual=actual.with(axis,delta);
            }
            hits++;
            double overlap=other.maxX-hull.move(move).minX;
            double residual=Math.max(0,other.maxX-hull.move(actual).minX);
            maxResidual=Math.max(maxResidual,residual);
            if (Math.abs(actual.z-move.z)>1e-7 || Math.abs(actual.y-move.y)>1e-7)
                throw new AssertionError("deflected tangential or vertical travel");
            System.out.printf("tick=%d overlap=%.16f clipped=%.16f residual=%.8f%n",tick,overlap,actual.x-move.x,residual);
        }
        if(checked!=248 || hits!=5 || misses!=0 || maxResidual>1e-7)
            throw new AssertionError("coverage="+checked+", hits="+hits+", misses="+misses+", residual="+maxResidual);
        var start=body(new Vec3(0,0,0),1.375f,.5625f);
        var body=body(new Vec3(-1.15,0,0),.6f,1.95f);
        if (BoatContacts.enters(start,start.move(.2,0,0),body)
                || BoatContacts.enters(start,start.move(-.4,0,0),body.move(0,.65,0))
                || BoatContacts.enters(start,start.move(0,.4,0),body.move(.4,.75,0))
                || BoatContacts.enters(start,start.move(-.2,0,0),body.move(.3,0,0))
                || BoatContacts.enters(start,start.move(-.1,0,0),body))
            throw new AssertionError("false contact");
        System.out.printf("Delta same-tick geometric replay: %d pairs, %d contacts, %d clear, no inflation%n",checked,hits,checked-hits);
    }
}
