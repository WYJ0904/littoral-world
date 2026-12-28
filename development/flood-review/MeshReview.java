package tempest.hydroview;
import tempest.Basin;
import tempest.hydro.SurfaceScene;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Path;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.HashSet;
class MeshReview {
    static final double[] OFF={.001,.147,.499,.5,.752,.999};
    static int[] nodes;
    static double interp(double[] h,int k){
        double u=(k%3)*.5,v=(k/3)*.5;
        return (h[0]*(1-u)+h[1]*u)*(1-v)+(h[2]*(1-u)+h[3]*u)*v;
    }
    static double shaderPoint(double[] h,double x,double z){
        for(int i=2;i<nodes.length;i++){
            int a=nodes[i-2],b=nodes[i-1],c=nodes[i];
            if(a==b||b==c||a==c)continue;
            double ax=.5*(a%3),az=.5*(a/3),bx=.5*(b%3),bz=.5*(b/3),cx=.5*(c%3),cz=.5*(c/3);
            double det=(bz-cz)*(ax-cx)+(cx-bx)*(az-cz);
            if(det==0)continue;
            double wa=((bz-cz)*(x-cx)+(cx-bx)*(z-cz))/det;
            double wb=((cz-az)*(x-cx)+(ax-cx)*(z-cz))/det;
            double wc=1-wa-wb;
            if(wa>=-1.e-12&&wb>=-1.e-12&&wc>=-1.e-12)
                return interp(h,a)*wa+interp(h,b)*wb+interp(h,c)*wc;
        }
        throw new AssertionError("gap in triangle strip");
    }
    static void scene(int x0,int z0){
        var frame=SurfaceScene.make(x0,z0);
        var target=ByteBuffer.allocate(WaterMesh.capacity(frame.wetCount())).order(ByteOrder.nativeOrder());
        int n=WaterMesh.write(frame,target,(x,z)->true);
        if(target.position()!=n*WaterMesh.STRIDE||n<frame.wetCount()||n>frame.wetCount()*5)throw new AssertionError("face count");
        var seen=new HashSet<Long>();
        int samples=0;
        double worst=0;
        target.flip();
        for(int i=0;i<n;i++){
            int x=target.getInt(),z=target.getInt();
            double[] h={target.getFloat(),target.getFloat(),target.getFloat(),target.getFloat()};
            float vx=Float.float16ToFloat(target.getShort()),vz=Float.float16ToFloat(target.getShort());
            float depth=Float.float16ToFloat(target.getShort()),face=Float.float16ToFloat(target.getShort());
            target.getLong();
            if(!frame.wet(x,z)||face<0||face>4||depth<=0||!Float.isFinite(vx+vz+depth))throw new AssertionError("invalid face");
            if(face!=0){
                if(h[2]<h[0]||h[3]<h[1]||h[2]==h[0]&&h[3]==h[1])throw new AssertionError("inverted face");
                continue;
            }
            if(!seen.add((long)x<<32|(z&0xffffffffL)))throw new AssertionError("duplicate");
            for(double dx:OFF)for(double dz:OFF){
                double px=x+dx,pz=z+dz;
                double meshY=shaderPoint(h,px-x,pz-z);
                var c=frame.column(px,pz);
                worst=Math.max(worst,Math.abs(meshY-c.surface()));
                if(frame.sample(px,Math.nextDown(c.surface()),pz)==null
                || frame.sample(px,c.surface(),pz)!=null
                || frame.sample(px,Math.nextDown((double)frame.bed(x,z)),pz)!=null)throw new AssertionError("contact");
                samples++;
            }
        }
        if(seen.size()!=frame.wetCount()||worst>1.e-4)throw new AssertionError("mesh difference "+worst);
        int[] tileCount={0};frame.forEachTile((x,z)->tileCount[0]++);
        int[] queries={0};
        target.clear();
        int partial=WaterMesh.write(frame,target,(cx,cz)->{queries[0]++;return ((cx+cz)&1)==0;});
        for(int j=0;j<partial;j++){
            int x=target.getInt(j*WaterMesh.STRIDE),z=target.getInt(j*WaterMesh.STRIDE+4);
            if((((x>>4)+(z>>4))&1)!=0)throw new AssertionError("missing client chunk not culled");
        }
        target.clear();
        if(queries[0]!=tileCount[0]||partial==0||partial>=n||WaterMesh.write(frame,target,(x,z)->false)!=0)
            throw new AssertionError("client residency");
        System.out.printf("x=%d z=%d wet=%d faces=%d surface probes=%d max difference=%.9g tiles=%d partial faces=%d%n",x0,z0,frame.wetCount(),n,samples,worst,tileCount[0],partial);
    }
    public static void main(String[] args) throws Exception {
        String shader=Files.readString(Path.of(args[0]));
        String indices=shader.lines().filter(s->s.contains("const int nodes[")).findFirst().orElseThrow();
        nodes=Arrays.stream(indices.substring(indices.indexOf('(')+1,indices.indexOf(')')).split(",")).mapToInt(Integer::parseInt).toArray();
        if(nodes.length!=WaterMesh.VERTICES)throw new AssertionError("vertex count");
        scene(0,0);
        scene(-29999001,29999015);
    }
}
