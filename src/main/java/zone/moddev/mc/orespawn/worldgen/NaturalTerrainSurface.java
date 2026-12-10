package zone.moddev.mc.orespawn.worldgen;

import java.lang.ref.WeakReference;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;

/** Cached native surface estimates; custom generators keep their own terrain contract. */
final class NaturalTerrainSurface {
    private final WeakReference<ServerLevel> world;
    NaturalTerrainSurface(ServerLevel world) { this.world = new WeakReference<>(world); }

    static NoiseBasedChunkGenerator nativeGenerator(ServerLevel world) {
        ChunkGenerator generator = world.getChunkSource().getGenerator();
        return generator != null && generator.getClass() == NoiseBasedChunkGenerator.class
                && NativeDensityTerrain.supports((NoiseBasedChunkGenerator) generator)
                ? (NoiseBasedChunkGenerator) generator : null;
    }

    int at(int x, int z) {
        ServerLevel world = this.world.get();
        if (world == null) return -1;
        NoiseBasedChunkGenerator generator = nativeGenerator(world);
        if (generator == null) return -1;
        return NativeDensityTerrain.chunk(generator, x >> 4, z >> 4).terrainTop(x & 15, z & 15);
    }
}
