package zone.moddev.mc.orespawn.worldgen;

import java.lang.ref.WeakReference;
import net.minecraft.world.server.ServerWorld;
import net.minecraft.world.gen.ChunkGenerator;
import net.minecraft.world.gen.NoiseChunkGenerator;

/** Cached native surface estimates; custom generators keep their own terrain contract. */
final class NaturalTerrainSurface {
    private final WeakReference<ServerWorld> world;
    NaturalTerrainSurface(ServerWorld world) { this.world = new WeakReference<>(world); }

    static NoiseChunkGenerator nativeGenerator(ServerWorld world) {
        ChunkGenerator generator = world.getChunkSource().getGenerator();
        return generator != null && generator.getClass() == NoiseChunkGenerator.class
                && NativeDensityTerrain.supports((NoiseChunkGenerator) generator)
                ? (NoiseChunkGenerator) generator : null;
    }

    int at(int x, int z) {
        ServerWorld world = this.world.get();
        if (world == null) return -1;
        NoiseChunkGenerator generator = nativeGenerator(world);
        if (generator == null) return -1;
        return NativeDensityTerrain.chunk(generator, x >> 4, z >> 4).terrainTop(x & 15, z & 15);
    }
}
