package tempest.hydro;
import tempest.Basin;
import tempest.hydro.Runoff.*;
import static tempest.hydro.FloodReview.*;
public class SurfaceScene {
    public static Basin.Frame make(int x0,int z0){
        var terrain=new MapDef(){
            public Ground at(int x,int z){
                int u=x-x0,v=z-z0;
                if(Math.abs(u)>19||Math.abs(v)>19||u==0&&v!=0)return Ground.WALL;
                return new Ground((u>0 ? 64:62)+(Math.floorMod(v,5)==3?.25f:0),false);
            }
        };
        var g=new Runoff(x0,63,z0,Basin.Source.RAIN);
        for(int i=0;i<10;i++)g.step(terrain,force(i,false,false));
        for(int j=0;j<g.tiles*256;j++){
            if(!g.open(j))continue;
            int u=g.x(j)-x0,v=g.z(j)-z0;
            if(Math.floorMod(u*u+7*v,31)==5)continue;
            double h=.016+Math.abs(Math.sin(u*.18)*Math.cos(v*.32))*2.67;
            g.depth[j]=h;g.added+=h;
        }
        g.step(terrain,force(10,false,false));
        check(g);
        return new Basin.Frame(g);
    }
}
