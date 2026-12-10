package zone.moddev.mc.orespawn.worldgen;

import zone.moddev.mc.orespawn.util.JsonCopies;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.function.Supplier;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import zone.moddev.mc.orespawn.OreSpawn;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Registry;
import net.minecraft.data.BuiltinRegistries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.Biome.BiomeCategory;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.levelgen.GenerationStep;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.feature.ConfiguredFeature;
import net.minecraft.world.level.levelgen.feature.Feature;
import net.minecraft.world.level.levelgen.feature.FeaturePlaceContext;
import net.minecraft.world.level.levelgen.feature.configurations.NoneFeatureConfiguration;
import net.minecraft.world.level.levelgen.placement.FeatureDecorator;
import net.minecraft.world.level.levelgen.feature.configurations.NoneDecoratorConfiguration;
import net.minecraftforge.event.world.BiomeLoadingEvent;
import net.minecraftforge.registries.ForgeRegistries;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import zone.moddev.mc.orespawn.util.FluidBlocks;

/** One allocation-light feature for all provider-owned underground fluid deposits. */
public final class FluidDepositFeature extends Feature<NoneFeatureConfiguration> {
	private static final Logger LOGGER = LogManager.getLogger();
	public static final FluidDepositFeature FEATURE = new FluidDepositFeature();
	private static final int CHUNK_WIDTH = 16;
	private static final BakedDeposit[] NO_DEPOSITS = new BakedDeposit[0];
	private static final Map<ResourceKey<Level>, BakedDeposit[]> EMPTY_DIMENSIONS = Collections.emptyMap();
	private static final Object CLASSIFIER_LOCK = new Object();

	private static ConfiguredFeature<?, ?> configuredFeature;
    private static Map<String, BakedDeposit> resolvedHostRules = Collections.emptyMap();
	private static volatile Map<ResourceKey<Level>, BakedDeposit[]> depositsByDimension = EMPTY_DIMENSIONS;
	private static volatile Map<ResourceKey<Level>, BakedGeomeConfig> geomeConfigs = Collections.emptyMap();
	private static volatile Map<ResourceKey<Level>, GeomeGeology> classifiers = Collections.emptyMap();
	private static volatile long classifierSeed = Long.MIN_VALUE;
	private static final ThreadLocal<GenerationScratch> GENERATION_SCRATCH =
			ThreadLocal.withInitial(GenerationScratch::new);

	private FluidDepositFeature() {
		super(NoneFeatureConfiguration.CODEC);
		setRegistryName(OreSpawn.MODID, "fluid_deposits");
	}

	public static void registerConfiguredFeature() {
		ResourceLocation id = new ResourceLocation(OreSpawn.MODID, "fluid_deposits");
		configuredFeature = Registry.register(BuiltinRegistries.CONFIGURED_FEATURE, id,
				FEATURE.configured(NoneFeatureConfiguration.INSTANCE)
						.decorated(FeatureDecorator.NOPE.configured(NoneDecoratorConfiguration.INSTANCE)));
		refreshWorldConfig();
	}

	public static void refreshWorldConfig() { refreshWorldConfig(Collections.emptyMap()); }

    static void refreshTagOnlyWorldConfig() { refreshWorldConfig(resolvedHostRules); }

    private static void refreshWorldConfig(Map<String, BakedDeposit> previous) {
		JsonObject profile = WorldGeologyProfileManager.activeProfile().rootCopy();
		Map<String, BakedDeposit> resolved = new HashMap<>();
        depositsByDimension = bakeDeposits(profile, previous, resolved);
        resolvedHostRules = resolved;
		Map<ResourceKey<Level>, BakedGeomeConfig> configs = new HashMap<>();
		for (ResourceKey<Level> dimension : depositsByDimension.keySet()) {
			BakedGeomeConfig config = Level.OVERWORLD.equals(dimension)
					? GeomeConfig.baked() : GeomeConfig.baked(dimension);
			if (config != null) configs.put(dimension, config);
		}
		geomeConfigs = Collections.unmodifiableMap(configs);
		synchronized (CLASSIFIER_LOCK) {
			classifiers = Collections.emptyMap();
			classifierSeed = Long.MIN_VALUE;
		}
		GENERATION_SCRATCH.remove();
	}

