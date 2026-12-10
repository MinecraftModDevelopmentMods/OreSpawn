package zone.moddev.mc.orespawn.worldgen;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertSame;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.chunk.ProtoChunk;
import net.minecraft.server.level.WorldGenRegion;
import zone.moddev.mc.orespawn.test.Forge36TestBootstrap;
import zone.moddev.mc.orespawn.test.TestObjects;

class OreAirRegionBoundaryTest {

	@BeforeAll
	static void bootstrap() {
		Forge36TestBootstrap.registerVanilla();
	}

	@ParameterizedTest
	@CsvSource({
		"3, -22, 47, 24", "3, -22, 0, 24",
		"3, -22, 24, 47", "3, -22, 24, 0",
		"-3, -3, 47, 24", "-3, -3, 0, 24",
		"-3, -3, 24, 47", "-3, -3, 24, 0"
	})
	void exposureChecksDoNotReadBeyondAnyRegionEdge(int minChunkX, int minChunkZ,
			int offsetX, int offsetZ) throws Exception {
		WorldGenRegion region = region(minChunkX, minChunkZ);
		Object context = context(region);
		int x = (minChunkX << 4) + offsetX;
		int z = (minChunkZ << 4) + offsetZ;
		int[][] neighbours = {{x + 1, 64, z}, {x - 1, 64, z},
				{x, 65, z}, {x, 63, z}, {x, 64, z + 1}, {x, 64, z - 1}};
		for (int[] position : neighbours) {
			if (region.hasChunk(position[0] >> 4, position[2] >> 4)) {
				region.getChunk(position[0] >> 4, position[2] >> 4).setBlockState(
						new BlockPos(position[0], position[1], position[2]),
						Blocks.STONE.defaultBlockState(), false);
			}
		}

		// An unavailable neighbour is not air and must never request another chunk.
		assertFalse(invoke(context, "isAdjacentToAir", x, 64, z));

		int inwardX = x + (offsetX == 0 ? 1 : offsetX == 47 ? -1 : 0);
		int inwardZ = z + (offsetZ == 0 ? 1 : offsetZ == 47 ? -1 : 0);
		region.getChunk(inwardX >> 4, inwardZ >> 4).setBlockState(
				new BlockPos(inwardX, 64, inwardZ), Blocks.AIR.defaultBlockState(), false);
		assertTrue(invoke(context, "isAdjacentToAir", x, 64, z),
				"Available air must still trigger the exposure rule at a region edge");
	}

	@Test
	void verticalLimitsAndAvailableAirKeepTheirExistingMeaning() throws Exception {
		Object context = context(region(-1, -1));
		assertFalse(invoke(context, "isAir", 0, -1, 0));
		assertFalse(invoke(context, "isAir", 0, 256, 0));
		assertTrue(invoke(context, "isAir", 0, 0, 0));
		assertTrue(invoke(context, "isAir", 0, 255, 0));
	}

	@Test
	void nativeCurrentChunkReadsUseTheHeldChunkIncludingNegativeCoordinates() throws Exception {
		WorldGenRegion region = region(-3, -3);
		Object context = context(region);
		ProtoChunk held = new ProtoChunk(new net.minecraft.world.level.ChunkPos(-2, -2), net.minecraft.world.level.chunk.UpgradeData.EMPTY, zone.moddev.mc.orespawn.test.TestObjects.height(0, 256));
		BlockPos position = new BlockPos(-17, 64, -17);
		held.setBlockState(position, Blocks.GOLD_ORE.defaultBlockState(), false);
		set(context, context.getClass(), "chunk", held);
		set(context, context.getClass(), "chunkX", -2);
		set(context, context.getClass(), "chunkZ", -2);
		set(context, context.getClass(), "nativeChunkReads", true);
		assertSame(Blocks.GOLD_ORE.defaultBlockState(), stateAt(context, position));

		BlockPos neighbour = new BlockPos(-16, 64, -17);
		region.getChunk(-1, -2).setBlockState(neighbour, Blocks.IRON_ORE.defaultBlockState(), false);
		assertSame(Blocks.IRON_ORE.defaultBlockState(), stateAt(context, neighbour));
	}

