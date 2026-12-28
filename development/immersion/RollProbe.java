package tempest.immersion;

import java.util.HashSet;
import java.util.function.IntFunction;
import tempest.Basin;
import tempest.boats.Hull;
import tempest.boats.Hull.Stability;
import tempest.boats.Hull.Stability.Event;

/** Independent load histories. The integrator alone determines warning, spill and recovery. */
public final class RollProbe {
    private static int checks;
    static void check(boolean test,String message) {
        checks++;
        if (!test) throw new AssertionError(message);
    }

    static Hull.Surface water(double cross,double tilt,double shear) {
        return new Hull.Surface(5,0,0,tilt,cross,0,true,false,shear);
    }

    static Event step(Stability s, Hull.Surface input, double yaw, boolean eligible) {
        double old=s.heel(),rate=s.angularVelocity();
        var event=s.tick(input,yaw,eligible);
        double delta=s.heel()-old;
        check(Math.abs(delta-s.angularVelocity())<1.e-7,"angle not integrated from angular velocity");
        check(Math.abs(s.angularVelocity())<4 && Math.abs(s.heel())<=110.0001,"angle or rate out of range");
        check(Math.abs(s.angularVelocity()-rate)<.574,"discontinuous roll acceleration");
        if (event==Event.WARN) check(eligible && Math.abs(s.heel())>=18 && Math.abs(s.heel())<50,"late warning");
        if (event==Event.CAPSIZE) {
            check(eligible && Math.abs(old)<82 && Math.abs(s.heel())>=82,"spill away from actual threshold");
            check(s.angularVelocity()*s.heel()>0 && s.recovering(),"inward motion caused a spill");
        }
        return event;
    }

    record Run(int warning, int spill, int duration, double angle, double rate, double peak) {}
    static Run run(String name,IntFunction<Hull.Surface> approach,IntFunction<Hull.Surface> residual) {
        var hull=new Stability();
        var replica=new Stability();
        int warning=-1,spill=-1;
        double angle=0,rate=0,peak=0;
        for(int i=1;i<=500;i++) {
            var input=spill<0 ? approach.apply(i) : residual.apply(i-spill);
            // Disturb the replica, reconcile, then compare a complete predicted step.
            replica.tick(water(-.1,3,.01),25,false);
            replica.adopt(hull.attitude());
            var predicted=replica.tick(input,0,spill<0);
            var e=step(hull,input,0,spill<0);
            check(e==predicted && replica.attitude().equals(hull.attitude()),"momentum after a handoff");
            if(e==Event.WARN) warning=i;
            if(e==Event.CAPSIZE) {
                check(warning>0 && i>warning,"unannounced spill");
                spill=i;
                angle=hull.heel();
                rate=hull.angularVelocity();
            }
            peak=Math.max(peak,Math.abs(hull.heel()));
            if(spill>0 && !hull.recovering()) {
                double slope=input==null ? 0 : input.roll();
                check(Math.abs(hull.heel()-slope)<18 && Math.abs(hull.angularVelocity())<Math.toDegrees(.025),
                        "unsafe reboarding");
                if (Math.abs(slope)<=10) check(Math.abs(hull.heel())<28,"ordinary water safety");
                System.out.printf("%s warn=%d spill=%d angle=%+.3f speed=%+.3f deg/t peak=%.3f recoveredAfter=%d%n",
                        name,warning,spill,angle,rate,peak,i-spill);
                return new Run(warning,spill,i-spill,angle,rate,peak);
            }
        }
        throw new AssertionError(name+" missing instability or recovery");
    }

