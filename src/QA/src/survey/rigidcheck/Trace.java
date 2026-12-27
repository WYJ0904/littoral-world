package survey.rigidcheck;

import dynamics.BlastTransfer;
import dynamics.Dynamics;
import dynamics.Dynamics.Pose;
import dynamics.RigidProbe;
import dynamics.visual.RigidView;
import java.util.*;
import littoral.Config;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaterniond;
import org.joml.Vector3d;
import static survey.RigidChecks.log;

/** Independent observations. Keys identify blocks, not bodies, so a fracture cannot count as new matter. */
final class Trace {
    private final ServerLevel world;
    private final String name;
    private final Set<String> errors;
    private final Map<BlockPos,Block> source;
    private final Ledger ledger;
    private final long created=Dynamics.totalCreated(), settled=Dynamics.totalSettled(), dropped=Dynamics.totalDrops(),
        debris=Dynamics.totalDebris(), limited=Dynamics.totalLimited(), impacts=Dynamics.totalImpacts(),
        fractures=Dynamics.totalFractures();
    private final BlastTransfer.Stats blast=BlastTransfer.stats();
    private final Map<Long,Pose> previous=new HashMap<>();
    private final Set<Long> seen=new HashSet<>();
    private final Set<Long> movedTowerCells=new HashSet<>();
    private int sequenceCells, longestSequence;
    private final Set<BlockPos> origins=new HashSet<>();
    private final Set<Long> rendered=new HashSet<>();
    private final List<Vec3> rays=new ArrayList<>();
    private final Map<Long,Vec3> direct=new HashMap<>();
    private long frame=RigidView.lastFrame().index(), peakNanos, previousSettled=settled;
    private long lastPrimary, lastEvent, expectedEvents;
    private int peakActive, peakReads, eventReads, peakLaunch, peakCollisionReads, peakContacts, peakGroups, peakParts, ticks,
        clientFrames, rotatedDraws, peakSubsteps, radial, outward, movingTicks, impactSamples, waves, preRadial, preTotal;
    private double maxAngle, maxSpeed, maxSpin, maxTurn, maxTravel, maxPenetration, tipDrop, minCosine=1;
    private boolean notedShallow;

    Trace(ServerLevel world,String name,Map<BlockPos,Block> source,Ledger ledger,Set<String> errors) {
        this.world=world; this.name=name; this.source=source; this.ledger=ledger; this.errors=errors;
    }

    long launched() { return Dynamics.totalCreated()-created; }
    long dissipated() { return Dynamics.totalDebris()-debris; }
    long held() { return launched()-dissipated()-(Dynamics.totalSettled()-settled)-(Dynamics.totalDrops()-dropped); }
    /** Native block processing has finished. The solver has not yet integrated the new velocities. */
    void beforeContacts(List<Vec3> points) {
        var stats=BlastTransfer.stats();
        long admitted=stats.admitted()-blast.admitted(), currentEvents=stats.events()-blast.events();
        long waveLaunch=admitted-lastPrimary, waveEvents=currentEvents-lastEvent;
        int expected=name.equals("safe")?0:Math.min(RigidProbe.blastsPerTick(),points.size());
        expectedEvents+=expected;
        if (waveEvents!=expected) errors.add("blast-limit-or-hook");
        if (name.equals("blast") && waves>0) origins.clear();
        int count=0, outwardNow=0;
        double minDot=1, maxStart=0;
        for (var body:RigidProbe.bodies(world)) {
            if (body.age()!=0 || body.parts().size()!=1) continue;
            var part=body.parts().getFirst();
            var origin=new Vec3(part.x()+.5,part.y()+.5,part.z()+.5);
            var velocity=body.velocity();
            var ray=new Vec3(velocity.x(),velocity.y(),velocity.z());
            Vec3 point=points.getFirst();
            for (var candidate:points) if (candidate.distanceToSqr(origin)<point.distanceToSqr(origin)) point=candidate;
            if (direct.put(part.key(),point)!=null) errors.add("double-admission");
            double dot=origin.subtract(point).normalize().dot(ray.normalize());
            if (dot>.99) outwardNow++;
            minDot=Math.min(minDot,dot);
            maxStart=Math.max(maxStart,ray.length());
            count++;
        }
        if (count!=waveLaunch) errors.add("missing-initial-velocity");
        if (waves==0 && !name.equals("safe") && (count==0 || outwardNow!=count)) errors.add("first-impulse");
        // Two detonations in one tick can also hit each other's bodies. Their resulting vector is not a single ray.
        if (points.size()==1) { preTotal+=count; preRadial+=outwardNow; }
        log(name+" BEFORE_CONTACTS t="+world.getGameTime()+" wave="+(++waves)+" native="+points.size()
            +" admittedEvents="+waveEvents+" direct="+waveLaunch+" radial="+outwardNow+"/"+count
            +" minCos="+minDot+" speed="+maxStart+" priorCollapse="+(stats.collapsed()-blast.collapsed())
            +" hitExisting="+(stats.impulse()-blast.impulse())+" fallback="+(stats.fallback()-blast.fallback()));
        lastPrimary=admitted;
        lastEvent=currentEvents;
    }
    private static Vec3 center(Pose p) { return new Vec3(p.x(),p.y(),p.z()); }
    private static Quaterniond rotation(Pose p) { return new Quaterniond(p.qx(),p.qy(),p.qz(),p.qw()); }
    private static double angle(Pose p) { return 2*Math.acos(Math.min(1,Math.abs(p.qw()))); }

