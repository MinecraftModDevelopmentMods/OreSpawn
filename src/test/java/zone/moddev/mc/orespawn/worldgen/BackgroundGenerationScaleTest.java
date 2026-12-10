package zone.moddev.mc.orespawn.worldgen;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.IdentityHashMap;
import java.util.Map;

import org.junit.jupiter.api.Test;

import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.material.Material;
import net.minecraft.resources.ResourceLocation;

class BackgroundGenerationScaleTest {
	private static final net.minecraft.resources.ResourceKey<net.minecraft.world.level.Level> OVERWORLD = net.minecraft.world.level.Level.OVERWORLD;
	private static final ResourceLocation IRON = new ResourceLocation("minecraft", "iron_ore");

	@Test
	void controllerRuleRemainsUnscaledWhileBackgroundRulesAreScaled() {
		assertEquals(8.0D, OreSpawnOreGeneration.scaledManagedFrequency(8.0D, true, 0.25D));
		assertEquals(2.0D, OreSpawnOreGeneration.scaledManagedFrequency(8.0D, false, 0.25D));
	}

	@Test
	void declaredMaterialsScaleOnlyTheStandardPlacementChannel() {
		ResourceLocation material = new ResourceLocation("orespawn:iron");
		assertEquals(0.15D, OreSpawnOreGeneration.channelBackgroundScale(material,
				new ResourceLocation("orespawn:standard"), 0.15D, 0.75D));
		assertEquals(1.0D, OreSpawnOreGeneration.channelBackgroundScale(material,
				new ResourceLocation("realisticdeposits:district"), 0.15D, 0.75D));
		assertEquals(0.75D, OreSpawnOreGeneration.channelBackgroundScale(null,
				new ResourceLocation("orespawn:standard"), 0.15D, 0.75D));
	}

	@Test
	void lowestControllerScaleWinsForTheSamePrimaryResource() {
		Map<Block, Double> scales = new IdentityHashMap<>();
		Block output = new Block(Block.Properties.of(Material.STONE));
		OreSpawnOreGeneration.mergeBackgroundScale(scales, output, 0.75D);
		OreSpawnOreGeneration.mergeBackgroundScale(scales, output, 0.25D);
		OreSpawnOreGeneration.mergeBackgroundScale(scales, output, 0.5D);
		assertEquals(0.25D, scales.get(output).doubleValue());
	}

	@Test
	void vanillaScaleGateIsStableByWorldDimensionChunkAndResource() {
		assertFalse(OreSpawnOreGeneration.passesBackgroundScale(
				OVERWORLD, IRON, 42L, -3, 7, 0.0D));
		assertTrue(OreSpawnOreGeneration.passesBackgroundScale(
				OVERWORLD, IRON, 42L, -3, 7, 1.0D));
		boolean first = OreSpawnOreGeneration.passesBackgroundScale(
				OVERWORLD, IRON, 42L, -3, 7, 0.25D);
		assertEquals(first, OreSpawnOreGeneration.passesBackgroundScale(
				OVERWORLD, IRON, 42L, -3, 7, 0.25D));

		int accepted = 0;
		for (int chunk = -5000; chunk < 5000; chunk++) {
			if (OreSpawnOreGeneration.passesBackgroundScale(
					OVERWORLD, IRON, 42L, chunk, -chunk, 0.25D)) accepted++;
		}
		assertTrue(accepted > 2200 && accepted < 2800,
				"quarter-scale gate should retain approximately one quarter of chunks: " + accepted);
	}
}
