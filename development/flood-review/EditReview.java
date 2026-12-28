package tempest.hydro;
import tempest.Basin;
import tempest.hydro.Runoff.*;
import static tempest.hydro.FloodReview.*;
public class EditReview {
    static void edits(boolean reverse) {
        var m = new MapDef(){
            @Override public Ground at(int x,int z){
                if(x==0&&Math.abs(z)<=9)return blocked?new Ground(40,false):LOW;
                return new Ground(40,false);
            }
        };
        var g=init(m,Basin.Source.RAIN);
        for(int z=-9;z<=9;z++){g.depth[g.find(0,z)]=5;g.added+=5;}
        m.blocked=true;
        for(int z=-9;z<=9;z++)g.changed(0,reverse?-z:z);
        g.step(m,force(10,false,false));check(g);
        var s=new Snapshot(g);
        System.out.printf("reverse=%s all beds up 40 above 5 deep pool: vol=%.4f high=%.4f maxDepth=%.4f left=%.4f right=%.4f out=%.4f%n",
            reverse,s.volume(),s.maxY(),s.maxDepth(),s.depth(0,-9),s.depth(0,9),g.displacedOut);
        if(s.volume()!=0||g.displacedOut!=95)throw new AssertionError("lifted a dry roof");
    }
    public static void main(String[] args){edits(false);edits(true);}
}
