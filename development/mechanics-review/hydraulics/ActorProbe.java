package tempest.disaster;
import java.util.*;
import java.util.function.Predicate;
import dynamics.rigid.RigidBody;
import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.joml.Quaterniond;
import org.joml.Quaterniondc;
public final class ActorProbe {
    record Vec3(double x,double y,double z){
        static final Vec3 ZERO=new Vec3(0,0,0);
        Vec3 scale(double k){return new Vec3(x*k,y*k,z*k);}
        Vec3 add(double a,double b,double c){return new Vec3(x+a,y+b,z+c);}
        Vec3 add(Vec3 a){return add(a.x,a.y,a.z);}
        Vec3 subtract(Vec3 a){return add(-a.x,-a.y,-a.z);}
        Vec3 cross(Vec3 a){return new Vec3(y*a.z-z*a.y,z*a.x-x*a.z,x*a.y-y*a.x);}
        double dot(Vec3 a){return x*a.x+y*a.y+z*a.z;}
        double lengthSqr(){return x*x+y*y+z*z;}
        double length(){return Math.sqrt(lengthSqr());}
        double distanceToSqr(Vec3 end){return subtract(end).lengthSqr();}
        Vec3 normalize(){return length()<1e-12?ZERO:scale(1/length());}
        Vec3 lerp(Vec3 b,double t){return add(b.subtract(this).scale(t));}
    }
    static class BodyStore {
        static Vector3d vector(Vec3 v){return new Vector3d(v.x,v.y,v.z);}
        static Vec3 point(Vector3dc v){return new Vec3(v.x(),v.y(),v.z());}
    }
    record AABB(double minX,double minY,double minZ,double maxX,double maxY,double maxZ){
        AABB {
            double x=minX,y=minY,z=minZ;
            minX=Math.min(x,maxX); minY=Math.min(y,maxY); minZ=Math.min(z,maxZ);
            maxX=Math.max(x,maxX); maxY=Math.max(y,maxY); maxZ=Math.max(z,maxZ);
        }
        AABB minmax(AABB b){return new AABB(Math.min(minX,b.minX),Math.min(minY,b.minY),Math.min(minZ,b.minZ),Math.max(maxX,b.maxX),Math.max(maxY,b.maxY),Math.max(maxZ,b.maxZ));}
        AABB(Vec3 a,Vec3 b){this(Math.min(a.x,b.x),Math.min(a.y,b.y),Math.min(a.z,b.z),Math.max(a.x,b.x),Math.max(a.y,b.y),Math.max(a.z,b.z));}
        AABB inflate(double n){return new AABB(minX-n,minY-n,minZ-n,maxX+n,maxY+n,maxZ+n);}
        boolean contains(Vec3 p){return p.x>=minX&&p.x<=maxX&&p.y>=minY&&p.y<=maxY&&p.z>=minZ&&p.z<=maxZ;}
        boolean intersects(AABB b){return b.maxX>minX&&b.minX<maxX&&b.maxY>minY&&b.minY<maxY&&b.maxZ>minZ&&b.minZ<maxZ;}
        Vec3 getCenter(){return new Vec3((minX+maxX)/2,(minY+maxY)/2,(minZ+maxZ)/2);}
        Optional<Vec3> clip(Vec3 a,Vec3 b){
            double lo=0,hi=1;double[] p={a.x,a.y,a.z},q={b.x,b.y,b.z},l={minX,minY,minZ},h={maxX,maxY,maxZ};
            for(int i=0;i<3;i++){
                double d=q[i]-p[i];
                if(Math.abs(d)<1e-12){if(p[i]<l[i]||p[i]>h[i])return Optional.empty();continue;}
                double t=(l[i]-p[i])/d,u=(h[i]-p[i])/d;
                lo=Math.max(lo,Math.min(t,u));hi=Math.min(hi,Math.max(t,u));
                if(lo>hi)return Optional.empty();
            }
            return Optional.of(a.lerp(b,lo));
        }
    }
    static class Entity {
        AABB box;Vec3 velocity=Vec3.ZERO;boolean noPhysics=false,syncVelocity=false;
        boolean isAlive(){return true;} boolean isSpectator(){return false;}
        Vec3 getDeltaMovement(){return velocity;}
        AABB getBoundingBox(){return box;}
        void push(Vec3 j){velocity=velocity.add(j);}
    }
    static class LivingEntity extends Entity {boolean riding;boolean isPassenger(){return riding;}boolean isPushable(){return true;}}
    static class Player extends LivingEntity {boolean creative; boolean isCreative(){return creative;}}
    static class EntityTypeTest<T,U>{static <T,U> EntityTypeTest<T,U> forClass(Class<U> k){return new EntityTypeTest<>();}}
    record Pose(double x,double y,double z,double qx,double qy,double qz,double qw){}
    static class ServerLevel {
        LivingEntity actor=new LivingEntity();
        List<LivingEntity> crowd=new ArrayList<>(List.of(actor));
        List<Player> players=new ArrayList<>();
        List<Player> players(){return players;}
        int queries;
        void getEntities(Object kind,AABB query,Predicate<LivingEntity> filter,List<LivingEntity> result,int cap){
            queries++;
            for(var e:crowd)if(filter.test(e)&&query.intersects(e.box)&&result.size()<cap)result.add(e);
        }
        List<Entity> getEntities(Entity ignored,AABB query,Predicate<Entity> filter){return filter.test(actor)&&query.intersects(actor.box)?List.of(actor):List.of();}
    }
    final ServerLevel level=new ServerLevel();
    static class MotionWorld { static Vec3 velocity(RigidBody body, Vec3 point) {
        var lever = point.subtract(BodyStore.point(body.position()));
        return BodyStore.point(body.velocity()).add(BodyStore.point(body.angularVelocity()).cross(lever));
    } }
    static final class ActorContacts {
    private static final int MAX_ACTORS = 48, MAX_PUSHES = 24, MAX_TESTS = 1536;
    private static final double OUTER = Math.sqrt(.75);
    private static final EntityTypeTest<Entity, LivingEntity> LIVING =
        EntityTypeTest.forClass(LivingEntity.class);
    private static final Vector3d[] WORLD = {new Vector3d(1,0,0), new Vector3d(0,1,0), new Vector3d(0,0,1)};

