package harbour;

import net.minecraft.world.level.block.state.BlockState;

/** Local coordinates. The ground is at zero and positive Z points offshore. */
public interface Site {
    enum Kind { PORT, PLAIN, MOUNTAIN, DESERTED, COTTAGE, RUIN }
    void set(int x, int y, int z, BlockState state);
    void resident(int x, int y, int z);
    void loot(int x, int y, int z);
    void base(int x, int y, int z, BlockState support);
}
