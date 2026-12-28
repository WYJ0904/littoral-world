package dynamics.rigid;

import dynamics.rigid.RigidBody.Part;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Random;
import org.joml.Quaterniond;
import org.joml.Vector3d;
import org.joml.Vector3dc;

/** Deterministic physical and persistence checks without a Minecraft process. */
public final class Regression {
    private static final RigidSolver.World AIR = (x,y,z,out) -> {};
    private static final RigidSolver.World FLOOR = (x,y,z,out) -> {
        if (y == -1) out.box(x,y,z,x+1,0,z+1,.73,.105);
    };
    private static int checks;
    private static int tests;
    private static void check(boolean condition, String what) {
        ++checks;
        if (!condition) throw new AssertionError(what);
    }
    private static void near(double actual,double expected,double tolerance,String what) {
        ++checks;
        if (!(Math.abs(actual-expected)<=tolerance))
            throw new AssertionError(what+" actual="+actual+" expected="+expected+" tolerance="+tolerance);
    }
    private static void vec(Vector3dc actual,Vector3dc expected,double tol,String what) {
        near(actual.distance(expected),0,tol,what);
    }
    private static void test(String name,Runnable block) {
        int before = checks;
        block.run();
        ++tests;
        System.out.printf("PASS  %-44s %d checks%n",name,checks-before);
    }
    private static void reject(Runnable block) {
        boolean failed = false;
        try { block.run(); }
        catch (IllegalArgumentException expected) { failed = true; }
        check(failed,"invalid input admitted");
    }
    private static Part part(long key,int x,int y,int z,double mass,double cohesion) {
        return new Part(key,x,y,z,mass,.63,.105,cohesion);
    }
    private static RigidBody cube(int x,int y,int z) {
        return new RigidBody(List.of(part((((long)x)<<32)^((long)y<<16)^z,x,y,z,1,.8)));
    }
    private static RigidBody cube(int x,int y,int z,double mass,double friction,double bounce) {
        return new RigidBody(List.of(new Part((((long)x)<<32)^((long)y<<16)^z,x,y,z,mass,friction,bounce,2)));
    }
    private static RigidBody beam(int n,int y,double strength) {
        var p = new ArrayList<Part>();
        for (int i=0; i<n; ++i) p.add(part(i+1,i,y,0,1+i%3,strength));
        return new RigidBody(p);
    }
    private static void finite(RigidBody b) {
        check(b.position().isFinite() && b.rotation().isFinite() && b.velocity().isFinite() &&
              b.angularVelocity().isFinite() && Double.isFinite(b.impact()),"non-finite state");
        near(b.rotation().lengthSquared(),1,1e-10,"unit orientation");
        for (Part p : b.parts()) check(b.center(p).isFinite(),"finite constituent center");
    }
    private static void run(RigidSolver solver,RigidBody b,RigidSolver.World w,int n) {
        for (int i=0;i<n;++i) {
            check(solver.step(List.of(b),w).isEmpty(),"unexpected split");
            finite(b);
            check(solver.substeps() >= 1 && solver.substeps() <= 83,"substep bound");
        }
    }
    private static RigidBody copy(RigidBody source) {
        RigidBody target = new RigidBody(source.parts());
        target.restore(new Vector3d(source.position()),new Quaterniond(source.rotation()),
            new Vector3d(source.velocity()),new Vector3d(source.angularVelocity()),source.age(),source.restTicks());
        return target;
    }
    private static Vector3d at(RigidBody body,Vector3dc p) {
        return new Vector3d(body.angularVelocity()).cross(new Vector3d(p).sub(body.position())).add(body.velocity());
    }
    private static Vector3d angularMomentum(RigidBody body) {
        Vector3d sum = new Vector3d();
        for (Part part : body.parts()) {
            Vector3d r = body.center(part).sub(body.position());
            Vector3d motion = new Vector3d(body.angularVelocity()).cross(r).mul(part.mass());
            sum.add(r.cross(motion)).fma(part.mass()/6,body.angularVelocity());
        }
        return sum;
    }

