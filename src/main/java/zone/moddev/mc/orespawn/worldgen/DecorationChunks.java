package zone.moddev.mc.orespawn.worldgen;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.WorldGenRegion;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.ChunkStatus;

/** Whole-chunk work belongs to the decoration region's centre, even for an offset feature origin. */
final class DecorationChunks {
    private DecorationChunks() { }
    static ChunkAccess current(WorldGenLevel level, BlockPos origin) {
        ChunkPos position = level instanceof WorldGenRegion ? ((WorldGenRegion) level).getCenter() : new ChunkPos(origin);
        return level.getChunk(position.x, position.z, ChunkStatus.EMPTY, false);
    }
}
