package zone.moddev.mc.orespawn.worldgen;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;

class TerrainBiomeLookupTest {
	@Test
	void managerUsesTheSharedNoiseSourceWithoutClientOnlyHelpersOrFuzzyZoom() {
		AtomicReference<String> coordinates = new AtomicReference<>();
		net.minecraft.world.biome.BiomeManager manager = new net.minecraft.world.biome.BiomeManager(
				(x, y, z) -> { coordinates.set(x + "," + y + "," + z); return null; }, 42,
				(seed, x, y, z, source) -> { throw new AssertionError("Fuzzy biome lookup"); });
		assertNull(TerrainBiomeLookup.atBlock(manager, -1, 63, -32));
		assertEquals("-1,15,-8", coordinates.get());
	}
	@Test
	void geologyAndSamplerHeightsResolveThroughTheSameQuartBiome() {
		AtomicReference<String> coordinates = new AtomicReference<>();
		assertNull(TerrainBiomeLookup.atBlock((x, y, z) -> {
			coordinates.set(x + "," + y + "," + z);
			return null;
		}, 13, 62, -32));
		assertEquals("3,15,-8", coordinates.get());

		assertNull(TerrainBiomeLookup.atBlock((x, y, z) -> {
			coordinates.set(x + "," + y + "," + z);
			return null;
		}, 13, 63, -32));
		assertEquals("3,15,-8", coordinates.get(),
				"later surface work must not move an adjacent height into a fuzzy biome cell");

		assertNull(TerrainBiomeLookup.atBlock((x, y, z) -> {
			coordinates.set(x + "," + y + "," + z);
			return null;
		}, -1, -1, -1));
		assertEquals("-1,-1,-1", coordinates.get(),
				"negative block coordinates must use floor-by-four quart coordinates");
	}
}
