package zone.moddev.mc.orespawn.worldgen;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.BitSet;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.chunk.ProtoChunk;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.chunk.LevelChunkSection;
import zone.moddev.mc.orespawn.test.Forge36TestBootstrap;

class AquiferMaterialSubstitutionTest {
	@BeforeAll
	static void bootstrapMinecraftRegistries() {
		Forge36TestBootstrap.registerVanilla();
	}

	@Test
	void capturesOnlyExactNativeFluidBelowSeaLevel() {
		ProtoChunk primer = new ProtoChunk(new net.minecraft.world.level.ChunkPos(0, 0), net.minecraft.world.level.chunk.UpgradeData.EMPTY, zone.moddev.mc.orespawn.test.TestObjects.height(0, 256));
		primer.setBlockState(new net.minecraft.core.BlockPos(1, 10, 2), Blocks.WATER.defaultBlockState(), false);
		primer.setBlockState(new net.minecraft.core.BlockPos(3, 63, 4), Blocks.WATER.defaultBlockState(), false);
		primer.setBlockState(new net.minecraft.core.BlockPos(5, 64, 6), Blocks.WATER.defaultBlockState(), false);
		primer.setBlockState(new net.minecraft.core.BlockPos(7, 20, 8), Blocks.LAVA.defaultBlockState(), false);

		BitSet mask = AquiferMaterialSubstitution.captureMask(
				primer, Blocks.WATER.defaultBlockState(), 64);

		assertEquals(2, mask.cardinality());
		assertTrue(mask.get(AquiferMaterialSubstitution.index(1, 10, 2)));
		assertTrue(mask.get(AquiferMaterialSubstitution.index(3, 63, 4)));
		assertFalse(mask.get(AquiferMaterialSubstitution.index(5, 64, 6)));
		assertFalse(mask.get(AquiferMaterialSubstitution.index(7, 20, 8)));
	}

	@Test
	void primerIndexRoundTripsEveryLocalCoordinate() {
		for (int x = 0; x < 16; x++) {
			for (int z = 0; z < 16; z++) {
				for (int y : new int[] { 0, 1, 63, 127, 255 }) {
					int index = AquiferMaterialSubstitution.index(x, y, z);
					assertEquals(x, AquiferMaterialSubstitution.localX(index));
					assertEquals(y, AquiferMaterialSubstitution.localY(index));
					assertEquals(z, AquiferMaterialSubstitution.localZ(index));
				}
			}
		}
	}

    @ParameterizedTest
    @ValueSource(ints = {-1, 0, 1, 17, 63, 256, 300})
    void sectionCaptureMatchesExactChunkReadsAndKeepsBelowSeaMasksCompact(int seaLevel) {
        ProtoChunk primer = new ProtoChunk(new net.minecraft.world.level.ChunkPos(-3, -9), net.minecraft.world.level.chunk.UpgradeData.EMPTY, zone.moddev.mc.orespawn.test.TestObjects.height(0, 256));
        java.util.Random random = new java.util.Random(417);
        net.minecraft.world.level.block.state.BlockState[] states = {Blocks.AIR.defaultBlockState(), Blocks.STONE.defaultBlockState(),
                Blocks.WATER.defaultBlockState(), Blocks.WATER.defaultBlockState().setValue(net.minecraft.world.level.block.state.properties.BlockStateProperties.LEVEL, 1)};
        net.minecraft.core.BlockPos.MutableBlockPos cursor = new net.minecraft.core.BlockPos.MutableBlockPos();
        for (int y = 0; y < 80; y++) for (int z = 0; z < 16; z++) for (int x = 0; x < 16; x++)
            primer.setBlockState(cursor.set(x, y, z), states[random.nextInt(states.length)], false);
        int maximumY = Math.max(0, Math.min(256, seaLevel));
        BitSet expected = new BitSet();
        for (int y = 0; y < maximumY; y++) for (int z = 0; z < 16; z++) for (int x = 0; x < 16; x++)
            if (primer.getBlockState(cursor.set(x, y, z)).equals(Blocks.WATER.defaultBlockState()))
                expected.set(AquiferMaterialSubstitution.index(x, y, z));
        BitSet actual = AquiferMaterialSubstitution.captureMask(primer, Blocks.WATER.defaultBlockState(), seaLevel);
        assertEquals(expected, actual);
        assertTrue(actual.size() <= maximumY * 256);
    }

