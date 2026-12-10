package zone.moddev.mc.orespawn.api;

import java.util.Locale;
import java.util.Optional;

import zone.moddev.mc.orespawn.OreSpawnConfig.GeologyMode;
import zone.moddev.mc.orespawn.worldgen.BakedGeomeConfig;
import zone.moddev.mc.orespawn.worldgen.Geology;
import zone.moddev.mc.orespawn.worldgen.GeomeConfig;
import zone.moddev.mc.orespawn.worldgen.GeomeGeology;
import zone.moddev.mc.orespawn.worldgen.RockFamily;
import zone.moddev.mc.orespawn.worldgen.TerrainBiomeLookup;
import zone.moddev.mc.orespawn.worldgen.WorldGeologyProfile;
import zone.moddev.mc.orespawn.worldgen.WorldGeologyProfileManager;

import net.minecraft.core.Registry;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.server.level.ServerLevel;

final class OreSpawnGeologySampler implements GeologySampler {
	private static final ResourceLocation CYANO_GEOME = new ResourceLocation("orespawn", "cyano");

	private final ServerLevel level;
	private final ResourceLocation dimension;
	private final BakedGeomeConfig config;
	private final GeologyMode mode;
	private final GeomeGeology sky;
	private final Geology cyano;

	private OreSpawnGeologySampler(ServerLevel level) {
		this.level = level;
		dimension = level.dimension().location();
		config = GeomeConfig.baked(level.dimension());
		WorldGeologyProfile profile = WorldGeologyProfileManager.activeProfile();
		mode = profile.geologyMode();
		if (mode == GeologyMode.LEGACY) {
			cyano = new Geology(level.getSeed(), profile.cyanoGeomeSize(), profile.cyanoRockLayerNoise(),
					profile.cyanoLayerThickness(), config);
			sky = null;
		} else {
			sky = new GeomeGeology(level.getSeed(), config);
			cyano = null;
		}
	}

	static GeologySampler create(ServerLevel level) {
		if (level == null || WorldGeologyProfileManager.activeServer() != level.getServer()) {
			throw new IllegalStateException("The level is not part of OreSpawn's active server");
		}
		return new OreSpawnGeologySampler(level);
	}

	@Override
	public GeologyColumn sampleColumn(int blockX, int blockZ, int surfaceY) {
		int biomeY = generationBiomeY(surfaceY, level.getMinBuildHeight());
		Biome biome = TerrainBiomeLookup.atBlock(level.getBiomeManager(), blockX, biomeY, blockZ);
		ResourceLocation biomeId = level.registryAccess().registryOrThrow(Registry.BIOME_REGISTRY)
				.getKey(biome);
		if (biomeId == null) biomeId = new ResourceLocation("orespawn", "unregistered_biome");
		if (mode == GeologyMode.LEGACY) {
			return new CyanoColumn(biomeId, blockX, blockZ, surfaceY);
		}
		GeomeGeology.ColumnSample sample = sky.sampleColumn(biome, biomeId, blockX, blockZ);
		return zone.moddev.mc.orespawn.worldgen.NaturalFormations.wrap(level,
				new SkyColumn(biomeId, blockX, blockZ, surfaceY, sample), biome);
	}

	static int generationBiomeY(int firstFreeY, int minBuildHeight) {
		return firstFreeY <= minBuildHeight ? minBuildHeight : firstFreeY - 1;
	}

	private abstract class BaseColumn implements GeologyColumn {
		private final ResourceLocation biome;
		private final int x;
		private final int z;
		private final int surfaceY;

		BaseColumn(ResourceLocation biome, int x, int z, int surfaceY) {
			this.biome = biome;
			this.x = x;
			this.z = z;
			this.surfaceY = surfaceY;
		}

		@Override public ResourceLocation dimension() { return dimension; }
		@Override public ResourceLocation biome() { return biome; }
		@Override public int blockX() { return x; }
		@Override public int blockZ() { return z; }
		@Override public int surfaceY() { return surfaceY; }
	}

	private final class SkyColumn extends BaseColumn {
		private final GeomeGeology.ColumnSample sample;

		SkyColumn(ResourceLocation biome, int x, int z, int surfaceY, GeomeGeology.ColumnSample sample) {
			super(biome, x, z, surfaceY);
			this.sample = sample;
		}

		@Override public ResourceLocation geome() { return geomeId(sample.geomeName()); }
		@Override public BlockState rockAt(int y) { return sample.rockAt(y); }
		@Override public Optional<GeologyFamily> familyAt(int y) { return family(sample.familyAt(y)); }
	}

	private final class CyanoColumn extends BaseColumn {
		CyanoColumn(ResourceLocation biome, int x, int z, int surfaceY) {
			super(biome, x, z, surfaceY);
		}

		@Override public ResourceLocation geome() { return CYANO_GEOME; }
		@Override public BlockState rockAt(int y) { return cyano.getStoneAt(blockX(), y, blockZ()).defaultBlockState(); }
		@Override public Optional<GeologyFamily> familyAt(int y) {
			Block block = rockAt(y).getBlock();
			for (RockFamily candidate : RockFamily.values()) {
				for (BlockState state : config.statesForFamily(candidate)) {
					if (state.getBlock() == block) {
						return family(candidate);
					}
				}
			}
			return Optional.empty();
		}
	}

	private static Optional<GeologyFamily> family(RockFamily family) {
		return family == null ? Optional.empty()
				: Optional.of(GeologyFamily.valueOf(family.name()));
	}

	private static ResourceLocation geomeId(String name) {
		try {
			return name.indexOf(':') >= 0 ? new ResourceLocation(name)
					: new ResourceLocation("orespawn", name.toLowerCase(Locale.ROOT));
		} catch (RuntimeException ignored) {
			return new ResourceLocation("orespawn", "unknown");
		}
	}
}
