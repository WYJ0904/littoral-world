package net.minecraft.world.level.block;
import net.minecraft.world.level.block.state.BlockState;
public class Block {
    public static final int UPDATE_ALL=3;
    private final BlockState state=new BlockState(this);
    public BlockState defaultBlockState(){return state;}
    public static BlockState pushEntitiesUp(BlockState old,BlockState next,Object l,Object p){return next;}
}
