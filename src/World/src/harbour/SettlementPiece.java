package harbour;

import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.tags.BlockTags;
import net.minecraft.util.RandomSource;
import net.minecraft.world.Difficulty;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.StructureManager;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.entity.RandomizableContainerBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.levelgen.structure.StructurePiece;
import net.minecraft.world.level.levelgen.structure.pieces.StructurePieceSerializationContext;
import net.minecraft.world.level.storage.loot.BuiltInLootTables;

import harbour.Settlements.Found;
import harbour.Site.Kind;

final class SettlementPiece extends StructurePiece {
    private final Found site;
    private Blueprint plan;

    SettlementPiece(Found site) {
        super(Settlements.PIECE, 0, bounds(site));
        this.site = site;
    }

    private static BoundingBox bounds(Found site) {
        int r = switch (site.kind()) {
            case COTTAGE, RUIN -> 20;
            default -> Blueprint.RADIUS;
        };
        return BoundingBox.fromCorners(site.center().offset(-r,-32,-r), site.center().offset(r,40,r));
    }

    SettlementPiece(CompoundTag tag) {
        super(Settlements.PIECE, tag);
        var center = new BlockPos(tag.getIntOr("CX", 0), tag.getIntOr("CY", 0), tag.getIntOr("CZ", 0));
        site = new Found(Kind.valueOf(tag.getStringOr("VillageKind", "RUIN")), center,
            Rotation.valueOf(tag.getStringOr("Turn", "NONE")), tag.getLongOr("PlanSeed", 0), tag.getBooleanOr("Cold", false));
    }

    @Override protected void addAdditionalSaveData(StructurePieceSerializationContext context, CompoundTag tag) {
        tag.putInt("CX", site.center().getX());
        tag.putInt("CY", site.center().getY());
        tag.putInt("CZ", site.center().getZ());
        tag.putString("VillageKind", site.kind().name());
        tag.putString("Turn", site.rotation().name());
        tag.putLong("PlanSeed", site.seed());
        tag.putBoolean("Cold", site.cold());
    }

    private synchronized Blueprint.Parcel parcel(ChunkPos chunk) {
        if (plan == null) plan = new Blueprint(site);
        return plan.chunk(chunk);
    }

    @Override public void postProcess(WorldGenLevel level, StructureManager manager, ChunkGenerator generator,
            RandomSource random, BoundingBox clip, ChunkPos chunk, BlockPos pivot) {
        var part = parcel(chunk);
        if (part == null || level.getChunk(chunk.x(), chunk.z()).getPersistedStatus().isOrAfter(ChunkStatus.FEATURES)) return;
        // Only the chunk currently undergoing decoration is writable. Adjacent chunks,
        // including any already inhabited chunks, are never touched by this piece.
        for (var g : part.grades) if (clip.isInside(g.surface())) grade(level, g);
        part.supports.forEach((pos, support) -> {
            for (BlockPos p = pos; p.getY() >= boundingBox.minY() && clip.isInside(p); p = p.below()) {
                if (level.getBlockState(p).isSolidRender()) break;
                level.setBlock(p, support, 2);
            }
        });
        part.blocks.forEach((p, state) -> {
            if (clip.isInside(p)) level.setBlock(p, state, 2);
        });
        for (BlockPos p : part.chests) {
            if (clip.isInside(p) && level.getBlockEntity(p) instanceof RandomizableContainerBlockEntity chest) {
                chest.setLootTable(switch (site.kind()) {
                    case PORT -> BuiltInLootTables.VILLAGE_FISHER;
                    case MOUNTAIN -> BuiltInLootTables.VILLAGE_TAIGA_HOUSE;
                    case RUIN -> BuiltInLootTables.VILLAGE_MASON;
                    default -> BuiltInLootTables.VILLAGE_PLAINS_HOUSE;
                });
                chest.setLootTableSeed(site.seed() ^ p.asLong());
            }
        }
        for (BlockPos p : part.spawns) if (clip.isInside(p)) populate(level,p);
    }

    private void grade(WorldGenLevel level, Blueprint.Grade area) {
        BlockPos target = area.surface();
        int x = target.getX(), z = target.getZ();
        int top = level.getHeight(Heightmap.Types.WORLD_SURFACE, x, z)-1;
        int ground = level.getHeight(Heightmap.Types.OCEAN_FLOOR, x, z)-1;
        // The floor height map still sees trunks and crowns at this decoration step.
        // Do not blend the slopes into the canopy or suspend foundations on leaves.
        while (ground > boundingBox.minY()) {
            BlockState state = level.getBlockState(new BlockPos(x,ground,z));
            if (state.isSolidRender() && !state.is(BlockTags.LOGS)) break;
            ground--;
        }
        int y = target.getY();
        if (area.distance() > 2) {
            if (area.water() || Math.abs(ground-y) <= 1) return;
            y += Math.round((ground-y)*(area.distance()-2)/5f);
        }
        y = Math.clamp(y, boundingBox.minY()+3, boundingBox.maxY()-1);
        for (int h = Math.min(top, boundingBox.maxY()); h > y; h--) {
            var p = new BlockPos(x,h,z);
            if (!level.getBlockState(p).isAir()) level.setBlock(p, Blocks.AIR.defaultBlockState(), 2);
        }
        if (area.water()) {
            for (int h = y; h >= y-2; h--) level.setBlock(new BlockPos(x,h,z), Blocks.WATER.defaultBlockState(), 2);
            return;
        }
        var original = level.getBlockState(new BlockPos(x,ground,z));
        boolean sandy = original.is(Blocks.SAND) || original.is(Blocks.RED_SAND);
        BlockState surface = site.kind() == Kind.PORT ? Blocks.SANDSTONE.defaultBlockState()
            : sandy ? original : Blocks.GRASS_BLOCK.defaultBlockState();
        for (int h = y; h >= Math.max(boundingBox.minY(), Math.min(ground+1,y-2)); h--) {
            level.setBlock(new BlockPos(x,h,z), h == y ? surface :
                (h >= y-2 ? sandy ? Blocks.SANDSTONE : Blocks.DIRT : Blocks.STONE).defaultBlockState(), 2);
        }
    }

    private void populate(WorldGenLevel level, BlockPos p) {
        boolean undead = site.kind() == Kind.DESERTED;
        if (undead && (level.getDifficulty() == Difficulty.PEACEFUL || (site.seed() & 1) != 0)) return;
        if (!level.getBlockState(p).isAir() || !level.getBlockState(p.above()).isAir()) return;
        Mob mob = (undead ? EntityTypes.ZOMBIE_VILLAGER : EntityTypes.VILLAGER)
            .create(level.getLevel(), EntitySpawnReason.STRUCTURE);
        if (mob == null) return;
        mob.snapTo(p, 0, 0);
        mob.finalizeSpawn(level, level.getCurrentDifficultyAt(p), EntitySpawnReason.STRUCTURE, null);
        mob.setPersistenceRequired();
        level.addFreshEntityWithPassengers(mob);
    }
}

