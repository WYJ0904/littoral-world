package net.minecraft.world.level.block;

public class StairBlock extends Block{
 public static final String SHAPE="shape";
 public enum Shape{STRAIGHT,INNER_LEFT,INNER_RIGHT,OUTER_LEFT,OUTER_RIGHT}
 public StairBlock(String id){super(id);}
}
