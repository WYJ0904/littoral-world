package terra;

import net.minecraft.world.level.levelgen.NoiseRouter;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.levelgen.densityfunction.DensitySampler;
import static net.minecraft.world.level.levelgen.densityfunction.SamplerContext.EMPTY_UNCACHED;

/** Sample the world's horizontal biome router on a world-aligned grid. The
 * interpolation is identical for single-block structure probes and chunk jobs. */
final class ClimateGrid {
    record Cell(int x,int z,double coast,double erosion,double heat,double wet) {}
    private final DensitySampler continents,erosion,temperature,vegetation;
    private final Cell[] cells=new Cell[64];

    ClimateGrid(DensitySampler c,DensitySampler e,DensitySampler t,DensitySampler v) {
        continents=c;
        erosion=e;
        temperature=t;
        vegetation=v;
    }
    static ClimateGrid from(RandomState random, NoiseRouter router) {
        return new ClimateGrid(random.getSampler(router.continents()),random.getSampler(router.erosion()),
            random.getSampler(router.temperature()),random.getSampler(router.vegetation()));
    }
    private Cell corner(int x,int z) {

        int slot=((x>>4)&7)+8*((z>>4)&7);
        Cell hit=cells[slot];
        if(hit!=null && hit.x==x && hit.z==z) return hit;
        return cells[slot]=new Cell(x,z,continents.sampleValue(EMPTY_UNCACHED,x,64,z),
            erosion.sampleValue(EMPTY_UNCACHED,x,64,z),temperature.sampleValue(EMPTY_UNCACHED,x,64,z),
            vegetation.sampleValue(EMPTY_UNCACHED,x,64,z));
    }
    Cell at(int x,int z) {
        int i=x&~15,j=z&~15;
        var a=corner(i,j);
        if(i==x && j==z) return a;
        var b=corner(i+16,j);
        var c=corner(i,j+16);
        var d=corner(i+16,j+16);
        double s=(x-i)/16.,t=(z-j)/16.;
        double aa=(1-s)*(1-t),bb=s*(1-t),cc=(1-s)*t,dd=s*t;
        return new Cell(x,z,aa*a.coast+bb*b.coast+cc*c.coast+dd*d.coast,
            aa*a.erosion+bb*b.erosion+cc*c.erosion+dd*d.erosion,
            aa*a.heat+bb*b.heat+cc*c.heat+dd*d.heat,
            aa*a.wet+bb*b.wet+cc*c.wet+dd*d.wet);
    }
}

