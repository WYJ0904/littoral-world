package tempest.disaster;

import tempest.disaster.DamageBudget.Kind;
import tempest.disaster.HydraulicStress.Material;
import java.util.Locale;

public class PressureTest {
    static int checks;
    static void expect(boolean b, String m) {
        ++checks;
        if (!b) throw new AssertionError(m);
    }

    static int failure(Material m, double depth, double v, int mode, int severity, int side, int braces) {
        var pressure = new HydraulicStress();
        double resistance = HydraulicStress.footingResistance(m, braces);
        for (int t = 0; t <= 1800; t += 5)
            if (pressure.sample(t,depth,v,0,side,0,m,resistance,mode,severity)) return t;
        return Integer.MAX_VALUE;
    }

    public static void main(String[] args) {
        for (var m: Material.values()) {
            for (int speed=0; speed<=36; ++speed) {
                double v=speed*.01;
                expect(failure(m,4,v,0,100,1,0)==Integer.MAX_VALUE,"disabled");
                expect(failure(m,4,-v,3,100,1,0)==Integer.MAX_VALUE,"downstream");
                expect(failure(m,.02,v,3,100,1,0)==Integer.MAX_VALUE,"dry");
                expect(failure(m,2,v,2,65,1,0)>=failure(m,2,v,3,65,1,0),"mode");
                expect(failure(m,2,v,3,20,1,0)>=failure(m,2,v,3,100,1,0),"severity");
                expect(failure(m,2,v,3,100,1,2)>=failure(m,2,v,3,100,1,0),"bracing");
                expect(failure(m,.5,v,2,65,1,0)>=failure(m,3,v,2,65,1,0),"depth");
                expect(failure(m,2,v,3,100,1,0)>=m.minimumTicks,"flash");
            }
            expect(failure(m,6,0,3,100,1,0)==Integer.MAX_VALUE,"stagnant");
            var s=new HydraulicStress();
            expect(!s.sample(1,4,.36,0,1,0,m,1,3,100),"initial");
            expect(!s.sample(30,4,.36,0,1,0,m,1,3,100),"measurement gap");
            expect(!s.sample(31,Double.NaN,.36,0,1,0,m,1,3,100),"nan");
            int side=m==Material.MASONRY || m==Material.TIMBER ? 1:0;
            int braces=side*2;
            System.out.printf(Locale.ROOT,"%-10s onset ticks at 2m 0.08 blocks/t: true65=%d extreme100=%d%n",
                m,failure(m,2,.08,2,65,side,braces),failure(m,2,.08,3,100,side,braces));
        }
        var b=new DamageBudget();
        for (int age=0; age<500; ++age) {
            b.begin(3,age,20_000_000L);
            expect(b.remaining==6,"writes");
            for(int i=0;i<6;++i)b.record(Kind.FOOTING);
            expect(b.remaining==0,"tick cap");
            b.begin(3,age,45_000_000L);
            expect(b.remaining==3,"slow tick");
            b.begin(3,age,70_000_000L);
            expect(b.remaining==1,"overloaded");
            b.begin(3,age,100_000_000L);
            expect(b.remaining==0 && b.readings==0 && b.survey==0,"pause");
            b.begin(0,age,10_000_000L);
            expect(b.remaining==0 && b.readings==0 && b.survey==0,"off");
        }
        expect(b.count(Kind.FOOTING)==3000,"no event cap");
        for (int phase=0; phase<10; phase++) {
            var light=new DamageBudget();
            for (int t=phase;t<phase+65;t++) {
                light.begin(1,t,10_000_000L);
                expect(light.remaining==((t-phase)%10==0?1:0),"cooldown follows the actual cut");
                if (light.remaining>0)light.record(Kind.BANK);
            }
            expect(light.count(Kind.BANK)==7,"light can cut in every survey phase");
        }
        System.out.println("pressure + budget checks="+checks);
    }
}
