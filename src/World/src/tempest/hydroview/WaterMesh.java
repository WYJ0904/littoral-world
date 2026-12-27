package tempest.hydroview;

import java.nio.ByteBuffer;
import tempest.Basin;
import tempest.hydro.Snapshot;

/** One instanced patch per wet column and per exposed drop. All elevations stay full precision. */
final class WaterMesh implements Snapshot.Visitor {
    static final int STRIDE=40;
    static final int VERTICES=14;
    @FunctionalInterface interface Resident { boolean hasChunk(int cx,int cz); }

    private final Basin.Frame water;
    private final ByteBuffer out;
    private final Resident resident;
    // NW, NE, SW, SE of the cell, then its four face neighbours. No per-cell allocation.
    private final float[] heights=new float[20];
    private static final int W=4,E=8,N=12,S=16;
    private int chunkX=Integer.MIN_VALUE,chunkZ;
    private boolean loaded;

    private WaterMesh(Basin.Frame water,ByteBuffer out,Resident resident){
        this.water=water;
        this.out=out;
        this.resident=resident;
    }

    static int capacity(int wetCount){
        return Math.multiplyExact(wetCount,5*STRIDE);
    }

    static int write(Basin.Frame water,ByteBuffer target,Resident resident){
        int start=target.position();
        water.forEach(new WaterMesh(water,target,resident));
        return (target.position()-start)/STRIDE;
    }

    @Override public void accept(int x,int z,float bed,float depth,float vx,float vz){
        // The active index groups columns by tile. Never draw over missing terrain or load a chunk.
        if((x>>4)!=chunkX||(z>>4)!=chunkZ){
            chunkX=x>>4;
            chunkZ=z>>4;
            loaded=resident.hasChunk(chunkX,chunkZ);
        }
        if(!loaded)return;
        float[] h=heights;
        water.corners(x,z,h,0);
        water.corners(x-1,z,h,W);
        water.corners(x+1,z,h,E);
        water.corners(x,z-1,h,N);
        water.corners(x,z+1,h,S);
        float a=h[0],b=h[1],c=h[2],d=h[3];
        short u=Float.floatToFloat16(vx),v=Float.floatToFloat16(vz),q=Float.floatToFloat16(depth);
        patch(x,z,a,b,c,d,u,v,q,0);

        // Shared edges receive the same two-sided normal. Never average through a dry bank.
        out.put(slope(h[W+1]==a?(b-h[W])*.5f:b-a));
        out.put(slope(h[E]==b?(h[E+1]-a)*.5f:b-a));
        out.put(slope(h[W+3]==c?(d-h[W+2])*.5f:d-c));
        out.put(slope(h[E+2]==d?(h[E+3]-c)*.5f:d-c));
        out.put(slope(h[N+2]==a?(c-h[N])*.5f:c-a));
        out.put(slope(h[N+3]==b?(d-h[N+1])*.5f:d-b));
        out.put(slope(h[S]==c?(h[S+2]-a)*.5f:c-a));
        out.put(slope(h[S+1]==d?(h[S+3]-b)*.5f:d-b));

        side(x,z,bed,a,c,h[W+1],h[W+3],u,v,q,1);
        side(x,z,bed,b,d,h[E],h[E+2],u,v,q,2);
        side(x,z,bed,a,b,h[N+2],h[N+3],u,v,q,3);
        side(x,z,bed,c,d,h[S],h[S+1],u,v,q,4);
    }

    private static byte slope(float value){
        return (byte)Math.clamp(Math.round(value*63.5f),-127,127);
    }

    private void side(int x,int z,float bed,float a,float b,float nearA,float nearB,
                      short u,short v,short q,int face){
        if(a<=nearA&&b<=nearB)return;
        float lowA=Math.min(a,Math.max(bed,nearA)),lowB=Math.min(b,Math.max(bed,nearB));
        if(lowA==a&&lowB==b)return;
        patch(x,z,lowA,lowB,a,b,u,v,q,face);
        out.putLong(0);
    }

    private void patch(int x,int z,float a,float b,float c,float d,short u,short v,short q,int face){
        out.putInt(x).putInt(z).putFloat(a).putFloat(b).putFloat(c).putFloat(d);
        out.putShort(u).putShort(v).putShort(q).putShort(Float.floatToFloat16(face));
    }
}
