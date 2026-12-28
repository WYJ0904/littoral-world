import dynamics.Dynamics;
import dynamics.HydraulicLoad;
import littoral.Config;
import net.minecraft.server.level.ServerLevel;
import static net.minecraft.world.level.block.Blocks.*;
import net.minecraft.world.level.block.Block;
import tempest.Storm;
import tempest.Basin;
import tempest.hydro.Runoff;
import tempest.disaster.FloodDamage;

/** Approximate unsaved fixture with the port's material palette. No game bootstrap or world files. */
public class GridTest {
    static void require(boolean yes,String why){if(!yes)throw new AssertionError(why);}
    static ServerLevel terrain() {
        ServerLevel l=new ServerLevel();
        for(int x=-64;x<64;x++)for(int z=-64;z<64;z++){
            l.put(x,59,z,STONE);
            for(int y=60;y<63;y++)l.put(x,y,z,z>=8?WATER:DIRT);
            if(z<8)l.put(x,63,z,z>=-24 && Math.abs(x)<31?SANDSTONE:z>=4?SAND:GRASS_BLOCK);
            if(z>=4 && z<8 && Math.abs(x)>=31) {
                l.put(x,62,z,SAND);
                l.put(x,61,z,GRAVEL);
            }
            if(z>=3 && z<8 && Math.abs(x)<=24)
                l.put(x,63,z,Math.floorMod(x*7+z,10)<7?ANDESITE:x%3==0?POLISHED_ANDESITE:STONE_BRICKS);
            if(z>=8 && (z<=10&&Math.abs(x)<=20 || z<=23&&Math.abs(x)<=2 || z<=19&&Math.abs(Math.abs(x)-13)<=2)){
                l.put(x,63,z,x%2==0?STRIPPED_SPRUCE_LOG:SPRUCE_PLANKS);
                if(x%4==0 && z%3==1)for(int y=60;y<=62;y++)l.put(x,y,z,SPRUCE_LOG);
            }
            int u=Math.abs(Math.abs(x)-12);
            if(u<=4 && z>=-6 && z<=2){
                l.put(x,69,z,SPRUCE_PLANKS);
                if(u<=3 && z>=-5 && z<=1){
                    boolean wall=u==3 || z==-5 || z==1;
                    l.put(x,63,z,wall?STONE_BRICKS:SPRUCE_PLANKS);
                    if(wall)for(int y=64;y<69;y++)
                        l.put(x,y,z,u==3 && (z==1||z==-5||z==-2)?STRIPPED_SPRUCE_LOG:y==64?STONE_BRICKS:SPRUCE_PLANKS);
                }
            }
            if(Math.abs(x+25)<=4 && Math.abs(z+2)<=4){
                boolean edge=Math.abs(x+25)==4 || Math.abs(z+2)==4;
                l.put(x,63,z,edge?STRIPPED_SPRUCE_LOG:FARMLAND);
                if(!edge)l.put(x,64,z,x<-25?WHEAT:CARROTS);
            }
        }
        l.put(12,64,0,CHEST);
        l.put(0,64,9,CHEST);
        return l;
    }

