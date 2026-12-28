package net.minecraft.world.level.block.state;

import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.StairBlock;
public record BlockState(Block getBlock) {
 public StairBlock.Shape getValue(String key){return StairBlock.Shape.STRAIGHT;}
 public boolean isAir(){return getBlock.id().equals("air");}
 public boolean hasBlockEntity(){return java.util.Set.of("chest","barrel","smoker","bell").contains(getBlock.id())
     || getBlock.id().endsWith("_bed");}
 public record Fluid(boolean isEmpty){}
 public Fluid getFluidState(){return new Fluid(!getBlock.id().equals("water")&&!getBlock.id().startsWith("wet_"));}
 public boolean is(Object o){return o instanceof Block ? o.equals(getBlock) : switch(o.toString()){
  case "logs" -> getBlock.id().endsWith("_log");
  case "leaves" -> getBlock.id().endsWith("_leaves");
  case "stairs" -> getBlock.id().endsWith("_stairs");
  default ->false;};}
 public boolean isFaceSturdy(Object l,Object p,Object d){String name=getBlock.id();return !isAir()&&!name.equals("water")
   &&!name.endsWith("_door")&&!name.endsWith("_fence")&&!name.endsWith("_bed")&&!name.endsWith("_slab")
   &&!name.endsWith("_stairs")&&!name.equals("lantern");}
}
