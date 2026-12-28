package tempest.boats;
import java.util.*;
import java.util.function.*;
/** Stand-ins for external APIs only. The production BoatContacts class and Swell.canCapsize method are inserted at compile time. */
final class Probe {
    record Vec3(double x,double y,double z){}
    record AABB(double minX,double minY,double minZ,double maxX,double maxY,double maxZ){
        AABB move(Vec3 v){return new AABB(minX+v.x,minY+v.y,minZ+v.z,maxX+v.x,maxY+v.y,maxZ+v.z);}
        AABB inflate(double v){return new AABB(minX-v,minY-v,minZ-v,maxX+v,maxY+v,maxZ+v);}
        boolean intersects(AABB b){return minX<b.maxX&&maxX>b.minX&&minY<b.maxY&&maxY>b.minY&&minZ<b.maxZ&&maxZ>b.minZ;}
    }
    record VoxelShape(AABB box){}
    static class Shapes {static VoxelShape create(AABB b){return new VoxelShape(b);}}
    static final AABB hullBox=new AABB(0,0,0,1.375,.5625,1.375),creature=new AABB(1.45,0,.20,2.35,1.3,1.1);
    static class Entity {
        boolean alive=true,spectator;
        int id=3;UUID uuid=UUID.randomUUID();AABB box=creature;
        boolean isSpectator(){return spectator;} boolean isAlive(){return alive;}
        AABB getBoundingBox(){return box;} UUID getUUID(){return uuid;}int getId(){return id;}
    }
    static class LivingEntity extends Entity{}
    static class Player extends LivingEntity {
        boolean creative;AbstractBoat boat;
        boolean isCreative(){return creative;}Entity getVehicle(){return boat;}
    }
    static class AbstractBoat extends Entity {
        final Level world; boolean local=true,vehicle=true,flood=true,leashed;
        AbstractBoat(Level level){world=level;level.player.boat=this;box=hullBox;id=9;}
        Level level(){return world;}
        boolean isLocalInstanceAuthoritative(){return local;}
        boolean isVehicle(){return vehicle;}
        boolean canCollideWith(Entity e){return e!=world.player;}
        boolean isLeashed(){return leashed;}
        LivingEntity getControllingPassenger(){return vehicle?world.player:null;}
        float getYRot(){return 0;}
        double getX(){return .5;} double getZ(){return .5;}
    }
    static class Level {
        static final int OVERWORLD=1;
        boolean client=true,normal=true,loaded=true,deep=true;
        int dimension=1;long tick=99;
        Player player=new Player();Entity e=new LivingEntity();
        List<Player> players(){return List.of(player);}
        List<Entity> getEntities(Entity excluded,AABB query,Predicate<Entity> filter){
            return e!=null&&e.box.intersects(query)&&filter.test(e)?List.of(e):List.of();}
        boolean isClientSide(){return client;}int dimension(){return dimension;}
        Level tickRateManager(){return this;} boolean runsNormally(){return normal;}
        long getGameTime(){return tick;}Entity getEntity(int id){return e!=null&&e.id==id?e:null;}
        boolean isLoaded(BlockPos p){return loaded;}
        Level getFluidState(BlockPos p){return this;}int getType(){return 0;}
    }
    record BlockPos(){ static BlockPos containing(double x,double y,double z){return new BlockPos();} }
    static class Fluids {static final int WATER=1;}
    static class MinecraftServer {
        final Level level=new Level(); boolean published,single=true;
        boolean isPublished(){return published;} boolean isSingleplayer(){return single;}
        Level overworld(){return level;}
    }
    static class Hook { Consumer<MinecraftServer> call; void register(Consumer<MinecraftServer> callback){call=callback;} }
    static class ServerTickEvents {static Hook START_SERVER_TICK=new Hook(), END_SERVER_TICK=new Hook();}
    static class ServerLifecycleEvents {static Hook SERVER_STOPPED=new Hook();}
    record Config(boolean armed,int hazard,int fluids){
        static Config active=new Config(true,3,3);static Config current(){return active;}
        int disaster(){return armed?hazard:0;}
    }
    record Basin(long id){static Object sample(Level world,double x,double y,double z){return world.deep?world:null;}}
    record Storm(Basin basin,boolean draining){boolean hydraulic(){return basin!=null;}}
    static class Tempest {static Storm active=new Storm(new Basin(51),false);static Storm serverStorm(){return active;}
        static double stormPower(double x,double z){return 1.;}}
    static class WeatherView {static Storm local=Tempest.active;static Storm localStorm(){return local;}}
    static class Swell {
        record State(boolean flood){}
        static State observe(AbstractBoat b){return new State(b.flood);}
        // INSERT_PERMISSION
    }
    // INSERT_CONTACTS
    static void check(boolean ok,String name){if(!ok)throw new AssertionError(name);}
    static int count;
    static void collision(AbstractBoat boat,Vec3 move,boolean want,String label){
        var base=List.of(new VoxelShape(hullBox));
        var r=BoatContacts.include(boat,move,hullBox,base);
        check(want?(r!=base&&r.size()==2&&r.get(0)==base.getFirst()&&r.get(1).box==creature):r==base,label);
        count++;
    }
    public static void main(String...args){
        var server=new MinecraftServer();var world=server.overworld();
        world.tick=100; world.client=false;
        var physical=new AbstractBoat(world);
        var local=new Level(); var boat=new AbstractBoat(local);
        boat.uuid=physical.uuid;local.e.uuid=world.e.uuid;
        local.e.box=creature.move(new Vec3(.5,0,0));
        var east=new Vec3(.2,0,0);
        BoatContacts.init();
        collision(boat,east,false,"unpublished");
        ServerTickEvents.END_SERVER_TICK.call.accept(server);
        collision(boat,east,true,"exact server box missing from client");
        collision(boat,new Vec3(.07,0,0),false,"no endpoint overlap");
        collision(boat,new Vec3(-.2,0,0),false,"away");
        collision(boat,new Vec3(0,-1,0),false,"vertical");
        collision(boat,new Vec3(.2,2,0),false,"clears above");
        check(!BoatContacts.enters(hullBox,hullBox.move(east),creature.move(new Vec3(-.2,0,0))),"initial overlap");
        check(!BoatContacts.enters(hullBox,hullBox.move(new Vec3(.2,.3,0)),creature.move(new Vec3(0,.7,0))),"vertical support");
        for(long t:new long[]{97,98,100,101}){local.tick=t;collision(boat,east,false,"wrong tick "+t);}
        local.tick=99; boat.local=false;collision(boat,east,false,"replica");boat.local=true;
        boat.vehicle=false;collision(boat,east,false,"empty");boat.vehicle=true;
        boat.flood=false;collision(boat,east,false,"dry");boat.flood=true;
        local.dimension=2;collision(boat,east,false,"other dimension");local.dimension=1;
        local.normal=false;collision(boat,east,false,"paused");local.normal=true;
        local.e.uuid=UUID.randomUUID();collision(boat,east,false,"reused id");local.e.uuid=world.e.uuid;
        local.e.spectator=true;collision(boat,east,false,"spectator");local.e.spectator=false;
        local.e.alive=false;collision(boat,east,false,"dead");local.e.alive=true;
        local.e.box=creature;collision(boat,east,false,"same box");local.e.box=creature.move(new Vec3(.5,0,0));
        WeatherView.local=new Storm(new Basin(52),false);collision(boat,east,false,"wrong storm");WeatherView.local=Tempest.active;
        boat.uuid=UUID.randomUUID();collision(boat,east,false,"other hull");boat.uuid=physical.uuid;
        collision(physical,east,false,"server must not use client correction");
        ServerTickEvents.START_SERVER_TICK.call.accept(server);collision(boat,east,false,"stale clear");
        server.published=true;ServerTickEvents.END_SERVER_TICK.call.accept(server);collision(boat,east,false,"LAN");server.published=false;
        ServerTickEvents.END_SERVER_TICK.call.accept(server);collision(boat,east,true,"recovered");
        ServerLifecycleEvents.SERVER_STOPPED.call.accept(server);collision(boat,east,false,"stopped server");
        System.out.printf("same-tick collision branches=%d, plus pre-overlap and vertical-support exclusions passed%n",count);
        var current=new Hull.Surface(3,0,0,-14,.36,0,true,false,0);
        var m=new Hull.Stability();var replica=new Hull.Stability();
        for(int i=0;i<24;i++){
            world.tick=100+i;local.tick=world.tick-1;
            check(BoatContacts.advance(physical,current,m)!=Hull.Stability.Event.CAPSIZE,"early");
            BoatContacts.advance(boat,current,replica);
            check(m.attitude().equals(replica.attitude()),"same-tick adoption");
        }
        var before=m.attitude();
        for(int mode=0;mode<10;mode++){
            m.adopt(before);Config.active=new Config(true,3,3);
            Tempest.active=new Storm(new Basin(51),false);
            world.deep=true;world.loaded=true;physical.leashed=false;world.player.spectator=false;world.player.creative=false;
            switch(mode){
                case 0 -> Config.active=new Config(false,3,3);
                case 1 -> Config.active=new Config(true,2,3);
                case 2 -> Config.active=new Config(true,3,0);
                case 3 -> Tempest.active=new Storm(new Basin(51),true);
                case 4 -> Tempest.active=null;
                case 5 -> world.deep=false;
                case 6 -> world.loaded=false;
                case 7 -> physical.leashed=true;
                case 8 -> world.player.spectator=true;
                case 9 -> world.player.creative=true;
            }
            requireNoSpill(physical,current,m,mode);
        }
        world.player.creative=false;m.adopt(before);
        check(BoatContacts.advance(physical,current,m)==Hull.Stability.Event.CAPSIZE,"positive control");
        System.out.println("24 synchronized attitudes, 10 disarm cases and enabled capsize control passed");
    }
    static void requireNoSpill(AbstractBoat b,Hull.Surface s,Hull.Stability m,int mode) {
        for(int i=0;i<64;i++)check(BoatContacts.advance(b,s,m)==Hull.Stability.Event.NONE&&m.attitude().warningSide()==0,"disabled spill "+mode);
    }
}
