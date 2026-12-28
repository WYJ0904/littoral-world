package net.minecraft.server.level;

import java.util.*;
import net.minecraft.core.*;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
public final class ServerLevel {
 public final Map<BlockPos, BlockState> m=new LinkedHashMap<>();
 public final Set<BlockPos> missing=new HashSet<>();
 public Vec3 player=Vec3.ZERO;
 public long duration=10_000_000;
 public int outside;
 public int reads;
 public final BlockState air=new BlockState(new Block("air"));
 public BlockState getBlockState(BlockPos p){reads++;if(missing.contains(p))throw new AssertionError("unloaded read");return m.getOrDefault(p,air);}
 public boolean isInsideBuildHeight(BlockPos p){return p.y()>=-64&&p.y()<320;}
 public int getHeight(Object t,int x,int z){return m.keySet().stream().filter(p->p.x()==x&&p.z()==z).mapToInt(BlockPos::y).max().orElse(-64)+1;}
 public List<Vec3> players(){return List.of(player);}
 public ServerLevel getServer(){return this;} public long getAverageTickTimeNanos(){return duration;}
 public ServerLevel getChunkSource(){return this;} public Object getChunkNow(int x,int z){return this;}
}