    void observe() {
        ticks++;
        int active=Dynamics.active(), reads=Dynamics.scanned(), made=Dynamics.created();
        if (name.equals("tower")) {
            sequenceCells=made==0?0:sequenceCells+made;
            longestSequence=Math.max(longestSequence,sequenceCells);
        }
        peakReads=Math.max(peakReads,reads);
        eventReads+=reads;
        peakLaunch=Math.max(peakLaunch,made);
        peakActive=Math.max(peakActive,active);
        peakGroups=Math.max(peakGroups,Dynamics.groups());
        peakCollisionReads=Math.max(peakCollisionReads,Dynamics.worldReads());
        peakContacts=Math.max(peakContacts,Dynamics.contacts());
        peakSubsteps=Math.max(peakSubsteps,Dynamics.substeps());
        peakNanos=Math.max(peakNanos,Dynamics.lastStepNanos());
        long allowedEvents=Math.max(1,expectedEvents);
        if (active>Config.current().maxBodies() || reads>RigidProbe.tickReads()
                || made>Math.min(RigidProbe.tickBlocks(),8*Config.current().physics())
                || launched()>allowedEvents*RigidProbe.eventBlocks()
                || !name.equals("overload") && eventReads>allowedEvents*RigidProbe.eventReads()) errors.add("budget");
        if (held()<0 || held()>active) errors.add("ownership");
        var samples=Dynamics.snapshot(world.dimension());
        if (samples.size()!=Dynamics.moving() || samples.size()>active) errors.add("published-size");
        if (!samples.isEmpty()) movingTicks++;
        var byKey=new HashMap<Long,Dynamics.Sample>();
        for (var s:samples) {
            if (byKey.put(s.key(),s)!=null) errors.add("duplicate-key");
            var old=previous.put(s.key(),s.current());
            var position=center(s.current());
            var q=rotation(s.current());
            if (!position.isFinite() || !q.isFinite() || Math.abs(q.lengthSquared()-1)>1e-6) errors.add("bad-pose");
            if (old!=null && (center(old).distanceTo(center(s.previous()))>1e-5
                    || Math.abs(rotation(old).dot(rotation(s.previous())))<.99999)) errors.add("discontinuous");
            var origin=BlockPos.containing(center(s.previous()));
            if (seen.add(s.key())) {
                boolean known=source.get(origin)==s.state().getBlock() || name.equals("blast") && ledger.present(origin,s.state().getBlock());
                if (Vec3.atCenterOf(origin).distanceTo(center(s.previous()))>1e-5 || !known || !origins.add(origin))
                    errors.add("source-mismatch");
                if (world.getBlockState(origin)==s.state()) errors.add("duplicate-source");
                var point=direct.get(s.key());
                if (point!=null) radial(point,center(s.previous()),position);
            }
            ledger.watch(BlockPos.containing(position));
            double step=position.distanceTo(center(s.previous()));
            maxSpeed=Math.max(maxSpeed,step);
            maxAngle=Math.max(maxAngle,angle(s.current()));
            if (step>12.5) errors.add("teleport");
            if (name.equals("iron") || name.equals("overload") || (ticks+s.key())%4==0)
                inspectInterior(s.key(),position,q);
        }
        previousSettled=Dynamics.totalSettled();
        for (var body:RigidProbe.bodies(world)) {
            var root=body.parts().getFirst();
            var a=byKey.get(root.key());
            if (a==null) continue; // a native explosion can precede the next published server step
            peakParts=Math.max(peakParts,body.parts().size());
            if (body.impact()>.08) impactSamples++;
            maxSpin=Math.max(maxSpin,body.angularVelocity().length());
            if (!body.rotation().isFinite() || !body.velocity().isFinite() || !body.angularVelocity().isFinite()
                    || body.parts().size()>16 || body.velocity().length()>8.0001) errors.add("invalid-motion");
            for (var p:body.parts()) {
                var s=byKey.get(p.key());
                if (s==null) { errors.add("lost-part"); continue; }
                var v=center(s.current());
                var at=body.center(p);
                if (at.distance(v.x,v.y,v.z)>1e-5 || Math.abs(body.rotation().dot(rotation(s.current())))<.99999)
                    errors.add("pose-not-physical");
                double distance=v.distanceTo(new Vec3(p.x()+.5,p.y()+.5,p.z()+.5));
                maxTravel=Math.max(maxTravel,distance);
                if (name.equals("tower") && distance>.1) movedTowerCells.add(p.key());
                if (p==root) continue;
                // An actual rotation must move a constituent relative to the root, preserving its length.
                var local=new Vector3d(p.x()-root.x(),p.y()-root.y(),p.z()-root.z());
                var separation=v.subtract(center(a.current()));
                maxTurn=Math.max(maxTurn,local.distance(separation.x,separation.y,separation.z));
                if (body.age()<=6) {
                    // The tower can tip to either side. Only the iron cantilevers have a signed free end.
                    if (name.equals("tower")) tipDrop=Math.max(tipDrop,Math.abs(separation.y-local.y));
                    else if (local.x!=0) tipDrop=Math.max(tipDrop,-Math.signum(local.x)*(separation.y-local.y));
                }
                body.rotation().transform(local);
                if (local.distance(separation.x,separation.y,separation.z)>1e-5) errors.add("nonrigid");
            }
        }
        var f=RigidView.lastFrame();
        if (f.index()!=frame && !f.draws().isEmpty()) {
            frame=f.index();
            boolean visible=false;
            for (var draw:f.draws()) if (seen.contains(draw.key())) {
                rendered.add(draw.key());
                if (angle(draw.pose())>.015) rotatedDraws++;
                visible=true;
            }
            if (visible) clientFrames++;
        }
        if (made>0 || !samples.isEmpty() && (movingTicks==2 || movingTicks%40==0)) {
            String example=samples.isEmpty()?"none":samples.getFirst().key()+" "+samples.getFirst().current();
            log(name+" t="+world.getGameTime()+" created="+made+" parts="+samples.size()+" groups="+Dynamics.groups()
                +" scans="+reads+" voxelReads="+Dynamics.worldReads()+" contacts="+Dynamics.contacts()+" sample="+example);
        }
    }

