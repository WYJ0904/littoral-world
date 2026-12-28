package net.minecraft.tags;
import java.util.Set;
import static net.minecraft.world.level.block.Blocks.*;
import net.minecraft.world.level.block.Block;
public class BlockTags {
    public static final Set<Block> PLANKS=Set.of(SPRUCE_PLANKS,OAK_PLANKS), LOGS=Set.of(SPRUCE_LOG,STRIPPED_OAK_LOG,STRIPPED_SPRUCE_LOG),
       CROPS=Set.of(POTATOES,WHEAT,CARROTS), RAILS=Set.of(RAIL), DOORS=Set.of(DOOR), BEDS=Set.of(BED);
}