	@Test
	void customWorldReadViewsAreNotBypassed() throws Exception {
		Object context = context(region(0, 0));
		BlockPos position = new BlockPos(1, 64, 1);
		WorldGenLevel view = (WorldGenLevel) java.lang.reflect.Proxy.newProxyInstance(WorldGenLevel.class.getClassLoader(),
				new Class<?>[] {WorldGenLevel.class}, (proxy, method, arguments) -> {
					if (method.getName().equals("getBlockState") && position.equals(arguments[0]))
						return Blocks.GOLD_ORE.defaultBlockState();
					throw new AssertionError("Unexpected world read: " + method);
				});
		set(context, context.getClass(), "world", view);
		set(context, context.getClass(), "chunk", new ProtoChunk(new net.minecraft.world.level.ChunkPos(0, 0), net.minecraft.world.level.chunk.UpgradeData.EMPTY, zone.moddev.mc.orespawn.test.TestObjects.height(0, 256)));
		assertSame(Blocks.GOLD_ORE.defaultBlockState(), stateAt(context, position));
	}

	@Test
	void chunkOnlyRetrogenReadsStillUseTheChunk() throws Exception {
		Object context = context(region(0, 0));
		ProtoChunk held = new ProtoChunk(new net.minecraft.world.level.ChunkPos(0, 0), net.minecraft.world.level.chunk.UpgradeData.EMPTY, zone.moddev.mc.orespawn.test.TestObjects.height(0, 256));
		BlockPos position = new BlockPos(1, 64, 1);
		held.setBlockState(position, Blocks.IRON_ORE.defaultBlockState(), false);
		set(context, context.getClass(), "world", null);
		set(context, context.getClass(), "chunk", held);
		assertSame(Blocks.IRON_ORE.defaultBlockState(), stateAt(context, position));
	}

	@Test
	void nativeFluidReadViewDoesNotChangeTheBackingRegion() throws Exception {
		WorldGenRegion world = region(-3, -3);
		BlockPos position = new BlockPos(-17, 40, -17);
		world.getChunk(-2, -2).setBlockState(position, Blocks.LAVA.defaultBlockState(), false);
		NativeAquiferView view = new NativeAquiferView(world, Blocks.WATER.defaultBlockState(), Blocks.LAVA.defaultBlockState());
		assertSame(Blocks.WATER.defaultBlockState(), view.getBlockState(position));
		assertSame(Blocks.WATER.defaultBlockState().getFluidState(), view.getFluidState(position));
		assertSame(Blocks.LAVA.defaultBlockState(), world.getBlockState(position));
		assertSame(Blocks.AIR.defaultBlockState().getFluidState(), view.getFluidState(position.above()));
	}

	private static BlockState stateAt(Object context, BlockPos position) throws Exception {
		Method method = context.getClass().getDeclaredMethod("stateAt", BlockPos.class);
		method.setAccessible(true);
		return (BlockState) method.invoke(context, position);
	}

	private static Object context(WorldGenRegion region) throws Exception {
		Class<?> type = Class.forName(OreSpawnOreGeneration.class.getName() + "$PatternContext");
		Constructor<?> constructor = type.getDeclaredConstructor(BlockPos.MutableBlockPos.class);
		constructor.setAccessible(true);
		Object context = constructor.newInstance(new BlockPos.MutableBlockPos());
		set(context, type, "world", region);
		set(context, type, "chunk", region.getChunk(region.getCenter().x, region.getCenter().z));
		return context;
	}

	private static boolean invoke(Object context, String name, int x, int y, int z) throws Exception {
		Method method = context.getClass().getDeclaredMethod(name, int.class, int.class, int.class);
		method.setAccessible(true);
		return (boolean) method.invoke(context, x, y, z);
	}

	private static WorldGenRegion region(int minChunkX, int minChunkZ) throws Exception {
		// Exercise Minecraft's actual bounds and block reads without starting a server.
		// Its constructor requires a live World; these reads need only this chunk array.
		WorldGenRegion region = TestObjects.allocate(WorldGenRegion.class);
		ProtoChunk[] chunks = new ProtoChunk[9];
		for (int z = 0; z < 3; z++) {
			for (int x = 0; x < 3; x++) {
				chunks[x + z * 3] = new ProtoChunk(new net.minecraft.world.level.ChunkPos(minChunkX + x, minChunkZ + z), net.minecraft.world.level.chunk.UpgradeData.EMPTY, zone.moddev.mc.orespawn.test.TestObjects.height(0, 256));
			}
		}
		set(region, WorldGenRegion.class, "cache", java.util.Arrays.asList(chunks));
		set(region, WorldGenRegion.class, "size", 3);
        set(region, WorldGenRegion.class, "firstPos", chunks[0].getPos());
        set(region, WorldGenRegion.class, "lastPos", chunks[8].getPos());
		set(region, WorldGenRegion.class, "center", new net.minecraft.world.level.ChunkPos(minChunkX + 1, minChunkZ + 1));
		return region;
	}

	private static void set(Object target, Class<?> type, String name, Object value) throws Exception {
		Field field = type.getDeclaredField(name);
		field.setAccessible(true);
		field.set(target, value);
	}
}
