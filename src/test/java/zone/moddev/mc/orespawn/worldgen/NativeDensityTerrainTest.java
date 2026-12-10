package zone.moddev.mc.orespawn.worldgen;

import static org.junit.jupiter.api.Assertions.*;
import java.lang.reflect.Field;
import java.util.Arrays;
import net.minecraft.core.BlockPos;
import net.minecraft.data.BuiltinRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.NoiseColumn;
import net.minecraft.world.level.biome.FixedBiomeSource;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import net.minecraft.world.level.levelgen.NoiseGeneratorSettings;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import zone.moddev.mc.orespawn.test.Forge36TestBootstrap;
import zone.moddev.mc.orespawn.test.TestObjects;

class NativeDensityTerrainTest {
    @BeforeAll static void bootstrap() { Forge36TestBootstrap.registerVanilla(); }
    @AfterEach void clear() { NativeDensityTerrain.clear(); }

    @Test void negativeCoordinatesAndNativeHeightBoundsAreRespected() {
        StubGenerator generator = new StubGenerator(-128, 384);
        NativeDensityTerrain.Data data = NativeDensityTerrain.chunk(generator, -3, -4);
        assertEquals(-48, generator.firstX);
        assertEquals(-64, generator.firstZ);
        assertFalse(data.nativeFluid(0, -129, 0));
        assertTrue(data.nativeFluid(0, -100, 0));
        assertFalse(data.nativeFluid(0, -99, 0));
        assertTrue(data.nativeFluid(0, 40, 0));
        assertFalse(data.nativeFluid(0, 256, 0));
        assertEquals(80, data.terrainTop(0, 0));
    }

    @Test void underwaterColumnsAreNotDryFormationSurfaces() {
        StubGenerator generator = new StubGenerator(0, 256);
        generator.surfaceFluid = true;
        NativeDensityTerrain.Data data = NativeDensityTerrain.chunk(generator, 0, 0);
        assertEquals(-1, data.terrainTop(3, 7));
        assertTrue(data.nativeFluid(3, 80, 7));
        assertFalse(data.nativeFluid(3, 79, 7));
    }

    @Test void theRealNativeColumnAndAquiferDecisionsArePreserved() {
        NoiseBasedChunkGenerator generator = generator();
        NativeDensityTerrain.Data data = NativeDensityTerrain.chunk(generator, -2, 3);
        for (int[] local : new int[][]{{0, 0}, {7, 11}, {15, 15}}) {
            int x = -32 + local[0], z = 48 + local[1], top = -1;
            NoiseColumn column = generator.getBaseColumn(x, z, TestObjects.height(0, 256));
            boolean seen = false;
            for (int y = 255; y >= 0; y--) {
                BlockState state = column.getBlockState(new BlockPos(x, y, z));
                assertEquals(!state.getFluidState().isEmpty(), data.nativeFluid(local[0], y, local[1]), "y=" + y);
                if (!seen && !state.isAir()) { seen = true; if (state.getFluidState().isEmpty()) top = y; }
            }
            assertEquals(top, data.terrainTop(local[0], local[1]));
        }
    }

    @Test void cachesDoNotCrossGeneratorsOrBiomeSourceChanges() throws Exception {
        StubGenerator generator = new StubGenerator(0, 256);
        NativeDensityTerrain.Data original = NativeDensityTerrain.chunk(generator, -2, 3);
        assertSame(original, NativeDensityTerrain.chunk(generator, -2, 3));
        assertEquals(256, generator.calls);
        assertNotSame(original, NativeDensityTerrain.chunk(new StubGenerator(0, 256), -2, 3));
        Field provider = ChunkGenerator.class.getDeclaredField("runtimeBiomeSource"); provider.setAccessible(true);
        provider.set(generator, new FixedBiomeSource(BuiltinRegistries.BIOME.get(new ResourceLocation("minecraft:desert"))));
        assertNotSame(original, NativeDensityTerrain.chunk(generator, -2, 3));
    }

    @Test void cacheHasABoundedWorkingSetAndCanBeCleared() {
        StubGenerator generator = new StubGenerator(0, 16);
        NativeDensityTerrain.Data oldest = NativeDensityTerrain.chunk(generator, 0, 0);
        for (int x = 1; x <= 512; x++) NativeDensityTerrain.chunk(generator, x, 0);
        assertNotSame(oldest, NativeDensityTerrain.chunk(generator, 0, 0));
        NativeDensityTerrain.clear();
        assertNotSame(oldest, NativeDensityTerrain.chunk(generator, 0, 0));
    }

    private static NoiseGeneratorSettings settings() {
        return BuiltinRegistries.NOISE_GENERATOR_SETTINGS.get(new ResourceLocation("minecraft:overworld"));
    }
    private static NoiseBasedChunkGenerator generator() {
        return new NoiseBasedChunkGenerator(new FixedBiomeSource(BuiltinRegistries.BIOME.get(new ResourceLocation("minecraft:plains"))), 42L, NativeDensityTerrainTest::settings);
    }
    private static final class StubGenerator extends NoiseBasedChunkGenerator {
        final int min, height;
        int calls, firstX, firstZ;
        boolean surfaceFluid;
        StubGenerator(int min, int height) {
            super(new FixedBiomeSource(BuiltinRegistries.BIOME.get(new ResourceLocation("minecraft:plains"))), 42L, NativeDensityTerrainTest::settings);
            this.min = min; this.height = height;
        }
        @Override public int getMinY() { return min; }
        @Override public int getGenDepth() { return height; }
        @Override public NoiseColumn getBaseColumn(int x, int z, LevelHeightAccessor bounds) {
            assertEquals(min, bounds.getMinBuildHeight()); assertEquals(height, bounds.getHeight());
            if (calls++ == 0) { firstX = x; firstZ = z; }
            BlockState[] blocks = new BlockState[height]; Arrays.fill(blocks, Blocks.AIR.defaultBlockState());
            for (int y = min; y <= Math.min(80, min + height - 1); y++) blocks[y - min] = Blocks.STONE.defaultBlockState();
            for (int y : new int[]{-100, 40}) if (y >= min && y < min + height) blocks[y - min] = Blocks.WATER.defaultBlockState();
            if (surfaceFluid && 80 >= min && 80 < min + height) blocks[80 - min] = Blocks.WATER.defaultBlockState();
            return new NoiseColumn(min, blocks);
        }
    }
}
