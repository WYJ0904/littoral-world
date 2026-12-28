package survey.rigidcheck;

import java.util.*;
import net.minecraft.core.BlockPos;
public class PlanBridge {
 public static Map<BlockPos,String> house(){
  var m=new LinkedHashMap<BlockPos,String>();
  for(var c:Plans.build("tnt"))m.put(new BlockPos(c.x(),c.y(),c.z()),switch(c.material()){
   case TIMBER -> "stripped_spruce_log"; case PLANKS -> "oak_planks"; case MASONRY -> "stone_bricks";
   case GLASS -> "glass"; case IRON -> "iron_block";});
  return m;
 }
}