    private static void inputAndGravity() {
        reject(() -> new RigidBody(List.of()));
        reject(() -> new RigidBody(List.of(part(1,0,0,0,1,1),part(2,2,0,0,1,1))));
        reject(() -> new RigidBody(List.of(part(7,0,0,0,1,1),part(7,1,0,0,1,1))));
        reject(() -> part(1,0,0,0,Double.NaN,1));
        reject(() -> part(1,0,0,0,1,-1));
        reject(() -> beam(65,0,1));
        reject(() -> cube(0,0,0).restore(new Vector3d(),new Quaterniond(0,0,0,0),
            new Vector3d(),new Vector3d(),0,0));
        reject(() -> cube(0,0,0).impulse(Double.NaN,0,0,0,0,0));
        var solver = new RigidSolver();
        var b = cube(-29999900,300,29999800,19.3,.46,.09);
        var fast = cube(0,200,0);
        fast.impulse(2.5,0,0,.5,200.5,.5);
        for (int t=1;t<=120;++t) {
            check(solver.step(List.of(b,fast),AIR).isEmpty(),"unexpected fracture in air");
            near(b.velocity().y(),-.04*t,1e-11,"vy");
            near(b.position().y(),300.5-.02*t*(t+1),1e-9,"semi-implicit y");
            near(fast.position().x(),.5+2.5*t,1e-9,"transverse motion");
            near(fast.velocity().y(),b.velocity().y(),1e-12,"mass-independent gravity");
            check(!b.grounded() && !b.sleeping() && b.age()==t,"air must not sleep");
        }
    }

    private static void massAndSpin() {
        RigidBody b = new RigidBody(List.of(part(1,0,0,0,1,100),part(2,1,0,0,3,100)));
        near(b.mass(),4,1e-12,"total mass");
        vec(b.position(),new Vector3d(1.25,.5,.5),1e-12,"mass center");
        b.impulse(0,.2,0,.5,.5,.5);
        near(b.velocity().y(),.05,1e-12,"linear impulse");
        near(b.angularVelocity().z(),-.75*.2/(4.0/6+.75),1e-12,"parallel-axis inertia");
        var simple = cube(0,3,0);
        simple.impulse(.1,0,0,.5,4,.5);
        near(simple.angularVelocity().z(),-.3,1e-12,"unit cube inertia and sign");
        var shape = new RigidBody(List.of(part(1,0,0,0,1,10),part(2,0,1,0,2,10),
              part(3,1,1,0,1,10),part(4,1,1,1,4,10)));
        shape.restore(shape.position(),new Quaterniond().rotateXYZ(.3,.4,.6),
            new Vector3d(.13,.07,-.05),new Vector3d(.18,.11,.15),13,0);
        Vector3d before = angularMomentum(shape);
        double energy = .5 * before.dot(shape.angularVelocity());
        RigidSolver solver = new RigidSolver();
        run(solver,shape,AIR,90);
        vec(angularMomentum(shape),before,1e-9,"free angular momentum conservation");
        near(.5*before.dot(shape.angularVelocity()),energy,.004,"free rotational energy drift");
        for (Part p : shape.parts()) {
            for (Part q : shape.parts()) {
                double d = new Vector3d(p.x(),p.y(),p.z()).distance(q.x(),q.y(),q.z());
                near(shape.center(p).distance(shape.center(q)),d,1e-10,"rigid separation");
            }
        }
    }

    private static void persistence() {
        var b = beam(4,25,100);
        b.restore(b.position(),new Quaterniond().rotateXYZ(.7,-.16,.12),new Vector3d(.15,-.2,.2),
            new Vector3d(.16,-.12,.08),42,0);
        var solver = new RigidSolver();
        run(solver,b,AIR,4);
        var saved = copy(b);
        var solver2 = new RigidSolver();
        for (int t=0; t<16; ++t) {
            run(solver,b,AIR,1);
            run(solver2,saved,AIR,1);
            vec(saved.position(),b.position(),1e-10,"restore position");
            vec(saved.velocity(),b.velocity(),1e-10,"restore velocity");
            vec(saved.angularVelocity(),b.angularVelocity(),1e-10,"restore angular velocity");
            for (Part part : saved.parts()) vec(saved.center(part),b.center(part),1e-10,"restore pose");
            check(saved.age()==b.age() && saved.restTicks()==b.restTicks(),"restore timers");
        }
        var settled = cube(0,0,0);
        run(solver,settled,FLOOR,20);
        check(settled.sleeping(),"sleep precondition");
        var reloaded = copy(settled);
        check(!reloaded.grounded() && !reloaded.sleeping(),"stale saved support");
        run(solver2,reloaded,AIR,1);
        near(reloaded.velocity().y(),-.04,1e-10,"gravity after removed support");
        check(!reloaded.grounded() && !reloaded.sleeping(),"must wake on unsupported restore");
    }

