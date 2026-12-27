package survey;

import harbour.Settlements.Found;
import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.*;
import net.minecraft.tags.BiomeTags;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.levelgen.Heightmap;

/** Select test sites from the actual seed, then verify the decorated columns. No generated block changes. */
final class PortSite {
    static Found current;
    static void visit(ServerPlayer player, int rank){
        var level=player.level();
        var source=level.getChunkSource();
        var biome=source.getGenerator().getBiomeSource().createUncachedResolver(source.getGeneratorState().randomState());
        var scores=new ArrayList<Map.Entry<Found,Integer>>();
        for(var r:Lab.found.getOrDefault("PORT",List.of())){
            var out=r.rotation().rotate(Direction.SOUTH);
            int score=0;
            for(int dist=8;dist<=40;dist+=8)for(int i=-24;i<=24;i+=8){
                var p=r.center().relative(out,dist).relative(out.getClockWise(),i);
                var b=biome.getNoiseBiome(p.getX()>>2,p.getY()>>2,p.getZ()>>2);
                score+=b.is(BiomeTags.IS_OCEAN)?2:b.is(BiomeTags.IS_RIVER)?-1:0;
            }
            scores.add(Map.entry(r,score));
        }
        scores.sort(Map.Entry.<Found,Integer>comparingByValue().reversed());
        var r=scores.get(rank-1);
        current=r.getKey();
        Lab.log("ACTUAL_COAST candidate="+current+" predictedOceanScore="+r.getValue()+" of="+scores.size());
        var b=current.center();
        level.getChunkAt(b);
        int y=tempest.Basin.surface(level,b.getX(),b.getZ(),b.getY());
        Lab.travel(player,b.getX()+.5,y+.04,b.getZ()+.5,current.rotation().rotate(Direction.SOUTH).toYRot(),8);
    }
    static boolean ready(ServerLevel l,BlockPos p){
        return l.getChunkSource().getChunkNow(p.getX()>>4,p.getZ()>>4)!=null && l.isPositionEntityTicking(p);
    }
    static BlockPos surface(ServerLevel l,BlockPos p){
        return new BlockPos(p.getX(),tempest.Basin.surface(l,p.getX(),p.getZ(),l.getSeaLevel()),p.getZ());
    }
    static void high(ServerPlayer p){
        var l=p.level();
        var base=current.center();
        var seaward=current.rotation().rotate(Direction.SOUTH);
        BlockPos found=null;
        double best=Double.NEGATIVE_INFINITY;
        for(int a=-22;a<=16;a++)for(int b=-24;b<=24;b++){
            var pos=base.relative(seaward,a).relative(seaward.getClockWise(),b);
            if(!ready(l,pos))continue;
            var top=surface(l,pos);
            if(top.getY()<base.getY()+6 || top.getY()>base.getY()+27 || !l.getBlockState(top.below()).isFaceSturdy(l,top.below(),Direction.UP)
               || !l.getBlockState(top).isAir() || !l.getBlockState(top.above()).isAir())continue;
            int width=0;
            for(var face:Direction.Plane.HORIZONTAL){
                var n=top.relative(face);
                if(ready(l,n) && Math.abs(n.getY()-surface(l,n).getY())<=1)width++;
            }
            double score=top.getY()+width*1.8-Math.max(0,Math.hypot(a,b)-20)*.22-(l.getBlockState(top.below()).is(Blocks.DEEPSLATE_TILES)?0:3);
            if(score>best){found=top;best=score;}
        }
        if(found==null)throw new IllegalStateException("no safe roof");
        double dx=base.getX()-found.getX(),dz=base.getZ()-found.getZ();
        double yaw=Math.toDegrees(Math.atan2(-dx,dz)),pitch=Math.toDegrees(Math.atan2(found.getY()-base.getY()-1,Math.hypot(dx,dz)));
        Lab.log("QA HIGH actual="+found+" block="+l.getBlockState(found.below()));
        Lab.travel(p,found.getX()+.5,found.getY()+.02,found.getZ()+.5,(float)yaw,(float)pitch);
    }
    static void bank(ServerPlayer p){
        var l=p.level();
        var base=current.center();
        var out=current.rotation().rotate(Direction.SOUTH);
        BlockPos best=null;int bestScore=-500;
        for(int d=9;d<=21;d+=2)for(int b=-16;b<=16;b+=2){
            var pos=base.relative(out,d).relative(out.getClockWise(),b);
            if(!ready(l,pos) || !l.canSeeSky(pos) || !l.getBlockState(pos).isAir())continue;
            int count=0;
            for(int dx=-2;dx<=2;dx++)for(int dz=-2;dz<=2;dz++){
                var q=pos.offset(dx,-1,dz);
                if(ready(l,q) && l.getBlockState(q).is(Blocks.WATER) && l.getFluidState(q).isSource())count++;
            }
            if(count<25)continue;
            int score=(l.getBiome(pos).is(BiomeTags.IS_OCEAN)?8:0)-Math.abs(b)-Math.abs(d-15);
            if(score>bestScore){bestScore=score;best=pos;}
        }
        if(best==null)throw new IllegalStateException("no open water near port");
        Lab.log("QA WATER actual="+best+" inland="+out.getOpposite()+" biome="+l.getBiome(best).unwrapKey());
        Lab.travel(p,best.getX()+.5,best.getY()+.01,best.getZ()+.5,out.getOpposite().toYRot(),8);
    }
    private static boolean clearColumn(ServerLevel l,BlockPos pos){
        if(!ready(l,pos))return false;
        var q=surface(l,pos);
        var floor=l.getBlockState(q.below());
        if(q.getY()<l.getSeaLevel() || q.getY()>l.getSeaLevel()+2 ||
           !floor.isFaceSturdy(l,q.below(),Direction.UP) || !floor.getFluidState().isEmpty() || floor.hasBlockEntity())return false;
        for(int y=0;y<8;y++)if(!l.getBlockState(q.above(y)).is(Blocks.AIR))return false;
        return true;
    }
    private static void gate(ServerPlayer p){
        var l=p.level();
        Direction away=current.rotation().rotate(Direction.SOUTH);
        var anchor=current.center();
        // Look for a dry strip on the shore itself. No levelling, world edits or seed assumptions.
        BlockPos best=null;
        int weight=Integer.MAX_VALUE;
        for(int offset=0;offset<=50;offset++)for(int side:new int[]{1,-1}){
            for(int shift=-11;shift<=16;shift++){
                var at=anchor.relative(away.getClockWise(),side*offset).relative(away,shift);
                if(!clearColumn(l,at))continue;
                int half=0;
                for(int i=1;i<=7;i++){
                    if(!clearColumn(l,at.relative(away.getClockWise(),i)) ||
                       !clearColumn(l,at.relative(away.getClockWise(),-i)))break;
                    half=i;
                }
                if(half<3)continue;
                boolean dry=true;
                for(int i=-3;i<=3;i++){
                    var a=at.relative(away,i);
                    if(!ready(l,a) || Math.abs(surface(l,a).getY()-l.getSeaLevel()-1)>1
                        || !l.getFluidState(surface(l,a).below()).isEmpty())dry=false;
                }
                if(!dry)continue;
                for(int d=7;d<=18;d++){
                    var entry=at.relative(away,d);
                    if(!ready(l,entry)|| !l.getBlockState(entry.below()).is(Blocks.WATER)
                           || !l.getBlockState(entry).isAir() || !l.canSeeSky(entry))continue;
                    boolean clear=true;
                    for(int i=-2;i<=2;i++)for(int j=-2;j<=2;j++){
                        var q=entry.offset(i,-1,j);
                        if(!ready(l,q)||!l.getBlockState(q).is(Blocks.WATER)||!l.getFluidState(q).isSource())clear=false;
                    }
                    if(!clear)continue;
                    int t=8*d+9*(7-half)+Math.abs(offset-32);
                    if(t<weight){best=entry;weight=t;}
                    break;
                }
            }
        }
        if(best==null)throw new IllegalStateException("coast lacks open low bank");
        Lab.log("QA BANK direction="+away.getOpposite()+" source="+best);
        Lab.travel(p,best.getX()+.5,best.getY()+.1,best.getZ()+.5,away.getOpposite().toYRot(),4);
    }
    static void run(ServerPlayer p,String[] a){
        switch(a[1]){
            case "upland" -> {
                var pick=Lab.found.entrySet().stream().filter(e->!e.getKey().equals("PORT"))
                        .flatMap(e->e.getValue().stream()).max(Comparator.comparingInt(q->q.center().getY())).orElseThrow();
                current=pick;
                run(p,new String[]{"site","return"});
                Lab.log("QA UPLAND "+pick);
            }
            case "gate" -> gate(p);
            case "build" -> HydroChecks.run(p,new String[]{"hydro","dam",current.rotation().rotate(Direction.NORTH).getName(),"low"});
            case "coast" -> visit(p,a.length>2?Integer.parseInt(a[2]):1);
            case "high" -> high(p);
            case "bank" -> bank(p);
            case "return" -> {
                var base=current.center();
                var l=p.level();
                l.getChunkAt(base);
                var top=surface(l,base);
                Lab.travel(p,top.getX()+.5,top.getY()+.05,top.getZ()+.5,0,10);
            }
            default -> throw new IllegalArgumentException(a[1]);
        }
    }
}