	public static void onBiomeLoading(BiomeLoadingEvent event) {
		if (!WorldgenBenchmark.isVanillaBaseline()
				&& event.getCategory() != BiomeCategory.NONE && configuredFeature != null) {
			event.getGeneration().getFeatures(GenerationStep.Decoration.UNDERGROUND_ORES)
					.add(() -> configuredFeature);
		}
	}

	static ConfiguredFeature<?, ?> configuredFeature() {
		return configuredFeature;
	}

	@Override
	public boolean place(FeaturePlaceContext<NoneFeatureConfiguration> context) {
		WorldGenLevel world = context.level();
		ResourceKey<Level> dimension = world.getLevel().dimension();
		BakedDeposit[] deposits = depositsByDimension.getOrDefault(dimension, NO_DEPOSITS);
		if (deposits.length == 0) return false;

		ChunkAccess chunk = world.getChunk(context.origin());
		GenerationScratch scratch = GENERATION_SCRATCH.get();
		ChunkPos chunkPos = chunk.getPos();
		int centerX = chunkPos.getMinBlockX() + 8;
		int centerZ = chunkPos.getMinBlockZ() + 8;
		int surfaceY = chunk.getHeight(Heightmap.Types.WORLD_SURFACE_WG, 8, 8);
		scratch.cursor.set(centerX, surfaceY, centerZ);
		Biome biome = world.getBiome(scratch.cursor);
		ResourceLocation biomeId = world.registryAccess().registryOrThrow(Registry.BIOME_REGISTRY)
				.getKey(biome);
		ResourceKey<Biome> biomeKey = biomeId == null ? null
				: ResourceKey.create(Registry.BIOME_REGISTRY, biomeId);
		BakedGeomeConfig config = geomeConfigs.get(dimension);
		int geome = -1;
		boolean geomeClassified = false;

		boolean changed = false;
		Random random = context.random();
		for (BakedDeposit deposit : deposits) {
			if (!deposit.acceptsBiome(biomeKey)) continue;
			if (!geomeClassified && deposit.usesGeomeWeights && config != null) {
				geome = classifier(dimension, world.getSeed(), config).classifyColumn(
						biome, biomeId, centerX, centerZ, scratch.geomeValues(config.geomeCount()));
				geomeClassified = true;
			}
			double frequency = geome < 0 ? deposit.frequency : deposit.frequency * deposit.geomeWeights[geome];
			int attempts = attemptsForFrequency(random, frequency);
			for (int attempt = 0; attempt < attempts; attempt++) {
				changed |= placeDeposit(world, chunk, random, deposit, geome, config, scratch.cursor);
			}
		}
		if (changed) chunk.setUnsaved(true);
		return changed;
	}

	private static boolean placeDeposit(WorldGenLevel world, ChunkAccess chunk, Random random,
			BakedDeposit deposit,
			int geome, BakedGeomeConfig config, BlockPos.MutableBlockPos cursor) {
		// Keep this random-call order aligned with the original Mineralogy crude-oil feature.
		int radius = randomBetween(random, deposit.minRadius, deposit.maxRadius);
		int verticalRadius = randomBetween(random, deposit.minVerticalRadius, deposit.maxVerticalRadius);
		int dx = random.nextInt(CHUNK_WIDTH);
		int dz = random.nextInt(CHUNK_WIDTH);
		int surface = chunk.getHeight(Heightmap.Types.OCEAN_FLOOR_WG, dx, dz);
		int maxCenterY = Math.min(deposit.maxY,
				surface - 1 - Math.max(deposit.minSolidCover, deposit.minSolidShell) - verticalRadius);
		int minCenterY = Math.max(deposit.minY,
				chunk.getMinBuildHeight() + verticalRadius + deposit.minSolidShell);
		if (maxCenterY < minCenterY) return false;

		int centerX = chunk.getPos().getMinBlockX() + dx;
		int centerY = randomBetween(random, minCenterY, maxCenterY);
		int centerZ = chunk.getPos().getMinBlockZ() + dz;
		int lobes = randomBetween(random, 1, deposit.maxLobes);
		boolean changed = false;
		for (int lobe = 0; lobe < lobes; lobe++) {
			int lobeX = centerX;
			int lobeY = centerY;
			int lobeZ = centerZ;
			if (lobe > 0) {
				lobeX += randomBetween(random, -radius / 2, radius / 2);
				lobeY += randomBetween(random, -verticalRadius, verticalRadius);
				lobeZ += randomBetween(random, -radius / 2, radius / 2);
			}
			int lobeRadius = Math.max(2, radius - random.nextInt(Math.max(1, (radius / 3) + 1)));
			int lobeVerticalRadius = Math.max(1,
					verticalRadius - random.nextInt(Math.max(1, (verticalRadius / 2) + 1)));
			changed |= placeLobe(world, chunk, deposit, geome, config, cursor, lobeX, lobeY, lobeZ,
					lobeRadius, lobeVerticalRadius);
		}
		return changed;
	}