    private static void worldShapes() {
        var solver = new RigidSolver();
        RigidSolver.World slab = (x,y,z,out) -> {
            if (x==0 && y==0 && z==0) out.box(0,0,0,1,.5,1,.65,.05);
        };
        var b = cube(0,7,0);
        run(solver,b,slab,70);
        near(b.position().y(),1,.001,"slab");
        check(b.sleeping() && b.grounded(),"rest on slab");
        RigidSolver.World fence = (x,y,z,out) -> {
            if (x==0 && y==0 && z==0) out.box(.375,0,.375,.625,1.5,.625,.6,.1);
        };
        b = cube(0,7,0);
        run(solver,b,fence,70);
        near(b.position().y(),2,.001,"fence with protruding shape");
        check(b.sleeping() && b.grounded(),"rest on fence");
        RigidSolver.World hole = (x,y,z,out) -> {
            if (x==0 && y==0 && z==0) {
                out.box(0,0,0,.05,1,1,.6,.1);
                out.box(.95,0,0,1,1,1,.6,.1);
            }
        };
        b = cube(0,3,0);
        run(solver,b,hole,60);
        near(b.position().y(),1.5,.02,"multiple world boxes per voxel");
        var air = cube(-1,10,4);
        var seen = new HashSet<String>();
        run(solver,air,(x,y,z,out)->check(seen.add(x+","+y+","+z),"duplicate world read"),1);
        check(solver.worldReads()==seen.size(),"world read count");
    }

    private static void thinWalls() {
        for (int axis=0; axis<3; ++axis) for (int direction : new int[]{-1,1}) {
            final int wallAxis = axis;
            RigidSolver.World wall = (x,y,z,out) -> {
                int coord = wallAxis==0 ? x : wallAxis==1 ? y : z;
                if (coord == 0) out.box(wallAxis==0?.49:x,wallAxis==1?.49:y,wallAxis==2?.49:z,
                    wallAxis==0?.51:x+1,wallAxis==1?.51:y+1,wallAxis==2?.51:z+1,.5,.1);
            };
            var b = cube(0,0,0);
            b.restore(new Vector3d(.5).setComponent(axis,.5-3.32*direction),new Quaterniond(),
                new Vector3d().setComponent(axis,7.7*direction),new Vector3d(),0,0);
            var solver = new RigidSolver();
            run(solver,b,wall,1);
            check((b.position().get(axis)-.5)*direction<-.48,"thin wall tunneled axis "+axis);
            check(b.velocity().get(axis)*direction<=.01,"still crossing thin wall");
            check(b.impact()>7,"impact speed");
        }
        var b = cube(0,0,0);
        b.restore(new Vector3d(.5,3.1,.5),new Quaterniond().rotateXYZ(.73,-.58,.36),
            new Vector3d(0,-7.75,0),new Vector3d(.25,.6,.8),0,0);
        run(new RigidSolver(),b,(x,y,z,out)->{
            if (y==0) out.box(x,.48,z,x+1,.49,z+1,.7,.05);
        },1);
        check(b.position().y()>.94,"rotated cube tunneled through plate");
    }

