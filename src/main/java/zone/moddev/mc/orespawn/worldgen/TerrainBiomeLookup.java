package zone.moddev.mc.orespawn.worldgen;

import net.minecraft.core.Holder;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.BiomeResolver;

/**
 * Internal generation-time biome lookup shared by geology and its public
 * read-only sampler.
 */
public final class TerrainBiomeLookup {
	private TerrainBiomeLookup() {
	}

	public static Holder<Biome> atBlock(BiomeResolver source,
			int blockX, int blockY, int blockZ) {
		// The runtime resolver takes block coordinates; the source's noise resolver does not.
		return source.getBiome(blockX, blockY, blockZ);
	}
}