	private static boolean placeLobe(WorldGenLevel world, ChunkAccess chunk, BakedDeposit deposit, int geome,
			BakedGeomeConfig config, BlockPos.MutableBlockPos cursor,
			int centerX, int centerY, int centerZ, int radius, int verticalRadius) {
		int chunkMinX = chunk.getPos().getMinBlockX();
		int chunkMinZ = chunk.getPos().getMinBlockZ();
		int minX = Math.max(chunkMinX, centerX - radius);
		int maxX = Math.min(chunkMinX + CHUNK_WIDTH - 1, centerX + radius);
		int minY = Math.max(chunk.getMinBuildHeight(), centerY - verticalRadius);
		int maxY = Math.min(chunk.getMaxBuildHeight() - 1, centerY + verticalRadius);
		int minZ = Math.max(chunkMinZ, centerZ - radius);
		int maxZ = Math.min(chunkMinZ + CHUNK_WIDTH - 1, centerZ + radius);
		double inverseRadiusSquared = 1.0D / (radius * radius);
		double inverseVerticalRadiusSquared = 1.0D / (verticalRadius * verticalRadius);
		if (!hasSolidEnvelope(world, chunk, deposit, cursor, centerX, centerY, centerZ,
				radius, verticalRadius, minX, maxX, minY, maxY, minZ, maxZ,
				inverseRadiusSquared, inverseVerticalRadiusSquared)) return false;
		boolean changed = false;

		for (int x = minX; x <= maxX; x++) {
			int localX = x - chunkMinX;
			double xDistance = x - centerX;
			for (int z = minZ; z <= maxZ; z++) {
				int localZ = z - chunkMinZ;
				double zDistance = z - centerZ;
				double horizontalShape = ((xDistance * xDistance) + (zDistance * zDistance))
						* inverseRadiusSquared;
				if (horizontalShape > 1.0D) continue;
				int surface = chunk.getHeight(Heightmap.Types.OCEAN_FLOOR_WG, localX, localZ);
				int topLimit = surface - 1 - deposit.minSolidCover;
				for (int y = minY; y <= maxY && y <= topLimit; y++) {
					double yDistance = y - centerY;
					if (horizontalShape + ((yDistance * yDistance) * inverseVerticalRadiusSquared) > 1.0D) {
						continue;
					}
					cursor.set(x, y, z);
					BlockState existing = chunk.getBlockState(cursor);
					if (deposit.accepts(existing, geome, config)) {
						cursor.set(x, y, z);
						// Output was validated while baking; keep a final runtime guard for registry oddities.
						if (deposit.output.getBlock() != Blocks.AIR && !deposit.output.getFluidState().isEmpty()) {
							chunk.setBlockState(cursor, deposit.output, false);
							changed = true;
						}
					}
				}
			}
		}
		return changed;
	}

