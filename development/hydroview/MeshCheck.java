package tempest.hydroview;

import java.nio.*;
import java.util.*;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import tempest.Basin;
import tempest.hydro.MeshFixture;

public final class MeshCheck {
    static final ByteBuffer buf=ByteBuffer.allocateDirect(WaterMesh.capacity(65536)).order(ByteOrder.nativeOrder());
    static void check(boolean b){if(!b)throw new AssertionError();}
    static float bilinear(float[] h,float x,float z){
        return (h[0]*(1-x)+h[1]*x)*(1-z)+(h[2]*(1-x)+h[3]*x)*z;
    }
    static float vertexStrip(float[] h,float x,float z){
        float u=x<.5f?0:.5f,v=z<.5f?0:.5f;
        float a=bilinear(h,u,v),b=bilinear(h,u+.5f,v),c=bilinear(h,u,v+.5f),d=bilinear(h,u+.5f,v+.5f);
        float s=(x-u)*2,t=(z-v)*2;
        return s+t<=1?a*(1-s-t)+b*s+c*t:d*(s+t-1)+b*(1-t)+c*(1-s);
    }
    static void loadedOnly()throws Exception{
        var f=MeshFixture.grid(2,1,3);
        int[] queried={0};
        int count=WaterMesh.write(f,buf.clear(),(x,z)->{queried[0]++;return x==f.minX()>>4;});
        check(count==4&&queried[0]==2);
        check(WaterMesh.write(f,buf.clear(),(x,z)->false)==0);
        System.out.println("PASS absent client tiles suppressed, one chunk query per wet tile");
    }
    static void frustum()throws Exception{
        var lake=MeshFixture.grid(1,1,1);
        try(var view=new FloodRaster()){
            for(boolean zeroToOne:new boolean[]{true,false}){
                // Reversed Z as used by RenderPearl. Test the same wet block from beyond the
                // previous radius, then turn away and step into the water.
                var projection=new Matrix4f().perspective(1.18f,1.78f,1024,.05f,zeroToOne);
                double x=lake.minX()+.5,z=lake.minZ()+.5,y=lake.maxY();
                check(!view.outsideView(lake,projection,new Vec3(x,y+15.,z+640.)));
                check(!view.outsideView(lake,projection,new Vec3(x,y-.01,z)));
                check(view.outsideView(lake,projection,new Vec3(x,y+15.,z-640.)));
                check(view.outsideView(lake,projection,new Vec3(x+350.,y,z+25.)));
                check(!view.outsideView(lake,projection.rotateY((float)Math.PI),new Vec3(x,y+15.,z-640.)));
            }
        }
        System.out.println("PASS 10 view tests, both reversed depth conventions");
    }
    static void grid(int nx,int nz,int mode,int expected)throws Exception{
        var water=MeshFixture.grid(nx,nz,mode);
        int n=WaterMesh.write(water,buf.clear().limit(WaterMesh.capacity(water.wetCount())),(x,z)->true);
        if(expected>=0&&n!=expected)throw new AssertionError("mode="+mode+" actual="+n+" expected="+expected);
        check(expected<0||n==expected);
        check(n*WaterMesh.STRIDE==buf.position());
        buf.flip();
        int tops=0;
        float[] heights=new float[4];
        byte[] normals=new byte[8];
        while(buf.hasRemaining()){
            int x=buf.getInt(),z=buf.getInt();
            for(int i=0;i<4;i++)heights[i]=buf.getFloat();
            float u=Float.float16ToFloat(buf.getShort()),v=Float.float16ToFloat(buf.getShort());
            float h=Float.float16ToFloat(buf.getShort());
            int side=(int)Float.float16ToFloat(buf.getShort());
            buf.get(normals);
            check(water.wet(x,z));
            check(Math.abs(water.flowX(x,z)-u)<.0001&&Math.abs(water.flowZ(x,z)-v)<.0001);
            check(Math.abs(water.depth(x,z)-h)<.0011);
            if(side==0){
                tops++;
                for(int j=0;j<4;j++)check(water.corner(x,z,j&1,j>>1)==heights[j]);
                if(mode==3){
                    if(x==water.minX())check(heights[1]==80.375f&&heights[3]==80.375f);
                    if(x==water.maxX())check(heights[0]==80.375f&&heights[2]==80.375f);
                    for(int j=0;j<4;j++)check(normals[j]==-48);
                }
                float base=water.bed(x,z);
                for(int k=0;k<8;k++){
                    float fx=(k%4)*.25f+.0625f,fz=(k/4)*.5f+(k%2==0?.0625f:.4375f);
                    double px=x+(double)fx,pz=z+(double)fz;
                    float top=water.surface(px,pz);
                    check(Math.abs(top-vertexStrip(heights,fx,fz))<.00002f);
                    check(water.sample(px,top,pz)==null&&water.sample(px,Math.nextDown(top),pz)!=null);
                    check(water.sample(px,base,pz)!=null&&water.sample(px,Math.nextDown(base),pz)==null);
                }
            }else{
                check(side>=1&&side<=4);
                for(int j=0;j<2;j++){
                    int dx=side==1?0:side==2?1:j,dz=side==3?0:side==4?1:j;
                    check(heights[2+j]==water.corner(x,z,dx,dz));
                    check(heights[j]>=water.bed(x,z)&&heights[j]<=heights[2+j]);
                }
            }
        }
        check(tops==water.wetCount());
        System.out.printf("PASS mode=%d wet=%d faces=%d bytes=%d%n",mode,tops,n,n*WaterMesh.STRIDE);
        if(mode>=5){
            long[] times=new long[35];
            for(int i=-15;i<times.length;i++){
                long start=System.nanoTime();
                check(n==WaterMesh.write(water,buf.clear(),(x,z)->true));
                if(i>=0)times[i]=System.nanoTime()-start;
            }
            Arrays.sort(times);
            System.out.printf(Locale.ROOT,"Mesh CPU only median=%.3f ms p95=%.3f ms%n",times[17]/1e6,times[33]/1e6);
        }
    }
    public static void main(String[] args)throws Exception{
        frustum();
        grid(1,1,0,0);
        grid(1,1,1,5);
        grid(2,1,2,8);
        grid(2,1,3,8);
        grid(1,1,4,36*5);
        grid(16,16,5,65536+4*256);
        grid(8,8,6,128*128+512);
        grid(16,16,6,256*256+1024);
        grid(2,1,7,9);
        loadedOnly();
    }
}