    private static void interactions() {
        var a = cube(-2,3,0,1,0,.4);
        var b = cube(1,3,0,3,0,.4);
        a.impulse(1,0,0,-1.5,3.5,.5);
        b.impulse(-3,0,0,1.5,3.5,.5);
        var solver = new RigidSolver();
        solver.step(List.of(a,b),AIR);
        near(a.velocity().x(),-1.1,1e-9,"restitution on lighter cube");
        near(b.velocity().x(),-.3,1e-9,"restitution on heavier cube");
        near(a.velocity().x()+3*b.velocity().x(),-2,1e-9,"total horizontal momentum");
        check(solver.contacts()>0,"pair contacts missing");
        a = cube(-4,9,0,1,.7,.25);
        b = cube(4,9,0,1,.7,.25);
        a.impulse(7,0,0,-3.5,9.5,.5);
        b.impulse(-7,0,0,4.5,9.5,.5);
        solver.step(List.of(a,b),AIR);
        check(a.position().x()<b.position().x() && a.velocity().x()<0 && b.velocity().x()>0,
            "opposing high-speed cubes tunneled");
        a = cube(-1,3,0,1,.4,.25);
        b = cube(1,3,0,1,.4,.25);
        a.restore(new Vector3d(-.5,3.82,.5),new Quaterniond().rotateY(.32),
            new Vector3d(1.6,0,0),new Vector3d(),0,0);
        solver.step(List.of(a,b),AIR);
        check(a.angularVelocity().length()+b.angularVelocity().length()>.02,"off-axis collision torque");
        near(a.velocity().x()+b.velocity().x(),1.6,1e-8,"oblique linear momentum");
        var smooth = cube(0,0,0,1,0,0);
        var rough = cube(0,0,3,1,.95,0);
        smooth.impulse(.4,0,0,.5,.5,.5);
        rough.impulse(.4,0,0,.5,.5,3.5);
        for (int t=0;t<40;++t) solver.step(List.of(smooth,rough),FLOOR);
        near(smooth.velocity().x(),.4,1e-7,"frictionless sliding");
        check(rough.velocity().length()<.04 && rough.position().x()+4<smooth.position().x(),"friction contrast");
    }

    private static void stacks() {
        for (boolean reverse : new boolean[]{false,true}) {
            var bodies = new ArrayList<RigidBody>();
            for (int i=0;i<8;++i) bodies.add(cube(0,i+2,0));
            if (reverse) Collections.reverse(bodies);
            var solver = new RigidSolver();
            for (int t=1;t<=60;++t) {
                check(solver.step(bodies,FLOOR).isEmpty(),"single fractured");
                for (var b : bodies) {
                    finite(b);
                    if (t<9) check(!b.sleeping() && !b.grounded(),"unsupported stack in air");
                }
            }
            if (reverse) Collections.reverse(bodies);
            for (int i=0;i<8;++i) {
                var b = bodies.get(i);
                near(b.position().y(),i+.5,.002,"stack height");
                check(b.sleeping() && b.grounded(),"supported stack asleep");
            }
            solver.step(bodies,AIR);
            for (var b : bodies) {
                near(b.velocity().y(),-.04,1e-6,"instant wake after foundation removal");
                check(!b.sleeping() && !b.grounded(),"unsupported sleeper");
            }
        }
        var b = cube(0,0,0);
        var solver = new RigidSolver();
        for (int t=0;t<28;++t) {
            b.force(.0002,0,0,b.position().x(),b.position().y(),b.position().z());
            run(solver,b,FLOOR,1);
        }
        check(b.sleeping(),"continuous tiny force must not cancel stable support");
        b.impulse(0,.2,0,b.position().x(),b.position().y(),b.position().z());
        check(!b.sleeping(),"external impulse wakes body");
        run(solver,b,FLOOR,1);
        check(!b.grounded() && b.velocity().y()>.15,"lift-off");
    }

    private static void overhang() {
        var beam = new RigidBody(List.of(part(1,0,0,0,1,100),part(2,1,0,0,1,100),part(3,2,0,0,1,100)));
        var solver = new RigidSolver();
        run(solver,beam,FLOOR,30);
        check(beam.sleeping(),"supported beam not resting");
        RigidSolver.World ledge = (x,y,z,out)-> {
            if (x<=0 && y==-1) out.box(x,-1,z,x+1,0,z+1,.8,0);
        };
        run(solver,beam,ledge,2);
        check(!beam.sleeping() && beam.angularVelocity().z()<-.01,"loss of outer support must induce torque");
        run(solver,beam,ledge,16);
        check(beam.position().y()<.2,"unsupported beam did not tip");
    }

