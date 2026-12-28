package net.minecraft.world.level.block.state;
import net.minecraft.world.level.block.Block;
import net.minecraft.tags.*;
import static net.minecraft.world.level.block.Blocks.*;
public record BlockState(Block getBlock) {
    public boolean is(Block b){return getBlock==b;}
    public boolean is(java.util.Set<Block> s){return s.contains(getBlock);}
    public boolean isAir(){return is(AIR);}
    public boolean isCollisionShapeFullBlock(Object level,Object p){return is(BlockTags.PLANKS)||is(BlockTags.LOGS);}
    public boolean hasBlockEntity(){return is(CHEST) || is(BED);}
    public boolean isFaceSturdy(Object a,Object b,Object c){return !isAir() && !is(WATER) && !is(FARMLAND) && !is(BlockTags.CROPS);}
    public boolean isSignalSource(){return is(REDSTONE_WIRE);}
    public Fluid getFluidState(){return new Fluid(getBlock);}
    public record Fluid(Block block){
        public boolean is(Object tag){return tag==FluidTags.WATER && block==WATER;}
        public boolean isEmpty(){return block!=WATER && block!=LAVA;}
    }
}
