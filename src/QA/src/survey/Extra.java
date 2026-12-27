package survey;
import net.minecraft.server.level.ServerPlayer;
final class Extra {
    static void tick(ServerPlayer p){RigidChecks.tick(p);SeaProbe.serverTick(p);HydroChecks.tick(p);}
    static void run(ServerPlayer p,String[] a){
        if(a[0].equals("rigid"))RigidChecks.run(p,a);
        else if(a[0].equals("boat"))SeaProbe.start(p,a);
        else if(a[0].equals("hydro"))HydroChecks.run(p,a);
        else Lab.log("UNSUPPORTED "+a[0]);
    }
}

