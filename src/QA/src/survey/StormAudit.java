package survey;

import java.nio.file.*;
import java.util.*;
import java.io.*;
import dynamics.Dynamics;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.BlockTags;
import tempest.Basin;
import tempest.Tempest;

/** Track actual moving cell identities through weather and collisions. Disabled for perf windows. */
final class StormAudit {
    static final class Trace {
        final long key;
        final String material;
        final double x,y,z;
        final boolean timber;
        int samples,wet,wind,started;
        double hx,hz,travel,rise,wetTrip;
        Trace(Dynamics.Sample s){
            var a=s.previous();
            key=s.key();material=s.state().getBlock().toString();
            x=a.x();y=a.y();z=a.z();
            timber=s.state().is(BlockTags.LOGS)||s.state().is(BlockTags.PLANKS);
            started=Tempest.serverAge();
        }
        void track(Dynamics.Pose p){
            var storm=Tempest.serverStorm();
            samples++;
            travel=Math.max(travel,Math.hypot(p.x()-x,p.z()-z));rise=Math.max(rise,p.y()-y);
            var w=Basin.column(storm,p.x(),p.z());
            if(w!=null && p.y()-.5<w.surface() && p.y()+.5>w.surface()-w.depth()){
                if(wet++==0){hx=p.x();hz=p.z();}
                wetTrip=Math.max(wetTrip,Math.hypot(p.x()-hx,p.z()-hz));
            }
            if(storm!=null && storm.tornado() && storm.power(Tempest.serverAge())>0){
                double t=Tempest.serverAge()*.05;
                if(Math.hypot(storm.x()+storm.driftX(t)-p.x(),storm.z()+storm.driftZ(t)-p.z())<38)wind++;
            }
        }
    }
    static Map<Long,Trace> data;
    static long created,settled,items,fractures;
    static int peak;
    static String label;
    static void command(ServerPlayer p,String[] a)throws IOException{
        if(a[1].equals("start")){
            if(data!=null || !a[2].matches("[a-zA-Z0-9_-]+"))throw new IllegalStateException();
            data=new TreeMap<>();label=a[2];peak=0;created=Dynamics.totalCreated();settled=Dynamics.totalSettled();
            items=Dynamics.totalDrops();fractures=Dynamics.totalFractures();
        }else if(a[1].equals("stop") && data!=null){
            int wood=0,wet=0,moved=0,lifted=0;
            try(var out=Files.newBufferedWriter(Lab.dir.resolve("weather-cells-"+label+".csv"),StandardOpenOption.CREATE_NEW)){
                out.write("key,material,x,y,z,firstAge,samples,wetSamples,nearVortex,travel,maxRise,fromFirstWet\n");
                for(var d:data.values()){
                    if(d.timber)wood++;
                    if(d.wet>0)wet++;
                    if(d.wet>0 && d.wetTrip>1 && d.timber)moved++;
                    if(d.wind>0 && d.rise>1)lifted++;
                    out.write(d.key+","+d.material+","+d.x+","+d.y+","+d.z+","+d.started+","+d.samples+","+d.wet+","+d.wind+","+d.travel+","+d.rise+","+d.wetTrip+"\n");
                }
            }
            Lab.log("STORM_AUDIT "+label+" tracked="+data.size()+" wood="+wood+" immersed="+wet+" timberMovedAfterContact="+moved+
                " roseInsideStorm="+lifted+" totalCreated="+(Dynamics.totalCreated()-created)+" settled="+(Dynamics.totalSettled()-settled)+
                " items="+(Dynamics.totalDrops()-items)+" fractures="+(Dynamics.totalFractures()-fractures)+" active="+Dynamics.active()+" peak="+peak);
            data=null;
        }
    }
    static void step(ServerPlayer p){
        if(data==null)return;
        peak=Math.max(peak,Dynamics.active());
        for(var d:Dynamics.snapshot(p.level().dimension()))data.computeIfAbsent(d.key(),key->new Trace(d)).track(d.current());
    }
}
