package tempest.disaster;
import tempest.boats.Hull;
import static tempest.disaster.DamageBudget.Kind.BANK;
import static tempest.disaster.HydraulicStress.Material.TIMBER;
public final class EffectsReview {
    static void require(boolean condition,String name){if(!condition)throw new AssertionError(name);}
    static void budget(){
        int[] counts=new int[4];
        for(int mode=0;mode<4;mode++){
            var b=new DamageBudget();
            for(int i=0;i<40;i++){
                b.begin(mode,i,15_000_000L);
                while(b.remaining>0){b.record(BANK);counts[mode]++;}
                require(counts[mode]==b.count(BANK),"unaccounted edit");
            }
            b.begin(mode,40,110_000_000L);
            require(b.remaining==0&&b.readings==0&&b.survey==0,"load shedding");
        }
        require(counts[0]==0&&counts[1]<=4&&counts[1]>0&&counts[1]<counts[2]&&counts[2]<counts[3],"mode limits");
        System.out.println("40-tick write allowances by mode "+java.util.Arrays.toString(counts)+"; overloaded budget=0");
    }
    static void stress(){
        var s=new HydraulicStress();
        for(int i=0;i<300;i+=5)require(!s.sample(i,4,-.3,0,1,0,TIMBER,1,3,100),"receding cut");
        int first=-1;
        for(int i=300;i<600;i+=5)if(s.sample(i,4,.3,0,1,0,TIMBER,1,3,100)&&first<0)first=i;
        require(first>=300+TIMBER.minimumTicks&&s.unstable(TIMBER),"minimum exposure");
        require(!s.sample(600,4,.3,0,1,0,TIMBER,1,0,100)&&!s.unstable(TIMBER),"disabled");
        require(!s.sample(605,4,.3,0,1,0,TIMBER,1,3,100),"stale exposure");
        require(!s.sample(610,0,.3,0,1,0,TIMBER,1,3,100)&&!s.stressedSince(600),"dry reset");
        System.out.printf("timber: no reverse cuts, sustained cut after %d ticks; disable/rearm/dry checks passed%n",first-300);
    }
    static void hull(){
        // The same current can roll or stabilize a hull, depending on the actual cross-slope.
        var surge=new Hull.Surface(68,0,19,-14,.32,0,true,false,0);
        var st=new Hull.Stability();
        double y=63,vy=0,maxV=0;
        int warn=-1,tip=-1;
        for(int i=0;i<115;i++){
            var a=st.tick(surge,0,i<50);
            if(a==Hull.Stability.Event.WARN)warn=i;
            if(a==Hull.Stability.Event.CAPSIZE)tip=i;
            var deck=st.deck(surge);
            require(deck.y()==surge.y(),"heel raised water");
            var motion=Hull.step(deck,surge,y,vy,0,3,true,false);
            require(Math.hypot(motion.impulseX(),motion.impulseZ())<=.0310001,"excess horizontal impulse");
            vy=motion.vertical();y+=vy;maxV=Math.max(maxV,Math.abs(vy));
        }
        require(maxV<.21&&Math.abs(y-surge.target())<.001,"heave");
        require(warn>=0&&tip>warn&&!st.recovering()&&st.deck(null)==null,"warning, capsize, recovery");
        var safe=new Hull.Stability();
        for(int i=0;i<100;i++)require(safe.tick(surge,90,true)==Hull.Stability.Event.NONE,"head-on capsize");
        for(int i=0;i<100;i++)require(safe.tick(surge,0,false)==Hull.Stability.Event.NONE,"ineligible capsize");
        var counterSlope=new Hull.Surface(68,0,19,22.78,.32,0,true,false,0);
        safe=new Hull.Stability();
        for(int i=0;i<180;i++)require(safe.tick(counterSlope,0,true)!=Hull.Stability.Event.CAPSIZE,"opposite slope failed to stabilize");
        System.out.printf("hull y=%.3f target=%.3f peakVy=%.3f warning=%d capsize=%d recovered=%s%n",y,surge.target(),maxV,warn,tip,!st.recovering());
    }
    public static void main(String[]args){budget();stress();hull();}
}