	private static boolean hasSolidEnvelope(WorldGenLevel world, ChunkAccess chunk,
			BakedDeposit deposit, BlockPos.MutableBlockPos cursor,
			int centerX, int centerY, int centerZ, int radius, int verticalRadius,
			int minX, int maxX, int minY, int maxY, int minZ, int maxZ,
			double inverseRadiusSquared, double inverseVerticalRadiusSquared) {
		for (int x = minX; x <= maxX; x++) {
			for (int z = minZ; z <= maxZ; z++) {
				double xDistance = x - centerX;
				double zDistance = z - centerZ;
				double horizontalShape = ((xDistance * xDistance) + (zDistance * zDistance))
						* inverseRadiusSquared;
				if (horizontalShape > 1.0D) continue;
				for (int y = minY; y <= maxY; y++) {
					if (!insideLobe(chunk, deposit, centerX, centerY, centerZ,
							radius, verticalRadius, x, y, z,
							inverseRadiusSquared, inverseVerticalRadiusSquared)) continue;
					cursor.set(x, y, z);
					if (!isSealingState(world.getBlockState(cursor), deposit.output)) return false;
					if (!sealedBoundary(world, chunk, deposit, cursor, centerX, centerY, centerZ,
							radius, verticalRadius, x, y, z, -1, 0, 0, deposit.minSolidShell,
							inverseRadiusSquared, inverseVerticalRadiusSquared)
							|| !sealedBoundary(world, chunk, deposit, cursor, centerX, centerY, centerZ,
									radius, verticalRadius, x, y, z, 1, 0, 0, deposit.minSolidShell,
									inverseRadiusSquared, inverseVerticalRadiusSquared)
							|| !sealedBoundary(world, chunk, deposit, cursor, centerX, centerY, centerZ,
									radius, verticalRadius, x, y, z, 0, -1, 0, deposit.minSolidShell,
									inverseRadiusSquared, inverseVerticalRadiusSquared)
							|| !sealedBoundary(world, chunk, deposit, cursor, centerX, centerY, centerZ,
									radius, verticalRadius, x, y, z, 0, 1, 0,
									Math.max(deposit.minSolidShell, deposit.minSolidCover),
									inverseRadiusSquared, inverseVerticalRadiusSquared)
							|| !sealedBoundary(world, chunk, deposit, cursor, centerX, centerY, centerZ,
									radius, verticalRadius, x, y, z, 0, 0, -1, deposit.minSolidShell,
									inverseRadiusSquared, inverseVerticalRadiusSquared)
							|| !sealedBoundary(world, chunk, deposit, cursor, centerX, centerY, centerZ,
									radius, verticalRadius, x, y, z, 0, 0, 1, deposit.minSolidShell,
									inverseRadiusSquared, inverseVerticalRadiusSquared)) return false;
				}
			}
		}
		return true;
	}

	private static boolean sealedBoundary(WorldGenLevel world, ChunkAccess chunk,
			BakedDeposit deposit, BlockPos.MutableBlockPos cursor,
			int centerX, int centerY, int centerZ, int radius, int verticalRadius,
			int x, int y, int z, int stepX, int stepY, int stepZ, int thickness,
			double inverseRadiusSquared, double inverseVerticalRadiusSquared) {
		if (thickness == 0 || insideLobe(chunk, deposit, centerX, centerY, centerZ,
				radius, verticalRadius, x + stepX, y + stepY, z + stepZ,
				inverseRadiusSquared, inverseVerticalRadiusSquared)) return true;
		for (int offset = 1; offset <= thickness; offset++) {
			cursor.set(x + (stepX * offset), y + (stepY * offset), z + (stepZ * offset));
			if (!isSealingState(world.getBlockState(cursor), deposit.output)) return false;
		}
		return true;
	}

	private static boolean insideLobe(ChunkAccess chunk, BakedDeposit deposit,
			int centerX, int centerY, int centerZ, int radius, int verticalRadius,
			int x, int y, int z, double inverseRadiusSquared, double inverseVerticalRadiusSquared) {
		int chunkMinX = chunk.getPos().getMinBlockX();
		int chunkMinZ = chunk.getPos().getMinBlockZ();
		if (x < chunkMinX || x >= chunkMinX + CHUNK_WIDTH
				|| z < chunkMinZ || z >= chunkMinZ + CHUNK_WIDTH
				|| y < chunk.getMinBuildHeight() || y >= chunk.getMaxBuildHeight()) return false;
		double xDistance = x - centerX;
		double yDistance = y - centerY;
		double zDistance = z - centerZ;
		double shape = ((xDistance * xDistance) + (zDistance * zDistance)) * inverseRadiusSquared
				+ ((yDistance * yDistance) * inverseVerticalRadiusSquared);
		if (shape > 1.0D) return false;
		int surface = chunk.getHeight(Heightmap.Types.OCEAN_FLOOR_WG,
				x - chunkMinX, z - chunkMinZ);
		return y <= surface - 1 - deposit.minSolidCover;
	}

	static boolean isSealingState(BlockState state, BlockState output) {
		return state.getBlock() == output.getBlock()
				|| (state.getMaterial().blocksMotion() && state.getFluidState().isEmpty());
	}