    @Test
    void unusualNativeAirStillIncludesAbsentSections() {
        BitSet mask = AquiferMaterialSubstitution.captureMask(new ProtoChunk(new net.minecraft.world.level.ChunkPos(-1, -2), net.minecraft.world.level.chunk.UpgradeData.EMPTY, zone.moddev.mc.orespawn.test.TestObjects.height(0, 256)), Blocks.AIR.defaultBlockState(), 32);
        assertEquals(32 * 256, mask.cardinality());
    }

    @Test
    void customChunkViewsUseTheirOwnBlockReads() {
        net.minecraft.world.level.chunk.ChunkAccess view = (net.minecraft.world.level.chunk.ChunkAccess) Proxy.newProxyInstance(
                getClass().getClassLoader(), new Class<?>[]{net.minecraft.world.level.chunk.ChunkAccess.class}, (proxy, method, arguments) -> {
                    if (!method.getName().equals("getBlockState")) throw new AssertionError("Unexpected chunk access: " + method);
                    net.minecraft.core.BlockPos position = (net.minecraft.core.BlockPos) arguments[0];
                    return position.getX() == 1 && position.getY() == 2 && position.getZ() == 3
                            ? Blocks.WATER.defaultBlockState() : Blocks.AIR.defaultBlockState();
                });
        BitSet mask = AquiferMaterialSubstitution.captureMask(view, Blocks.WATER.defaultBlockState(), 4);
        assertEquals(1, mask.cardinality());
        assertTrue(mask.get(AquiferMaterialSubstitution.index(1, 2, 3)));
    }

	@Test
	void pendingMasksAreIdentityScopedAndConsumedOnceAtNegativeCoordinates() {
		AquiferMaterialSubstitution.PendingMasks masks =
				new AquiferMaterialSubstitution.PendingMasks();
		ChunkGenerator overworld = generator();
		ChunkGenerator otherDimension = generator();
		BitSet bits = new BitSet();
		bits.set(AquiferMaterialSubstitution.index(2, 30, 9));
		AquiferMaterialSubstitution.Pending pending = new AquiferMaterialSubstitution.Pending(
				Blocks.WATER.defaultBlockState(), Blocks.WATER.defaultBlockState().setValue(net.minecraft.world.level.block.state.properties.BlockStateProperties.LEVEL, 1), bits);

		masks.put(overworld, -12, -34, pending);
		assertNull(masks.take(otherDimension, -12, -34));
		assertNotNull(masks.take(overworld, -12, -34));
		assertNull(masks.take(overworld, -12, -34));
		assertEquals(0, masks.size());
	}

	@Test
	void pendingMasksCanBeRemovedPerDimensionOrClearedAtShutdown() {
		AquiferMaterialSubstitution.PendingMasks masks =
				new AquiferMaterialSubstitution.PendingMasks();
		ChunkGenerator overworld = generator();
		ChunkGenerator nether = generator();
		AquiferMaterialSubstitution.Pending pending = new AquiferMaterialSubstitution.Pending(
				Blocks.WATER.defaultBlockState(), Blocks.WATER.defaultBlockState().setValue(net.minecraft.world.level.block.state.properties.BlockStateProperties.LEVEL, 1), new BitSet());
		masks.put(overworld, 0, 0, pending);
		masks.put(nether, 0, 0, pending);

		masks.remove(overworld);
		assertNull(masks.take(overworld, 0, 0));
		assertNotNull(masks.take(nether, 0, 0));
		masks.put(nether, 1, 1, pending);
		masks.clear();
		assertEquals(0, masks.size());
	}

