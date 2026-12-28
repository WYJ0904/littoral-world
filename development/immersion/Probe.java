package tempest.immersion;

import java.util.Random;
import tempest.Basin;
import tempest.boats.Hull;
import tempest.hydro.Runoff;
import tempest.hydro.Snapshot;

/** Standalone checks. No world, registry, launcher or Minecraft process. */
public class Probe {
    private static int checks;
    private static void expect(boolean yes, String why) {
        checks++;
        if (!yes) throw new AssertionError(why);
    }

    static final class Frame extends Snapshot {
        Frame(Runoff field) { super(field); }
    }
    static final class Plot implements Runoff.Terrain {
        boolean unloaded;
        public boolean select(int x, int z) { return !unloaded && x>=-1 && x<=0 && z>=-1 && z<=0; }
        public Runoff.Ground column(int x,int z) {
            if (x==7) return Runoff.Ground.WALL;
            return new Runoff.Ground(z<0 ? 63.625f : 64f,false);
        }
    }
    static void boundary() {
        Plot plot=new Plot();
        Runoff flow=new Runoff(-1,64,-1,Basin.Source.RAIN);
        for (int i=1;i<=65;i++) flow.step(plot,new Runoff.Weather(i,5,360,6,1,1,0,false,false));
        Frame frame=new Frame(flow);
        expect(frame.wetCount()>20,"rain plot remained dry");
        expect(frame.column(7,0)==null && frame.column(999,-999)==null,"solid or unloaded support");
        int moving=0,slopes=0,triangles=0;
        for(int x=-17;x<=16;x++) for(int z=-17;z<=16;z++) {
            var c=frame.column(x,z);
            expect((c!=null)==frame.wet(x,z),"wet and visibility disagree");
            if(c==null) continue;
            double top=frame.surface(x,z), bed=frame.bed(x,z);
            expect(c.surface()==top && c.surface()-c.depth()==bed,"rounded bed");
            expect(c.flowX()==frame.flowX(x,z) && c.flowZ()==frame.flowZ(x,z),"current mismatch");
            if (Math.hypot(c.flowX(),c.flowZ())>.005) moving++;
            // Independently reconstruct vertex heights and sample inside each of the
            // eight non-degenerate triangles in flood.vsh's strip, away from the edges.
            int[] strip={0,3,1,4,2,5,5,3,3,6,4,7,5,8};
            double[] heights=new double[9];
            for(int node=0;node<9;node++) {
                double u=(node%3)*.5,v=(node/3)*.5;
                heights[node]=(1-v)*((1-u)*frame.corner(x,z,0,0)+u*frame.corner(x,z,1,0))
                        +v*((1-u)*frame.corner(x,z,0,1)+u*frame.corner(x,z,1,1));
            }
            for(int k=2;k<strip.length;k++) {
                int a=strip[k-2],b=strip[k-1],d=strip[k];
                if (a==b || b==d || a==d) continue;
                double px=x+.5*(.25*(a%3)+.375*(b%3)+.375*(d%3));
                double pz=z+.5*(.25*(a/3)+.375*(b/3)+.375*(d/3));
                double rendered=.25*heights[a]+.375*heights[b]+.375*heights[d];
                var local=frame.column(px,pz);
                expect(Math.abs(local.surface()-rendered)<.00003,"shader strip and physical mesh differ");
                expect(Immersion.contains(local,rendered-.001) && !Immersion.contains(local,rendered+.001),
                    "point just above rendered water line");
                triangles++;
            }
            for (double dx : new double[]{.03125,.3125,.5,.96875}) {
                double px=x+dx, pz=z+1-dx;
                var local=frame.column(px,pz);
                double waterline=frame.surface(px,pz);
                if (Math.abs(local.surface()-top)>1.e-4) slopes++;
                expect(local.surface()==waterline && waterline-local.depth()==bed,"off-centre surface");
                expect(local.flowX()==c.flowX() && local.flowZ()==c.flowZ(),"interpolated a foreign flux");
                for (double y : new double[]{Math.nextDown(bed),bed,Math.nextDown(waterline),waterline}) {
                    expect(Immersion.contains(local,y)==(frame.sample(px,y,pz)!=null),"point immersion");
                    expect(Immersion.contains(local,y)==(bed<=y && y<waterline),"point half-open interval");
                }
            }
            for (double y : new double[]{Math.nextDown(bed),bed,bed+.1,top-.01,Math.nextDown(top),top,Math.nextUp(top)}) {
                boolean contains=Immersion.contains(c,y);
                expect(contains==(frame.sample(x,y,z)!=null),"hydrodynamic and contact thresholds disagree");
                expect(contains==(bed<=y && y<top),"waterline should be half-open");
            }
        }
        expect(moving>5,"missing measured flux");
        expect(slopes>5,"only flat cells sampled");
        plot.unloaded=true;
        flow.step(plot,new Runoff.Weather(66,5,360,6,1,1,0,false,false));
        Frame gone=new Frame(flow);
        expect(gone.wetCount()==0 && gone.column(-1,-1)==null,"stale support after chunk unload");
        expect(frame.wetCount()>0,"earlier snapshot mutated");
        expect(triangles==8*frame.wetCount(),"missing wet triangles");
        System.out.printf("rain cells=%d moving=%d sloping samples=%d triangles=%d unloaded=%d%n",
                frame.wetCount(),moving,slopes,triangles,gone.wetCount());
    }
    static void momentum() {
        var c=new Basin.Sample(2,2,.12,-.04);
        var easy=Immersion.impulse(c,0,1.8,false,0,-.1,0,1);
        var normal=Immersion.impulse(c,0,1.8,false,0,-.1,0,2);
        var hard=Immersion.impulse(c,0,1.8,false,0,-.1,0,3);
        expect(easy.x()>0 && easy.x()<normal.x() && normal.x()<hard.x() && hard.z()<0,"difficulty");
        expect(Immersion.impulse(c,1.99,1.8,false,0,0,0,2).x()<normal.x()*.02,"thin-film force");
        expect(Immersion.impulse(c,2,1.8,false,0,0,0,2).x()==0,"force above surface");
        expect(Immersion.impulse(c,0,1.8,false,.12,0,-.04,2).x()==0,"motion matched current");
        expect(Immersion.impulse(c,0,.25,true,0,-1,0,2).y()>0,"plunging item");
        var rng=new Random(20261226);
        for(int i=0;i<10000;i++) {
            double u=rng.nextDouble(-.36,.36), v=rng.nextDouble(-.36,.36);
            double x=rng.nextDouble(-2,2),z=rng.nextDouble(-2,2);
            var a=Immersion.impulse(new Basin.Sample(3,3,u,v),rng.nextDouble(0,3),1.3,false,x,-.5,z,2);
            expect((u-x)*a.x()+(v-z)*a.z()>=0,"drag drives away from water");
            expect(a.y()==0 && Math.hypot(a.x(),a.z())<=.0650000001,"suspension or unbounded impulse");
        }
    }
    static void boats() {
        var flood=new Hull.Surface(5,0,0,-9,.32,0,true,false,0);
        var easy=Hull.step(flood,null,4.76,0,0,1,true,false);
        var hard=Hull.step(flood,null,4.76,0,0,3,true,false);
        expect(easy.rudder()<0 && hard.rudder()<easy.rudder(),"helm torque");
        expect(hard.impulseX()>easy.impulseX() && hard.impulseX()<=.03100001,"drift gain");
        var along=Hull.step(flood,null,4.76,0,90,3,true,false);
        expect(Math.abs(along.rudder())<1.e-7,"longitudinal steering");
        var line=Hull.step(flood,null,4.76,0,0,3,true,true);
        expect(line.rudder()==0 && line.impulseX()==0,"leashed drift");
        double y=4,dy=0;
        for(int i=0;i<100;i++) {
            var step=Hull.step(flood,flood,y,dy,0,2,false,false);
            double limit=y>=flood.y()-.52 ? .115 : .2050000001;
            dy=step.vertical(); y+=dy;
            expect(y<5 && dy>=-.095 && dy<=limit,"suspended hull");
        }
        expect(Math.abs(y-4.76)<1.e-6,"flotation did not settle");
        var sea=Hull.ocean(0,0,0,63,1,0,.22,.1,0,false);
        expect(Hull.step(sea,null,61,0,0,2,false,false).vertical()<=.115,"sea ascent changed");
        expect(Hull.step(flood,null,3,0,0,2,false,false).vertical()>.115,"no response to submerged deck");
        expect(Hull.step(flood,null,4.99,.04,0,2,false,false).vertical()<0,"lift on an emerging keel");
        var angular=new Hull.Stability();
        for(int i=0;i<40;i++){
            double heel=(i%2==0 ? 1 : -1)*23.;
            var input=new Hull.Surface(5,0,heel,-heel,.11,.01,true,false,0);
            angular.tick(input,0,false);
            var deck=angular.deck(input);
            expect(deck.y()==5 && deck.flowX()==.11 && Math.abs(deck.roll())<=4 && Math.abs(deck.pitch())<=4,
                   "slope filtering changed support or current");
        }
        expect(angular.deck(null)==null,"dry deck still carries water");
    }
    public static void main(String[] args) {
        boundary(); momentum(); boats();
        System.out.println("OK "+checks+" checks");
    }
}
