package zone.moddev.mc.orespawn.worldgen;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;

class TerrainBiomeLookupTest {
	@Test
	void geologyAndSamplerPassBlockCoordinatesToTheRuntimeResolver() {
		AtomicReference<String> coordinates = new AtomicReference<>();
		assertNull(TerrainBiomeLookup.atBlock((x, y, z) -> {
			coordinates.set(x + "," + y + "," + z);
			return null;
		}, 13, 62, -32));
		assertEquals("13,62,-32", coordinates.get());

		assertNull(TerrainBiomeLookup.atBlock((x, y, z) -> {
			coordinates.set(x + "," + y + "," + z);
			return null;
		}, 13, 63, -32));
		assertEquals("13,63,-32", coordinates.get(),
				"The runtime resolver owns biome storage resolution, not the caller");
	}

	@Test
	void negativeCoordinatesAndDeepHeightsAreNotDividedAgain() {
		AtomicReference<String> coordinates = new AtomicReference<>();
		assertNull(TerrainBiomeLookup.atBlock((x, y, z) -> {
			coordinates.set(x + "," + y + "," + z);
			return null;
		}, -1, -127, -17));
		assertEquals("-1,-127,-17", coordinates.get());
	}
}