	private static Map<ResourceKey<Level>, BakedDeposit[]> bakeDeposits(JsonObject profile,
            Map<String, BakedDeposit> previous, Map<String, BakedDeposit> resolved) {
		if (!bool(profile, "place_fluid_deposits", true)
				|| !profile.has("fluid_deposits") || !profile.get("fluid_deposits").isJsonObject()) {
			return EMPTY_DIMENSIONS;
		}
		Map<ResourceLocation, Set<Block>> resolvedTags = new HashMap<>();
		Map<ResourceKey<Level>, List<BakedDeposit>> grouped = new LinkedHashMap<>();
		for (Map.Entry<String, JsonElement> depositEntry
				: profile.getAsJsonObject("fluid_deposits").entrySet()) {
			if (!depositEntry.getValue().isJsonObject()) continue;
			JsonObject deposit = depositEntry.getValue().getAsJsonObject();
			if (!bool(deposit, "enabled", true)) continue;
			Block output = block(string(deposit, "block", ""));
			if (!FluidBlocks.isFluidBlock(output)
					|| !deposit.has("dimensions") || !deposit.get("dimensions").isJsonObject()) {
				LOGGER.warn("Ignoring invalid fluid deposit '{}'", depositEntry.getKey());
				continue;
			}
			for (Map.Entry<String, JsonElement> dimensionEntry
					: deposit.getAsJsonObject("dimensions").entrySet()) {
				if (!dimensionEntry.getValue().isJsonObject()) continue;
				JsonObject rule = dimensionEntry.getValue().getAsJsonObject();
				if (!bool(rule, "enabled", true)) continue;
				ResourceLocation dimensionId = resource(dimensionEntry.getKey());
				if (dimensionId == null) continue;
				ResourceKey<Level> dimension = ResourceKey.create(Registry.DIMENSION_REGISTRY, dimensionId);
				BakedGeomeConfig config = Level.OVERWORLD.equals(dimension)
						? GeomeConfig.baked() : GeomeConfig.baked(dimension);
				String key = depositEntry.getKey() + "|" + dimensionId;
                BakedDeposit baked = previous.get(key);
                Set<Block> explicitHosts = Collections.newSetFromMap(new IdentityHashMap<Block, Boolean>());
                addBlocks(explicitHosts, rule.get("host_blocks"));
                // Retry tag-only hosts without expanding an already working block/family rule.
                if (baked == null || (baked.familyMask == 0 && explicitHosts.isEmpty()))
                    baked = bakeDeposit(output.defaultBlockState(), rule, config, resolvedTags);
				if (baked != null) {
					resolved.put(key, baked);
                    grouped.computeIfAbsent(dimension, ignored -> new ArrayList<>()).add(baked);
				} else {
					LOGGER.warn("Ignoring invalid fluid deposit '{}' in '{}'",
							depositEntry.getKey(), dimensionEntry.getKey());
				}
			}
		}
		Map<ResourceKey<Level>, BakedDeposit[]> result = new HashMap<>();
		for (Map.Entry<ResourceKey<Level>, List<BakedDeposit>> entry : grouped.entrySet()) {
			result.put(entry.getKey(), entry.getValue().toArray(new BakedDeposit[entry.getValue().size()]));
		}
		LOGGER.info("Baked {} fluid deposit definitions across {} dimensions",
				grouped.values().stream().mapToInt(List::size).sum(), result.size());
		return Collections.unmodifiableMap(result);
	}

