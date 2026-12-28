package tempest;
import tempest.hydro.*;
import net.minecraft.core.BlockPos;
public class Basin {
    public enum Source{COAST,RIVER,RAIN}
    public record Sample(double surface,double depth,double flowX,double flowZ){}
    public static final float WET=1f/64;
    public static class Frame extends Snapshot {Frame(Runoff r){super(r);}}
    public final Runoff river;
    public int changed;
    public Basin(int x,int y,int z,Source source){river=new Runoff(x,y,z,source);}
    private Frame frame;
    public Frame frame(){return frame;}
    public void step(Runoff.Terrain t,Runoff.Weather w){river.step(t,w);frame=new Frame(river);}
    public void changed(BlockPos p){changed++;river.changed(p.getX(),p.getZ());}
}
