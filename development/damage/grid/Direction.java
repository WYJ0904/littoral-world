package net.minecraft.core;
public enum Direction {
    NORTH(0,0,-1), EAST(1,0,0), SOUTH(0,0,1), WEST(-1,0,0), UP(0,1,0), DOWN(0,-1,0);
    public final int x,y,z;
    Direction(int x,int y,int z){this.x=x;this.y=y;this.z=z;}
    public int getStepX(){return x;}
    public int getStepZ(){return z;}
    public Direction getOpposite(){return switch(this){case UP->DOWN; case DOWN->UP; default->values()[ordinal()^2];};}
}
