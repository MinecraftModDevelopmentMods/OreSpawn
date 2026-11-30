package zone.moddev.mc.orespawn.worldgen;

import static org.junit.jupiter.api.Assertions.*;
import java.lang.reflect.Field;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.registry.WorldGenRegistries;
import net.minecraft.world.biome.provider.SingleBiomeProvider;
import net.minecraft.world.gen.ChunkGenerator;
import net.minecraft.world.gen.DimensionSettings;
import net.minecraft.world.gen.NoiseChunkGenerator;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import zone.moddev.mc.orespawn.test.Forge36TestBootstrap;

class NativeDensityTerrainTest {
    @BeforeAll static void bootstrap() { Forge36TestBootstrap.registerVanilla(); }
    @AfterEach void clear() { NativeDensityTerrain.clear(); }

    @Test void interpolatesTheNativeVerticalAndHorizontalAxes() {
        NativeDensityTerrain.Data data = gradient(4, 8, 256, 0, 0, 0);
        assertEquals(32.0, data.density(0, 0, 0));
        assertEquals(32 - 19 + .1 * 7 / 4 + .2 * 11 / 4, data.density(7, 19, 11), 1e-9);
        assertEquals(32 - 255 + .1 * 15 / 4 + .2 * 15 / 4, data.density(15, 255, 15), 1e-9);
    }

    @Test void settingsDrivenCellShapesAndLowerNativeHeightsAreRespected() {
        for (int width : new int[]{4, 8}) for (int vertical : new int[]{4, 8}) {
            NativeDensityTerrain.Data data = gradient(width, vertical, 128, 0, -3, -4);
            assertEquals(32 - 73 + .1 * (-3 * (16 / width) + 7.0 / width)
                    + .2 * (-4 * (16 / width) + 11.0 / width), data.density(7, 73, 11), 1e-9);
            assertEquals(Double.NEGATIVE_INFINITY, data.density(7, 128, 11));
        }
    }

    @Test void negativeChunkCoordinatesKeepTheirNativeNoiseOrigin() {
        NativeDensityTerrain.Data data = gradient(4, 8, 256, 0, -3, -4);
        assertEquals(32 - .1 * 12 - .2 * 16, data.density(0, 0, 0), 1e-9);
        assertEquals(27, data.terrainTop(0, 0));
    }

    @Test void fluidMaskRejectsCountryRockAndStopsAtSeaLevel() {
        NativeDensityTerrain.Data data = gradient(4, 8, 256, 63, 0, 0);
        assertFalse(data.nativeFluid(0, 5, 0));
        assertTrue(data.nativeFluid(0, 32, 0));
        assertTrue(data.nativeFluid(0, 62, 0));
        assertFalse(data.nativeFluid(0, 63, 0));
        assertFalse(data.nativeFluid(0, -1, 0));
        assertFalse(data.nativeFluid(0, 256, 0));
    }

    @Test void waterCoveredColumnsDoNotBecomeDryFormationSurfaces() {
        assertEquals(-1, gradient(4, 8, 256, 63, 0, 0).terrainTop(0, 0));
        assertEquals(31, gradient(4, 8, 256, 0, 0, 0).terrainTop(0, 0));
    }

    @Test void nativeGridCachesReuseSamplesWithoutSharingGeneratorsOrBiomes() throws Exception {
        NoiseChunkGenerator generator = generator();
        NativeDensityTerrain.Data original = NativeDensityTerrain.chunk(generator, -2, 3);
        for (int x = 0; x < 16; x++) for (int z = 0; z < 16; z++) original.terrainTop(x, z);
        assertSame(original, NativeDensityTerrain.chunk(generator, -2, 3));
        assertNotSame(original, NativeDensityTerrain.chunk(generator(), -2, 3));
        Field provider = ChunkGenerator.class.getDeclaredField("biomeSource"); provider.setAccessible(true);
        provider.set(generator, new SingleBiomeProvider(WorldGenRegistries.BIOME.get(new ResourceLocation("minecraft:desert"))));
        assertNotSame(original, NativeDensityTerrain.chunk(generator, -2, 3));
    }

    @Test void cacheHasABoundedWorkingSetAndCanBeCleared() {
        NoiseChunkGenerator generator = generator();
        NativeDensityTerrain.Data oldest = NativeDensityTerrain.chunk(generator, 0, 0);
        for (int x = 1; x <= 512; x++) NativeDensityTerrain.chunk(generator, x, 0);
        assertNotSame(oldest, NativeDensityTerrain.chunk(generator, 0, 0));
        NativeDensityTerrain.Data retained = NativeDensityTerrain.chunk(generator, 512, 0);
        NativeDensityTerrain.clear();
        assertNotSame(retained, NativeDensityTerrain.chunk(generator, 512, 0));
    }

    private static NoiseChunkGenerator generator() {
        DimensionSettings settings = WorldGenRegistries.NOISE_GENERATOR_SETTINGS.get(new ResourceLocation("minecraft:overworld"));
        return new NoiseChunkGenerator(new SingleBiomeProvider(
                WorldGenRegistries.BIOME.get(new ResourceLocation("minecraft:plains"))), 42L, () -> settings);
    }

    private static NativeDensityTerrain.Data gradient(int width, int vertical, int height, int sea, int cx, int cz) {
        double[][][] noise = new double[16 / width + 1][16 / width + 1][height / vertical + 1];
        for (int x = 0; x < noise.length; x++) for (int z = 0; z < noise[x].length; z++)
            for (int y = 0; y < noise[x][z].length; y++)
                noise[x][z][y] = 32 - y * vertical + (cx * (16 / width) + x) * .1 + (cz * (16 / width) + z) * .2;
        return new NativeDensityTerrain.Data(width, vertical, height, sea, noise);
    }
}
