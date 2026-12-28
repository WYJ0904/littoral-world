import java.util.*;
import org.joml.Vector3d;
import org.joml.Quaterniond;
import dynamics.rigid.RigidBody;
import dynamics.rigid.RigidSolver;
public final class StackProbe {
    static void run(int n,boolean reverse, boolean mixed){
        var s=new RigidSolver();var a=new ArrayList<RigidBody>();
        for(int i=0;i<n;i++)a.add(BodyReview.cube(i,.5,1.5+i,.5,mixed&&i%2==1?19.3:1,0,0,0));
        if(reverse)Collections.reverse(a);
        double error=0;int first=0,last=0,placed=0,drop=0;
        for(int j=1;j<=600&&!a.isEmpty();j++){
            final int floor=placed;
            s.step(a,(x,y,z,o)->{if(x==0&&y==floor&&z==0)o.box(x,y,z,x+1,y+1,z+1,.56,.17);});
            a.sort(Comparator.comparingDouble(b->b.position().y()));
            for(var b:List.copyOf(a)) {
                error=Math.max(error,Math.abs(b.position().y()-1.5-b.parts().getFirst().key()));
                if(b.sleeping()){
                    if(first==0)first=j;last=j;
                    if(Math.abs(b.position().y()-placed-1.5)<.2)placed++;else drop++;
                    a.remove(b);
                }
            }
        }
        System.out.printf("runtimeStack n=%d mixed=%s reverse=%s firstSleep=%d lastSleep=%d placed=%d unsupportedDrop=%d timeout=%d maxYerr=%.6f%n",n,mixed,reverse,first,last,placed,drop,a.size(),error);
    }
    public static void main(String[] args){
        Locale.setDefault(Locale.ROOT);
        for(int n:new int[]{8,12,14,16,20,32}){
            run(n,false,false);run(n,true,false);run(n,false,true);
        }
    }
}
