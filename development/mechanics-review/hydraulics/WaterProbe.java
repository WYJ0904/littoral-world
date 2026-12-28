package tempest.disaster;
import java.util.*;
import java.util.function.ToDoubleBiFunction;
import dynamics.rigid.RigidBody;
import dynamics.rigid.RigidSolver;
import org.joml.Vector3d;
import org.joml.Quaterniond;
public final class WaterProbe {
    record Vec3(double x,double y,double z){
        static final Vec3 ZERO=new Vec3(0,0,0);
        boolean isFinite(){return Double.isFinite(x)&&Double.isFinite(y)&&Double.isFinite(z);}
        Vec3 scale(double k){return new Vec3(x*k,y*k,z*k);}
        Vec3 add(double a,double b,double c){return new Vec3(x+a,y+b,z+c);}
        Vec3 add(Vec3 a){return add(a.x,a.y,a.z);}
        Vec3 subtract(Vec3 a){return add(-a.x,-a.y,-a.z);}
        Vec3 cross(Vec3 a){return new Vec3(y*a.z-z*a.y,z*a.x-x*a.z,x*a.y-y*a.x);}
        double lengthSqr(){return x*x+y*y+z*z;}
        double length(){return Math.sqrt(lengthSqr());}
    }
    record BlockPos(int getX,int getY,int getZ) {
        static BlockPos containing(Vec3 v){return new BlockPos((int)Math.floor(v.x),(int)Math.floor(v.y),(int)Math.floor(v.z));}
        BlockPos above(){return new BlockPos(getX,getY+1,getZ);}
    }
    static final class BodyStore {final List<RigidBody> bodies=new ArrayList<>();}
    enum Level {OVERWORLD}
    record ServerLevel(Level dimension){boolean canSeeSky(BlockPos p){return false;}}
    static final class Climate {static boolean ready(ServerLevel l,int x,int z){return false;}}
    static final class Storm {
        double power(int n){return 0;} double y(){return 0;} double x(){return 0;} double z(){return 0;}
        double driftX(double t){return 0;} double driftZ(double t){return 0;}
        boolean draining(){return false;} boolean tornado(){return false;} boolean thunder(){return false;} int kind(){return 4;}
        double radius(){return 1;} Vec3 wind(){return Vec3.ZERO;}
    }
    static final class Basin {
        record Sample(double surface,double depth,double flowX,double flowZ){}
        static Sample sample;
        static Sample column(Storm s,double x,double z){return sample;}
    }
    Storm current=new Storm();
    int age,windHits,floodHits,bodyHits;
    static final ServerLevel L=new ServerLevel(Level.OVERWORLD);
    static volatile ToDoubleBiFunction<ServerLevel,Vec3> inundation=(l,p)->0;
    private static double displaced(Basin.Sample water,double centerY){
        if(water==null)return 0;
        double bottom=water.surface()-water.depth();
        return Math.clamp(Math.min(centerY+.5,water.surface())-Math.max(centerY-.5,bottom),0.,1.);
    }
    static class Dynamics {
        @FunctionalInterface interface ForceField{Vec3 force(ServerLevel level,Vec3 point,Vec3 velocity,double mass);}
        static ForceField current;
        public static void setCurrent(ForceField field) { current = Objects.requireNonNull(field); }
    }
    private Vec3 currentForce(ServerLevel l,Vec3 p,Vec3 velocity,double mass){
        if(l.dimension()!=Level.OVERWORLD)return Vec3.ZERO;
        var water=Basin.column(current,p.x,p.z);
        double wet=displaced(water,p.y);
        if(wet<=0)return Vec3.ZERO;
        // MotionWorld handles static drag separately, using the same .14 per tick.
        double dx=water.flowX()-velocity.x,dz=water.flowZ()-velocity.z;
        double drag=Math.min(.20*mass,.23*Math.hypot(dx,dz));
        double exchange=.14*mass;
        double fx=wet*(exchange*water.flowX()+dx*drag);
        double fz=wet*(exchange*water.flowZ()+dz*drag);
        floodHits++;
        if(fx==0 && fz==0)return Vec3.ZERO;
        bodyHits++;
        return new Vec3(fx,0,fz);
    }
    private Vec3 bodyForce(ServerLevel l,Vec3 p,Vec3 velocity,double mass){
        Storm s=current;
        if(s==null || l.dimension()!=Level.OVERWORLD || s.draining())return Vec3.ZERO;
        double fx=0,fy=0,fz=0;
        double wet=displaced(Basin.column(s,p.x,p.z),p.y);
        double power=s.power(age);
        if(power>0 && wet<1 && Math.abs(p.y-s.y())<60){
            double t=age*.05,dx=s.x()+s.driftX(t)-p.x,dz=s.z()+s.driftZ(t)-p.z;
            double r=Math.max(1,Math.hypot(dx,dz)),radius=s.tornado()?38:s.radius();
            if(r<radius && Climate.ready(l,(int)Math.floor(p.x),(int)Math.floor(p.z)) &&
                    l.canSeeSky(BlockPos.containing(p).above())){
                double exposure=power*(1-r/radius)*(1-wet);
                if(s.tornado()){
                    double lift=Math.clamp((s.y()+28-p.y)/18.,0.,1.);
                    fx+=exposure*((dx*.094-dz*.149)/r-.17*velocity.x);
                    fz+=exposure*((dz*.094+dx*.149)/r-.17*velocity.z);
                    fy+=exposure*lift*Math.max(0,.148-.26*velocity.y);
                }else if(s.thunder() || s.kind()==5 || s.kind()==3){
                    double gust=exposure*(.026+.016*Math.sin(2*t+dz*.07));
                    fx+=gust*s.wind().x();fz+=gust*s.wind().z();
                }
                windHits++;
            }
        }
        if(fx==0 && fy==0 && fz==0)return Vec3.ZERO;
        bodyHits++;
        return new Vec3(fx,fy,fz);
    }
    public static void setInundation(ToDoubleBiFunction<ServerLevel, Vec3> depth) {
        inundation = Objects.requireNonNull(depth);
    }
    static double submerged(ServerLevel level, Vec3 point, double nativeDepth) {
        double extra = inundation.applyAsDouble(level, point);
        return Math.min(1, nativeDepth + (Double.isFinite(extra) ? Math.max(0, extra) : 0));
    }
    static double immersedFraction(double bottomInCell, double lower, double upper) {
        // The contact solver may place a bottom just inside the solid voxel under a water layer.
        return Math.max(0, lower - bottomInCell) + Math.min(bottomInCell, upper);
    }
    static void waterForces(ServerLevel level, RigidBody body, RigidBody.Part part, Vec3 point,
                            Vec3 velocity, Vec3 angular, double depth, double volume) {
        double drag = .14 * depth * part.mass();
        double lift = RigidSolver.GRAVITY * 1.15 * depth * volume - drag * velocity.y;
        body.force(0, lift, 0, point.x, point.y, point.z);
        // The horizontal current and its counteracting drag share one line of action.
        // A voxel moving with the water gains neither extra thrust nor an artificial torque.
        double offset = .5 * (depth - 1);
        var faceVelocity = velocity.add(-angular.z * offset, 0, angular.x * offset);
        var current = Dynamics.current.force(level, point, faceVelocity, part.mass());
        if (!current.isFinite()) current = Vec3.ZERO;
        body.force(current.x - drag * faceVelocity.x, 0, current.z - drag * faceVelocity.z,
                point.x, point.y + offset, point.z);
        if (angular.lengthSqr() < 1e-14) return;
        // Integrate rotational drag over this cube too. Opposite forces a quarter block from
        // its center contribute -drag * omega / 6 (unit cube inertia), with zero net translation.
        var arm = Math.abs(angular.x) > Math.abs(angular.z)
            ? new Vec3(-angular.y, angular.x, 0) : new Vec3(0, -angular.z, angular.y);
        arm = arm.scale(.25 / arm.length());
        var couple = angular.cross(arm).scale(-drag * 4 / 3);
        var a = point.add(arm);
        var b = point.subtract(arm);
        body.force(couple.x, couple.y, couple.z, a.x, a.y, a.z);
        body.force(-couple.x, -couple.y, -couple.z, b.x, b.y, b.z);
    }
    static boolean occupied(BodyStore data, RigidBody settling, BlockPos p) {
        // The store also contains suspended bodies, sleeping bodies and this tick's new fragments.
        // Compare geometry, not their former grid cells. Face contact is legal.
        for (var other : data.bodies) {
            if (other != settling && other.overlaps(p.getX(), p.getY(), p.getZ(), .003)) return true;
        }
        return false;
    }
    static RigidBody.Part part(long id,int x,int z,double mass){
        return new RigidBody.Part(id,x,0,z,mass,.56,.17,.8);
    }
    void flow(double m0,double m1,double speed,double depth){
        var b=new RigidBody(List.of(part(1,0,0,m0),part(2,0,1,m1)));
        var v=new Vec3(speed,0,0);
        b.restore(b.position(),new Quaterniond(),new Vector3d(speed,0,0),new Vector3d(),0,0);
        Basin.sample=new Basin.Sample(depth,depth,speed,0);
        setInundation((l,p)->displaced(Basin.column(current,p.x,p.z),p.y));
        for(var cell:b.parts()){
            var c=b.center(cell);var p=new Vec3(c.x,c.y,c.z);
            var f=bodyForce(L,p,v,cell.mass());
            b.force(f.x,f.y,f.z,p.x,p.y,p.z);
            waterForces(L,b,cell,p,v,Vec3.ZERO,submerged(L,p,0),1);
        }
        System.out.printf("coflow masses=%.2f/%.2f speed=%.3f depth=%.3f dVx=%+.12f omegaY=%+.12f buoyancyDV=%.9f%n",
            m0,m1,speed,depth,b.velocity().x()-speed,b.angularVelocity().y(),b.velocity().y());
        if(Math.abs(b.velocity().x()-speed)+Math.abs(b.angularVelocity().y())>1e-12)throw new AssertionError("coflow torque or thrust");
    }
    static double projected(Vector3d[] origins,Vector3d n,boolean hi){
        double v=hi?Double.NEGATIVE_INFINITY:Double.POSITIVE_INFINITY;
        for(var p:origins)v=hi?Math.max(v,n.dot(p)):Math.min(v,n.dot(p));
        return v;
    }
    static Vector3d[] vertices(Quaterniond q,Vector3d c){
        var result=new Vector3d[8];
        for(int i=0;i<8;i++)result[i]=q.transform(new Vector3d((i&1)-.5,((i>>1)&1)-.5,((i>>2)&1)-.5)).add(c);
        return result;
    }
    static boolean sat(Quaterniond q,Vector3d center,Vector3d grid,double eps){
        Vector3d[] directions={new Vector3d(1,0,0),new Vector3d(0,1,0),new Vector3d(0,0,1)};
        var axes=new ArrayList<Vector3d>(List.of(directions));
        for(var d:directions){
            var local=q.transform(new Vector3d(d));axes.add(local);
            for(var global:directions){
                var n=global.cross(local,new Vector3d());
                if(n.lengthSquared()>1e-18)axes.add(n.normalize());
            }
        }
        var a=vertices(q,new Vector3d(center).sub(grid));var b=vertices(new Quaterniond(),new Vector3d());
        for(var n:axes){
            if(projected(a,n,true)-projected(b,n,false)<=eps || projected(b,n,true)-projected(a,n,false)<=eps)return false;
        }
        return true;
    }
    static void checkOBB(){
        var r=new Random(9912073L);int checked=0,positive=0,mismatch=0;
        var primary=new RigidBody(List.of(part(1,0,0,1)));
        var stranger=new RigidBody(List.of(part(11,0,0,1),part(12,1,0,19.3),part(13,1,1,2.5)));
        var storage=new BodyStore();storage.bodies.add(primary);storage.bodies.add(stranger);
        for(int i=0;i<24000;i++){
            int x=i%2==0?0:29999970,z=i%3==0?-29999970:0;
            var grid=new Vector3d(x+.5,.5,z+.5);
            var q=i%11==0?new Quaterniond():new Quaterniond().rotateXYZ(r.nextDouble()*6.28,r.nextDouble()*6.28,r.nextDouble()*6.28);
            var c=new Vector3d(grid).add(r.nextDouble()*4-2,r.nextDouble()*4-2,r.nextDouble()*4-2);
            stranger.restore(c,q,new Vector3d(),new Vector3d(),0,0);
            boolean actual=occupied(storage,primary,new BlockPos(x,0,z));
            boolean oracle=false;
            for(var p:stranger.parts())oracle|=sat(new Quaterniond(stranger.rotation()),stranger.center(p),grid,.003);
            checked++;if(actual)positive++;if(actual!=oracle)mismatch++;
        }
        System.out.printf("obbCases=%d intrusions=%d disagreements=%d%n",checked,positive,mismatch);
        if(mismatch!=0)throw new AssertionError("SAT disagreement");
    }
    void shear(double h){
        var b=new RigidBody(List.of(part(1,0,0,1)));
        var center=new Vec3(.5,.5,.5);
        Basin.sample=new Basin.Sample(h,h,.2,0);
        double depth=submerged(L,center,0);
        var f=bodyForce(L,center,Vec3.ZERO,1);
        b.force(f.x,f.y,f.z,.5,.5,.5);
        waterForces(L,b,b.parts().getFirst(),center,Vec3.ZERO,Vec3.ZERO,depth,1);
        double impulse=h*(.14*.2+.23*.2*.2); double expected=6*impulse*(.5-.5*h);
        System.out.printf("wetShear inputDepth=%.3f fx=%.7f omegaZ=%.9f uniformSubmergedFaceOmega=%.9f%n",h,b.velocity().x(),b.angularVelocity().z(),expected);
        if(Math.abs(b.angularVelocity().z()-expected)>1e-10)throw new AssertionError("torque mismatch");
    }
    static void volumes(double volume){
        Basin.sample=null;
        var p=part(1,0,0,volume);var b=new RigidBody(List.of(p));
        var angular=new Vec3(.18,-.09,.03);
        b.restore(b.position(),new Quaterniond(),new Vector3d(),new Vector3d(angular.x,angular.y,angular.z),0,0);
        waterForces(L,b,p,new Vec3(.5,.5,.5),Vec3.ZERO,angular,1,volume);
        var err=b.angularVelocity().distance(angular.x*.86,angular.y*.86,angular.z*.86);
        System.out.printf("volume=%.3f buoyancyDV=%.8f netCurrent=%.8f rotationalError=%.5g%n",volume,b.velocity().y(),Math.hypot(b.velocity().x(),b.velocity().z()),err);
        if(err>1e-12||Math.abs(b.velocity().y()-.046)>1e-12)throw new AssertionError("volume or angular damping");
    }
    static void wet(){
        double bottom=.5;
        for(double upper:new double[]{0,.25,.5,1}){
            Basin.sample=new Basin.Sample(1+upper,upper,0,0);
            var nativeDepth=immersedFraction(bottom,1,0);
            double total=submerged(L,new Vec3(.5,1,.5),nativeDepth);
            System.out.printf("wet native=%.3f overlay=%.3f sum=%.3f%n",nativeDepth,upper,total);
        }
        setInundation((l,p)->Double.NaN);
        if(submerged(L,Vec3.ZERO,.625)!=.625)throw new AssertionError("NaN");
    }
    public static void main(String[]args){
        Locale.setDefault(Locale.ROOT);System.out.println("availableProcessors="+Runtime.getRuntime().availableProcessors());
        var a=new WaterProbe();Dynamics.setCurrent(a::currentForce);
        for(double mass:new double[]{1,2.5,7.8,19.3})for(double d:new double[]{.35,1})a.flow(1,mass,.2,d);
        for(double h:new double[]{.20,.35,.5,1})a.shear(h);
        for(double v:new double[]{.625,.75,.875,1})volumes(v);
        wet();checkOBB();
    }
}
