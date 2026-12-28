package net.minecraft.world.level.block;

public class Block {
 private final String id;
 public Block(String id){this.id=id;}
 public String id(){return id;}
 public boolean equals(Object o){return o instanceof Block b && b.id.equals(id);}
 public int hashCode(){return id.hashCode();}
}
