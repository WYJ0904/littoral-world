package tempest;

import java.util.Random;
import littoral.Config;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.BiomeTags;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.levelgen.Heightmap;

/** One local forecast per successful idle interval. Never generate terrain for a forecast. */
final class Climate {
    record Forecast(Storm storm,String observations){}
    // Geometric waiting time in idle minutes, then a random instant within the successful minute.
    static int waitTicks(Random random,int percent){
        int misses=percent==100?0:(int)(Math.log1p(-random.nextDouble())/Math.log1p(-percent*.01));
        return 1200*misses+random.nextInt(200,1201);
    }

    static int choose(double draw,boolean arid,double sandRatio,boolean ocean,int relief,
                      boolean snow,boolean river,boolean canFlood,boolean raining,boolean thundering){
        double dust=arid?9+22*sandRatio:0;
        double tornado=(ocean?4:relief<14?2.2:1)*(thundering?1.8:1);
        double thunder=arid?0:(snow?9:5)*(thundering?2:1);
        double flood=canFlood?(river?13:7)*(raining?1.8:1):0;
        double roll=draw*(dust+tornado+thunder+flood);
        if(roll<dust)return 3;
        if(roll<dust+tornado)return 1;
        if(roll<dust+tornado+thunder)return snow?5:2;
        return 4;
    }
    static boolean ready(ServerLevel level,int x,int z){
        return level.getChunkSource().getChunkNow(x>>4,z>>4)!=null;
    }
    static int surface(ServerLevel level,int x,int z){
        return level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES,x,z);
    }

    static Forecast manual(ServerLevel level,ServerPlayer player,Random rng,Config cfg,Wind wind,
                           int kind,boolean compound,int strength,int seconds,int distance){
        double yaw=Math.toRadians(player.getYRot());
        int x=(int)Math.floor(player.getX()-Math.sin(yaw)*distance);
        int z=(int)Math.floor(player.getZ()+Math.cos(yaw)*distance);
        return create(level,rng,cfg,wind,kind,compound,strength,seconds,x,z,player.getBlockY(),"manual distance="+distance);
    }

    static Forecast sample(ServerLevel level,ServerPlayer player,Random rng,Config cfg,Wind wind){
        int px=player.getBlockX(),pz=player.getBlockZ();
        if(!ready(level,px,pz))return null;
        int ground=Basin.surface(level,px,pz,Math.max(level.getSeaLevel()-12,player.getBlockY()));
        if(ground<=level.getMinY())return null;
        var biome=level.getBiome(px,ground,pz);
        float heat=biome.value().getBaseTemperature();
        var precipitation=biome.value().getPrecipitationAt(new BlockPos(px,ground,pz),level.getSeaLevel());
        boolean arid=precipitation==Biome.Precipitation.NONE && heat>=.8;
        boolean ocean=biome.is(BiomeTags.IS_OCEAN);
        int samples=0,water=0,sand=0,high=ground;
        BlockPos low=new BlockPos(px,ground,pz),channel=null;
        for(int i=-24;i<=24;i+=8)for(int j=-24;j<=24;j+=8){
            int x=px+i,z=pz+j;
            if(!ready(level,x,z))continue;
            int y=Basin.surface(level,x,z,ground);
            if(y<=level.getMinY())continue;
            samples++;
            high=Math.max(high,y);
            var pos=new BlockPos(x,y,z);
            if(level.getFluidState(pos.below()).is(FluidTags.WATER)){
                water++;
                if(Math.abs(ground-y)<=6 && (channel==null || pos.distSqr(player.blockPosition())<channel.distSqr(player.blockPosition())))
                    channel=pos;
            }else if(y<low.getY() && y>=ground-6)low=pos;
            var state=level.getBlockState(pos.below());
            if(state.is(Blocks.SAND)||state.is(Blocks.RED_SAND))sand++;
        }
        if(samples==0 || ground<=level.getMinY())return null;
        boolean river=biome.is(BiomeTags.IS_RIVER);
        boolean valley=ground-low.getY()>=2 && high-ground>=3;
        boolean floodplain=river || (channel!=null && water<samples*.91) || valley || (!ocean && level.isThundering());
        boolean warmRain=precipitation==Biome.Precipitation.RAIN;
        boolean snow=precipitation==Biome.Precipitation.SNOW;
        int kind=choose(rng.nextDouble(),arid,(double)sand/samples,ocean,high-low.getY(),snow,river,
                cfg.fluids()!=0 && WeatherView.hydroAvailable() && warmRain && floodplain,level.isRaining(),level.isThundering());

        int seconds=kind==4?rng.nextInt(73,122):rng.nextInt(49,94);
        double upstream=kind==1?seconds*(.27+.4*rng.nextDouble()):rng.nextInt(8,28);
        double across=rng.nextDouble(-25,25);
        int x=px-(int)Math.round(upstream*wind.x()+across*wind.z());
        int z=pz-(int)Math.round(upstream*wind.z()-across*wind.x());
        if(!ready(level,x,z)){x=px;z=pz;}
        if(kind==4){
            BlockPos source=channel!=null?channel:low;
            x=source.getX();z=source.getZ();
        }
        boolean compound=kind==4 && cfg.strength()>=60 &&
                rng.nextDouble()<(level.isThundering()?.55:level.isRaining()?.30:.16);
        String observations="biome="+biome.unwrapKey().map(k->k.identifier().toString()).orElse("unregistered")
                +" heat="+heat+" precipitation="+precipitation+" rain="+level.isRaining()+" thunder="+level.isThundering()
                +" water="+water+"/"+samples+" sand="+sand+" river="+river+" ocean="+ocean+" valley="+valley
                +" relief="+(high-low.getY());
        return create(level,rng,cfg,wind,kind,compound,cfg.strength(),seconds,x,z,ground,observations);
    }

    private static Forecast create(ServerLevel level,Random rng,Config cfg,Wind wind,int kind,boolean compound,
                                    int strength,int seconds,int x,int z,int referenceY,String observations){
        if(!level.getWorldBorder().isWithinBounds(x+.5,z+.5) || !ready(level,x,z))return null;
        int y=Basin.surface(level,x,z,Math.max(level.getSeaLevel()-12,referenceY));
        var pos=new BlockPos(x,y,z);
        if(y<=level.getMinY() || !level.isInWorldBounds(pos))return null;
        if(kind==4 && (cfg.fluids()==0 || level.getFluidState(pos.below()).is(FluidTags.LAVA)))return null;
        float heat=level.getBiome(pos).value().getBaseTemperature();
        Basin basin=null;
        int rise=1;
        if(kind==4){
            var site=inlet(level,x,y,z);
            // An imposed weather target stays at the requested bearing. Water enters at the
            // local river or shore, never on top of a roof in the middle of a settlement.
            basin=new Basin(site.pos().getX(),site.pos().getY(),site.pos().getZ(),site.type(),cfg.fluids());
            int head=switch(cfg.hazard()){case 0,1->4;case 3->12;default->8;};
            rise=Math.clamp((int)Math.round((head+(compound?1:0))*(.48+.008*cfg.severity())),1,16);
            observations+=" source="+site.type()+" inlet="+site.pos().toShortString()+" head="+rise;
        }
        var storm=new Storm(kind,0,seconds*20,strength,x+.5,y,z+.5,
            kind==1?38:96,rise,cfg.weather(),heat,wind,
            basin,compound,-1);
        return new Forecast(storm,observations+" origin="+x+","+y+","+z+" durationTicks="+storm.duration());
    }

    private record Inlet(BlockPos pos,Basin.Source type){}
    private static boolean connected(ServerLevel level,BlockPos base){
        int count=0;
        for(var face:net.minecraft.core.Direction.Plane.HORIZONTAL){
            BlockPos b=base.relative(face);
            if(!ready(level,b.getX(),b.getZ()) || !level.getBlockState(b).is(Blocks.WATER))continue;
            count++;
            var c=b.relative(face);
            if(ready(level,c.getX(),c.getZ()) && level.getBlockState(c).is(Blocks.WATER))count++;
        }
        return count>=4;
    }
    private static Inlet inlet(ServerLevel level,int x,int y,int z){
        BlockPos best=null;
        int sea=0,river=0,water=0,total=0,nearest=Integer.MAX_VALUE;
        int datum=level.getSeaLevel();
        // A single 13 x 13 survey of already present columns. A bucket or well is not a river.
        for(int dx=-30;dx<=30;dx+=5)for(int dz=-30;dz<=30;dz+=5){
            int ax=x+dx,az=z+dz;
            if(!ready(level,ax,az) || !level.getWorldBorder().isWithinBounds(ax+.5,az+.5))continue;
            int h=Basin.surface(level,ax,az,y);
            if(h<=level.getMinY())continue;
            total++;
            BlockPos p=new BlockPos(ax,h,az);
            if(!level.getBlockState(p.below()).is(Blocks.WATER) || !level.getFluidState(p.below()).isSource())continue;
            if(Math.abs(h-y)>20)continue;
            // Reject a well surrounded by dry land even if a real coast is also in the survey.
            // Never connect two pools just because they share a water level.
            if(!connected(level,p.below()))continue;
            var biome=level.getBiome(p);
            if(biome.is(BiomeTags.IS_RIVER))river++;
            if(Math.abs(h-datum)<=1 && biome.is(BiomeTags.IS_OCEAN))sea++;
            water++;
            int d=dx*dx+dz*dz+Math.abs(h-y);
            if(d<nearest){nearest=d;best=p;}
        }
        if(best==null || water<3 || nearest>32*32)return new Inlet(new BlockPos(x,y,z),Basin.Source.RAIN);
        boolean coast=Math.abs(best.getY()-datum)<=1 && (sea>=3 && sea>=river || river==0 && water>=total*.30);
        return new Inlet(best,coast?Basin.Source.COAST:Basin.Source.RIVER);
    }
}
