import java.util.*;
import dynamics.structure.Frame;
import dynamics.structure.Frame.*;
public final class FrameReview {
    static Member member(double mass,boolean fixed){return new Member(mass,.8,fixed,0,0);}
    static Map<Point,Member> beam(int n,boolean reverse,boolean anchored,double left,double right){
        var out=new LinkedHashMap<Point,Member>();
        for(int i=0;i<=n;i++){
            int x=reverse?n-i:i;
            out.put(new Point(x,0,0),member(x==0?left:x==n?right:1,anchored&&(x==0||x==n)));
        }
        return out;
    }
    static void balanced(int span,boolean reverse){
        var prior=beam(span,reverse,true,1,1);
        var after=beam(span,reverse,false,1,1);
        var result=Frame.solve(prior,after,16);
        var f=result.fragments().getFirst();
        System.out.printf("balanced span=%d reverse=%s groups=%d first=%s v=(%.6f,%.6f,%.6f) omega=(%.6f,%.6f,%.6f)%n",span,reverse,result.fragments().size(),f.cells().getFirst(),f.vx(),f.vy(),f.vz(),f.wx(),f.wy(),f.wz());
    }
    static void pillars(int span,boolean reverse){
        var prior=beam(span,reverse,false,1,1);
        var after=beam(span,reverse,false,1,1);
        prior.put(new Point(0,-1,0),member(1,true));
        prior.put(new Point(span,-1,0),member(1,true));
        var result=Frame.solve(prior,after,16);
        var f=result.fragments().getFirst();
        System.out.printf("pillars span=%d reverse=%s groups=%d first=%s v=(%.6f,%.6f,%.6f) omega=(%.6f,%.6f,%.6f)%n",span,reverse,result.fragments().size(),f.cells().getFirst(),f.vx(),f.vy(),f.vz(),f.wx(),f.wy(),f.wz());
    }
    static void placed(int span){
        var prior=beam(span-1,false,false,1,1);
        var after=beam(span,false,false,1,1);
        prior.put(new Point(0,0,0),member(1,true));
        after.put(new Point(0,0,0),member(1,true));
        var result=Frame.solve(prior,after,16);
        System.out.printf("placed span=%d fragments=%s peak=%.5f cuts=%d%n",span,result.fragments().stream().map(f->f.cells().size()).toList(),result.peak(),result.fractures());
    }
    public static void main(String[] args){
        Locale.setDefault(Locale.ROOT);
        for(int span:new int[]{2,4,6,10}){
            for(boolean reverse:new boolean[]{false,true}){balanced(span,reverse);pillars(span,reverse);}
        }
        for(int span:new int[]{4,5,6,7}) placed(span);
    }
}
