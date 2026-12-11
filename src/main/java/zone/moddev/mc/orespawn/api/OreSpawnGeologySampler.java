package zone.moddev.mc.orespawn.api;

import java.util.Locale;
import java.util.Optional;

import zone.moddev.mc.orespawn.OreSpawnConfig.GeologyMode;
import zone.moddev.mc.orespawn.worldgen.BakedGeomeConfig;
import zone.moddev.mc.orespawn.worldgen.Geology;
import zone.moddev.mc.orespawn.worldgen.GeomeGeology;
import zone.moddev.mc.orespawn.worldgen.RockFamily;
import zone.moddev.mc.orespawn.worldgen.WorldGeologyProfile;
import zone.moddev.mc.orespawn.worldgen.WorldGeologyProfileManager;
import zone.moddev.mc.orespawn.worldgen.WorldIds;

import net.minecraft.util.math.BlockPos;
import net.minecraft.util.ResourceLocation;
import net.minecraft.world.biome.Biome;
import net.minecraft.block.Block;
import net.minecraft.block.state.IBlockState;
import net.minecraft.world.WorldServer;

final class OreSpawnGeologySampler implements NaturalTerrainSampler {
	private static final ResourceLocation CYANO_GEOME = new ResourceLocation("orespawn", "cyano");

	private final WorldServer level;
	private final ResourceLocation dimension;
	private final BakedGeomeConfig config;
	private final GeologyMode mode;
	private final GeomeGeology sky;
	private final Geology cyano;
	private GeomeGeology.PredictionCache predictions;
	private zone.moddev.mc.orespawn.worldgen.NaturalFormations.PredictionTiles formationTiles;

	private OreSpawnGeologySampler(WorldServer level) {
		this.level = level;
		dimension = WorldIds.dimension(level);
		config = OreSpawnApi.samplerConfig(level);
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

	static GeologySampler create(WorldServer level) {
		if (!OreSpawnApi.isActiveLevel(level)) {
			throw new IllegalStateException("The level is not part of OreSpawn's active server");
		}
		return new OreSpawnGeologySampler(level);
	}

	@Override public int naturalSurfaceY(int x,int z) {
		return zone.moddev.mc.orespawn.worldgen.NaturalFormations.naturalSurfaceY(level,x,z);
	}
	@Override public ResourceLocation geomeAt(int x,int z,int surfaceY) {
		if (mode == GeologyMode.LEGACY) return CYANO_GEOME;
		Biome biome = level.provider.getBiomeProvider().getBiome(new BlockPos(x,surfaceY,z));
		ResourceLocation id = WorldIds.biome(biome);
		return geomeId(sky.getGeomeName(biome,id == null ? new ResourceLocation("orespawn","unregistered_biome") : id,x,z));
	}
	@Override
	public GeologyColumn sampleColumn(int blockX, int blockZ, int surfaceY) {
		return column(blockX,blockZ,surfaceY,false,false);
	}
	@Override public GeologyColumn naturalColumn(int x,int z){
		return naturalColumn(x,z,false);
	}
	@Override public GeologyColumn naturalColumn(int x,int z,boolean acceleratedHeight){
		if(level.getChunkProvider().chunkGenerator==null||level.getChunkProvider().chunkGenerator.getClass()!=net.minecraft.world.gen.ChunkProviderOverworld.class)return null;
		Class<?> provider=level.provider.getBiomeProvider().getClass();
		if(provider!=net.minecraft.world.biome.BiomeProvider.class&&provider!=net.minecraft.world.biome.BiomeProviderSingle.class)
			return sampleColumn(x,z,naturalSurfaceY(x,z));
		return column(x,z,64,true,acceleratedHeight && mode != GeologyMode.LEGACY);
	}
	private GeologyColumn column(int blockX,int blockZ,int surfaceY,boolean lazy,boolean acceleratedHeight){
		BlockPos position = new BlockPos(blockX, surfaceY, blockZ);
		// Query the dimension's biome provider directly. World#getBiome may obtain a
		// chunk and therefore load or generate neighbouring chunks when a large
		// extension pattern samples a body crossing chunk boundaries.
		Biome biome = level.provider.getBiomeProvider().getBiome(position);
		ResourceLocation biomeId = WorldIds.biome(biome);
		if (biomeId == null) biomeId = new ResourceLocation("orespawn", "unregistered_biome");
		if (mode == GeologyMode.LEGACY) {
			return new CyanoColumn(biomeId, blockX, blockZ, surfaceY,lazy);
		}
		GeomeGeology.ColumnSample sample = sky.sampleColumn(biome, biomeId, blockX, blockZ);
		if(lazy&&formationTiles==null)formationTiles=new zone.moddev.mc.orespawn.worldgen.NaturalFormations.PredictionTiles();
		return zone.moddev.mc.orespawn.worldgen.NaturalFormations.wrap(level,
				new SkyColumn(biomeId, blockX, blockZ, surfaceY, sample,lazy,acceleratedHeight),
				biome,lazy?formationTiles:null,acceleratedHeight);
	}

	private abstract class BaseColumn implements GeologyColumn {
		private final ResourceLocation biome;
		private final int x;
		private final int z;
		private int surfaceY;
		private boolean lazy;
		private final boolean acceleratedHeight;

		BaseColumn(ResourceLocation biome, int x, int z, int surfaceY,boolean lazy,boolean acceleratedHeight) {
			this.lazy=lazy;
			this.biome = biome;
			this.x = x;
			this.z = z;
			this.surfaceY = surfaceY;
			this.acceleratedHeight = acceleratedHeight;
		}

		@Override public ResourceLocation dimension() { return dimension; }
		@Override public ResourceLocation biome() { return biome; }
		@Override public int blockX() { return x; }
		@Override public int blockZ() { return z; }
		@Override public int surfaceY() {
			if(lazy){
				surfaceY=zone.moddev.mc.orespawn.worldgen.NaturalFormations.naturalSurfaceY(level,x,z,acceleratedHeight);
				lazy=false;
			}
			return surfaceY;
		}
	}

	private final class SkyColumn extends BaseColumn {
		private final GeomeGeology.ColumnSample sample;
		private final boolean naturalPrediction;
		private ResourceLocation geome;

		SkyColumn(ResourceLocation biome, int x, int z, int surfaceY, GeomeGeology.ColumnSample sample,boolean lazy,boolean acceleratedHeight) {
			super(biome, x, z, surfaceY,lazy,acceleratedHeight);
			this.sample = sample;
			naturalPrediction = lazy;
		}

		@Override public ResourceLocation geome() { return geome == null ? geome = geomeId(sample.geomeName()) : geome; }
		@Override public IBlockState rockAt(int y) {
			if (!naturalPrediction) return sample.rockAt(y);
			if (predictions == null) predictions = new GeomeGeology.PredictionCache();
			return sample.predictedRockAt(y, predictions);
		}
		@Override public Optional<GeologyFamily> familyAt(int y) { return family(sample.familyAt(y)); }
	}

	private final class CyanoColumn extends BaseColumn {
		CyanoColumn(ResourceLocation biome, int x, int z, int surfaceY,boolean lazy) {
			super(biome, x, z, surfaceY,lazy,false);
		}

		@Override public ResourceLocation geome() { return CYANO_GEOME; }
		@Override public IBlockState rockAt(int y) { return cyano.getStoneAt(blockX(), y, blockZ()).getDefaultState(); }
		@Override public Optional<GeologyFamily> familyAt(int y) {
			Block block = rockAt(y).getBlock();
			for (RockFamily candidate : RockFamily.values()) {
				for (IBlockState state : config.statesForFamily(candidate)) {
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