    static void avoidance() {
        var fast=water(.36,0,0);
        for(String action:new String[]{"unarmed","head-on","disarm","alternating","brief","gentle"}) {
            var h=new Stability();
            boolean warned=false,interrupted=false;
            for(int t=0;t<240;t++) {
                var input=fast;
                double yaw=0;
                boolean armed=true;
                switch(action) {
                    case "unarmed" -> armed=false;
                    case "head-on" -> { if(warned) yaw=90; }
                    case "disarm" -> {
                        if(Math.abs(h.heel())>70) interrupted=true;
                        if(interrupted) armed=false;
                    }
                    case "alternating" -> input=water(t%8<4 ? .36 : -.36,0,0);
                    case "brief" -> { if(warned) input=water(0,0,0); }
                    case "gentle" -> input=water(.18,3,.03);
                }
                var e=step(h,input,yaw,armed);
                if(e==Event.WARN) warned=true;
                check(e!=Event.CAPSIZE && !h.recovering(),action+" unsafe ejection");
            }
            if(action.equals("disarm")) check(warned && interrupted,"disarm never exercised");
            if(action.equals("head-on") || action.equals("brief"))
                check(warned && Math.abs(h.heel())<.1,"load did not subside after "+action);
            if(action.equals("unarmed")) check(!warned,"unarmed hull warned");
            System.out.printf("avoidance=%s warned=%s endAngle=%+.3f%n",action,warned,h.heel());
        }
    }

    static void drift(int difficulty) {
        var hull=new Stability();
        var tide=water(.32,0,0);
        for (int t=0;t<300 && !hull.recovering();t++) step(hull,tide,0,true);
        check(hull.recovering(),"no rough water trial");
        double ship=0,swimmer=0,boatSpeed=.31,swimSpeed=0;
        int elapsed=0;
        while(hull.recovering()) {
            var m=Hull.step(tide,tide,4.76,0,0,difficulty,false,false);
            var drag=hull.rightingDrag(m,boatSpeed,0);
            boatSpeed=.9*boatSpeed+drag.impulseX();
            ship+=boatSpeed;
            swimSpeed+=Immersion.impulse(new Basin.Sample(5,2,.32,0),3,1.8,false,swimSpeed,0,0,difficulty).x();
            swimmer+=swimSpeed;
            swimSpeed*=.8;
            step(hull,tide,0,false);
            check(++elapsed<180,"righting never settled");
        }
        check(ship>0 && Math.abs(ship-swimmer)<2.25,"drift during righting");
        System.out.printf("difficulty=%d recoveredAfter=%d hull=%.3f modelSwimmer=%.3f gap=%.3f%n",
                difficulty,elapsed,ship,swimmer,Math.abs(ship-swimmer));
    }
    public static void main(String[] args) {
        var times=new HashSet<Integer>();
        int prior=Integer.MAX_VALUE;
        for(double v:new double[]{.29,.30,.32,.34,.36}) {
            var in=water(v,0,0);
            var a=run("cross="+v,t->in,t->in);
            check(a.spill()<prior && a.peak()>Math.abs(a.angle()),"inertia not tied to loading");
            prior=a.spill();
            times.add(a.duration());
        }
        check(times.size()>2,"recovery duration did not vary with load");
        var left=run("reversed",t->water(-.34,0,0),t->water(-.34,0,0));
        check(left.angle()>0 && left.rate()>0,"wrong roll direction");
        IntFunction<Hull.Surface> pulse=t->water(.32+.028*Math.sin(.12*t),-6*Math.cos(.15*t),.05*Math.sin(.18*t));
        var calm=run("pulse-calm",pulse,t->water(0,0,0));
        var change=run("pulse-counterflow",pulse,t->water(-.27,10*Math.cos(.13*t),.04));
        var dry=run("pulse-dry",pulse,t->null);
        check(calm.spill()==change.spill() && dry.spill()==calm.spill() && calm.duration()!=change.duration(),
                "recovery ignored changing load");
        var aiding=run("with-slope",t->water(.32,-12,.09),t->water(.2,-10,0));
        var uphill=run("against-slope",t->water(.32,12,.09),t->water(.2,10,0));
        check(aiding.spill()<uphill.spill(),"wave slope does not affect overturning torque");
        for(int sign:new int[]{-1,1}) {
            var steep=water(sign*.36,-sign*Math.toDegrees(Math.atan(.42)),0);
            run("steep-current="+sign,t->steep,t->steep);
        }
        avoidance();
        for(int d=1;d<=3;d++) drift(d);
        System.out.println("OK "+checks+" roll checks");
    }
}
