package survey;

import java.nio.file.*;
import java.io.*;
import java.util.*;
import net.minecraft.client.Minecraft;
import net.minecraft.server.level.*;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.*;
import net.minecraft.world.entity.item.*;
import net.minecraft.world.entity.vehicle.boat.AbstractBoat;
import net.minecraft.world.level.*;
import net.minecraft.world.item.*;
import net.minecraft.tags.*;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.*;
import tempest.*;
import tempest.boats.Swell;
import dynamics.*;

final class SeaProbe {
    static volatile int boatId=-1;
    static volatile int timer,steer;
    static volatile int sprintTicks;
    static boolean stroking;
    static boolean controlled;
    static PrintWriter server,client;
    static long last;
    static final String COLUMNS="gameTime,id,paddling,x,y,z,vx,vy,vz,yaw,active,flood,authoritative,surface,wave,pitch,roll,flowX,flowZ,ax,az,vertical,rudder,storm,age,power,amplitude";
    static PrintWriter open(String file){
        try{
            var stream=new PrintWriter(Files.newBufferedWriter(Lab.dir.resolve(file+".csv")));
            stream.println(COLUMNS);return stream;
        }catch(IOException e){throw new UncheckedIOException(e);}
    }
    static boolean ocean(ServerLevel l,int x,int z){
        var b=new BlockPos(x,l.getSeaLevel()-1,z);
        return l.hasChunkAt(b)&&l.getFluidState(b).is(FluidTags.WATER)&&l.getFluidState(b).isSource()
            &&l.canSeeSky(b.above())&&l.getBlockState(b.above()).isAir()
            &&l.getBlockState(b.above(2)).isAir()&&l.getFluidState(b.below()).is(FluidTags.WATER);
    }
    static BlockPos choose(ServerPlayer p,int r){
        var l=p.level();
        BlockPos best=null;int bestScore=-90000;
        for(int i=-r;i<=r;i+=4)for(int j=-r;j<=r;j+=4){
            int x=p.getBlockX()+i,z=p.getBlockZ()+j;
            if(!ocean(l,x,z))continue;
            int score=0;
            for(int a=-3;a<=3;a++)for(int b=-3;b<=3;b++)if(ocean(l,x+a*4,z+b*4))score++;
            if(!ocean(l,x+1,z)||!ocean(l,x-1,z)||!ocean(l,x,z+1)||!ocean(l,x,z-1))continue;
            score=score*20-(int)Math.hypot(i,j);
            if(score>bestScore){bestScore=score;best=new BlockPos(x,l.getSeaLevel(),z);}
        }
        return best;
    }
    static void begin(ServerPlayer p,BlockPos pos) {
        var l=p.level();
        if(pos==null){Lab.log("NO_OPEN_WATER");return;}
        if(p.isPassenger())p.stopRiding();
        double x=pos.getX()+.5,y=pos.getY(),z=pos.getZ()+.5;
        Lab.travel(p,x,y+.4,z,0,8);
        var b=EntityTypes.OAK_BOAT.create(l,EntitySpawnReason.SPAWN_ITEM_USE);
        b.snapTo(x,y+.05,z,0,0);
        if(!l.addFreshEntity(b)){Lab.log("NO_BOAT");return;}
        if(!p.startRiding(b,true,true)){Lab.log("NO_MOUNT");return;}
        boatId=b.getId();
        Lab.log("BOAT_TEST real oak boat mount="+p.getVehicle().getId()+" ocean="+l.getBiome(pos).is(BiomeTags.IS_OCEAN)+" river="+l.getBiome(pos).is(BiomeTags.IS_RIVER)+" pos="+pos);
    }
    static boolean seated;
    static void offshore(ServerPlayer p,boolean crest){
        var l=p.level();
        if(!Boolean.getBoolean("lw.disposable") || !l.getServer().isSingleplayer() || l.getServer().isPublished())
            throw new IllegalStateException("QA only");
        BlockPos at=p.blockPosition(),best=null;
        double score=-1e9;
        for(int dx=-68;dx<=68;dx+=4)for(int dz=-68;dz<=68;dz+=4){
            int x=at.getX()+dx,z=at.getZ()+dz;
            double radius=Math.hypot(dx,dz);
            if(radius<45||radius>73||!ocean(l,x,z))continue;
            int open=0;
            for(int i=-12;i<=12;i+=4)for(int j=-12;j<=12;j+=4)if(ocean(l,x+i,z+j))open++;
            var wind=Tempest.sea(l,x,z,0);
            double value=open*10-Math.abs(radius-63)-.4*(dx*wind.x+dz*wind.y);
            if(crest){
                if(open<30 || wind.z<.67 || Basin.column(l,x+.5,z+.5)!=null)continue;
                // Find a present, high, incident cross-sea with room for unassisted drift.
                // The boat receives no forced velocity, heel or control input.
                var wave=tempest.boats.Hull.ocean(x+.5,z+.5,0,62.89,wind.x,wind.y,wind.z,wind.w,Tempest.stormPower(x,z),true);
                value=1000*wave.wave()+open;
            }
            if(value>score){score=value;best=new BlockPos(x,l.getSeaLevel(),z);}
        }
        if(best==null)throw new IllegalStateException("no loaded open offshore area");
        var w=Tempest.sea(l,best.getX(),best.getZ(),0);
        float yaw=(float)Math.toDegrees(Math.atan2(w.y,w.x))+(crest?30:0);
        double x=best.getX()+.5,y=best.getY(),z=best.getZ()+.5;
        if(p.isPassenger())p.stopRiding();
        Lab.travel(p,x,y+.12,z,yaw,6);
        var hull=EntityTypes.OAK_CHEST_BOAT.create(l,EntitySpawnReason.SPAWN_ITEM_USE);
        hull.snapTo(x,y+.03,z,yaw,0);
        hull.setItem(0,new ItemStack(Items.BAMBOO,3));
        if(!l.addFreshEntity(hull)||!p.startRiding(hull,true,true))throw new IllegalStateException("cannot seat");
        boatId=hull.getId();
        Lab.log("WAVE_TEST id="+boatId+" pos="+best+" wind="+w.x+","+w.y+" initialHeading="+yaw+" cargo="+hull.getItem(0));
    }
    /** Place the disposable boat across a measured surge. Do not set any
     * velocity, angle of heel, roll phase, event or outcome. */
    static void current(ServerPlayer p,boolean channel){
        if(!Boolean.getBoolean("lw.disposable") || !p.level().getServer().isSingleplayer()
                || p.level().getServer().isPublished() || p.isPassenger())return;
        var storm=Tempest.serverStorm();
        if(storm==null || !storm.hydraulic() || storm.draining())return;
        var grid=storm.basin().frame();
        var level=p.level();
        var candidates=new PriorityQueue<double[]>(Comparator.comparingDouble(v->-v[0]));
        grid.forEach((x,z,bed,h,u,v)->{
            double speed=Math.hypot(u,v);
            if(h<1.7 || speed<.20 || Math.hypot(p.getX()-x,p.getZ()-z)>48)return;
            var point=grid.column(x+.5,z+.5);
            if(point==null || point.depth()<1.6)return;
            double score=channel?6*speed:0;
            for(int i=0;i<8;i++){
                var sample=grid.column(x+.5+i*u/speed,z+.5+i*v/speed);
                if(sample==null || sample.depth()<1.45)break;
                double aligned=Math.max(0,(sample.flowX()*u+sample.flowZ()*v)/speed);
                score+=channel ? Math.pow(aligned/.36,3)*(i<5?1:.45) : aligned;
            }
            candidates.add(new double[]{score,x+.5,point.surface(),z+.5,u,v,point.depth()});
        });
        int probes=0;
        while(!candidates.isEmpty() && probes++<48){
            double[] c=candidates.remove();
            double x=c[1],y=c[2],z=c[3];
            float yaw=(float)Math.toDegrees(Math.atan2(c[5],c[4]))+(channel?13:0);
            var box=new AABB(x-.74,y-.25,z-.74,x+.74,y+2,z+.74);
            if(!level.isPositionEntityTicking(BlockPos.containing(x,y,z)) || !level.noCollision(null,box)
                    || !level.getEntities(p,box).isEmpty())continue;
            Lab.travel(p,x,y+.2,z,yaw,6);
            var hull=EntityTypes.OAK_CHEST_BOAT.create(level,EntitySpawnReason.SPAWN_ITEM_USE);
            hull.snapTo(x,y-.21,z,yaw,0);
            hull.setItem(0,new ItemStack(Items.BAMBOO,3));
            if(!level.addFreshEntity(hull)||!p.startRiding(hull,true,true))throw new IllegalStateException("cannot seat");
            boatId=hull.getId();
            Lab.log("JET_TEST t="+level.getGameTime()+" id="+boatId+" pos="+hull.position()+" flow="+c[4]+","+c[5]+" yaw="+yaw+" depth="+c[6]+" cargo="+hull.getItem(0));
            return;
        }
        Lab.log("JET_TEST no safe navigable jet available");
    }
    private static void swim(ServerPlayer p){
        var s=Tempest.serverStorm();
        if(s==null || !s.hydraulic() || p.isPassenger() || !p.isAlive() || !Boolean.getBoolean("lw.disposable"))return;
        var grid=s.basin().frame();
        var level=p.level();
        double best=Double.POSITIVE_INFINITY;
        Vec3 point=null;
        float yaw=0;
        for(int dx=-24;dx<=24;dx++)for(int dz=-24;dz<=24;dz++){
            double x=p.getBlockX()+.5+dx,z=p.getBlockZ()+.5+dz;
            var water=grid.column(x,z);
            if(water==null || water.depth()<3.1)continue;
            double y=water.surface()-2.3;
            double score=Math.hypot(dx,dz)+Math.max(0,3-Math.hypot(water.flowX(),water.flowZ())*20);
            if(score>=best || !level.isPositionEntityTicking(BlockPos.containing(x,y,z)))continue;
            var box=new AABB(x-.35,y-.05,z-.35,x+.35,y+2,z+.35);
            if(!level.noCollision(p,box)||!level.getEntities(p,box).isEmpty()||
                    !level.getFluidState(BlockPos.containing(x,y,z)).isEmpty()||
                    !level.getFluidState(BlockPos.containing(x,y+1.62,z)).isEmpty())continue;
            best=score;point=new Vec3(x,y,z);
            yaw=(float)Math.toDegrees(Math.atan2(-water.flowX(),water.flowZ()));
        }
        if(point==null)throw new IllegalStateException("no clear temporary flood layer here");
        Lab.travel(p,point.x,point.y,point.z,yaw,0);
        Lab.log("SWIM_ENTRY exclusively floodwater t="+level.getGameTime()+" actualNativeFluid="+level.getFluidState(p.blockPosition())+" y="+p.getY());
    }
    static void start(ServerPlayer p,String[] a){
        switch(a[1]){
            case "current" -> current(p,false);
            case "channel" -> current(p,true);
            case "swim" -> swim(p);
            case "stroke" -> sprintTicks=35;
            case "offshore" -> offshore(p,false);
            case "crest" -> offshore(p,true);
            case "cargo" -> {
                var b=p.level().getEntity(boatId);
                Lab.log("CARGO id="+boatId+" state="+(b instanceof net.minecraft.world.entity.vehicle.boat.ChestBoat c?
                        c.getItem(0)+" alive="+c.isAlive()+" occupied="+c.isVehicle()+" roll="+Swell.observe(c).roll():"unloaded"));
            }
            case "empty" -> {
                var pos=choose(p,56);
                if(pos==null){Lab.log("NO_OPEN_WATER");return;}
                var b=EntityTypes.OAK_BOAT.create(p.level(),EntitySpawnReason.SPAWN_ITEM_USE);
                b.snapTo(pos.getX()+.5,pos.getY()+.05,pos.getZ()+.5,0,0);
                if(p.level().addFreshEntity(b)){
                    boatId=b.getId();Lab.log("BUOY_TEST unoccupied id="+boatId+" pos="+pos);
                }
            }
            case "mount" -> begin(p,choose(p,a.length>2?Integer.parseInt(a[2]):36));
            case "seat" -> begin(p,p.blockPosition().above());
            case "row" -> {steer=Integer.parseInt(a[2]);timer=Integer.parseInt(a[3]);}
            case "stop" -> {timer=0;steer=0;}
            case "off" -> {timer=0;steer=0;p.stopRiding();}
            case "clear" -> {timer=0;steer=0;boatId=-1;}
            case "status" -> {
                var b=p.level().getEntity(boatId);
                if(b instanceof AbstractBoat boat)Lab.log("BOAT_STATUS id="+boatId+" pos="+b.position()+" piloted="+boat.isVehicle()+" hull="+Swell.observe(boat)+" input="+p.getLastClientInput());
            }
            case "shore" -> {
                var l=p.level();
                var b=choose(p,36);
                if(b!=null){
                    int x=b.getX(),z=b.getZ();
                    var pos=new BlockPos(x,l.getSeaLevel()-1,z);
                    var deposit=new ItemEntity(l,x+.5,b.getY()+.2,z+.5,new ItemStack(Items.OAK_PLANKS));
                    deposit.setDefaultPickUpDelay();l.addFreshEntity(deposit);
                    Lab.log("FLOATER "+deposit.getId()+" "+pos);
                }
            }
        }
    }
    private static void row(PrintWriter out,AbstractBoat b){
        var h=Swell.observe(b);var v=b.getDeltaMovement();
        var s=Tempest.serverStorm();
        var wind=Tempest.sea(b.level(),b.getX(),b.getZ(),1);
        out.println(b.level().getGameTime()+","+b.getId()+","+(b.getPaddleState(0)||b.getPaddleState(1))+
            ","+b.getX()+","+b.getY()+","+b.getZ()+","+v.x+","+v.y+","+v.z+","+b.getYRot()+","+
            h.active()+","+h.flood()+","+h.authoritative()+","+h.surface()+","+h.wave()+","+h.pitch()+","+h.roll()+","+
            h.flowX()+","+h.flowZ()+","+h.impulseX()+","+h.impulseZ()+","+h.vertical()+","+h.rudder()+","+
            (s==null?0:s.kind())+","+Tempest.serverAge()+","+Tempest.stormPower(b.getX(),b.getZ())+","+wind.z);
        if(b.level().getGameTime()%20==0)out.flush();
    }
    static void serverTick(ServerPlayer p){
        if(boatId<0)return;
        if(p.level().getEntity(boatId) instanceof AbstractBoat boat){
            if(boat.isVehicle()!=seated){
                seated=boat.isVehicle();
                Lab.log("RIDER t="+p.level().getGameTime()+" id="+boatId+" seated="+seated+" actor="+p.position()+" boat="+boat.position()+" roll="+Swell.observe(boat).roll());
            }
            if(server==null)server=open("boat-server");row(server,boat);
        }
    }
    static void input(Minecraft m){
        if(sprintTicks>0){
            m.options.keySprint.setDown(true);m.options.keyUp.setDown(true);stroking=true;--sprintTicks;
            if(sprintTicks%5==0 && m.player!=null)Lab.log("SWIM_INPUT sprint="+m.player.isSprinting()+" swim="+m.player.isSwimming()+" water="+m.player.isInWater()+" air="+m.player.getAirSupply());
            return;
        }
        if(stroking){
            m.options.keySprint.setDown(false);m.options.keyUp.setDown(false);stroking=false;
        }
        if(timer>0){
            m.options.keyUp.setDown(true);
            m.options.keyLeft.setDown(steer<0);m.options.keyRight.setDown(steer>0);timer--;controlled=true;
        }else if(controlled){
            m.options.keyUp.setDown(false);
            m.options.keyLeft.setDown(false);m.options.keyRight.setDown(false);controlled=false;
        }
    }
    static void clientTick(Minecraft m){
        if(boatId<0||m.level==null||m.isPaused())return;
        if(m.level.getEntity(boatId) instanceof AbstractBoat boat){
            if(client==null)client=open("boat-client");row(client,boat);
        }
    }
    static void finish(){if(server!=null)server.close();if(client!=null)client.close();server=client=null;seated=false;}
}

