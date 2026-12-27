package terra;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.levelgen.*;
import java.util.EnumSet;
import static net.minecraft.world.level.levelgen.Heightmap.Types.*;
import static java.lang.Math.*;

/** After section palette writes, before decoration. Never read or modify neighbouring chunks. */
public final class Finish {
    private static boolean natural(BlockState s) {
        return s.is(Blocks.STONE) || s.is(Blocks.DIRT) || s.is(Blocks.GRASS_BLOCK)
            || s.is(Blocks.GRAVEL) || s.is(Blocks.ANDESITE) || s.is(Blocks.CALCITE);
    }
    public static void apply(ChunkAccess c,long seed,boolean wonder,RandomState random,NoiseRouter router) {
        var land=new Landscape(seed,wonder,ClimateGrid.from(random,router));
        int x0=c.getPos().getMinBlockX(),z0=c.getPos().getMinBlockZ();
        var p=new BlockPos.MutableBlockPos();
        // Early structure queries can leave stale maps when the generator bypasses
        // setBlockState. Re-prime both WG maps from the real section contents.
        Heightmap.primeHeightmaps(c,EnumSet.of(WORLD_SURFACE_WG,OCEAN_FLOOR_WG));
        for(int x=x0;x<x0+16;x++) for(int z=z0;z<z0+16;z++) {
            int top=c.getHeight(WORLD_SURFACE_WG,x,z);
            if(top<105) continue;
            var col=land.at(x,z);
            boolean island=col.high()>col.low() && top>=col.low() && top<=col.high()+1;
            var biome=c.getBiome(x,top,z).value();
            boolean cold=biome.coldEnoughToSnow(p.set(x,top,z),63);
            double line=col.snow()+(cold?-14:12)+max(0,biome.getBaseTemperature()-1)*61;
            if(top>line && col.grain()>-.84) {
                int thickness=1+(int)min(4,(top-line)*.09);
                for(int h=0;h<thickness;h++) {
                    p.set(x,top-h,z);
                    if(!natural(c.getBlockState(p))) break;
                    c.setBlockState(p,Blocks.SNOW_BLOCK.defaultBlockState());
                }
            } else if(island && biome.getBaseTemperature()<1.4 && c.getBlockState(p).is(Blocks.STONE)) {
                c.setBlockState(p,Blocks.GRASS_BLOCK.defaultBlockState());
                if(c.getBlockState(p.set(x,top-1,z)).is(Blocks.STONE))
                    c.setBlockState(p,Blocks.DIRT.defaultBlockState());
            }
            if(col.ceiling()-col.floor()>21 && col.grain()>.58) {
                for(int y=(int)col.ceiling()-5;y<=col.ceiling()+6;y++) {
                    if(c.getBlockState(p.set(x,y-1,z)).isAir() && c.getBlockState(p.set(x,y,z)).is(Blocks.STONE)){
                        c.setBlockState(p,Blocks.CALCITE.defaultBlockState());
                        break;
                    }
                }
            }
        }
        if(wonder) {
            var a=land.island(floorDiv(x0,304),floorDiv(z0,304));
            if((abs(x0+8-a.x())<12 || abs(z0+8-a.z())<12) &&
               abs(x0+8-a.x())<a.radius()*1.2+10 && abs(z0+8-a.z())<a.rz()*1.2+10) {
                int width=a.radius()>58?2:1;
                for(int lane=-width;lane<=width;lane++) {
                    var spring=land.spring(a,lane);
                    if(spring!=null) waterfall(c,x0,z0,p,spring);
                }
            }
        }
        seam(c,x0,z0,p,land);
    }
    private static void waterfall(ChunkAccess c,int x0,int z0,BlockPos.MutableBlockPos p,Landscape.Spring s) {
        int x=s.x(),z=s.z(),lip=s.lip();
        if((x&~15)==x0 && (z&~15)==z0 && c.getHeight(WORLD_SURFACE_WG,x,z)==lip
            && (natural(c.getBlockState(p.set(x,lip,z))) || c.getBlockState(p).is(Blocks.SNOW_BLOCK))) {
            c.setBlockState(p,Blocks.WATER.defaultBlockState());
            c.markPosForPostProcessing(p.immutable());
        }
        x+=s.dx();
        z+=s.dz();
        if((x&~15)!=x0 || (z&~15)!=z0) return;
        int bottom=c.getHeight(WORLD_SURFACE_WG,x,z);
        if(bottom<40 || bottom>=lip-12) return;
        // Only the rim is a source. The falling blocks have flowing-water levels.
        for(int y=lip;y>bottom;y--) {
            if(!c.getBlockState(p.set(x,y,z)).isAir()) break;
            c.setBlockState(p,Blocks.WATER.defaultBlockState().setValue(LiquidBlock.LEVEL,y==lip?1:8));
            if(y==lip || y==bottom+1) c.markPosForPostProcessing(p.immutable());
        }
    }

    // One candidate per 48x48 catchment. Its short dipping seam may cross
    // chunk borders but always fits its own catchment. No ore replacement.
    private static void seam(ChunkAccess c,int x0,int z0,BlockPos.MutableBlockPos p,Landscape land) {
        int i=floorDiv(x0,48),j=floorDiv(z0,48);
        int x=i*48+24+(int)(17*land.lattice(i,j,60));
        int z=j*48+24+(int)(17*land.lattice(i,j,61));
        var col=land.at(x,z);
        double depth=land.lattice(i,j,62);
        boolean mountain=min(col.uplift(),col.cut())>119;
        boolean basin=col.cut()<91 && land.climate().at(x,z).wet()>-.3;
        if(!mountain && !basin) return;
        boolean iron=mountain && land.lattice(i,j,63)>.26;
        var ore=basin?Blocks.COPPER_ORE:iron?Blocks.IRON_ORE:Blocks.COAL_ORE;
        int y=basin?42+(int)(depth*12):iron?101+(int)(depth*32):85+(int)(depth*22);
        double angle=PI*land.lattice(i,j,64);
        int length=iron?2:3;
        for(int k=-length;k<=length;k++) {
            int bx=x+(int)round(k*cos(angle)),bz=z+(int)round(k*sin(angle));
            if((bx&~15)!=x0 || (bz&~15)!=z0) continue;
            int by=y+floorDiv(k,3);
            if(c.getHeight(OCEAN_FLOOR_WG,bx,bz)>by+3 && c.getBlockState(p.set(bx,by,bz)).is(Blocks.STONE))
                c.setBlockState(p,ore.defaultBlockState());
        }
    }
}