    record Sweep(RigidBody body, RigidBody.Part part, Pose start, double arc, int steps, AABB bounds) {}
    record Hit(Vec3 impulse, Vec3 point) {}
    private final List<Sweep> sweeps = new ArrayList<>();
    private final List<LivingEntity> actors = new ArrayList<>();
    private final Vector3d[] axes = {new Vector3d(), new Vector3d(), new Vector3d()};
    private final Vector3d origin = new Vector3d(), local = new Vector3d(), center = new Vector3d();
    private final Vector3d delta = new Vector3d(), normal = new Vector3d(), cross = new Vector3d();
    private final Vector3d actor = new Vector3d(), half = new Vector3d();
    private final Quaterniond rotation = new Quaterniond();
    private double least;
    private int remaining = MAX_TESTS;

    void step(ServerLevel level, List<RigidBody> active, Map<Long, Pose> previous) {
        AABB area = null;
        for (var b : active) {
            if (b.sleeping()) continue;
            for (var part : b.parts()) {
                var path = sweep(b, part, previous.get(part.key()));
                if (path == null) continue;
                sweeps.add(path);
                area = area == null ? path.bounds : area.minmax(path.bounds);
            }
        }
        if (area == null) return;
        // One bounded entity query per dimension. Empty space requires no OBB calculations.
        for (var player : level.players())
            if (eligible(player) && !player.isCreative() && player.getBoundingBox().intersects(area)) actors.add(player);
        level.getEntities(LIVING, area, e -> !(e instanceof Player) && eligible(e), actors, MAX_ACTORS);
        remaining = MAX_TESTS;
        int pushed = 0;
        for (var entity : actors) {
            if (remaining == 0 || pushed >= MAX_PUSHES) break;
            var box = entity.getBoundingBox();
            for (var path : sweeps) {
                if (!path.bounds.intersects(box)) continue;
                var hit = contact(path, box, entity.getDeltaMovement());
                if (hit == null) continue;
                var impulse = hit.impulse;
                if (entity instanceof Player && impulse.lengthSqr() > .16*.16) impulse = impulse.normalize().scale(.16);
                entity.push(impulse.scale(1/1.8));
                entity.syncVelocity = true;
                path.body.impulse(-impulse.x, -impulse.y, -impulse.z, hit.point.x, hit.point.y, hit.point.z);
                pushed++;
                break;
            }
        }
        sweeps.clear();
        actors.clear();
    }