    private static void realSupport() {
        var solver = new RigidSolver();
        var beam = beam(4,0,100);
        var hover = new Vector3d(beam.position()).add(0,.01,0);
        beam.restore(hover,beam.rotation(),new Vector3d(),new Vector3d(),0,0);
        for (int t=0;t<30;++t) {
            // Balance gravity exactly. A nearby but untouched floor carries no load.
            beam.force(0,beam.mass()*.04,0,hover.x,hover.y,hover.z);
            run(solver,beam,FLOOR,1);
            vec(beam.position(),hover,1e-12,"near floor changed unsupported pose");
            check(!beam.grounded() && !beam.sleeping() && beam.restTicks()==0,"support across air gap");
            check(solver.contacts()==0 && beam.impact()==0,"false physical contact");
        }
        var surface = (RigidSolver.World)(x,y,z,out)-> {
            if (y==-1) out.box(x,-1,z,x+1,0,z+1,0,0);
        };
        var sliding = new RigidBody(List.of(part(8,0,0,0,1,100),part(9,1,0,0,1,100)));
        sliding.restore(sliding.position(),sliding.rotation(),new Vector3d(.025,0,0),new Vector3d(),0,0);
        for (int t=1;t<=60;++t) {
            run(solver,sliding,surface,1);
            check(!sliding.sleeping(),"moving beam was settled");
            near(sliding.position().x(),1+t*.025,1e-7,"unforced slide was interrupted");
        }
    }

    private static void fracture() {
        for (int n : new int[]{2,7,64}) {
            var weak = beam(n,12,.18);
            var strong = beam(n,12,100);
            var origin = weak.center(weak.parts().getLast());
            for (var b : List.of(weak,strong))
                b.impulse(.1,1.7,-.2,origin.x,origin.y,origin.z);
            var solver = new RigidSolver();
            var fragments = new ArrayList<>(solver.step(List.of(weak),AIR));
            check(fragments.size()==1,"local joint should separate one end");
            check(weak.parts().getFirst().key()==1,"first key remains on original");
            check(solver.step(List.of(strong),AIR).isEmpty(),"strong joint broke");
            fragments.add(weak);
            HashSet<Long> keys = new HashSet<>();
            double mass = 0;
            for (var b : fragments) {
                mass += b.mass();
                check(!b.sleeping() && b.age()==strong.age(),"fragment age and wake");
                for (var p : b.parts()) {
                    check(keys.add(p.key()),"duplicated fragment key");
                    vec(b.center(p),strong.center(p),1e-9,"world pose at split");
                    vec(at(b,b.center(p)),at(strong,strong.center(p)),1e-9,"point velocity at split");
                }
            }
            check(keys.size()==n,"lost fragment key");
            near(mass,strong.mass(),1e-9,"mass conservation");
        }
        var b = beam(5,20,.1);
        for (var p : b.parts()) {
            var r=b.center(p);
            b.force(.4*p.mass(),0,0,r.x,r.y,r.z);
        }
        run(new RigidSolver(),b,AIR,1);
        near(b.velocity().x(),.4,1e-12,"uniform acceleration does not break bonds");
        var column = new RigidBody(List.of(part(9,0,5,0,1,.1),part(10,0,6,0,1,.1)));
        var solver = new RigidSolver();
        int released=0;
        for (int i=0;i<30 && released==0;++i) released=solver.step(List.of(column),FLOOR).size();
        check(released==1,"world impact did not split weak column");
    }

    private static void cornerSweep() {
        for (boolean dynamic : new boolean[]{false,true}) {
            Vector3d reference = null;
            for (int count : new int[]{0,-1,8,15,16,20}) {
                var solver = new RigidSolver();
                var bodies = new ArrayList<RigidBody>();
                var mover = cube(-1,1,0,1,.56,.17);
                mover.restore(new Vector3d(-.54,1.42,.5),new Quaterniond(),new Vector3d(.9,.94,0),
                    new Vector3d(),0,0);
                bodies.add(mover);
                if (dynamic) {
                    var fixed = cube(0,0,0,1,.56,.17);
                    fixed.force(0,.04,0,.5,.5,.5);
                    bodies.add(fixed);
                }
                if (count<0) {
                    var fast = cube(60,50,0);
                    fast.impulse(8,.04,0,60.5,50.5,.5);
                    bodies.add(fast);
                }
                for (int i=1;i<=count;++i) {
                    var first = cube(4+3*i,1,0);
                    first.restore(new Vector3d(4.5+3*i,1.5+.002*i,.5),new Quaterniond(),
                        new Vector3d(0,-.96,0),new Vector3d(),0,0);
                    bodies.add(first);
                }
                solver.step(bodies,(x,y,z,out)-> {
                    if (z==0 && y==0 && ((!dynamic && x==0) || x>3)) out.box(x,0,z,x+1,1,1,.6,.1);
                });
                near(mover.impact(),.9,1e-8,"two-sample corner sweep");
                if (reference == null) reference = new Vector3d(mover.velocity());
                vec(mover.velocity(),reference,1e-7,"neighbor-independent corner impulse");
                check(solver.refinements()<=16 && solver.substeps()<=83,"continuous event bound");
                if (count>=16) check(solver.sweepFallbacks()>0,"missing bounded fallback");
            }
        }
        for (boolean extra : new boolean[]{false,true}) {
            var body = cube(0,0,0);
            body.restore(new Vector3d(.5,Math.sqrt(.5)-.002,.5),new Quaterniond().rotateZ(Math.PI/4-.1),
                new Vector3d(0,.04,0),new Vector3d(0,0,.2),0,0);
            var passing = cube(20,20,20);
            passing.impulse(2,.04,0,20.5,20.5,20.5);
            var solver = new RigidSolver();
            solver.step(extra ? List.of(body,passing) : List.of(body),FLOOR);
            check(body.impact()>0 && body.angularVelocity().z()<.2,"arc grazing a plane between endpoints");
        }
    }

