package net.minecraft.core;
public record BlockPos(int getX,int getY,int getZ){
    public BlockPos relative(Direction d,int n){return new BlockPos(getX+d.x*n,getY+d.y*n,getZ+d.z*n);}
    public BlockPos relative(Direction d){return relative(d,1);}
    public BlockPos immutable(){return this;}
    public BlockPos below(){return relative(Direction.DOWN);}
    public BlockPos above(){return relative(Direction.UP);}
    public BlockPos above(int n){return relative(Direction.UP,n);}
    public long asLong(){return asLong(getX,getY,getZ);}
    public static long asLong(int x,int y,int z){return ((long)x << 38) | (((long)z & 0x3ffffffL) << 12) | (y & 4095);}
    public double distSqr(BlockPos b){return Math.pow(getX-b.getX,2)+Math.pow(getY-b.getY,2)+Math.pow(getZ-b.getZ,2);}
}
