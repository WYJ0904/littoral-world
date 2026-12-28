package survey.rigidcheck;
import dynamics.structure.Frame;
import dynamics.structure.Frame.*;
import java.util.*;

/** No Minecraft imports. Predict assembly weaknesses without substituting predictions for gameplay. */
public final class PlanAudit {
    static Member member(Plans.Cell c) {
        boolean fixed = c.y()==0;
        return switch(c.material()) {
            case PLANKS, TIMBER -> new Member(1,.8,fixed,0,0);
            case GLASS -> new Member(.95,.25,fixed,0,0);
            case IRON -> new Member(7.8,2.5,fixed,0,0);
            case MASONRY -> new Member(2.5,1.2,fixed,0,0);
        };
    }
    public static void main(String[] args) {
        for (var name:List.of("iron","braced","overload","stress","tnt")) {
            var steps=Plans.build(name);
            var cells=new LinkedHashMap<Point,Member>();
            int losses=0;
            for (var c:steps) {
                var before=new LinkedHashMap<>(cells);
                if (cells.put(new Point(c.x(),c.y(),c.z()),member(c))!=null) throw new AssertionError("duplicate "+c);
                var r=Frame.solve(before,cells,16);
                if (!r.fragments().isEmpty()) {
                    if (losses++<4) System.out.println(name+" premature release after "+c+" "+r.fragments().size());
                }
            }
            System.out.println(name+" size="+cells.size()+" premature="+losses+" final="+Frame.solve(cells,cells,16).peak());
            if (name.equals("overload")) {
                for (int x=3; x<=6; x++) {
                    var before=new LinkedHashMap<>(cells);
                    cells.put(new Point(x,3,0), new Member(7.8,2.5,false,0,0));
                    System.out.println("span="+(x+2)+" "+Frame.solve(before,cells,16));
                }
            } else if (name.equals("tnt")) {
                for (double radius : new double[]{1.4,1.8,2.2,2.6,3,3.4}) {
                    var after=new LinkedHashMap<>(cells);
                    after.keySet().removeIf(p->Math.pow(p.x()+2,2)+Math.pow(p.y()-.5,2)+Math.pow(p.z()+2,2)<radius*radius);
                    var result=Frame.solve(cells,after,384);
                    System.out.println("geometric support removal r="+radius+" missing="+(cells.size()-after.size())+
                        " cells="+result.fragments().stream().mapToInt(f->f.cells().size()).sum()+" released="+result.fragments().size()+" cuts="+result.fractures()+" limited="+result.limited()+" peak="+result.peak());
                }
            } else {
                var order=name.equals("stress")?List.of(new Point(-2,2,-2),new Point(1,2,-2),new Point(-2,2,1), new Point(1,2,1))
                    :List.of(new Point(name.equals("braced")?2:-2,2,0));
                for (var p:order) {
                    var prior=new LinkedHashMap<>(cells);
                    if(cells.remove(p)==null)throw new AssertionError(p);
                    var r=Frame.solve(prior,cells,16);
                    System.out.println("pier removed "+p+" fragments="+r.fragments().size()+" cuts="+r.fractures()+" limited="+r.limited()+
                        " cells="+r.fragments().stream().mapToInt(f->f.cells().size()).sum());
                }
            }
        }
    }
}
