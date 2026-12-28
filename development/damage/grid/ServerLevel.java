package net.minecraft.server.level;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.core.BlockPos;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.Level;
import static net.minecraft.world.level.block.Blocks.*;
import tempest.hydro.Runoff;
import java.util.List;

public class ServerLevel extends Level implements Runoff.Terrain {
    public int changes,harvest;
    public long avg=20_000_000L;
    public boolean published;
    private final Block[][][] grid=new Block[128][128][28];
    public ServerLevel getServer(){return this;}
    public boolean isSingleplayer(){return true;}
    public boolean isPublished(){return published;}
    public int getPlayerCount(){return 1;}
    public List<ServerLevel> players(){return List.of(this);}
    public double distanceToSqr(double x,double y,double z){return x*x+z*z;}
    public Object dimension(){return OVERWORLD;}
    public long getAverageTickTimeNanos(){return avg;}
    public ServerLevel getChunkSource(){return this;}
    public ServerLevel getChunkNow(int cx,int cz){return select(cx,cz)?this:null;}
    public boolean select(int cx,int cz){return cx>=-4 && cx<4 && cz>=-4 && cz<4;}
    public boolean isInWorldBounds(BlockPos p){return p.getY()>50 && p.getY()<78 && select(p.getX()>>4,p.getZ()>>4);}
    public ServerLevel getWorldBorder(){return this;}
    public boolean isWithinBounds(BlockPos p){return isInWorldBounds(p);}
    public boolean isPositionEntityTicking(BlockPos p){return isInWorldBounds(p);}
    public void put(int x,int y,int z,Block b){grid[x+64][z+64][y-50]=b;}
    public Block block(int x,int y,int z){
        if(y<50)return STONE;
        if(y>77)return AIR;
        var b=grid[x+64][z+64][y-50];return b==null?AIR:b;
    }
    public BlockState getBlockState(BlockPos p){return block(p.getX(),p.getY(),p.getZ()).defaultBlockState();}
    public BlockState.Fluid getFluidState(BlockPos p){return getBlockState(p).getFluidState();}
    public boolean setBlock(BlockPos p,BlockState state,int flags,int maxDepth){
        if(getBlockState(p).hasBlockEntity() || getBlockState(p).is(STONE) || getBlockState(p).is(WATER))
            throw new AssertionError("unsafe target "+p);
        put(p.getX(),p.getY(),p.getZ(),state.getBlock());changes++;return true;
    }
    public boolean destroyBlock(BlockPos p,boolean drops,Object unused,int maxDepth){
        if(getBlockState(p).is(BlockTags.PLANKS)||getBlockState(p).is(BlockTags.LOGS))
            throw new AssertionError("timber deleted instead of transferred");
        if(drops!=getBlockState(p).is(BlockTags.CROPS))throw new AssertionError("drop policy");
        if(drops)harvest++;
        return setBlock(p,AIR.defaultBlockState(),3,maxDepth);
    }
    public Runoff.Ground column(int x,int z){
        for(int y=76;y>=50;y--){
            var b=block(x,y,z);
            if(b==AIR || BlockTags.CROPS.contains(b) || b==SHORT_GRASS)continue;
            return new Runoff.Ground(y+(b==WATER?.888889f:b==FARMLAND?.9375f:1),b==WATER);
        }
        return Runoff.Ground.WALL;
    }
}
