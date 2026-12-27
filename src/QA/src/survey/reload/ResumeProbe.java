package dynamics;

import java.util.*;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.Level;
import org.joml.Vector3dc;

/** Only in the disposable test JAR. Observe the same SavedData across normal integrated-server shutdown. */
public final class ResumeProbe {
    private static volatile boolean selected;
    private static Map<Long,Tuple> closing;
    private static int count;
    private static boolean reloaded,continued;
    private record Tuple(String identity,double[] motion){}
    public static void arm(){
        if(!Boolean.getBoolean("lw.disposable"))throw new IllegalStateException();
        selected=true;reloaded=continued=false;closing=null;
    }
    public static void init(){
        ServerLifecycleEvents.SERVER_STOPPING.register(server->capture(server,"stopping"));
        ServerLifecycleEvents.AFTER_SAVE.register((server,flush,force)->capture(server,"saved"));
        ServerLifecycleEvents.SERVER_STARTED.register(server->{
            if(!selected || closing==null)return;
            var opened=snapshot(server);
            reloaded=true;
            boolean same=!closing.isEmpty() && closing.keySet().equals(opened.keySet());
            double worst=0;
            for(var entry:opened.entrySet()){
                var saved=closing.get(entry.getKey());
                if(saved==null || !saved.identity.equals(entry.getValue().identity)){same=false;continue;}
                for(int i=0;i<saved.motion.length;i++)worst=Math.max(worst,Math.abs(saved.motion[i]-entry.getValue().motion[i]));
            }
            count=opened.size();
            log("restored="+count+" unchanged="+same+" numericError="+worst+" permission="+littoral.Config.current().allowDamage());
            if(!same || !(worst<1e-8))log("FAIL save/load mismatch");
        });
    }
    private static void capture(MinecraftServer server,String label){
        if(!selected || reloaded || server.overworld()==null)return;
        closing=snapshot(server);
        var first=closing.isEmpty()?null:closing.values().iterator().next();
        log(label+" bodies="+closing.size()+" example="+(first==null?"none":first.identity+Arrays.toString(first.motion)));
    }
    private static Map<Long,Tuple> snapshot(MinecraftServer server){
        var map=new TreeMap<Long,Tuple>();
        var data=server.overworld().getDataStorage().get(BodyStore.TYPE);
        if(data!=null)for(var b:data.bodies){
            var q=b.rotation();
            Vector3dc pos=b.position(),v=b.velocity(),w=b.angularVelocity();
            var motion=new double[]{pos.x(),pos.y(),pos.z(),v.x(),v.y(),v.z(),q.x(),q.y(),q.z(),q.w(),w.x(),w.y(),w.z()};
            for(var p:b.parts()){
                var cell=data.cells.get(p.key());
                if(map.put(p.key(),new Tuple(cell+" age="+b.age()+" rest="+b.restTicks()+" ",motion))!=null)throw new IllegalStateException("duplicated key");
            }
        }
        return map;
    }
    public static void resumed(){
        if(selected && reloaded && !continued && Dynamics.snapshot(Level.OVERWORLD).stream().anyMatch(s->closing.containsKey(s.key())&&!s.current().equals(s.previous()))){
            continued=true;log("motion continued, active="+Dynamics.active());
        }
    }
    public static void report(){
        long delivered=Dynamics.totalDrops()+Dynamics.totalSettled();
        log((selected && reloaded && continued && delivered==count && count>0 && Dynamics.active()==0?"PASS":"FAIL")+
            " motion="+continued+" owned="+count+" settled="+Dynamics.totalSettled()+" items="+Dynamics.totalDrops()+" active="+Dynamics.active());
        selected=false;
    }
    private static void log(String s){System.out.println("[TransitQA] "+s);}
}
