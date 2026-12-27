package harbour;

import java.util.EnumMap;
import java.util.Locale;
import java.util.Optional;

import net.fabricmc.api.ModInitializer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.levelgen.structure.Structure;
import net.minecraft.world.level.levelgen.structure.StructureType;
import net.minecraft.world.level.levelgen.structure.pieces.StructurePieceType;
import net.minecraft.world.level.levelgen.structure.placement.RandomSpreadStructurePlacement;

import harbour.Site.Kind;

public final class Settlements implements ModInitializer {
    static final StructurePieceType PIECE = (context, tag) -> new SettlementPiece(tag);
    private static final EnumMap<Kind, StructureType<Settlement>> TYPES = new EnumMap<>(Kind.class);

    private static Identifier id(String path) {
        return Identifier.fromNamespaceAndPath("littoral_world", path);
    }

    @Override
    public void onInitialize() {
        Registry.register(BuiltInRegistries.STRUCTURE_PIECE, id("district"), PIECE);
        for (Kind kind : Kind.values()) {
            var codec = Structure.simpleCodec(settings -> new Settlement(settings, kind));
            StructureType<Settlement> type = () -> codec;
            TYPES.put(kind, type);
            Registry.register(BuiltInRegistries.STRUCTURE_TYPE, id(kind.name().toLowerCase(Locale.ROOT)), type);
        }
    }

    public record Found(Kind kind, BlockPos center, Rotation rotation, long seed, boolean cold) {}

    /** Read-only prediction for a region in a fresh world. Does not load, decorate or edit chunks. */
    public static Optional<Found> survey(ServerLevel level, int regionX, int regionZ) {
        var set = level.registryAccess().lookupOrThrow(Registries.STRUCTURE_SET).getValue(id("settlements"));
        if (set == null || !(set.placement() instanceof RandomSpreadStructurePlacement spread)) {
            return Optional.empty();
        }
        var source = level.getChunkSource();
        var generator = source.getGenerator();
        var state = source.getGeneratorState();
        long seed = state.getLevelSeed();
        ChunkPos chunk = spread.getPotentialStructureChunk(seed, regionX * spread.spacing(), regionZ * spread.spacing());
        if (!spread.isStructureChunk(state, chunk.x(), chunk.z())) return Optional.empty();
        var biomes = generator.getBiomeSource().createUncachedResolver(state.randomState());
        return Survey.choose(generator, state.randomState(), biomes, level, seed, chunk);
    }

    private static final class Settlement extends Structure {
        private final Kind kind;

        Settlement(StructureSettings settings, Kind kind) {
            super(settings);
            this.kind = kind;
        }

        @Override public StructureType<?> type() { return TYPES.get(kind); }

        @Override
        protected Optional<GenerationStub> findGenerationPoint(GenerationContext context) {
            return Survey.choose(context.chunkGenerator(), context.randomState(), context.noiseBiomeResolver(),
                context.heightAccessor(), context.seed(), context.chunkPos())
                .filter(site -> site.kind() == kind)
                .map(site -> new GenerationStub(site.center(), builder -> builder.addPiece(new SettlementPiece(site))));
        }
    }
}