    private static boolean eligible(LivingEntity e) {
        return e.isAlive() && !e.isSpectator() && !e.noPhysics && !e.isPassenger() && e.isPushable();
    }

    static Sweep sweep(RigidBody body, RigidBody.Part part, Pose a) {
        var end = body.center(part);
        var q = body.rotation();
        double dot = Math.clamp(q.x()*a.qx()+q.y()*a.qy()+q.z()*a.qz()+q.w()*a.qw(), -1, 1);
        double distance = end.distance(a.x(), a.y(), a.z());
        if (distance < .015 && dot > .99996) return null;
        // Include the rotating cube and the sagitta of the center's arc about the mass center.
        double sagitta = end.distance(body.position()) * (1-dot);
        var bounds = new AABB(a.x(), a.y(), a.z(), end.x, end.y, end.z).inflate(OUTER+sagitta);
        double arc = Math.acos(dot);
        int steps = Math.clamp((int)Math.ceil((distance + 2*arc*body.radius())/.14), 1, 32);
        return new Sweep(body,part,a,arc,steps,bounds);
    }

    Hit contact(Sweep path, AABB box, Vec3 actorVelocity) {
        if (remaining == 0 || !path.bounds.intersects(box)) return null;
        var b = path.body;
        var a = path.start;
        actor.set((box.minX+box.maxX)/2,(box.minY+box.maxY)/2,(box.minZ+box.maxZ)/2);
        half.set(box.maxX-box.minX,box.maxY-box.minY,box.maxZ-box.minZ).mul(.5);
        b.rotation().transformInverse(b.center(path.part,local).sub(b.position()));
        rotation.set(a.qx(),a.qy(),a.qz(),a.qw()).transform(local,origin);
        origin.negate().add(a.x(),a.y(),a.z());
        boolean inside = false;
        for (int i=0; i<=path.steps && remaining>0; i++) {
            double t = (double)i/path.steps;
            if (!overlap(path,t)) { inside = false; continue; }
            // Resolve the entering face, not the opposite face after a fast corner crossing.
            if (!inside && i>0 && remaining>=5) {
                double lo = (double)(i-1)/path.steps;
                for (int j=0; j<4; j++) {
                    double mid = .5*(lo+t);
                    if (overlap(path,mid)) t=mid;
                    else lo=mid;
                }
                if (!overlap(path,t)) continue;
            }
            inside = true;
            // Clamp the actor center into the sampled cube and use the resulting moment arm.
            var point = rotation.transformInverse(delta.set(actor).sub(center));
            point.set(Math.clamp(point.x,-.5,.5),Math.clamp(point.y,-.5,.5),Math.clamp(point.z,-.5,.5));
            rotation.transform(point.add(local));
            var at = BodyStore.point(point.add(b.position()));
            var n = BodyStore.point(normal);
            double drive = MotionWorld.velocity(b,at).dot(n);
            double closing = drive - actorVelocity.dot(n);
            if (drive < .015 || closing < .02) continue;
            double j = Math.min(.28, closing * path.part.mass() / (path.part.mass()+1.8));
            return new Hit(n.scale(j), at);
        }
        return null;
    }

