package tempest.hydro;
import tempest.Basin;
import tempest.hydro.Runoff.*;
import static tempest.hydro.FloodReview.*;
public class GateReview {
    static class Dam extends MapDef {
        boolean gate,offWest;
        @Override public boolean select(int x,int z) {
            return super.select(x,z)&&!(offWest&&x<0);
        }
        @Override public Ground at(int x,int z) {
            if(x < -15 || x>15 || Math.abs(z)>3)return HIGH;
            if(x==0 && !(gate&&z==0))return HIGH;
            return LOW;
        }
    }
    static double east(Runoff g) {
        double h=0;
        for(int x=1;x<=15;x++)for(int z=-3;z<=3;z++)h+=g.depth[g.find(x,z)];
        return h;
    }
    public static void main(String[] args) {
        var m=new Dam();
        var g=init(m,Basin.Source.RAIN);
        for(int x=-15;x<0;x++)for(int z=-3;z<=3;z++){
            g.depth[g.find(x,z)]=4; g.added+=4;
        }
        double highestLeft=0,maxDrift=0,maxGateV=0;
        Snapshot old=null;
        for(int i=10;i<1500&&!g.finished;i++){
            if(i==50){old=new Snapshot(g);m.gate=true;g.changed(0,0);}
            if(i==150){m.gate=false;g.changed(0,0);}
            if(i==250){m.offWest=true;}
            if(i==270){m.gate=true;g.changed(0,0);m.offWest=false;}
            if(i==290)m.off=true;
            g.step(m,force(i,false,i>=300));check(g);
            var snap=new Snapshot(g);
            if(i<50&&east(g)>0)throw new AssertionError("leak through closed gate");
            if(i>=50&&i<150)maxGateV=Math.max(maxGateV,snap.flowX(0,0));
            if(i==149&&east(g)<4)throw new AssertionError("breach not working");
            if(i==150)highestLeft=east(g);
            if(i>150&&i<250)maxDrift=Math.max(maxDrift,east(g)-highestLeft);
            if(i>=150&&i<270&&snap.wet(0,0))throw new AssertionError("wet wall");
            if(i>=250&&i<270&&snap.wet(-1,0))throw new AssertionError("unloaded wet");
            if(i>=290&&snap.wetCount()!=0)throw new AssertionError("all unloaded");
            if(i==49||i==50||i==149||i==150||i==250||i==270||i==290||g.finished)
                System.out.printf("t=%d wet=%d total=%.4f east=%.4f gate=%.4f flow=%.4f residual=%.5g%n",
                    i,snap.wetCount(),snap.volume(),east(g),snap.depth(0,0),snap.flowX(0,0),snap.residual());
        }
        if(old.wet(1,0)||old.wet(0,0)||!old.wet(-1,0)||maxGateV<.01||maxDrift>1.e-7||!g.finished)throw new AssertionError("state");
    }
}
