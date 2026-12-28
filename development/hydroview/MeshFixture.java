package tempest.hydro;

import tempest.Basin;

/** Hand-built solver inputs, committed through the actual production snapshot constructor. */
public final class MeshFixture {
    public static Basin.Frame grid(int width,int height,int mode)throws Exception{
        var g=new Runoff(29_998_400,80,-29_998_400,Basin.Source.RAIN);
        for(int z=0;z<height;z++)for(int x=0;x<width;x++){
            int t=g.tiles++;
            int ox=g.originX+x*16,oz=g.originZ+z*16;
            g.index.put(Grid.key(ox>>4,oz>>4),t);
            g.x0[t]=ox;
            g.z0[t]=oz;
            g.loaded[t]=true;
            for(int j=0;j<256;j++){
                int i=256*t+j,u=x*16+(j&15),v=z*16+(j>>4);
                g.bed[i]=mode==7&&u==15?82.375f:79.375f;
                g.depth[i]=switch(mode){
                    case 0->0;
                    case 1->j==0?Basin.WET:Math.nextDown(Basin.WET);
                    case 2->v==0&&(u==15||u==16)?.375:0;
                    case 3,7->v==0&&(u==15||u==16)?u==15?1.75:.25:0;
                    case 4->v%3==0&&u%3==0?.25:0;
                    case 5->1.25;
                    default->1.25+(u*.017+v*.007)%1.4;
                };
                g.vx[i]=.1234;
                g.vz[i]=-.1872;
                if((float)g.depth[i]>=Basin.WET)g.active++;
            }
        }
        for(int i=0;i<g.tiles*256;i++){
            int x=g.x(i),z=g.z(i);
            g.east[i]=g.find(x+1,z);g.west[i]=g.find(x-1,z);
            g.north[i]=g.find(x,z-1);g.south[i]=g.find(x,z+1);
        }
        var constructor=Basin.Frame.class.getDeclaredConstructor(Runoff.class);
        constructor.setAccessible(true);
        return constructor.newInstance(g);
    }
}
