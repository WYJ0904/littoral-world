package survey.rigidcheck;

import dynamics.structure.Frame;
import dynamics.structure.Frame.*;
import java.util.*;
import survey.rigidcheck.Plans.Cell;

/** A steel observation post. No runtime classes or simulated body injection. */
public final class TowerAudit {
    static Member member(Cell cell) {
        return switch(cell.material()){
            case IRON -> new Member(7.8,2.5,false,0,0);
            case GLASS -> new Member(.95,.25,false,0,0);
            case PLANKS,TIMBER -> new Member(1,.8,false,0,0);
            case MASONRY -> new Member(2.5,1.2,false,0,0);
        };
    }
    public static void main(String[] args) {
        var steps=Plans.build("tower");
        if(steps.size()!=89) throw new AssertionError("unexpected layout");
        var footing=Map.of(new Point(0,0,0),2.5);
        var prior=new LinkedHashMap<Point,Member>();
        double peak=0;
        int bad=0,cuts=0;
        for (var c:steps) {
            if(c.y()==0) continue;
            var current=new LinkedHashMap<>(prior);
            var p=new Point(c.x(),c.y(),c.z());
            if(current.put(p,member(c))!=null) throw new AssertionError("overlap");
            if (c.y()>1 && prior.keySet().stream().noneMatch(q ->
                Math.abs(q.x()-p.x())+Math.abs(q.y()-p.y())+Math.abs(q.z()-p.z())==1)) throw new AssertionError("floating "+p);
            var r=Frame.solve(prior,current,footing,16);
            if(!r.fragments().isEmpty() || r.limited()) {
                if (++bad==1) System.out.println("first issue "+c+" peak="+r.peak());
            }
            if(r.fractures()>0) cuts++;
            peak=Math.max(peak,r.peak());
            prior=current;
        }
        System.out.println("tower count="+steps.size()+" early="+bad+" cuts="+cuts+" peak="+peak);
        if (bad!=0 || cuts!=0 || peak>=1) throw new AssertionError("unstable assembly");
        var failed=new Point(0,4,0);
        for(int cap:new int[]{8,16,24}) {
            var after=new LinkedHashMap<>(prior);
            after.remove(failed);
            var waves=new ArrayList<Integer>();
            var ids=new HashSet<Point>();
            while(true) {
                var r=Frame.solve(prior,after,footing,cap);
                int size=0;
                for(var part:r.fragments()) {
                    if(part.cells().size()>16) throw new AssertionError("oversize fragment");
                    for(var p:part.cells()){
                        if(p.y()<=4 || !ids.add(p) || after.remove(p)==null) throw new AssertionError("wrong part "+p);
                        size++;
                    }
                }
                if(size==0 || size>cap || r.limited()) throw new AssertionError("release");
                waves.add(size);
                if(!r.remaining())break;
            }
            if(ids.size()!=84 || waves.size()<3 || after.size()!=3) throw new AssertionError("no full structural release");
            System.out.println("tickCap="+cap+" waves="+waves+" launched="+ids.size());
        }
    }
}