    static void run(int mode,int severity,int physics,int duration,String scenario,int originX,int originZ) {
        ServerLevel l=terrain();
        Config.cfg=new Config(mode,severity,physics);
        require(l.column(originX,originZ).water(),"inlet must be on water"); var basin=new Basin(originX,63,originZ,Basin.Source.COAST);
        var storm=new Storm(basin,duration,false);
        Dynamics.checks=Dynamics.queued=0;
        HydraulicLoad.held.clear();
        HydraulicLoad.admitted=HydraulicLoad.rejected=HydraulicLoad.retried=0;
        HydraulicLoad.corrected=HydraulicLoad.clipped=0;
        FloodDamage.reset();
        double nearSpeed=0,nearDepth=0,fieldSpeed=0,fieldDepth=0,maxSpeed=0,maxDepth=0;
        for(int age=1;age<duration;age++){
            double phase=Math.clamp((age-75.)/95.,0,1);
            basin.step(l,new Runoff.Weather(age,75,duration,8,phase,0,-1,true,false));
            var f=basin.frame();
            HydraulicLoad.frame=f;
            int x=12,z=3;
            nearSpeed=Math.max(nearSpeed,-f.flowZ(x,z));
            nearDepth=Math.max(nearDepth,f.depth(x,z));
            fieldSpeed=Math.max(fieldSpeed,Math.hypot(f.flowX(-25,-2),f.flowZ(-25,-2)));
            fieldDepth=Math.max(fieldDepth,f.depth(-25,-2));
            maxDepth=Math.max(maxDepth,f.maxDepth());
            int before=l.changes;
            int calls=HydraulicLoad.admitted+HydraulicLoad.rejected;
            HydraulicLoad.block=scenario.equals("deferred") && age<duration/2;
            if(scenario.equals("disarm") && age==duration/3)Config.cfg=new Config(0,severity,physics);
            if(scenario.equals("busy"))l.avg=100_000_000L;
            FloodDamage.tick(l,storm,age);
            FloodDamage.tick(l,storm,age);
            require(l.changes-before<=6,"peak writes");
            require(HydraulicLoad.admitted+HydraulicLoad.rejected-calls<=3,"transfer cap");
            if(HydraulicLoad.block){
                for(var pos:HydraulicLoad.held)require(!l.getBlockState(pos).isAir(),"blocked transfer missing");
                require(HydraulicLoad.admitted==0,"accepted over budget");
            }
            if(Config.cfg.disaster()==0 || scenario.equals("busy"))require(l.changes==before,"disarm");
            require(basin.changed==l.changes,"stale topography");
            require(l.block(0,64,9)==CHEST && l.block(0,63,9)==STRIPPED_SPRUCE_LOG,"protected deck");
            require(l.block(12,64,0)==CHEST && l.block(12,63,0)==SPRUCE_PLANKS,"protected floor");
            require(Math.abs(f.residual())<1e-5,"volume residual: "+f.residual());
        }
        require(maxDepth>.1,"no wet result"); int bases=0,posts=0,walls=0;
        for(int x=-15;x<=15;x++)for(int z=-5;z<=1;z++){
            int u=Math.abs(Math.abs(x)-12);
            if(u>3 || u<3 && z!=-5 && z!=1)continue;
            if(l.block(x,63,z)==AIR)bases++;
            if(l.block(x,64,z)==AIR){
                if(u==3 && (z==1||z==-5||z==-2))posts++;
                else walls++;
            }
        }
        System.out.printf("house base=%d posts=%d walls=%d%n",bases,posts,walls);
        int cuts=0,unsupported=0;
        for(int x=-64;x<64;x++)for(int z=4;z<8;z++)if(Math.abs(x)>=31){
            for(int y=61;y<=63;y++){
                var b=l.block(x,y,z);
                if(b==AIR)cuts++;
                if((b==SAND || b==GRAVEL) && l.block(x,y-1,z)==AIR)unsupported++;
            }
        }
        System.out.println("stacked sand/gravel cuts="+cuts+" unsupported="+unsupported);
        require(unsupported==0,"floating sand");
        System.out.printf("upstream corrections=%d elevation corrections=%d%n",HydraulicLoad.corrected,HydraulicLoad.clipped);
        require(FloodDamage.diagnostics().contains(" floodDrift="+HydraulicLoad.admitted+" "),"drift total");
        if(scenario.equals("deferred")){
            require(HydraulicLoad.rejected>0 && HydraulicLoad.retried>0,"no deferred retries");
            System.out.printf("blocked=%d resumed=%d%n",HydraulicLoad.rejected,HydraulicLoad.retried);
        }
        if(mode==3 && duration>=1100 && scenario.equals("port")){
            require(cuts>0,"test coast dry");
            require(bases+posts+walls>4,"insufficient foundation loss");
            require(l.harvest>0 && Dynamics.checks>0,"no crop or support loss");
        }
        if(mode<2 || physics==0){
            require(Dynamics.checks==0,"structural gate");
            require(bases+posts+walls==0,"house integrity");
        }
        System.out.println(scenario+" mode="+mode+" severity="+severity+" physics="+physics+" supportBlocks="+Dynamics.checks+" "+FloodDamage.diagnostics());
        System.out.printf(java.util.Locale.ROOT,"maxDepth=%.3f house(v=%.3f,h=%.3f) field(v=%.3f,h=%.3f)%n",maxDepth,nearSpeed,nearDepth,fieldSpeed,fieldDepth);
        FloodDamage.tick(l,new Storm(basin,duration,true),duration-1);
        require(FloodDamage.diagnostics().equals("floodDamage=0"),"drain reset");
    }

    public static void main(String[] args){
        if(args.length>0){run(3,100,2,Integer.parseInt(args[0]),args.length>3?args[3]:"port",Integer.parseInt(args[1]),Integer.parseInt(args[2]));return;}
        run(0,100,2,260,"off",-6,15);
        run(3,100,2,240,"busy",-6,15);
        run(1,100,2,600,"light",-6,15);
        run(3,100,0,540,"physics-off",-6,15);
        run(3,100,2,660,"disarm",-6,15);
        run(3,100,2,660,"deferred",-6,15);
        run(2,65,2,1300,"port",-6,15);
        run(3,100,2,1300,"port",-6,15);
    }
}
