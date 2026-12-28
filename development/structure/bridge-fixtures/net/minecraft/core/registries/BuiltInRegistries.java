package net.minecraft.core.registries;

import net.minecraft.world.level.block.Block;
public final class BuiltInRegistries {
 public static final BuiltInRegistries BLOCK=new BuiltInRegistries();
 public record Id(String getNamespace,String getPath){public Id withPath(String name){return new Id(getNamespace,name);}}
 public boolean containsKey(Id id){return java.util.Set.of("oak_planks","acacia_planks","spruce_planks").contains(id.getPath());}
 public Id getKey(Block block){return new Id("minecraft",block.id());}
}