	private static BakedDeposit bakeDeposit(BlockState output, JsonObject rule, BakedGeomeConfig config,
			Map<ResourceLocation, Set<Block>> resolvedTags) {
		int minY = integer(rule, "min_y", -48);
		int maxY = integer(rule, "max_y", 48);
		double frequency = decimal(rule, "frequency", 0.0D);
		int minRadius = integer(rule, "min_radius", 5);
		int maxRadius = integer(rule, "max_radius", 12);
		int minVertical = integer(rule, "min_vertical_radius", 2);
		int maxVertical = integer(rule, "max_vertical_radius", 5);
		int maxLobes = integer(rule, "max_lobes", 4);
		int cover = integer(rule, "min_solid_cover", 2);
		int shell = integer(rule, "min_solid_shell", 1);
		if (minY > maxY || frequency < 0.0D || frequency > 64.0D
				|| minRadius < 1 || minRadius > maxRadius || maxRadius > 64
				|| minVertical < 1 || minVertical > maxVertical || maxVertical > 64
				|| maxLobes < 1 || maxLobes > 16 || cover < 0 || cover > 64
				|| shell < 0 || shell > 64) return null;

		Set<Block> hosts = Collections.newSetFromMap(new IdentityHashMap<Block, Boolean>());
		addBlocks(hosts, rule.get("host_blocks"));
		addTags(hosts, rule.get("host_tags"), resolvedTags);
		int familyMask = familyMask(rule.get("host_families"));
		if (hosts.isEmpty() && (familyMask == 0 || config == null)) return null;
		int geomeCount = config == null ? 0 : config.geomeCount();
		double[] geomeWeights = new double[geomeCount];
		java.util.Arrays.fill(geomeWeights, 1.0D);
		boolean usesGeomeWeights = config != null && rule.has("geomes")
				&& rule.get("geomes").isJsonObject() && rule.getAsJsonObject("geomes").size() > 0;
		if (usesGeomeWeights) {
			for (Map.Entry<String, JsonElement> entry : rule.getAsJsonObject("geomes").entrySet()) {
				int index = config.geomeIndex(entry.getKey());
				if (index >= 0) geomeWeights[index] = Math.max(0.0D, entry.getValue().getAsDouble());
			}
		}
		Set<ResourceKey<Biome>> included = resolveBiomes(rule, "biome_ids", "biome_dictionary");
		Set<ResourceKey<Biome>> excluded = resolveBiomes(rule, "excluded_biome_ids", "excluded_biome_dictionary");
		return new BakedDeposit(output, minY, maxY, frequency, minRadius, maxRadius,
				minVertical, maxVertical, maxLobes, cover, shell, hosts, familyMask,
				geomeWeights, usesGeomeWeights, included, excluded);
	}

	private static int familyMask(JsonElement element) {
		if (element == null || !element.isJsonArray()) return 0;
		int result = 0;
		for (JsonElement value : element.getAsJsonArray()) {
			try {
				result |= 1 << RockFamily.fromConfigName(value.getAsString()).ordinal();
			} catch (RuntimeException ignored) { }
		}
		return result;
	}

	private static void addBlocks(Set<Block> target, JsonElement element) {
		if (element == null || !element.isJsonArray()) return;
		for (JsonElement value : element.getAsJsonArray()) {
			Block block = block(value.isJsonObject()
					? string(value.getAsJsonObject(), "block", "") : value.getAsString());
			if (block != null && block != Blocks.AIR) target.add(block);
		}
	}

	private static void addTags(Set<Block> target, JsonElement element,
			Map<ResourceLocation, Set<Block>> resolvedTags) {
		if (element == null || !element.isJsonArray()) return;
		for (JsonElement value : element.getAsJsonArray()) {
			ResourceLocation id = resource(value.isJsonObject()
					? string(value.getAsJsonObject(), "tag", "") : value.getAsString());
			if (id == null) continue;
			target.addAll(resolvedTags.computeIfAbsent(id, FluidDepositFeature::resolveTag));
		}
	}

	private static Set<Block> resolveTag(ResourceLocation tag) {
		Set<Block> result = Collections.newSetFromMap(new IdentityHashMap<Block, Boolean>());
		result.addAll(BlockTags.getAllTags().getTagOrEmpty(tag).getValues());
		return result;
	}

	static Set<ResourceKey<Biome>> resolveBiomes(JsonObject rule, String idsKey, String dictionaryKey) {
		Set<ResourceKey<Biome>> result = new HashSet<>();
		if (rule.has(idsKey) && rule.get(idsKey).isJsonArray()) {
			for (JsonElement element : rule.getAsJsonArray(idsKey)) {
				ResourceLocation id = resource(element.getAsString());
				if (id != null) result.add(ResourceKey.create(Registry.BIOME_REGISTRY, id));
			}
		}
		if (rule.has(dictionaryKey) && rule.get(dictionaryKey).isJsonArray()) {
			for (JsonElement element : rule.getAsJsonArray(dictionaryKey)) {
				try {
					result.addAll(net.minecraftforge.common.BiomeDictionary.getBiomes(
							net.minecraftforge.common.BiomeDictionary.Type.getType(element.getAsString())));
				} catch (RuntimeException ignored) { }
			}
		}
		return result;
	}

	private static GeomeGeology classifier(ResourceKey<Level> dimension, long seed,
			BakedGeomeConfig config) {
		Map<ResourceKey<Level>, GeomeGeology> current = classifiers;
		GeomeGeology result = classifierSeed == seed ? current.get(dimension) : null;
		if (result == null) {
			synchronized (CLASSIFIER_LOCK) {
				if (classifierSeed != seed) {
					classifiers = Collections.emptyMap();
					classifierSeed = seed;
				}
				result = classifiers.get(dimension);
				if (result == null) {
					Map<ResourceKey<Level>, GeomeGeology> updated = new HashMap<>(classifiers);
					result = new GeomeGeology(seed, config);
					updated.put(dimension, result);
					classifiers = Collections.unmodifiableMap(updated);
				}
			}
		}
		return result;
	}

