import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import tempest.boats.Hull;

/** A fixed-path replay using the first port run. It cannot predict collisions or a different path. */
public class TraceProbe {
    record Gauge(double sampled, double hull) {}
    record Summary(double rmse, double peak, int launches, int overEye) {}

    static Summary follow(List<Gauge> data, boolean original) {
        double y=data.getFirst().hull(), v=0, sum=0, peak=0;
        int launches=0,overEye=0;
        Hull.Surface prior=null;
        for (Gauge g : data) {
            var now=new Hull.Surface(g.sampled(),0,0,0,0,0,true,false,0);
            if (y>=g.sampled()) {
                // No support in air. Use the same gravity branch for both model variants.
                launches++;
                v-=.04;
                prior=null;
            } else {
                if (original) {
                    double rise=prior==null?0:Math.clamp(now.target()-prior.target(),-.08,.08);
                    v=Math.clamp(.4*v+.34*(now.target()-y)+.26*rise,-.095,.115);
                } else {
                    v=Hull.step(now,prior,y,v,0,2,false,false).vertical();
                }
                prior=now;
            }
            y+=v;
            double err=now.target()-y;
            sum+=err*err;
            peak=Math.max(peak,g.sampled()-y);
            if (g.sampled()-y>1.2) overEye++;
        }
        return new Summary(Math.sqrt(sum/data.size()),peak,launches,overEye);
    }

    public static void main(String[] args) throws IOException {
        Path run=Path.of(args[0]);
        List<Gauge> track=new ArrayList<>();
        try(var reader=Files.newBufferedReader(run.resolve("hydro-firstport/entities.csv"))) {
            reader.readLine();
            String line;
            while((line=reader.readLine())!=null) {
                if (!line.contains(",1474,oak_boat,")) continue;
                String[] a=line.split(",");
                if (track.isEmpty() && !Boolean.parseBoolean(a[21])) continue;
                double y=Double.parseDouble(a[18]);
                if (!Double.isFinite(y)) break;
                track.add(new Gauge(y,Double.parseDouble(a[6])));
            }
        }
        if (track.size()<800) throw new AssertionError("incomplete measured hydrograph");
        Summary old=follow(track,true), now=follow(track,false);
        System.out.printf("Run01 fixed trajectory, %d points%nold %s%nnew %s%n",track.size(),old,now);
        if(now.rmse()>=old.rmse() || now.overEye()>old.overEye() || now.launches()>old.launches()
                || now.peak()>=old.peak()) throw new AssertionError("hydrograph regression");

        double largest=0,damped=0,oldPitch=0,oldRoll=0,prevPitch=0,prevRoll=0;
        int samples=0;
        var stability=new Hull.Stability();
        try (var reader=Files.newBufferedReader(run.resolve("boat-client.csv"))) {
            reader.readLine();
            String line;
            while((line=reader.readLine())!=null) {
                String[] a=line.split(",");
                if (!Boolean.parseBoolean(a[11]) || !Boolean.parseBoolean(a[12])) {
                    stability.tick(null,0,false);
                    oldPitch=oldRoll=0;
                    prevPitch=stability.pitch();
                    prevRoll=stability.heel();
                    continue;
                }
                double pitch=Double.parseDouble(a[15]), roll=Double.parseDouble(a[16]);
                double level=Double.parseDouble(a[13]);
                double vx=Double.parseDouble(a[17]),vz=Double.parseDouble(a[18]),yaw=Double.parseDouble(a[9]);
                double tilt=roll+26*(vx*Math.cos(Math.toRadians(yaw))+vz*Math.sin(Math.toRadians(yaw)));
                var measured=new Hull.Surface(level,0,pitch,tilt,vx,vz,true,false,0);
                stability.tick(measured,yaw,false);
                var deck=stability.deck(measured);
                if(deck.y()!=level) throw new AssertionError("moved measured waterline");
                largest=Math.max(largest,Math.max(Math.abs(pitch-oldPitch),Math.abs(roll-oldRoll)));
                damped=Math.max(damped,Math.max(Math.abs(deck.pitch()-prevPitch),Math.abs(deck.roll()-prevRoll)));
                oldPitch=pitch;
                oldRoll=roll;
                prevPitch=deck.pitch();
                prevRoll=deck.roll();
                samples++;
            }
        }
        if(samples<150 || largest<30 || damped>4.00001) throw new AssertionError("deck smoothing");
        System.out.printf("Run01 client-authoritative wet samples=%d max angular step=%.3f -> %.3f degrees%n",
                samples,largest,damped);
    }
}
