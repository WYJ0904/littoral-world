package survey;

import dynamics.Dynamics;
import dynamics.visual.RigidView;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import net.minecraft.client.Minecraft;
import net.minecraft.server.level.ServerPlayer;

/** Opt-in black-box interpolation audit outside the timed windows. */
final class RigidFrames {
    private static PrintWriter rows;
    private static volatile PrintWriter server;
    private static String name="";
    private static int sceneFrame;
    private static long last;
    static void start(String[] a)throws IOException {
        if(a[1].equals("off")){finish();return;}
        if(rows!=null)throw new IllegalStateException("already recording");
        name="";
        rows=new PrintWriter(Files.newBufferedWriter(Lab.dir.resolve("poses-"+a[1]+".csv"),StandardOpenOption.CREATE_NEW));
        server=new PrintWriter(Files.newBufferedWriter(Lab.dir.resolve("step-"+a[1]+".csv"),StandardOpenOption.CREATE_NEW));
        rows.println("case,frame,tick,alpha,sampled,overlap,drawn,key,block,x,y,z,qx,qy,qz,qw,light");
        server.println("case,tick,ns,scans,created,active,moving,groups,reads,substeps,contacts,settled,items,fractures,impacts");
    }
    static void tickServer(ServerPlayer p){
        var writer=server;
        if(writer==null)return;
        writer.println(RigidChecks.caseName()+","+p.level().getGameTime()+","+Dynamics.lastStepNanos()+","+Dynamics.scanned()+","+Dynamics.created()+","+Dynamics.active()+","+Dynamics.moving()+","+Dynamics.groups()+","+Dynamics.worldReads()+","+Dynamics.substeps()+","+Dynamics.contacts()+","+Dynamics.totalSettled()+","+Dynamics.totalDrops()+","+Dynamics.totalFractures()+","+Dynamics.totalImpacts());
    }
    static void render(Minecraft m){
        if(rows==null)return;
        var f=RigidView.lastFrame();
        if(last==f.index() || f.sampled()==0)return;
        last=f.index();
        String label=RigidChecks.caseName();
        if(!name.equals(label)){name=label;sceneFrame=0;}
        String prefix=label+","+f.index()+","+f.gameTime()+","+f.alpha()+","+f.sampled()+","+f.overlap()+","+f.draws().size()+",";
        for(var d:f.draws()){
            var p=d.pose();
            rows.println(prefix+d.key()+","+d.state().getBlock()+","+p.x()+","+p.y()+","+p.z()+","+p.qx()+","+p.qy()+","+p.qz()+","+p.qw()+","+d.light());
        }
        if(f.draws().isEmpty()){rows.println(prefix+",,,,,,,,,");return;}
        sceneFrame++;
        if((label.equals("iron") && (sceneFrame==3 || sceneFrame==10 || sceneFrame==18)) ||
                (label.equals("tnt") && (sceneFrame==6 || sceneFrame==19)))Lab.picture(m,"check-"+label+"-"+sceneFrame);
    }
    static void finish(){
        if(rows!=null)rows.close();
        if(server!=null)server.close();
        server=rows=null;
    }
}