    private static void mixedStacks() {
        for (int height : new int[]{8,14,20,32}) for (boolean reverse : new boolean[]{false,true}) {
            var solver = new RigidSolver();
            var bodies = new ArrayList<RigidBody>();
            for (int y=0;y<height;++y) bodies.add(cube(0,y,0,y%2==1?19.3:1,.56,.17));
            if (reverse) Collections.reverse(bodies);
            for (int t=1;t<=20;++t) {
                solver.step(bodies,FLOOR);
                for (var b : bodies) {
                    near(b.position().y(),b.parts().getFirst().y()+.5,1e-9,"mixed stack drift");
                    check(b.grounded(),"grounded mixed stack");
                    check(b.sleeping()==(t>=RigidBody.SLEEP_TICKS),"mixed stack sleep timing");
                }
            }
        }
    }

    private static void rebound() {
        for (double mass : new double[]{1,7.8,19.3}) for (double e : new double[]{.105,.92}) {
            Double baseline = null;
            for (boolean reverse : new boolean[]{false,true}) for (double gap : new double[]{0,.001,.02}) {
                var bottom = cube(0,0,0,1,.56,.17);
                var top = cube(0,1,0,mass,.56,.17);
                bottom.impulse(0,-.96,0,.5,.5,.5);
                top.restore(new Vector3d(.5,1.5+gap,.5),new Quaterniond(),
                    new Vector3d(0,.04,0),new Vector3d(),0,0);
                new RigidSolver().step(reverse?List.of(top,bottom):List.of(bottom,top),
                    (x,y,z,out)->{if(y==-1) out.box(x,-1,z,x+1,0,z+1,.6,e);});
                double ratio = bottom.velocity().lengthSquared()+mass*top.velocity().lengthSquared();
                check(ratio<=1+1e-10,"ground rebound injected kinetic energy");
                if (baseline==null) baseline = ratio;
                if (gap<=.001) near(ratio,baseline,1e-9,"continuity and order of rebound");
            }
        }
    }

    private static void seams() {
        for (double mu : new double[]{0,.035,.56,.9}) {
            var b = cube(0,0,0,1,.56,.17);
            b.impulse(1.2,0,0,.5,.5,.5);
            RigidSolver.World surface = (x,y,z,out)-> {
                if (y==-1) out.box(x,-1,z,x+1,0,z+1,mu,.1);
            };
            var solver = new RigidSolver();
            double vx = 1.2, x = .5;
            for (int tick=0;tick<80;++tick) {
                run(solver,b,surface,1);
                vx = Math.max(0,vx - .04*Math.sqrt(mu*.56));
                x += vx;
                near(b.position().x(),x,1e-8,"Coulomb slide across tile seam");
                near(b.position().y(),.5,1e-8,"vertical seam drift");
                near(b.position().z(),.5,1e-8,"lateral seam drift");
            }
        }
    }