    private void radial(Vec3 blastPoint,Vec3 start,Vec3 actual) {
        var direction=start.subtract(blastPoint);
        var step=actual.subtract(start);
        if (step.length()<.025 || direction.length()<.08) return;
        radial++;
        if (direction.normalize().dot(step.normalize())>.40) {
            outward++;
            var ray=step.normalize();
            for (var other:rays) minCosine=Math.min(minCosine,other.dot(ray));
            rays.add(ray);
        }
    }

    private void inspectInterior(long key,Vec3 c,Quaterniond q) {
        // Only inner corners are probed, giving contact slop a 0.075 block margin. A miss is not a full SAT proof.
        var probe=new Vector3d();
        for (int corner=0;corner<8;corner++) {
            q.transform(probe.set((corner&1)==0?-.425:.425,(corner&2)==0?-.425:.425,(corner&4)==0?-.425:.425));
            var p=c.add(probe.x,probe.y,probe.z);
            var owner=BlockPos.containing(p);
            if (!world.isLoaded(owner)) continue;
            var state=world.getBlockState(owner);
            if (state.isAir()) continue;
            for (var box:state.getCollisionShape(world,owner).toAabbs()) {
                var b=box.move(owner);
                if (!b.contains(p)) continue;
                double depth=Math.min(Math.min(p.x-b.minX,b.maxX-p.x), Math.min(Math.min(p.y-b.minY,b.maxY-p.y),
                    Math.min(p.z-b.minZ,b.maxZ-p.z)));
                maxPenetration=Math.max(maxPenetration,depth);
                if (!notedShallow) {
                    notedShallow=true;
                    log(name+" INNER_CORNER t="+world.getGameTime()+" key="+key+" center="+c+" probe="+p+" static="+owner
                        +" state="+state+" depth="+depth+" stepSettled="+(Dynamics.totalSettled()-previousSettled));
                }
                if (depth>.025 && errors.add("deep-overlap")) log(name+" inside="+state+" depth="+depth+" at="+p);
            }
        }
    }

