package terra;

import java.util.Optional;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.util.Interval;
import net.minecraft.world.level.levelgen.densityfunction.*;

/** Keep point queries (including structure height checks) and chunk sampling identical. */
public record Relief(DensityFunction base, boolean wonder,
        Optional<DensityFunction> continents, Optional<DensityFunction> erosion,
        Optional<DensityFunction> temperature, Optional<DensityFunction> vegetation) implements DensityFunction {
    static final MapCodec<Relief> CODEC = RecordCodecBuilder.mapCodec(i -> i.group(
        DensityFunction.CODEC.fieldOf("base").forGetter(Relief::base),
        Codec.BOOL.fieldOf("wonder").forGetter(Relief::wonder),
        DensityFunction.CODEC.optionalFieldOf("continents").forGetter(Relief::continents),
        DensityFunction.CODEC.optionalFieldOf("erosion").forGetter(Relief::erosion),
        DensityFunction.CODEC.optionalFieldOf("temperature").forGetter(Relief::temperature),
        DensityFunction.CODEC.optionalFieldOf("vegetation").forGetter(Relief::vegetation)).apply(i, Relief::new));
    public MapCodec<Relief> codec() { return CODEC; }
    public int domainAxes() { return ALL_AXES; }
    public Interval range() { return Interval.encapsulating(base.range(), Interval.ofSymmetric(1)); }
    public DensityFunction rewriteChildren(DfRewriteRule r) {
        var b = r.rewrite(base);
        var c=continents.map(r::rewrite);
        var e=erosion.map(r::rewrite);
        var t=temperature.map(r::rewrite);
        var v=vegetation.map(r::rewrite);
        if(b==base && c.orElse(null)==continents.orElse(null) && e.orElse(null)==erosion.orElse(null)
            && t.orElse(null)==temperature.orElse(null) && v.orElse(null)==vegetation.orElse(null)) return this;
        return new Relief(b,wonder,c,e,t,v);
    }
    public DensitySampler compileSampler(CompileContext ctx) {
        var original = base.compileSampler(ctx);
        long seed=ctx.createRandom(Terra.FIELD).nextLong();
        var coast=continents.map(f->f.compileSampler(ctx));
        var rain=erosion.map(f->f.compileSampler(ctx));
        var heat=temperature.map(f->f.compileSampler(ctx));
        var wet=vegetation.map(f->f.compileSampler(ctx));
        // Keep mutable grid caches private to one worker.
        var local=ThreadLocal.withInitial(()->new Landscape(seed,wonder,coast.isEmpty()?null:
            new ClimateGrid(coast.get(),rain.orElseThrow(),heat.orElseThrow(),wet.orElseThrow())));
        return new DensitySampler() {
            public float sampleValue(SamplerContext c,int x,int y,int z) {
                float value=original.sampleValue(c,x,y,z);
                return y<27?value:local.get().at(x,z).apply(y,value);
            }
            public void sampleVolume(SamplerContext c, DensityBuffer buf, DensityVolume v) {
                original.sampleVolume(c,buf,v);
                var land=local.get();
                int i=0;
                for(int x=0;x<v.sizeX();x++) for(int z=0;z<v.sizeZ();z++) {
                    var col=land.at(v.blockX(x),v.blockZ(z));
                    for(int y=0;y<v.sizeY();y++,i++) buf.set(i,col.apply(v.blockY(y),buf.get(i)));
                }
            }
        };
    }
}