	private static int attemptsForFrequency(Random random, double frequency) {
		int attempts = (int) frequency;
		if (random.nextDouble() < frequency - attempts) attempts++;
		return attempts;
	}

	private static int randomBetween(Random random, int min, int max) {
		return max <= min ? min : min + random.nextInt((max - min) + 1);
	}

	private static Block block(String value) {
		ResourceLocation id = resource(value);
		return id == null ? null : ForgeRegistries.BLOCKS.getValue(id);
	}

	private static ResourceLocation resource(String value) {
		try { return new ResourceLocation(value); } catch (RuntimeException ignored) { return null; }
	}

	private static boolean bool(JsonObject json, String key, boolean fallback) {
		try { return json.has(key) ? json.get(key).getAsBoolean() : fallback; }
		catch (RuntimeException ignored) { return fallback; }
	}

	private static int integer(JsonObject json, String key, int fallback) {
		try { return json.has(key) ? json.get(key).getAsInt() : fallback; }
		catch (RuntimeException ignored) { return fallback; }
	}

	private static double decimal(JsonObject json, String key, double fallback) {
		try { return json.has(key) ? json.get(key).getAsDouble() : fallback; }
		catch (RuntimeException ignored) { return fallback; }
	}

	private static String string(JsonObject json, String key, String fallback) {
		try { return json.has(key) ? json.get(key).getAsString() : fallback; }
		catch (RuntimeException ignored) { return fallback; }
	}

	private static final class BakedDeposit {
		final BlockState output;
		final int minY;
		final int maxY;
		final double frequency;
		final int minRadius;
		final int maxRadius;
		final int minVerticalRadius;
		final int maxVerticalRadius;
		final int maxLobes;
		final int minSolidCover;
		final int minSolidShell;
		final Set<Block> hostBlocks;
		final int familyMask;
		final double[] geomeWeights;
		final boolean usesGeomeWeights;
		final Set<ResourceKey<Biome>> includedBiomes;
		final Set<ResourceKey<Biome>> excludedBiomes;

		BakedDeposit(BlockState output, int minY, int maxY, double frequency,
				int minRadius, int maxRadius, int minVerticalRadius, int maxVerticalRadius,
				int maxLobes, int minSolidCover, int minSolidShell,
				Set<Block> hostBlocks, int familyMask,
				double[] geomeWeights, boolean usesGeomeWeights,
				Set<ResourceKey<Biome>> includedBiomes, Set<ResourceKey<Biome>> excludedBiomes) {
			this.output = output;
			this.minY = minY;
			this.maxY = maxY;
			this.frequency = frequency;
			this.minRadius = minRadius;
			this.maxRadius = maxRadius;
			this.minVerticalRadius = minVerticalRadius;
			this.maxVerticalRadius = maxVerticalRadius;
			this.maxLobes = maxLobes;
			this.minSolidCover = minSolidCover;
			this.minSolidShell = minSolidShell;
			this.hostBlocks = hostBlocks;
			this.familyMask = familyMask;
			this.geomeWeights = geomeWeights;
			this.usesGeomeWeights = usesGeomeWeights;
			this.includedBiomes = includedBiomes;
			this.excludedBiomes = excludedBiomes;
		}

		boolean accepts(BlockState state, int geome, BakedGeomeConfig config) {
			if (hostBlocks.contains(state.getBlock())) return true;
			if (config == null || familyMask == 0) return false;
			RockFamily family = config.familyOf(state);
			return family != null && (familyMask & (1 << family.ordinal())) != 0;
		}

		boolean acceptsBiome(ResourceKey<Biome> biome) {
			if (biome == null) return includedBiomes.isEmpty() && excludedBiomes.isEmpty();
			return !excludedBiomes.contains(biome)
					&& (includedBiomes.isEmpty() || includedBiomes.contains(biome));
		}
	}

	private static final class GenerationScratch {
		final BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos();
		private double[] geomeValues = new double[0];
		double[] geomeValues(int count) {
			if (geomeValues.length != count) geomeValues = new double[count];
			return geomeValues;
		}
	}
}