    String finish() {
        boolean control=name.equals("braced") || name.equals("safe");
        boolean explosive=name.equals("creeper") || name.equals("tnt") || name.equals("blast");
        var last=BlastTransfer.stats();
        long primary=last.admitted()-blast.admitted(), secondary=last.collapsed()-blast.collapsed();
        long events=last.events()-blast.events(), fragments=last.fragments()-blast.fragments();
        if (held()!=0 || Dynamics.active()!=0 || Dynamics.pending()!=0) errors.add("not-drained");
        if (control) {
            if (launched()!=0 || events!=0) errors.add("control-moved");
            if (name.equals("braced") && peakReads==0) errors.add("no-support-check");
        } else {
            if (launched()==0 || seen.isEmpty() || movingTicks<2 || maxTravel<.1) errors.add("no-motion");
            if (explosive) {
                if (events<1 || events!=expectedEvents || primary==0 || primary!=last.recoverable()-blast.recoverable()+fragments
                        || fragments!=dissipated() || primary+secondary!=launched()) errors.add("blast-exchange");
                if (outward<2 || minCosine>.95) errors.add("radial-ejection");
                if (!name.equals("creeper") && (last.secondary()<=blast.secondary() || secondary==0)) errors.add("no-secondary-collapse");
                if (name.equals("blast") && (waves<2 || source.size()<300 || peakLaunch==0)) errors.add("no-chain-load");
            } else {
                if (seen.size()!=launched() || Dynamics.totalImpacts()==impacts || peakContacts==0 || peakParts<2)
                    errors.add("rigid-impact");
                if (!name.equals("stress") && (maxAngle<.05 || maxTurn<.05 || maxSpin<.001 || tipDrop<.05))
                    errors.add("no-physical-turn");
                if (name.equals("stress") && (source.size()<100 || launched()<Math.min(8,RigidProbe.tickBlocks())
                        || peakLaunch==0 || peakCollisionReads==0)) errors.add("no-load");
                if (name.equals("tower")) {
                    if (launched()<=50 || longestSequence<=50 || movedTowerCells.size()<=50 || peakGroups<2)
                        errors.add("no-large-collapse");
                    log(name+" FALL uniqueDisplaced="+movedTowerCells.size()+" continuousRelease="+longestSequence);
                }
            }
        }
        return "launch="+launched()+" settled="+(Dynamics.totalSettled()-settled)+" drops="+(Dynamics.totalDrops()-dropped)
            +" debris="+dissipated()+" seen="+seen.size()+" movingTicks="+movingTicks+" impacts="+(Dynamics.totalImpacts()-impacts)
            +" impactSamples="+impactSamples+" fractures="+(Dynamics.totalFractures()-fractures)+" primary="+primary
            +" secondary="+secondary+" events="+events+" hitExisting="+(last.impulse()-blast.impulse())
            +" initialRadial="+preRadial+"/"+preTotal+" outward="+outward+"/"+radial+" minCos="+minCosine+" angleRad="+maxAngle
            +" spin="+maxSpin+" relativeTravel="+maxTurn+" earlyTipDrop="+tipDrop+" travel="+maxTravel+" peakStep="+maxSpeed+" inside="+maxPenetration
            +" peakLaunch="+peakLaunch+" peakActive="+peakActive+" peakGroups="+peakGroups+" peakGroupSize="+peakParts
            +" peakScans="+peakReads+" eventScans="+eventReads+" peakVoxelReads="+peakCollisionReads+" peakContacts="+peakContacts
            +" peakSubsteps="+peakSubsteps+" peakPhysicsMs="+peakNanos*1e-6+" limited="+(Dynamics.totalLimited()-limited)
            +" clientFrames="+clientFrames+" submittedKeys="+rendered.size()+" rotatedDraws="+rotatedDraws;
    }
}