	@Test
	void lightingCompatibilitySelectsTheSafeFastPath() {
		assertTrue(AquiferMaterialSubstitution.lightCompatible(
				Blocks.WATER.defaultBlockState(), Blocks.WATER.defaultBlockState().setValue(net.minecraft.world.level.block.state.properties.BlockStateProperties.LEVEL, 1)));
		assertFalse(AquiferMaterialSubstitution.lightCompatible(
				Blocks.WATER.defaultBlockState(), Blocks.LAVA.defaultBlockState()));
	}

	@Test
	void substitutionTouchesOnlyRecordedCellsThatStillContainNativeFluid() {
		LevelChunkSection[] sections = new LevelChunkSection[16];
		sections[1] = new LevelChunkSection(1);
		sections[1].setBlockState(1, 4, 2, Blocks.WATER.defaultBlockState());
		sections[1].setBlockState(3, 5, 4, Blocks.LAVA.defaultBlockState());
		sections[1].setBlockState(5, 6, 6, Blocks.WATER.defaultBlockState());

		BitSet bits = new BitSet();
		bits.set(AquiferMaterialSubstitution.index(1, 20, 2));
		bits.set(AquiferMaterialSubstitution.index(3, 21, 4));
		AquiferMaterialSubstitution.Pending pending = new AquiferMaterialSubstitution.Pending(
				Blocks.WATER.defaultBlockState(), Blocks.WATER.defaultBlockState().setValue(net.minecraft.world.level.block.state.properties.BlockStateProperties.LEVEL, 1), bits);

		assertEquals(1, AquiferMaterialSubstitution.applyToSections(pending, sections));
		assertEquals(Blocks.WATER.defaultBlockState().setValue(net.minecraft.world.level.block.state.properties.BlockStateProperties.LEVEL, 1), sections[1].getBlockState(1, 4, 2));
		assertEquals(Blocks.LAVA.defaultBlockState(), sections[1].getBlockState(3, 5, 4),
				"a recorded cell changed by caves or another pass must be preserved");
		assertEquals(Blocks.WATER.defaultBlockState(), sections[1].getBlockState(5, 6, 6),
				"a later lake or spring outside the mask must be preserved");
	}

	@Test
    void passRunsBeforeLakesAndLeavesGenerationRandomnessAndNotificationsAlone() throws Exception {
        String installer = new String(Files.readAllBytes(Paths.get("src/main/java/zone/moddev/mc/orespawn/worldgen/BiomeFeatureInstaller.java")), StandardCharsets.UTF_8);
        assertTrue(installer.contains("GenerationStep.Decoration.RAW_GENERATION"));
        String substitution = new String(Files.readAllBytes(Paths.get("src/main/java/zone/moddev/mc/orespawn/worldgen/AquiferMaterialSubstitution.java")), StandardCharsets.UTF_8);
        assertTrue(substitution.contains("section.setBlockState(x, y & 15, z, pending.selectedFluid)"));
        assertFalse(substitution.contains("world.setBlockState"));
        assertFalse(substitution.contains("scheduleUpdate"));
        assertFalse(substitution.contains("nextInt("));
        assertTrue(substitution.indexOf("generator.defaultFluid = nativeFluid")
                < substitution.indexOf("if (NativeDensityTerrain.supports(generator) && lightCompatible(nativeFluid, selected))"));
        assertTrue(substitution.contains("entry.getKey().defaultFluid = entry.getValue()"));
        assertTrue(substitution.contains("WorldgenBenchmark.isVanillaBaseline()"));
    }

	private static ChunkGenerator generator() {
        try { return zone.moddev.mc.orespawn.test.TestObjects.allocate(net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator.class); }
        catch (ReflectiveOperationException failure) { throw new AssertionError(failure); }
	}
}