    private boolean overlap(Sweep path, double t) {
        remaining--;
        var q = path.body.rotation();
        var a = path.start;
        double u=1-t, v=t;
        if (path.arc > 1e-6 && path.arc < Math.PI-1e-6) {
            double scale = 1/Math.sin(path.arc);
            u = Math.sin((1-t)*path.arc)*scale;
            v = Math.sin(t*path.arc)*scale;
        }
        rotation.set(u*a.qx()+v*q.x(),u*a.qy()+v*q.y(),u*a.qz()+v*q.z(),u*a.qw()+v*q.w()).normalize();
        origin.lerp(path.body.position(),t,center);
        center.add(rotation.transform(local,delta));
        delta.set(actor).sub(center);
        for (int i=0; i<3; i++) rotation.transform(WORLD[i],axes[i]);
        least = Double.POSITIVE_INFINITY;
        for (int i=0; i<3; i++) if (!axis(WORLD[i]) || !axis(axes[i])) return false;
        for (var a1 : axes) for (var a2 : WORLD) if (!axis(a1.cross(a2,cross))) return false;
        return true;
    }

    private boolean axis(Vector3d n) {
        double length2 = n.lengthSquared();
        if (length2 < 1e-14) return true;
        double distance = delta.dot(n);
        double reach = half.x*Math.abs(n.x) + half.y*Math.abs(n.y) + half.z*Math.abs(n.z)
            + .5*(Math.abs(axes[0].dot(n))+Math.abs(axes[1].dot(n))+Math.abs(axes[2].dot(n)));
        double depth = (reach-Math.abs(distance))/Math.sqrt(length2);
        if (depth <= .002) return false;
        if (depth < least) {
            least = depth;
            normal.set(n).normalize(distance<0 ? -1 : 1);
        }
        return true;
    }
}
    static boolean oracle(Vec3 center,double yaw,AABB box){
        var d=box.getCenter().subtract(center);
        var hx=(box.maxX-box.minX)/2;var hy=(box.maxY-box.minY)/2;var hz=(box.maxZ-box.minZ)/2;
        double c=Math.cos(yaw),s=Math.sin(yaw),w=.5*(Math.abs(c)+Math.abs(s));
        return Math.abs(d.y)<.5+hy && Math.abs(d.x)<w+hx && Math.abs(d.z)<w+hz
            && Math.abs(c*d.x-s*d.z)<.5+hx*Math.abs(c)+hz*Math.abs(s)
            && Math.abs(s*d.x+c*d.z)<.5+hx*Math.abs(s)+hz*Math.abs(c);
    }
    static void test(String label,Vec3 a,Vec3 b,double yaw0,double yaw1,AABB box){
        var scene=new ActorProbe();
        scene.level.actor.box=box;
        var part=new RigidBody.Part(1,0,0,0,1,.56,.17,.8);
        var body=new RigidBody(List.of(part));
        var initial=b.subtract(a);
        body.restore(BodyStore.vector(b),new Quaterniond().rotateY(yaw1),BodyStore.vector(initial),new Vector3d(0,yaw1-yaw0,0),0,0);
        boolean contact=false;
        for(int i=0;i<=2000&&!contact;i++){double t=i/2000.;contact=oracle(a.lerp(b,t),yaw0+(yaw1-yaw0)*t,box);}
        var rotation=new Quaterniond().rotateY(yaw0);
        var start=new Pose(a.x,a.y,a.z,rotation.x,rotation.y,rotation.z,rotation.w);
        var queries=new ActorContacts();
        queries.step(scene.level,List.of(body),Map.of(1L,start));
        var j=scene.level.actor.velocity;
        var residual=BodyStore.point(body.velocity()).subtract(initial).add(j.scale(1.8));
        System.out.printf("case=%s oracle=%s pushed=%s velocity=(%.8f,%.8f,%.8f) momentumError=%.8g%n",label,contact,scene.level.actor.syncVelocity?1:0,j.x,j.y,j.z,residual.length());
        if(scene.level.actor.syncVelocity!=contact)throw new AssertionError("unexpected contact "+label);
        if(residual.length()>1e-9)throw new AssertionError("unbalanced impulse");
    }
    static void crowded(boolean miss){
        var scene=new ActorProbe();scene.level.crowd.clear();
        for(int i=0;i<120;i++){
            var actor=new LivingEntity();actor.box=miss?new AABB(-.3,.1,.8,.3,1.9,1.4):new AABB(-.3,.1,-.3,.3,1.9,.3);scene.level.crowd.add(actor);
        }
        var parts=new ArrayList<RigidBody>();var start=new HashMap<Long,Pose>();
        for(int i=0;i<64;i++){
            var p=new RigidBody.Part(i,0,0,0,19.3,.56,.17,.8);
            var b=new RigidBody(List.of(p));
            b.restore(new Vector3d(1,1,0),new Quaterniond(),new Vector3d(2,0,0),new Vector3d(),0,0);
            parts.add(b);start.put((long)i,new Pose(-1,1,0,0,0,0,1));
        }
        var queries=new ActorContacts();queries.step(scene.level,parts,start);
        long moved=scene.level.crowd.stream().filter(e->e.syncVelocity).count();
        System.out.printf("crowd moved=%d queries=%d satTests=%d%n",moved,scene.level.queries,1536-queries.remaining);
        if(miss&&(moved!=0 || queries.remaining!=0))throw new AssertionError("miss workload budget");
        if(!miss&&moved!=24)throw new AssertionError("missing crowd pushes");
        if(moved>24 || queries.remaining<0 || scene.level.queries!=1)throw new AssertionError("actor budget");
    }
    static void player(boolean creative, boolean riding){
        var scene=new ActorProbe();scene.level.crowd.clear();var who=new Player();who.creative=creative;who.riding=riding;
        who.box=new AABB(-.3,.1,-.3,.3,1.9,.3);scene.level.players.add(who);
        var part=new RigidBody.Part(1,0,0,0,19.3,.56,.17,.8);
        var body=new RigidBody(List.of(part));body.restore(new Vector3d(1,1,0),new Quaterniond(),new Vector3d(2,0,0),new Vector3d(),0,0);
        new ActorContacts().step(scene.level,List.of(body),Map.of(1L,new Pose(-1,1,0,0,0,0,1)));
        double j=who.velocity.length()*1.8;
        System.out.printf("player creative=%s riding=%s receivedImpulse=%.9f%n",creative,riding,j);
        if(Math.abs(j-(creative||riding?0:.16))>1e-9)throw new AssertionError("player cap");
    }
    public static void main(String[]args){
        Locale.setDefault(Locale.ROOT);
        System.out.println("availableProcessors="+Runtime.getRuntime().availableProcessors());
        crowded(false);crowded(true);player(false,false);player(true,false);player(false,true);
        var side=new AABB(-.3,.1,.6,.3,1.9,1.2);
        var a=new Vec3(-1,1,0);var b=new Vec3(1,1,0);double q=Math.PI/4;
        test("translation45",a,b,q,q,side);
        test("translation0",a,b,0,0,side);
        test("rotationOnly",new Vec3(.2,1,0),new Vec3(.2,1,0),0,q,side);
        var corner=new AABB(.45,.1,.45,1.05,1.9,1.05);
        test("emptyCorner45",new Vec3(0,3.5,0),new Vec3(0,-.5,0),q,q,corner);
        test("solidCorner0",new Vec3(0,3.5,0),new Vec3(0,-.5,0),0,0,corner);
        test("directHit",a,b,0,0,new AABB(-.3,.1,-.3,.3,1.9,.3));
    }
}
