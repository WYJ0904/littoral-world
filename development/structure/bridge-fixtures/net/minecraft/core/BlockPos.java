package net.minecraft.core;

public record BlockPos(int x,int y,int z) {
 public BlockPos relative(Direction d){return new BlockPos(x+d.x,y+d.y,z+d.z);}
 public int getX(){return x;} public int getY(){return y;} public int getZ(){return z;}
 public BlockPos immutable(){return this;}
 public BlockPos above(){return relative(Direction.UP);} public BlockPos below(){return relative(Direction.DOWN);}
 public BlockPos north(){return relative(Direction.NORTH);} public BlockPos south(){return relative(Direction.SOUTH);}
 public BlockPos west(){return relative(Direction.WEST);} public BlockPos east(){return relative(Direction.EAST);}
}