    /** A separate vertex-projection oracle for the placement query. */
    private static boolean cornerOracle(RigidBody b,int x,int y,int z,double tolerance) {
        Vector3d[] grid = {new Vector3d(1,0,0),new Vector3d(0,1,0),new Vector3d(0,0,1)};
        var directions = new ArrayList<>(List.of(grid));
        for (Vector3d g : grid) {
            var rotated = b.rotation().transform(new Vector3d(g));
            directions.add(rotated);
            for (Vector3d w : grid) {
                var axis = w.cross(rotated,new Vector3d());
                if (axis.lengthSquared()>1e-18) directions.add(axis.normalize());
            }
        }
        for (Part p : b.parts()) {
            var points = new ArrayList<Vector3d>();
            for (int k=0;k<8;++k) {
                var corner = new Vector3d((k&1)-.5,(k>>1&1)-.5,(k>>2)-.5);
                points.add(b.rotation().transform(corner).add(b.center(p)).sub(x+.5,y+.5,z+.5));
            }
            boolean hit = true;
            for (var n : directions) {
                double min = Double.POSITIVE_INFINITY, max = Double.NEGATIVE_INFINITY;
                for (var point : points) {
                    min = Math.min(min,n.dot(point));
                    max = Math.max(max,n.dot(point));
                }
                double span = .5*(Math.abs(n.x)+Math.abs(n.y)+Math.abs(n.z));
                if (max+span<=tolerance || span-min<=tolerance) { hit=false; break; }
            }
            if (hit) return true;
        }
        return false;
    }

    private static void placement() {
        var b = cube(0,0,0);
        check(b.overlaps(0,0,0,.003),"occupied cell not detected");
        check(!b.overlaps(1,0,0,0) && !b.overlaps(0,-1,0,0) && !b.overlaps(1,1,1,0),"touching cell");
        for (double d : new double[]{.0029,.0031}) {
            b.restore(new Vector3d(.5+d,.5,.5),new Quaterniond(),new Vector3d(),new Vector3d(),0,0);
            check(b.overlaps(1,0,0,.003)==(d>.003),"tolerance in blocks");
        }
        b.restore(new Vector3d(.5),new Quaterniond().rotateY(Math.PI/4),new Vector3d(),new Vector3d(),0,0);
        check(b.overlaps(1,0,0,.003),"turned corner");
        check(!b.overlaps(1,0,1,.003),"empty space at the corner of a rotated AABB");
        var l = new RigidBody(List.of(part(1,0,0,0,1,2),part(2,1,0,0,2.5,2),part(3,0,1,0,1,2)));
        check(l.overlaps(1,0,0,.003) && l.overlaps(0,1,0,.003) && !l.overlaps(1,1,0,.003),"concave group");
        var random = new Random(120995);
        for (int i=0;i<80;++i) {
            var body = i%2==0 ? b : l;
            var q = new Quaterniond().rotateXYZ(random.nextDouble(-3,3),random.nextDouble(-3,3),random.nextDouble(-3,3));
            var center = new Vector3d(random.nextDouble(),random.nextDouble(),random.nextDouble());
            body.restore(center,q,new Vector3d(),new Vector3d(),0,0);
            for (int x=-2;x<=2;++x) for (int y=-2;y<=2;++y) for (int z=-2;z<=2;++z)
                check(body.overlaps(x,y,z,.003)==cornerOracle(body,x,y,z,.003),"placement SAT vs corner oracle");
            vec(body.position(),center,0,"placement query mutated body");
        }
        reject(()->b.overlaps(0,0,0,Double.NaN));
    }

    public static void main(String[] args) {
        Locale.setDefault(Locale.ROOT);
        test("Input validation, gravity and substeps",Regression::inputAndGravity);
        test("Mass, torque, tensor, angular momentum",Regression::massAndSpin);
        test("Save/restore and stale support",Regression::persistence);
        test("Slab, protruding fence, multi-box, caching",Regression::worldShapes);
        test("Six thin walls and rotating impact",Regression::thinWalls);
        test("Dynamic impacts, friction, momentum",Regression::interactions);
        test("8-layer stacks, unloading, static friction",Regression::stacks);
        test("Changed support and real tipping",Regression::overhang);
        test("No false rest above floor or while sliding",Regression::realSupport);
        test("Joint fracture, keys, pose, mass, velocity",Regression::fracture);
        test("Swept corners, arc and event saturation",Regression::cornerSweep);
        test("Mixed-mass axial stacks in both orders",Regression::mixedStacks);
        test("Separating masses and rebound energy",Regression::rebound);
        test("Tile seams at four material frictions",Regression::seams);
        test("Placement SAT against transformed vertices",Regression::placement);
        System.out.printf("PASS %d groups / %d checks%n",tests,checks);
    }
}
