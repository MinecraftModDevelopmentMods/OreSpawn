package zone.moddev.mc.orespawn.worldgen;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Map.Entry;
import java.util.Optional;
import java.util.Random;
import java.util.Set;
import java.util.function.Supplier;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import zone.moddev.mc.orespawn.OreSpawn;
import zone.moddev.mc.orespawn.api.CompiledOrePattern;
import zone.moddev.mc.orespawn.api.GeologySampler;
import zone.moddev.mc.orespawn.api.OreDimensionSelector;
import zone.moddev.mc.orespawn.api.OreGenerationContext;
import zone.moddev.mc.orespawn.api.OreSpawnApi;
import zone.moddev.mc.orespawn.init.OreSpawnPatterns;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Registry;
import net.minecraft.data.BuiltinRegistries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.server.level.WorldGenRegion;
import net.minecraft.world.level.levelgen.feature.ConfiguredFeature;
import net.minecraft.world.level.levelgen.placement.FeatureDecorator;
import net.minecraft.world.level.levelgen.feature.configurations.NoneFeatureConfiguration;
import net.minecraft.world.level.levelgen.feature.configurations.NoneDecoratorConfiguration;
import net.minecraft.world.level.levelgen.GenerationStep;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.Biome.BiomeCategory;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.levelgen.GenerationStep;
import net.minecraft.world.level.levelgen.feature.ConfiguredFeature;
import net.minecraft.world.level.levelgen.feature.Feature;
import net.minecraft.world.level.levelgen.feature.FeaturePlaceContext;
import net.minecraft.world.level.levelgen.feature.configurations.NoneFeatureConfiguration;
import net.minecraft.world.level.levelgen.placement.FeatureDecorator;
import net.minecraft.world.level.levelgen.feature.configurations.NoneDecoratorConfiguration;
import net.minecraft.world.level.material.Fluid;
import net.minecraftforge.event.world.BiomeLoadingEvent;
import net.minecraftforge.registries.ForgeRegistries;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

/** One dynamic feature for every OreSpawn-managed ore and dimension. */
public final class OreSpawnOreGeneration extends Feature<NoneFeatureConfiguration> {
	/** Send worldgen changes without triggering neighbour updates. */
	private static final int GENERATION_WRITE_FLAGS = 2;
	private static final Logger LOGGER = LogManager.getLogger();
	public static final OreSpawnOreGeneration FEATURE = new OreSpawnOreGeneration();
	private static final BakedOre[] NO_ORES = new BakedOre[0];
	private static final Map<ResourceKey<Level>, BakedOre[]> EMPTY_DIMENSIONS = Collections.emptyMap();
	private static final Object CLASSIFIER_LOCK = new Object();

	private static ConfiguredFeature<?, ?> configuredFeature;
    private static Map<String, BakedOre> resolvedHostRules = Collections.emptyMap();
    private static volatile Map<ResourceKey<Level>, Map<Block, Double>> backgroundGenerationScales = Collections.emptyMap();
    private static volatile Map<ResourceKey<Level>, Map<ResourceLocation, Double>> materialBackgroundGenerationScales = Collections.emptyMap();
	private static volatile Map<ResourceKey<Level>, BakedOre[]> oresByDimension = EMPTY_DIMENSIONS;
	private static volatile Map<ResourceKey<Level>, Set<Block>> vanillaTakeoverOutputs = Collections.emptyMap();
	private static volatile BakedOre[] selectorOres = NO_ORES;
	private static volatile Set<Block> selectorVanillaTakeoverOutputs = Collections.emptySet();
	private static volatile Map<Block, Double> selectorBackgroundGenerationScales = Collections.emptyMap();
	private static volatile Map<ResourceLocation, Double> selectorMaterialBackgroundGenerationScales =
			Collections.emptyMap();
	private static volatile BakedGeomeConfig geomeConfig;
	private static volatile GeomeGeology classifier;
	private static volatile long classifierSeed = Long.MIN_VALUE;
	private static final ThreadLocal<GenerationScratch> GENERATION_SCRATCH =
			ThreadLocal.withInitial(GenerationScratch::new);

	private OreSpawnOreGeneration() {
        super(NoneFeatureConfiguration.CODEC);
		setRegistryName(OreSpawn.MODID, "managed_ores");
	}

	/** Reads the same baked placement budget used by generation without rolling an attempt. */
	public static JsonObject diagnosticRule(ServerLevel level, BlockPos position, ResourceLocation ruleId) {
		ChunkAccess chunk = level.getChunkSource().getChunkNow(position.getX() >> 4, position.getZ() >> 4);
		if (chunk == null) throw new IllegalArgumentException("The target chunk is not loaded");
		ResourceKey<Level> dimension = level.dimension();
		JsonObject result = new JsonObject();
		result.addProperty("rule", ruleId.toString());
		result.addProperty("dimension", dimension.location().toString());
		result.addProperty("at", position.getX() + "," + position.getY() + "," + position.getZ());
		JsonObject root = WorldGeologyProfileManager.activeProfile().rootCopy();
		JsonObject definition = objectOrEmpty(objectOrEmpty(root, "ores"), ruleId.toString());
		if (definition.entrySet().isEmpty()) throw new IllegalArgumentException("Unknown managed ore rule " + ruleId);
		result.addProperty("manage_vanilla_ores", bool(root, "manage_vanilla_ores", false));
		result.addProperty("configured_enabled", bool(definition, "enabled", true));
		result.add("configured_rule", zone.moddev.mc.orespawn.util.JsonCopies.copy(definition));
		JsonObject explicit = objectOrEmpty(definition, "dimensions");
		JsonObject dimensionRule = explicit.has(dimension.location().toString()) ? objectOrEmpty(explicit, dimension.location().toString())
				: selectorAllows(dimension)
						? objectOrEmpty(objectOrEmpty(definition, "dimension_selectors"), OreDimensionSelector.ALL_EXCEPT_NETHER_AND_END.id().toString()) : new JsonObject();
		result.addProperty("configured_dimension_present", !dimensionRule.entrySet().isEmpty());
		result.addProperty("configured_dimension_enabled", !dimensionRule.entrySet().isEmpty() && bool(dimensionRule, "enabled", true));
		JsonObject sourcePolicies = new JsonObject();
		for (Entry<String, JsonElement> policy : objectOrEmpty(root, OreSourcePolicies.SECTION).entrySet()) {
			if (!policy.getValue().isJsonObject()) continue;
			JsonObject value = policy.getValue().getAsJsonObject();
			if (!value.has("candidates") || !value.get("candidates").isJsonArray()) continue;
			for (JsonElement candidate : value.getAsJsonArray("candidates")) {
				if (candidate.isJsonObject() && ruleId.toString().equals(string(candidate.getAsJsonObject(), "source_id", ""))) {
					JsonObject selection = new JsonObject();
					for (String key : new String[]{"mode", "output_mode", "outputs", "placement_sources", "dormant"})
						if (value.has(key)) selection.add(key, zone.moddev.mc.orespawn.util.JsonCopies.copy(value.get(key)));
					sourcePolicies.add(policy.getKey(), selection);
					break;
				}
			}
		}
		result.add("source_policies", sourcePolicies);
		BakedOre selected = null;
		for (BakedOre candidate : oresForDimension(dimension)) {
			if (candidate.ruleId.equals(ruleId)) { selected = candidate; break; }
			for (BakedSource source : candidate.arbitrationSources) if (source.sourceId.equals(ruleId.toString())) selected = candidate;
		}
		result.addProperty("in_effective_placement_budget", selected != null);
		if (selected == null) {
			ResourceLocation outputId = resource(string(definition, "block", ruleId.toString()));
			Block output = outputId == null ? null : ForgeRegistries.BLOCKS.getValue(outputId);
			boolean vanillaOff = !bool(root, "manage_vanilla_ores", false) && output != null
					&& (bool(definition, "native_generation", false) || isImportedVanillaOre(ruleId, output, definition));
			result.addProperty("reason", !bool(definition, "enabled", true) ? "disabled"
					: vanillaOff ? "vanilla_management_off" : "dimension_disabled_invalid_or_not_selected_by_source_policy");
		} else {
			Biome biome = TerrainBiomeLookup.atBlock(chunk.getBiomes(), position.getX(), position.getY(), position.getZ());
			ResourceLocation biomeId = biome == null ? null : level.registryAccess().registryOrThrow(Registry.BIOME_REGISTRY).getKey(biome);
			BlockState host = chunk.getBlockState(position);
			Double chance = selected.explicitHostChance(host);
			RockFamily family = selected.hostConfig.familyOf(host);
			boolean familyMatches = selected.acceptsFamily(host);
			double hostChance = chance == null ? (familyMatches ? 1.0D : 0.0D) : chance;
			double frequency = scaledManagedFrequency(selected.frequency, selected.backgroundController,
					channelBackgroundScale(selected.materialDeclared ? selected.material : null, selected.channel,
							materialBackgroundScale(dimension, selected.materialDeclared ? selected.material : null),
							backgroundScale(dimension, selected.output.getBlock())));
			if (Level.OVERWORLD.equals(dimension) && biome != null) {
				int geome = new GeomeGeology(level.getSeed(), geomeConfig).classifyColumn(biome, biomeId,
						(chunk.getPos().x << 4) + 8, (chunk.getPos().z << 4) + 8, new double[geomeConfig.geomeCount()]);
				frequency *= selected.geomeWeights[geome];
			}
			result.addProperty("placement_source", selected.ruleId.toString());
			result.addProperty("placement_channel", selected.channel.toString());
			result.addProperty("biome_test_uses_chunk_centre", true);
			result.addProperty("biome", String.valueOf(biomeId));
			result.addProperty("biome_matches", biome != null && selected.acceptsBiome(biomeId == null ? null : ResourceKey.create(Registry.BIOME_REGISTRY, biomeId)));
			result.addProperty("height_matches", position.getY() >= selected.minY && position.getY() <= selected.maxY);
			result.addProperty("min_y", selected.minY); result.addProperty("max_y", selected.maxY);
			result.addProperty("min_quantity", selected.minQuantity); result.addProperty("max_quantity", selected.maxQuantity);
			result.addProperty("current_host_state", net.minecraft.commands.arguments.blocks.BlockStateParser.serialize(host));
			result.addProperty("current_host_family", family == null ? "unclassified" : family.name());
			result.addProperty("current_host_chance", hostChance);
			result.addProperty("expected_attempts_per_chunk", frequency);
			result.addProperty("retrogen_rule_enabled", selected.retrogen);
		}
		result.addProperty("limitation", "Eligibility is not a placement prediction. Random geometry, exposure rolls and private extension checks are not evaluated; current blocks do not identify their historical generator.");
		return result;
	}

	public static void registerConfiguredFeatures() {
		ResourceLocation id = new ResourceLocation(OreSpawn.MODID, "managed_ores");
		configuredFeature = Registry.register(BuiltinRegistries.CONFIGURED_FEATURE, id,
				FEATURE.configured(NoneFeatureConfiguration.INSTANCE)
						.decorated(FeatureDecorator.NOPE.configured(NoneDecoratorConfiguration.INSTANCE)));
		VanillaOreFeatureGate.register();
		refreshWorldConfig();
	}

	public static void refreshWorldConfig() {
		refreshWorldConfig(Collections.emptyMap());
	}

	static void refreshTagOnlyWorldConfig() {
		refreshWorldConfig(resolvedHostRules);
	}

	private static void refreshWorldConfig(Map<String, BakedOre> previous) {
		geomeConfig = GeomeConfig.baked();
		Map<String, BakedOre> resolved = new HashMap<>();
		BakedOres baked = bakeOres(WorldGeologyProfileManager.activeProfile().rootCopy(),
				geomeConfig, previous, resolved);
		resolvedHostRules = resolved;
		oresByDimension = baked.byDimension;
		vanillaTakeoverOutputs = baked.vanillaOutputs;
		backgroundGenerationScales = baked.backgroundGenerationScales;
		materialBackgroundGenerationScales = baked.materialBackgroundGenerationScales;
		selectorOres = baked.selectorOres;
		selectorVanillaTakeoverOutputs = baked.selectorVanillaOutputs;
		selectorBackgroundGenerationScales = baked.selectorBackgroundGenerationScales;
		selectorMaterialBackgroundGenerationScales = baked.selectorMaterialBackgroundGenerationScales;
		synchronized (CLASSIFIER_LOCK) {
			classifier = null;
			classifierSeed = Long.MIN_VALUE;
		}
		GENERATION_SCRATCH.remove();
	}

	static boolean takesOverVanillaOre(ResourceKey<Level> dimension, Block output) {
		Set<Block> outputs = vanillaTakeoverOutputs.get(dimension);
		if (outputs == null && selectorAllows(dimension)) outputs = selectorVanillaTakeoverOutputs;
		return !WorldgenBenchmark.isVanillaBaseline() && outputs != null && outputs.contains(output);
	}

	static boolean allowsVanillaOre(ResourceKey<Level> dimension, Block output, long worldSeed,
			int chunkX, int chunkZ) {
		if (takesOverVanillaOre(dimension, output)) return false;
		double scale = backgroundScale(dimension, output);
		if (scale >= 1.0D) return true;
		if (scale <= 0.0D) return false;
		ResourceLocation outputId = ForgeRegistries.BLOCKS.getKey(output);
		return passesBackgroundScale(dimension, outputId, worldSeed, chunkX, chunkZ, scale);
	}

	static boolean passesBackgroundScale(ResourceKey<Level> dimension, ResourceLocation outputId,
			long worldSeed, int chunkX, int chunkZ, double scale) {
		if (scale >= 1.0D) return true;
		if (scale <= 0.0D) return false;
		long identity = ((long) dimension.location().toString().hashCode() << 32)
				^ (outputId == null ? 0L : outputId.toString().hashCode() & 0xFFFFFFFFL);
		long chunk = ((long) chunkX & 0xFFFFFFFFL) | (((long) chunkZ & 0xFFFFFFFFL) << 32);
		long value = mix(worldSeed, chunk, identity);
		double sample = (double) (value >>> 11) * 0x1.0p-53;
		return sample < scale;
	}

	static boolean hasManagedOres(ResourceKey<Level> dimension) {
		return oresForDimension(dimension).length != 0;
	}

	public static void onBiomeLoading(BiomeLoadingEvent event) {
		VanillaOreFeatureGate.wrapVanillaOres(event);
		if (!WorldgenBenchmark.isVanillaBaseline()
				&& event.getCategory() != BiomeCategory.NONE && configuredFeature != null) {
			event.getGeneration().getFeatures(GenerationStep.Decoration.UNDERGROUND_ORES)
					.add(() -> configuredFeature);
		}
	}
	@Override
	public boolean place(FeaturePlaceContext<NoneFeatureConfiguration> context) {
		WorldGeologyProfileManager.resolveFreshPoliciesBeforeGeneration();
		WorldGenLevel world = context.level();
		ResourceKey<Level> dimension = world.getLevel().dimension();
		BakedOre[] ores = oresForDimension(dimension);
		if (ores.length == 0) {
			return false;
		}

		ChunkAccess chunk = world.getChunk(context.origin());
		GenerationScratch scratch = GENERATION_SCRATCH.get();
		setCenter(scratch.cursor, chunk);
		Biome biome = world.getBiome(scratch.cursor);
		ResourceLocation biomeId = world.registryAccess().registryOrThrow(Registry.BIOME_REGISTRY).getKey(biome);
		boolean changed = generateChunk((ServerLevel) world.getLevel(), world, chunk, biome, biomeId, dimension,
				world.getSeed(), context.random(), ores, false, scratch);
		if (world.getLevel() instanceof ServerLevel) {
			OreRetrogenManager.markGenerated((ServerLevel) world.getLevel(), chunk.getPos());
		}
		return changed;
	}

	static boolean retrogen(ServerLevel level, LevelChunk chunk) {
		ResourceKey<Level> dimension = level.dimension();
		BakedOre[] ores = oresForDimension(dimension);
		if (ores.length == 0) return false;
		long seed = mix(level.getSeed(), chunk.getPos().toLong(),
				WorldGeologyProfileManager.activeProfile().generationRevision());
		GenerationScratch scratch = GENERATION_SCRATCH.get();
		setCenter(scratch.cursor, chunk);
		Biome biome = level.getBiome(scratch.cursor);
		ResourceLocation biomeId = level.registryAccess().registryOrThrow(Registry.BIOME_REGISTRY).getKey(biome);
		return generateChunk(level, null, chunk, biome, biomeId, dimension, level.getSeed(),
				new Random(seed), ores, true, scratch);
	}

	private static void setCenter(BlockPos.MutableBlockPos cursor, ChunkAccess chunk) {
		ChunkPos chunkPos = chunk.getPos();
		cursor.set(chunkPos.getMinBlockX() + 8,
				Math.max(chunk.getMinBuildHeight(), 0), chunkPos.getMinBlockZ() + 8);
	}

	private static boolean generateChunk(ServerLevel level, WorldGenLevel world, ChunkAccess chunk, Biome biome,
			ResourceLocation biomeId,
			ResourceKey<Level> dimension, long worldSeed, Random random, BakedOre[] ores,
			boolean retrogenOnly, GenerationScratch scratch) {
		ChunkPos chunkPos = chunk.getPos();
		int centerX = chunkPos.getMinBlockX() + 8;
		int centerZ = chunkPos.getMinBlockZ() + 8;
		Optional<GeologySampler> geologySampler = scratch.geologySampler(level, dimension);
		int geome = -1;
		if (Level.OVERWORLD.equals(dimension)) {
			geome = classifier(worldSeed).classifyColumn(biome, biomeId, centerX, centerZ,
					scratch.geomeValues(geomeConfig.geomeCount()));
		}

		boolean changed = false;
		for (BakedOre ore : ores) {
			if (retrogenOnly && !ore.retrogen) continue;
			if (!ore.acceptsBiome(biomeId == null ? null : ResourceKey.create(Registry.BIOME_REGISTRY, biomeId))) {
				continue;
			}
			ResourceLocation scalingMaterial = ore.materialDeclared ? ore.material : null;
			double scale = channelBackgroundScale(scalingMaterial, ore.channel,
					materialBackgroundScale(dimension, scalingMaterial),
					backgroundScale(dimension, ore.output.getBlock()));
			double frequency = scaledManagedFrequency(ore.frequency, ore.backgroundController, scale);
			if (geome >= 0) {
				frequency *= ore.geomeWeights[geome];
			}
			int attempts = attemptsForFrequency(random, frequency);
			for (int attempt = 0; attempt < attempts; attempt++) {
				changed |= placeAttempt(world, chunk, random, ore, geome, dimension,
						worldSeed, attempt, geologySampler, scratch);
			}
		}
		if (changed) {
			markChanged(chunk);
		}
		return changed;
	}

	private static long mix(long seed, long chunk, long revision) {
		long value = seed ^ (chunk * 0x9E3779B97F4A7C15L) ^ (revision * 0xBF58476D1CE4E5B9L);
		value ^= value >>> 30;
		value *= 0xBF58476D1CE4E5B9L;
		value ^= value >>> 27;
		value *= 0x94D049BB133111EBL;
		return value ^ (value >>> 31);
	}

	static long ordinaryOutputIdentity(ChunkPos chunk, int attemptIndex,
			ResourceLocation ruleId, ResourceLocation channel) {
		return mix(chunkKey(chunk), attemptIndex,
				((long) ruleId.hashCode() << 32) ^ (channel.hashCode() & 0xFFFFFFFFL));
	}

	static double outputSelectionSample(long worldSeed, ResourceKey<Level> dimension,
			ResourceLocation material, ResourceLocation channel, long outputIdentity) {
		long value = mix(worldSeed, outputIdentity,
				((long) material.hashCode() << 32)
						^ (channel.hashCode() & 0xFFFFFFFFL) ^ dimension.location().hashCode());
		return (double) (value >>> 11) * 0x1.0p-53;
	}

	private static boolean placeAttempt(WorldGenLevel world, ChunkAccess chunk, Random random,
			BakedOre ore, int geome, ResourceKey<Level> dimension, long worldSeed,
			int attemptIndex,
			Optional<GeologySampler> geologySampler,
			GenerationScratch scratch) {
		int minY = Math.max(ore.minY, chunk.getMinBuildHeight());
		int maxY = Math.min(ore.maxY, chunk.getMaxBuildHeight() - 1);
		if (maxY < minY) {
			return false;
		}
		int x = chunk.getPos().getMinBlockX() + random.nextInt(16);
		int y = ore.heightDistribution.sample(random, minY, maxY);
		int z = chunk.getPos().getMinBlockZ() + random.nextInt(16);
		int quantity = sampleQuantity(random, ore.minQuantity, ore.maxQuantity);
		scratch.patternContext.initialize(world, chunk, random, ore, geome, dimension, worldSeed,
				attemptIndex, geologySampler, x, y, z, minY, maxY, quantity);
		return ore.pattern.place(scratch.patternContext);
	}

	static int sampleQuantity(Random random, int minQuantity, int maxQuantity) {
		return minQuantity == maxQuantity ? minQuantity
				: minQuantity + random.nextInt(maxQuantity - minQuantity + 1);
	}

	static boolean selectorAllows(ResourceKey<Level> dimension) {
		return !Level.NETHER.equals(dimension) && !Level.END.equals(dimension);
	}

	static <T> T selectRule(Map<ResourceKey<Level>, T> explicit,
			Set<ResourceKey<Level>> explicitDimensions, T selector, ResourceKey<Level> dimension) {
		return explicitDimensions.contains(dimension) ? explicit.get(dimension)
				: selectorAllows(dimension) ? selector : null;
	}

	private static BakedOre[] oresForDimension(ResourceKey<Level> dimension) {
		BakedOre[] exact = oresByDimension.get(dimension);
		return exact != null ? exact : selectorAllows(dimension) ? selectorOres : NO_ORES;
	}

	private static Map<Block, Double> scalesForDimension(ResourceKey<Level> dimension) {
		Map<Block, Double> exact = backgroundGenerationScales.get(dimension);
		return exact != null ? exact
				: selectorAllows(dimension) ? selectorBackgroundGenerationScales : Collections.emptyMap();
	}

	private static double backgroundScale(ResourceKey<Level> dimension, Block output) {
		Double scale = scalesForDimension(dimension).get(output);
		return scale == null ? 1.0D : scale.doubleValue();
	}

	private static double materialBackgroundScale(ResourceKey<Level> dimension, ResourceLocation material) {
		if (material == null) return 1.0D;
		Map<ResourceLocation, Double> exact = materialBackgroundGenerationScales.get(dimension);
		if (exact == null && selectorAllows(dimension)) exact = selectorMaterialBackgroundGenerationScales;
		Double scale = exact == null ? null : exact.get(material);
		return scale == null ? 1.0D : scale.doubleValue();
	}

	private static boolean insideChunk(ChunkAccess chunk, int x, int y, int z) {
		ChunkPos pos = chunk.getPos();
		return x >= pos.getMinBlockX() && x <= pos.getMaxBlockX()
				&& z >= pos.getMinBlockZ() && z <= pos.getMaxBlockZ()
				&& y >= chunk.getMinBuildHeight() && y < chunk.getMaxBuildHeight();
	}

	static boolean insideChunk(ChunkPos pos, int x, int y, int z) {
		return x >= pos.getMinBlockX() && x <= pos.getMaxBlockX()
				&& z >= pos.getMinBlockZ() && z <= pos.getMaxBlockZ()
				&& y >= 0 && y < 256;
	}

	private static BakedOres bakeOres(JsonObject profile, BakedGeomeConfig config,
            Map<String, BakedOre> previous, Map<String, BakedOre> resolved) {
		if (!profile.has("ores") || !profile.get("ores").isJsonObject()) {
			return BakedOres.EMPTY;
		}
		boolean manageVanillaOres = bool(profile, "manage_vanilla_ores", false);
		Map<ResourceLocation, Set<Block>> resolvedTags = new HashMap<>();
		List<BakedOreRule> rules = new ArrayList<>();
		Map<String, BakedOutputBundle> outputBundles = new LinkedHashMap<>();
		Set<ResourceKey<Level>> explicitDimensions = new HashSet<>();
		for (Entry<String, JsonElement> oreEntry : profile.getAsJsonObject("ores").entrySet()) {
			if (!oreEntry.getValue().isJsonObject()) {
				continue;
			}
			JsonObject oreJson = oreEntry.getValue().getAsJsonObject();
			boolean oreEnabled = bool(oreJson, "enabled", true);
			boolean nativeGeneration = bool(oreJson, "native_generation", false);
			boolean retrogen = bool(oreJson, "retrogen", true);
			boolean suppressVanilla = nativeGeneration || bool(oreJson, "suppress_vanilla", false);
			ResourceLocation oreId = resource(string(oreJson, "block", oreEntry.getKey()));
			Block output = oreId == null ? null : ForgeRegistries.BLOCKS.getValue(oreId);
			JsonObject dimensions = objectOrEmpty(oreJson, "dimensions");
			JsonObject selectors = objectOrEmpty(oreJson, "dimension_selectors");
			if (output == null || output == Blocks.AIR || (dimensions.entrySet().size() == 0 && selectors.entrySet().size() == 0)) {
				reportBakeProblem("Ignoring invalid OreSpawn-managed ore '{}'", oreEntry.getKey());
				continue;
			}
			BlockState outputState = state(output, integer(oreJson, "metadata", 0));
			BlockState deepOutput = blockState(oreJson, "deep_output", "deep_output_metadata", outputState);
			if (deepOutput == null) {
				reportBakeProblem("Ignoring OreSpawn-managed ore '{}' because its deep output is invalid",
						oreEntry.getKey());
				continue;
			}
			int deepOutputMaxY = integer(oreJson, "deep_output_max_y", -1);
			BakedOutput[] outputs = bakeOutputs(oreJson, outputState);
			// Omitted deep settings leave the weighted outputs in charge.
			if (!oreJson.has("deep_output") && !oreJson.has("deep_output_max_y")) {
				for (BakedOutput candidate : outputs) {
					if (candidate.state != outputState) { deepOutput = null; break; }
				}
			}
			ResourceLocation ruleId = resource(oreEntry.getKey());
			if (ruleId == null) ruleId = oreId;
			outputBundles.put(ruleId.toString(), new BakedOutputBundle(
					outputState, deepOutput, deepOutputMaxY, outputs));
			boolean importedVanilla = !nativeGeneration && isImportedVanillaOre(ruleId, output, oreJson);
			// Keep imported settings, but leave their vanilla ores alone while management is off.
			if (!oreEnabled || (!manageVanillaOres && (nativeGeneration || importedVanilla))) continue;
			ResourceLocation material = OreSourcePolicies.material(profile, oreJson,
					output);
			boolean materialDeclared = resource(string(oreJson, "material", "")) != null;
			BakedOreRule rule = new BakedOreRule(ruleId, output, material, materialDeclared,
					manageVanillaOres && (importedVanilla || suppressVanilla), nativeGeneration, importedVanilla);

			for (Entry<String, JsonElement> dimensionEntry : dimensions.entrySet()) {
				ResourceLocation dimensionId = resource(dimensionEntry.getKey());
				if (dimensionId == null) {
					reportBakeProblem("Ignoring invalid dimension '{}' for OreSpawn-managed ore '{}'",
							dimensionEntry.getKey(), oreEntry.getKey());
					continue;
				}
				ResourceKey<Level> dimensionKey = ResourceKey.create(Registry.DIMENSION_REGISTRY, dimensionId);
				rule.explicitDimensions.add(dimensionKey);
				explicitDimensions.add(dimensionKey);
				if (!dimensionEntry.getValue().isJsonObject()) {
					continue;
				}
				JsonObject dimension = dimensionEntry.getValue().getAsJsonObject();
				if (!bool(dimension, "enabled", true)) {
					continue;
				}
				BakedGeomeConfig dimensionConfig = GeomeConfig.baked(dimensionKey);
				if (dimensionConfig == null) dimensionConfig = config;
				BakedOre baked = bakeOre(ruleId, material, materialDeclared, dimensionId,
						outputState, deepOutput,
						deepOutputMaxY, outputs, dimension, dimensionConfig, resolvedTags, retrogen, previous.get(ruleId + "|" + dimensionId));
				if (baked != null) {
					resolved.put(ruleId + "|" + dimensionId, baked);
                    rule.explicit.put(dimensionKey, baked);
				} else {
					reportBakeProblem("Ignoring invalid placement rule for OreSpawn-managed ore '{}' in '{}'",
							oreEntry.getKey(), dimensionEntry.getKey());
				}
			}
			for (Entry<String, JsonElement> selectorEntry : selectors.entrySet()) {
				ResourceLocation selectorId = resource(selectorEntry.getKey());
				if (selectorId == null
						|| !OreDimensionSelector.ALL_EXCEPT_NETHER_AND_END.id().equals(selectorId)) {
					reportBakeProblem("Ignoring unknown dimension selector '{}' for OreSpawn-managed ore '{}'",
							selectorEntry.getKey(), oreEntry.getKey());
					continue;
				}
				if (!selectorEntry.getValue().isJsonObject()) continue;
				JsonObject selector = selectorEntry.getValue().getAsJsonObject();
				if (!bool(selector, "enabled", true)) continue;
				rule.selector = bakeOre(ruleId, material, materialDeclared, selectorId,
						outputState, deepOutput,
						deepOutputMaxY, outputs, selector, config, resolvedTags, retrogen, previous.get(ruleId + "|" + selectorId));
				if (rule.selector == null) {
					reportBakeProblem("Ignoring invalid selector rule for OreSpawn-managed ore '{}'",
							oreEntry.getKey());
				}
			}
			rules.add(rule);
		}

		Map<ResourceKey<Level>, BakedOre[]> result = new HashMap<>();
		Map<ResourceKey<Level>, Set<Block>> vanillaOutputs = new HashMap<>();
        Map<ResourceKey<Level>, Map<Block, Double>> generationScales = new HashMap<>();
        Map<ResourceKey<Level>, Map<ResourceLocation, Double>> materialScales = new HashMap<>();
		for (ResourceKey<Level> dimension : explicitDimensions) {
			List<BakedOre> combined = new ArrayList<>();
			Set<Block> suppressed = Collections.newSetFromMap(new IdentityHashMap<Block, Boolean>());
			Map<Block, Double> scales = new IdentityHashMap<>();
			Map<ResourceLocation, Double> semanticScales = new HashMap<>();
			for (BakedOreRule rule : rules) {
				BakedOre selected = selectRule(rule.explicit, rule.explicitDimensions,
						rule.selector, dimension);
				if (selected != null) {
					combined.add(selected);
					if (rule.suppressVanilla) suppressed.add(rule.output);
					if (selected.backgroundController) {
						mergeBackgroundScale(scales, rule.output, selected.backgroundGenerationScale);
						if (rule.materialDeclared) mergeBackgroundScale(semanticScales,
								rule.material, selected.backgroundGenerationScale);
					}
				}
			}
			combined = arbitrate(profile, combined, outputBundles);
			combined = preferImportedVanilla(rules, combined);
			result.put(dimension, combined.toArray(new BakedOre[combined.size()]));
			vanillaOutputs.put(dimension, Collections.unmodifiableSet(suppressed));
			generationScales.put(dimension, Collections.unmodifiableMap(scales));
			materialScales.put(dimension, Collections.unmodifiableMap(semanticScales));
		}
		List<BakedOre> selectorList = new ArrayList<>();
		Set<Block> selectorOutputs = Collections.newSetFromMap(new IdentityHashMap<Block, Boolean>());
		Map<Block, Double> selectorScales = new IdentityHashMap<>();
		Map<ResourceLocation, Double> selectorMaterialScales = new HashMap<>();
		for (BakedOreRule rule : rules) {
			if (rule.selector == null) continue;
			selectorList.add(rule.selector);
			if (rule.suppressVanilla) selectorOutputs.add(rule.output);
			if (rule.selector.backgroundController) {
				mergeBackgroundScale(selectorScales, rule.output,
						rule.selector.backgroundGenerationScale);
				if (rule.materialDeclared) mergeBackgroundScale(selectorMaterialScales,
						rule.material, rule.selector.backgroundGenerationScale);
			}
		}
		selectorList = arbitrate(profile, selectorList, outputBundles);
		selectorList = preferImportedVanilla(rules, selectorList);
		BakedOre[] selectorResult = selectorList.toArray(new BakedOre[selectorList.size()]);
		LOGGER.info("Baked {} OreSpawn-managed ore definitions across {} dimensions",
				rules.size(), result.size());
		Map<ResourceKey<Level>, Set<Block>> immutableVanillaOutputs = new LinkedHashMap<>();
		for (Entry<ResourceKey<Level>, Set<Block>> entry : vanillaOutputs.entrySet()) {
			immutableVanillaOutputs.put(entry.getKey(), Collections.unmodifiableSet(entry.getValue()));
		}
		return new BakedOres(Collections.unmodifiableMap(result),
				Collections.unmodifiableMap(immutableVanillaOutputs),
				Collections.unmodifiableMap(generationScales),
				Collections.unmodifiableMap(materialScales), selectorResult,
				Collections.unmodifiableSet(selectorOutputs),
				Collections.unmodifiableMap(selectorScales),
				Collections.unmodifiableMap(selectorMaterialScales));
	}

	static boolean isImportedVanillaOre(ResourceLocation ruleId, Block output, JsonObject ore) {
		// A provider-aware import may keep the provider's modern ID instead of a legacy path.
		if (ruleId == null || (!ruleId.getPath().startsWith("legacy/")
				&& !"legacy".equals(string(ore, "source_mod", "")))) return false;

		return output == Blocks.COAL_ORE || output == Blocks.IRON_ORE || output == Blocks.GOLD_ORE
				|| output == Blocks.REDSTONE_ORE || output == Blocks.LAPIS_ORE
				|| output == Blocks.DIAMOND_ORE || output == Blocks.EMERALD_ORE || output == Blocks.NETHER_QUARTZ_ORE;
	}

	private static List<BakedOre> preferImportedVanilla(List<BakedOreRule> rules, List<BakedOre> ores) {
		Map<ResourceLocation, BakedOreRule> definitions = new HashMap<>();
		for (BakedOreRule rule : rules) definitions.put(rule.ruleId, rule);

		Set<Block> outputs = Collections.newSetFromMap(new IdentityHashMap<Block, Boolean>());
		for (BakedOre ore : ores) {
			BakedOreRule rule = definitions.get(ore.ruleId);
			if (rule != null && rule.importedVanilla) outputs.add(rule.output);
		}
		if (outputs.isEmpty()) return ores;

		// Apply saved Ore Sources choices first, then remove any duplicate modern defaults.
		List<BakedOre> result = new ArrayList<>();
		for (BakedOre ore : ores) {
			BakedOreRule rule = definitions.get(ore.ruleId);
			if (rule == null || !rule.nativeGeneration || !outputs.contains(rule.output)) result.add(ore);
		}
		return result;
	}

	private static List<BakedOre> arbitrate(JsonObject profile, List<BakedOre> original,
			Map<String, BakedOutputBundle> outputBundles) {
		if (!profile.has(OreSourcePolicies.SECTION)
				|| !profile.get(OreSourcePolicies.SECTION).isJsonObject()) return original;
		JsonObject policies = profile.getAsJsonObject(OreSourcePolicies.SECTION);
		Map<String, List<BakedOre>> groups = new LinkedHashMap<>();
		for (BakedOre ore : original) {
			if (ore.material != null) groups.computeIfAbsent(
					OreSourcePolicies.key(ore.material, ore.policyDomain),
					ignored -> new ArrayList<>()).add(ore);
		}
		Map<String, List<BakedOre>> replacements = new HashMap<>();
		for (Entry<String, List<BakedOre>> entry : groups.entrySet()) {
			BakedOre first = entry.getValue().get(0);
			String key = entry.getKey();
			if (!policies.has(key) || !policies.get(key).isJsonObject()) continue;
			JsonObject policy = policies.getAsJsonObject(key);
			if (!"consolidated".equals(string(policy, "mode", "keep_separate"))) continue;
			Map<String, Double> weights = positiveWeights(objectOrEmpty(policy, "outputs"));
			List<BakedSource> sources = new ArrayList<>();
			Set<String> sourceIds = new HashSet<>();
			for (Entry<String, Double> selectedOutput : weights.entrySet()) {
				BakedOutputBundle bundle = outputBundles.get(selectedOutput.getKey());
				if (bundle == null) bundle = candidateBundle(policy, selectedOutput.getKey());
				if (bundle != null && sourceIds.add(selectedOutput.getKey())) {
					sources.add(new BakedSource(selectedOutput.getKey(), bundle,
							selectedOutput.getValue().doubleValue()));
				}
			}
			if (sources.isEmpty()) {
				replacements.put(key, Collections.emptyList());
				continue;
			}
			Map<ResourceLocation, ResourceLocation> available = new LinkedHashMap<>();
			for (BakedOre candidate : entry.getValue()) available.put(candidate.ruleId, candidate.channel);
			Map<ResourceLocation, ResourceLocation> placements = selectedPlacementRules(
					profile, first.material, first.policyDomain, available);
			List<BakedOre> selected = new ArrayList<>();
			for (Entry<ResourceLocation, ResourceLocation> placement : placements.entrySet()) {
				ResourceLocation source = placement.getValue();
				ResourceLocation channel = available.get(source);
				for (BakedOre candidate : entry.getValue()) {
					if (channel.equals(candidate.channel) && source.equals(candidate.ruleId)) {
						selected.add(candidate.withSources(sources));
						break;
					}
				}
			}
			replacements.put(key, selected);
		}
		if (replacements.isEmpty()) return original;
		List<BakedOre> result = new ArrayList<>();
		Set<String> emitted = new HashSet<>();
		for (BakedOre ore : original) {
			String groupKey = ore.material == null ? null
					: OreSourcePolicies.key(ore.material, ore.policyDomain);
			List<BakedOre> replacement = groupKey == null ? null : replacements.get(groupKey);
			if (replacement == null) result.add(ore);
			else if (emitted.add(groupKey)) result.addAll(replacement);
		}
		return result;
	}

	/** Returns null for the behaviour-preserving separate mode. */
	static Map<ResourceLocation, ResourceLocation> selectedPlacementRules(JsonObject profile,
			ResourceLocation material, ResourceLocation domain,
			Map<ResourceLocation, ResourceLocation> availableSourceChannels) {
		if (!profile.has(OreSourcePolicies.SECTION)
				|| !profile.get(OreSourcePolicies.SECTION).isJsonObject()) return null;
		JsonObject policies = profile.getAsJsonObject(OreSourcePolicies.SECTION);
		String key = OreSourcePolicies.key(material, domain);
		if (!policies.has(key) || !policies.get(key).isJsonObject()) return null;
		JsonObject policy = policies.getAsJsonObject(key);
		if (!"consolidated".equals(string(policy, "mode", "keep_separate"))) return null;
		Map<ResourceLocation, ResourceLocation> result = new LinkedHashMap<>();
		JsonObject placements = objectOrEmpty(policy, "placement_sources");

		for (Entry<String, JsonElement> placement : placements.entrySet()) {
			ResourceLocation channel = resource(placement.getKey());
			ResourceLocation source;
			try { source = resource(placement.getValue().getAsString()); }
			catch (RuntimeException invalid) { continue; }

			if (channel == null || source == null) {
				continue;
			}

			ResourceLocation currentChannel = availableSourceChannels.get(source);
			boolean retainedAlias = !placements.has(OreSourcePolicies.STANDARD.toString())
					&& legacyChannelSelection(profile, source, domain, channel, currentChannel);

			if (channel.equals(currentChannel) || retainedAlias) {
				result.put(channel, source);
			}
		}
		return Collections.unmodifiableMap(result);
	}

	private static boolean legacyChannelSelection(JsonObject profile, ResourceLocation source,
			ResourceLocation domain, ResourceLocation savedChannel, ResourceLocation currentChannel) {
		if (!OreSourcePolicies.STANDARD.equals(currentChannel)
				|| !OreSourcePolicies.STANDARD.equals(OreSourcePolicies.patternChannel(savedChannel))) {
			return false;
		}

		JsonObject ore = objectOrEmpty(objectOrEmpty(profile, "ores"), source.toString());
		JsonObject dimensions = objectOrEmpty(ore, "dimensions");
		JsonObject placement = dimensions.has(domain.toString())
				? objectOrEmpty(dimensions, domain.toString())
				: objectOrEmpty(objectOrEmpty(ore, "dimension_selectors"), domain.toString());

		// Honour the old inferred name without changing a saved selection. A newer
		// explicit channel or standard-channel choice must not fall back to this alias.
		if (placement.has("placement_channel")) {
			return false;
		}

		JsonObject pattern = objectOrEmpty(placement, "pattern");
		ResourceLocation oldChannel = resource(pattern.has("type")
				? string(pattern, "type", "") : string(placement, "pattern", ""));
		return savedChannel.equals(oldChannel);
	}

	static int weightedIndex(double sample, double... weights) {
		double total = 0.0D;
		for (double weight : weights) if (Double.isFinite(weight) && weight > 0.0D) total += weight;
		if (total <= 0.0D) return -1;
		double choice = weightedChoice(sample, total);
		int last = -1;
		for (int index = 0; index < weights.length; index++) {
			double weight = weights[index];
			if (!Double.isFinite(weight) || weight <= 0.0D) continue;
			last = index;
			choice -= weight;
			if (choice < 0.0D) return index;
		}
		return last;
	}

	private static double weightedChoice(double sample, double total) {
		return Math.max(0.0D, Math.min(Math.nextDown(1.0D), sample)) * total;
	}

	private static Map<String, Double> positiveWeights(JsonObject values) {
		Map<String, Double> result = new LinkedHashMap<>();
		for (Entry<String, JsonElement> entry : values.entrySet()) {
			try {
				double value = entry.getValue().getAsDouble();
				if (Double.isFinite(value) && value > 0.0D) result.put(entry.getKey(), value);
			} catch (RuntimeException ignored) { }
		}
		return result;
	}

	private static BakedOutputBundle candidateBundle(JsonObject policy, String sourceId) {
		if (!policy.has("candidates") || !policy.get("candidates").isJsonArray()) return null;
		for (JsonElement element : policy.getAsJsonArray("candidates")) {
			if (!element.isJsonObject()) continue;
			JsonObject candidate = element.getAsJsonObject();
			if (!sourceId.equals(string(candidate, "source_id", ""))
					|| !bool(candidate, "loaded", false)
					|| bool(candidate, "enrichment", false)) continue;
			ResourceLocation id = resource(string(candidate, "registry_id", ""));
			Block block = id == null ? null : ForgeRegistries.BLOCKS.getValue(id);
			if (block == null || block == Blocks.AIR) return null;
			BlockState state = state(block, integer(candidate, "metadata", 0));
			return new BakedOutputBundle(state, state, -1,
					new BakedOutput[] { new BakedOutput(state, 1.0D,
							Integer.MIN_VALUE, Integer.MAX_VALUE) });
		}
		return null;
	}

	private static void reportBakeProblem(String message, Object... arguments) {
		// Loading invokes provisional bakes before the server's registries and
		// data-pack tags are authoritative. Keep diagnostics available at debug
		// level then, but warn once the server-thread bake can make a real
		// validity decision.
		if (WorldGeologyProfileManager.activeServer() == null || WorldGeologyProfileManager.worldTagsPending()) {
			LOGGER.debug(message, arguments);
		} else {
			LOGGER.warn(message, arguments);
		}
	}

	static ConfiguredFeature<?, ?> configuredFeature() {
		return configuredFeature;
	}

	static double scaledManagedFrequency(double frequency, boolean controller, double scale) {
		return controller ? frequency : frequency * scale;
	}

	static double channelBackgroundScale(ResourceLocation material, ResourceLocation channel,
			double materialScale, double legacyBlockScale) {
		if (material == null) return legacyBlockScale;
		return OreSourcePolicies.STANDARD.equals(channel) ? materialScale : 1.0D;
	}

	static <T> void mergeBackgroundScale(Map<T, Double> scales, T output, double scale) {
		Double previous = scales.get(output);
		if (previous == null || scale < previous.doubleValue()) scales.put(output, scale);
	}

	private static JsonObject objectOrEmpty(JsonObject root, String key) {
		return root.has(key) && root.get(key).isJsonObject() ? root.getAsJsonObject(key) : new JsonObject();
	}

	private static BakedOre bakeOre(ResourceLocation ruleId, ResourceLocation material,
			boolean materialDeclared, ResourceLocation policyDomain,
			BlockState output, BlockState deepOutput, int deepOutputMaxY,
			BakedOutput[] outputs,
			JsonObject json, BakedGeomeConfig config, Map<ResourceLocation, Set<Block>> resolvedTags,
			boolean retrogen, BakedOre previous) {
		// Re-reading optional tags can expand a working host set and shift later vein positions.
		// Only rules that depend entirely on tags need the post-load retry.
		if (previous != null) {
			Map<Block, Double> explicitHosts = new IdentityHashMap<>();
			Map<BlockState, Double> explicitStates = new HashMap<>();
            addBlocks(explicitHosts, explicitStates, json.get("host_blocks"));
			if (previous.familyMask != 0 || !explicitHosts.isEmpty() || !explicitStates.isEmpty())
				return previous.withMaterial(material, materialDeclared);
		}
		int minY = integer(json, "min_y", 0);
		int maxY = integer(json, "max_y", 255);
		double frequency = decimal(json, "frequency", 0.0D);
		boolean hasMinQuantity = json.has("min_quantity");
		boolean hasMaxQuantity = json.has("max_quantity");
		if (hasMinQuantity != hasMaxQuantity) return null;
		int minQuantity = hasMinQuantity ? integer(json, "min_quantity", 0)
				: integer(json, "quantity", 0);
		int maxQuantity = hasMaxQuantity ? integer(json, "max_quantity", 0) : minQuantity;
		if (minY > maxY || frequency <= 0.0D || minQuantity < 1
				|| minQuantity > maxQuantity || maxQuantity > 64) {
			return null;
		}

		Map<Block, Double> hostBlocks = new IdentityHashMap<>();
		Map<BlockState, Double> hostStates = new HashMap<>();
		addBlocks(hostBlocks, hostStates, json.get("host_blocks"));
		addTags(hostBlocks, json.get("host_tags"), resolvedTags);
		int familyMask = 0;
		if (json.has("host_families") && json.get("host_families").isJsonArray()) {
			for (JsonElement familyElement : json.getAsJsonArray("host_families")) {
				try {
					familyMask |= 1 << RockFamily.fromConfigName(familyElement.getAsString()).ordinal();
				} catch (RuntimeException ignored) {
					// Validation reports bad provider data; pack overrides are skipped here.
				}
			}
		}
		if (!hasHostTargets(hostBlocks, hostStates, familyMask)) {
			return null;
		}
		CompiledOrePattern pattern;
		OreHeightDistribution heightDistribution;
		try {
			pattern = OreSpawnPatterns.decode(json);
			heightDistribution = OreHeightDistribution.fromConfigName(string(json,
					"height_distribution", OreHeightDistribution.UNIFORM.configName));
		} catch (IllegalArgumentException e) {
			return null;
		}
		int spread = boundedInteger(json, "spread", 8, 0, 64);
		int verticalSpread = boundedInteger(json, "vertical_spread", Math.max(1, spread / 2), 0, 64);
		int nodeSize = boundedInteger(json, "node_size", 4, 1, 32);
		double discardChanceOnAirExposure = Math.max(0.0D, Math.min(1.0D,
				decimal(json, "discard_chance_on_air_exposure", 0.0D)));
		boolean backgroundController = json.has("background_generation_scale");
		double backgroundGenerationScale = backgroundController
				? Math.max(0.0D, Math.min(1.0D,
						decimal(json, "background_generation_scale", 1.0D))) : 1.0D;

		double[] geomeWeights = new double[config.geomeCount()];
		java.util.Arrays.fill(geomeWeights, 1.0D);
		if (json.has("geomes") && json.get("geomes").isJsonObject()) {
			for (Entry<String, JsonElement> entry : json.getAsJsonObject("geomes").entrySet()) {
				int index = config.geomeIndex(entry.getKey());
				if (index >= 0) {
					geomeWeights[index] = Math.max(0.0D, entry.getValue().getAsDouble());
				}
			}
		}
        Set<ResourceKey<Biome>> includedBiomes = resolveBiomes(json, "biome_ids", "biome_dictionary");
        Set<ResourceKey<Biome>> excludedBiomes = resolveBiomes(json, "excluded_biome_ids", "excluded_biome_dictionary");
		return new BakedOre(ruleId, material, materialDeclared, policyDomain,
				OreSourcePolicies.placementChannel(json),
				output, deepOutput, deepOutputMaxY, outputs,
				minY, maxY, Math.min(64.0D, frequency), minQuantity, maxQuantity,
				pattern, heightDistribution, discardChanceOnAirExposure,
				spread, verticalSpread, nodeSize,
				hostBlocks, hostStates, familyMask, config, geomeWeights, includedBiomes, excludedBiomes, retrogen,
				backgroundController, backgroundGenerationScale);
	}

	static boolean hasHostTargets(Map<Block, Double> blocks,
			Map<BlockState, Double> states, int familyMask) {
		return !blocks.isEmpty() || !states.isEmpty() || familyMask != 0;
	}

	private static BakedOutput[] bakeOutputs(JsonObject ore, BlockState fallback) {
		if (!ore.has("outputs") || !ore.get("outputs").isJsonArray()) {
			return new BakedOutput[] { new BakedOutput(fallback, 1.0D, Integer.MIN_VALUE, Integer.MAX_VALUE) };
		}
		List<BakedOutput> result = new ArrayList<>();
		for (JsonElement element : ore.getAsJsonArray("outputs")) {
			if (!element.isJsonObject()) continue;
			JsonObject value = element.getAsJsonObject();
			ResourceLocation id = resource(string(value, "block", ""));
			Block block = id == null ? null : ForgeRegistries.BLOCKS.getValue(id);
			double weight = decimal(value, "weight", 1.0D);
			int minY = integer(value, "min_y", Integer.MIN_VALUE);
			int maxY = integer(value, "max_y", Integer.MAX_VALUE);
			if (block != null && block != Blocks.AIR && weight > 0.0D && minY <= maxY) {
				result.add(new BakedOutput(state(block, integer(value, "metadata", 0)), weight, minY, maxY));
			}
		}
		return result.isEmpty()
				? new BakedOutput[] { new BakedOutput(fallback, 1.0D, Integer.MIN_VALUE, Integer.MAX_VALUE) }
				: result.toArray(new BakedOutput[result.size()]);
	}

	private static void addBlocks(Map<Block, Double> target, Map<BlockState, Double> exact,
			JsonElement element) {
		if (element == null || !element.isJsonArray()) {
			return;
		}
		for (JsonElement value : element.getAsJsonArray()) {
			JsonObject object = value.isJsonObject() ? value.getAsJsonObject() : null;
			ResourceLocation id = resource(object == null ? value.getAsString() : string(object, "block", ""));
			Block block = id == null ? null : ForgeRegistries.BLOCKS.getValue(id);
			if (block != null && block != Blocks.AIR) {
				double weight = Math.max(0.0D, Math.min(1.0D,
						object == null ? 1.0D : decimal(object, "weight", 1.0D)));
				if (object != null && object.has("properties")) {
					exact.put(zone.moddev.mc.orespawn.util.ConfiguredBlockState.read(object), weight);
				} else {
					target.put(block, weight);
				}
			}
		}
	}

	private static void addTags(Map<Block, Double> target, JsonElement element,
			Map<ResourceLocation, Set<Block>> resolvedTags) {
		if (element == null || !element.isJsonArray()) {
			return;
		}
		for (JsonElement value : element.getAsJsonArray()) {
			JsonObject object = value.isJsonObject() ? value.getAsJsonObject() : null;
			ResourceLocation id = resource(object == null ? value.getAsString() : string(object, "tag", ""));
			if (id == null) {
				continue;
			}
			Set<Block> blocks = resolvedTags.computeIfAbsent(id, OreSpawnOreGeneration::resolveTag);
			double weight = Math.max(0.0D, Math.min(1.0D,
					object == null ? 1.0D : decimal(object, "weight", 1.0D)));
			for (Block block : blocks) target.merge(block, weight, Math::max);
		}
	}

	static Set<ResourceKey<Biome>> resolveBiomes(JsonObject rule, String idsKey, String dictionaryKey) {
		return resolveBiomes(rule, idsKey, dictionaryKey, BiomeTypeCompatibility::biomeKeys);
	}

	static Set<ResourceKey<Biome>> resolveBiomes(JsonObject rule, String idsKey, String dictionaryKey,
			java.util.function.Function<String, Set<ResourceKey<Biome>>> dictionaryResolver) {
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
					result.addAll(dictionaryResolver.apply(element.getAsString()));
				} catch (RuntimeException ignored) {
				}
			}
		}
		return result;
	}

	static boolean acceptsBiome(Set<ResourceKey<Biome>> includedBiomes,
			Set<ResourceKey<Biome>> excludedBiomes, ResourceKey<Biome> biome) {
		if (biome == null) return includedBiomes.isEmpty() && excludedBiomes.isEmpty();
		return !excludedBiomes.contains(biome)
				&& (includedBiomes.isEmpty() || includedBiomes.contains(biome));
	}

	private static Set<Block> resolveTag(ResourceLocation tag) {
		Set<Block> result = Collections.newSetFromMap(new IdentityHashMap<Block, Boolean>());
		result.addAll(BlockTags.getAllTags().getTagOrEmpty(tag).getValues());
		return result;
	}

	private static GeomeGeology classifier(long seed) {
		GeomeGeology current = classifier;
		if (current == null || classifierSeed != seed) {
			synchronized (CLASSIFIER_LOCK) {
				if (classifier == null || classifierSeed != seed) {
					classifier = new GeomeGeology(seed, geomeConfig);
					classifierSeed = seed;
				}
				current = classifier;
			}
		}
		return current;
	}

	private static int attemptsForFrequency(Random random, double frequency) {
		int attempts = (int) frequency;
		if (random.nextDouble() < frequency - attempts) {
			attempts++;
		}
		return attempts;
	}

	private static ResourceLocation resource(String value) {
		try {
			return new ResourceLocation(value);
		} catch (RuntimeException e) {
			return null;
		}
	}

	private static boolean bool(JsonObject json, String key, boolean fallback) {
		try {
			return json.has(key) ? json.get(key).getAsBoolean() : fallback;
		} catch (RuntimeException e) {
			return fallback;
		}
	}

	private static int integer(JsonObject json, String key, int fallback) {
		try {
			return json.has(key) ? json.get(key).getAsInt() : fallback;
		} catch (RuntimeException e) {
			return fallback;
		}
	}

	private static double decimal(JsonObject json, String key, double fallback) {
		try {
			return json.has(key) ? json.get(key).getAsDouble() : fallback;
		} catch (RuntimeException e) {
			return fallback;
		}
	}

	private static String string(JsonObject json, String key, String fallback) {
		try {
			return json.has(key) ? json.get(key).getAsString() : fallback;
		} catch (RuntimeException e) {
			return fallback;
		}
	}

	private static int boundedInteger(JsonObject json, String key, int fallback, int min, int max) {
		return Math.max(min, Math.min(max, integer(json, key, fallback)));
	}

	private static BlockState blockState(JsonObject json, String key, String metadataKey,
			BlockState fallback) {
		if (!json.has(key)) {
			return fallback;
		}
		ResourceLocation id = resource(string(json, key, ""));
		Block block = id == null ? null : ForgeRegistries.BLOCKS.getValue(id);
		return block == null || block == Blocks.AIR ? null : state(block, integer(json, metadataKey, 0));
	}

	private static BlockState state(Block block, int metadata) {
        // Earlier 1.13 profiles ignored legacy metadata. Keep their flattened identity unchanged.
        return block.defaultBlockState();
    }


	private static final class BakedOre {
		final ResourceLocation ruleId;
		final long outputSalt;
		final ResourceLocation material;
		final boolean materialDeclared;
		final ResourceLocation policyDomain;
		final ResourceLocation channel;
		final BlockState output;
		final BlockState deepOutput;
		final int deepOutputMaxY;
		final BakedOutput[] outputs;
		final int minY;
		final int maxY;
		final double frequency;
		final int minQuantity;
		final int maxQuantity;
		final CompiledOrePattern pattern;
		final OreHeightDistribution heightDistribution;
		final double discardChanceOnAirExposure;
		final int spread;
		final int verticalSpread;
		final int nodeSize;
		final Map<Block, Double> hostBlocks;
		final Map<BlockState, Double> hostStates;
		final int familyMask;
		final BakedGeomeConfig hostConfig;
		final double[] geomeWeights;
		final Set<ResourceKey<Biome>> includedBiomes;
		final Set<ResourceKey<Biome>> excludedBiomes;
		final boolean retrogen;
		final boolean backgroundController;
		final double backgroundGenerationScale;
		final BakedOutputBundle outputBundle;
		final BakedSource[] arbitrationSources;

		BakedOre(ResourceLocation ruleId, ResourceLocation material, boolean materialDeclared,
				ResourceLocation policyDomain, ResourceLocation channel,
				BlockState output, BlockState deepOutput, int deepOutputMaxY, BakedOutput[] outputs,
				int minY, int maxY, double frequency, int minQuantity, int maxQuantity,
				CompiledOrePattern pattern, OreHeightDistribution heightDistribution,
				double discardChanceOnAirExposure,
				int spread, int verticalSpread, int nodeSize,
				Map<Block, Double> hostBlocks, Map<BlockState, Double> hostStates,
				int familyMask, BakedGeomeConfig hostConfig, double[] geomeWeights,
				Set<ResourceKey<Biome>> includedBiomes, Set<ResourceKey<Biome>> excludedBiomes,
				boolean retrogen, boolean backgroundController,
				double backgroundGenerationScale) {
			this(ruleId, material, materialDeclared, policyDomain, channel,
					output, deepOutput, deepOutputMaxY, outputs,
					minY, maxY, frequency, minQuantity, maxQuantity, pattern, heightDistribution,
					discardChanceOnAirExposure, spread, verticalSpread, nodeSize, hostBlocks, hostStates,
					familyMask, hostConfig, geomeWeights, includedBiomes, excludedBiomes, retrogen, backgroundController,
					backgroundGenerationScale, new BakedSource[0]);
		}

		private BakedOre(ResourceLocation ruleId, ResourceLocation material, boolean materialDeclared,
				ResourceLocation policyDomain, ResourceLocation channel,
				BlockState output, BlockState deepOutput, int deepOutputMaxY, BakedOutput[] outputs,
				int minY, int maxY, double frequency, int minQuantity, int maxQuantity,
				CompiledOrePattern pattern, OreHeightDistribution heightDistribution,
				double discardChanceOnAirExposure,
				int spread, int verticalSpread, int nodeSize,
				Map<Block, Double> hostBlocks, Map<BlockState, Double> hostStates,
				int familyMask, BakedGeomeConfig hostConfig, double[] geomeWeights,
				Set<ResourceKey<Biome>> includedBiomes, Set<ResourceKey<Biome>> excludedBiomes,
				boolean retrogen, boolean backgroundController,
				double backgroundGenerationScale, BakedSource[] arbitrationSources) {
			this.ruleId = ruleId;
			this.outputSalt = (ruleId == null ? 0L : (long) ruleId.hashCode() << 32)
					^ (policyDomain == null ? 0L : policyDomain.hashCode());
			this.material = material;
			this.materialDeclared = materialDeclared;
			this.policyDomain = policyDomain;
			this.channel = channel;
			this.output = output;
			this.deepOutput = deepOutput;
			this.deepOutputMaxY = deepOutputMaxY;
			this.outputs = outputs;
			this.minY = minY;
			this.maxY = maxY;
			this.frequency = frequency;
			this.minQuantity = minQuantity;
			this.maxQuantity = maxQuantity;
			this.pattern = pattern;
			this.heightDistribution = heightDistribution;
			this.discardChanceOnAirExposure = discardChanceOnAirExposure;
			this.spread = spread;
			this.verticalSpread = verticalSpread;
			this.nodeSize = nodeSize;
			this.hostBlocks = hostBlocks;
			this.hostStates = hostStates;
			this.familyMask = familyMask;
			this.hostConfig = hostConfig;
			this.geomeWeights = geomeWeights;
			this.includedBiomes = includedBiomes;
			this.excludedBiomes = excludedBiomes;
			this.retrogen = retrogen;
			this.backgroundController = backgroundController;
			this.backgroundGenerationScale = backgroundGenerationScale;
			this.outputBundle = new BakedOutputBundle(output, deepOutput, deepOutputMaxY, outputs);
			this.arbitrationSources = arbitrationSources;
		}

        BakedOre withMaterial(ResourceLocation nextMaterial, boolean declared) {
            return new BakedOre(ruleId, nextMaterial, declared, policyDomain, channel,
                    output, deepOutput, deepOutputMaxY, outputs,
                    minY, maxY, frequency, minQuantity, maxQuantity, pattern, heightDistribution,
                    discardChanceOnAirExposure, spread, verticalSpread, nodeSize, hostBlocks, hostStates,
                    familyMask, hostConfig, geomeWeights, includedBiomes, excludedBiomes, retrogen, backgroundController,
                    backgroundGenerationScale, arbitrationSources);
        }

		BakedOre withSources(List<BakedSource> sources) {
			return new BakedOre(ruleId, material, materialDeclared, policyDomain, channel,
					output, deepOutput, deepOutputMaxY, outputs,
					minY, maxY, frequency, minQuantity, maxQuantity, pattern, heightDistribution,
					discardChanceOnAirExposure, spread, verticalSpread, nodeSize, hostBlocks, hostStates,
					familyMask, hostConfig, geomeWeights, includedBiomes, excludedBiomes, retrogen, backgroundController,
					backgroundGenerationScale, sources.toArray(new BakedSource[sources.size()]));
		}

		BakedOutputBundle outputSource(long worldSeed, ResourceKey<Level> dimension, long identity) {
			if (arbitrationSources.length == 0) return outputBundle;
			double total = 0.0D;
			for (BakedSource source : arbitrationSources) total += source.weight;
			double choice = weightedChoice(outputSelectionSample(
					worldSeed, dimension, material, channel, identity), total);
			for (BakedSource source : arbitrationSources) {
				choice -= source.weight;
				if (choice < 0.0D) return source.bundle;
			}
			return arbitrationSources[arbitrationSources.length - 1].bundle;
		}

		boolean accepts(BlockState state, Random random, BakedGeomeConfig config) {
			Double chance = explicitHostChance(state);
			if (chance != null) {
				return chance >= 1.0D || random.nextDouble() < chance;
			}
			return acceptsFamily(state);
		}

		Double explicitHostChance(BlockState state) {
			Double chance = hostStates.get(state);
			return chance != null ? chance : hostBlocks.get(state.getBlock());
		}

		boolean acceptsFamily(BlockState state) {
			RockFamily family = hostConfig.familyOf(state);
			return family != null && hostConfig.isOreReplaceable(state)
					&& (familyMask & (1 << family.ordinal())) != 0;
		}

		boolean acceptsBiome(ResourceKey<Biome> biome) {
			return OreSpawnOreGeneration.acceptsBiome(includedBiomes, excludedBiomes, biome);
		}
	}

	private static final class BakedOreRule {
		final ResourceLocation ruleId;
		final Block output;
		final ResourceLocation material;
		final boolean materialDeclared;
		final boolean suppressVanilla;
        final boolean nativeGeneration;
        final boolean importedVanilla;
		final Map<ResourceKey<Level>, BakedOre> explicit = new HashMap<>();
		final Set<ResourceKey<Level>> explicitDimensions = new HashSet<>();
		BakedOre selector;

		BakedOreRule(ResourceLocation ruleId, Block output, ResourceLocation material,
				boolean materialDeclared,
				boolean suppressVanilla, boolean nativeGeneration, boolean importedVanilla) {
			this.ruleId = ruleId;
			this.output = output;
			this.material = material;
			this.materialDeclared = materialDeclared;
			this.suppressVanilla = suppressVanilla;
			this.nativeGeneration = nativeGeneration;
			this.importedVanilla = importedVanilla;
		}
	}

	private static final class BakedSource {
		final String sourceId;
		final BakedOutputBundle bundle;
		final double weight;

		BakedSource(String sourceId, BakedOutputBundle bundle, double weight) {
			this.sourceId = sourceId;
			this.bundle = bundle;
			this.weight = weight;
		}
	}

	private static final class BakedOutputBundle {
		final BlockState output;
		final BlockState deepOutput;
		final int deepOutputMaxY;
		final BakedOutput[] outputs;

		BakedOutputBundle(BlockState output, BlockState deepOutput, int deepOutputMaxY,
				BakedOutput[] outputs) {
			this.output = output;
			this.deepOutput = deepOutput;
			this.deepOutputMaxY = deepOutputMaxY;
			this.outputs = outputs;
		}

		BlockState outputAt(int y, Random random) {
			if (y <= deepOutputMaxY) {
				if (deepOutput != null) return deepOutput;
				// Preserve the old random sequence wherever the mixture still yields the main block.
				boolean alternate = false;
				for (BakedOutput candidate : outputs) {
					if (candidate.acceptsY(y) && candidate.state != output) {
						alternate = true;
						break;
					}
				}
				if (!alternate) return output;
			}
			double total = 0.0D;
			for (BakedOutput candidate : outputs) if (candidate.acceptsY(y)) total += candidate.weight;
			if (total <= 0.0D) return output;
			double choice = random.nextDouble() * total;
			for (BakedOutput candidate : outputs) {
				if (!candidate.acceptsY(y)) continue;
				choice -= candidate.weight;
				if (choice <= 0.0D) return candidate.state;
			}
			return output;
		}
	}

	private static final class BakedOutput {
		final BlockState state;
		final double weight;
		final int minY;
		final int maxY;

		BakedOutput(BlockState state, double weight, int minY, int maxY) {
			this.state = state;
			this.weight = weight;
			this.minY = minY;
			this.maxY = maxY;
		}

		boolean acceptsY(int y) {
			return y >= minY && y <= maxY;
		}
	}

	private static final class BakedOres {
		static final BakedOres EMPTY = new BakedOres(EMPTY_DIMENSIONS, Collections.emptyMap(),
				Collections.emptyMap(), Collections.emptyMap(), NO_ORES, Collections.emptySet(),
				Collections.emptyMap(), Collections.emptyMap());

		final Map<ResourceKey<Level>, BakedOre[]> byDimension;
		final Map<ResourceKey<Level>, Set<Block>> vanillaOutputs;
		final Map<ResourceKey<Level>, Map<Block, Double>> backgroundGenerationScales;
		final Map<ResourceKey<Level>, Map<ResourceLocation, Double>> materialBackgroundGenerationScales;
		final BakedOre[] selectorOres;
		final Set<Block> selectorVanillaOutputs;
		final Map<Block, Double> selectorBackgroundGenerationScales;
		final Map<ResourceLocation, Double> selectorMaterialBackgroundGenerationScales;

		BakedOres(Map<ResourceKey<Level>, BakedOre[]> byDimension,
				Map<ResourceKey<Level>, Set<Block>> vanillaOutputs,
				Map<ResourceKey<Level>, Map<Block, Double>> backgroundGenerationScales,
				Map<ResourceKey<Level>, Map<ResourceLocation, Double>> materialBackgroundGenerationScales,
				BakedOre[] selectorOres, Set<Block> selectorVanillaOutputs,
				Map<Block, Double> selectorBackgroundGenerationScales,
				Map<ResourceLocation, Double> selectorMaterialBackgroundGenerationScales) {
			this.byDimension = byDimension;
			this.vanillaOutputs = vanillaOutputs;
			this.backgroundGenerationScales = backgroundGenerationScales;
			this.materialBackgroundGenerationScales = materialBackgroundGenerationScales;
			this.selectorOres = selectorOres;
			this.selectorVanillaOutputs = selectorVanillaOutputs;
			this.selectorBackgroundGenerationScales = selectorBackgroundGenerationScales;
			this.selectorMaterialBackgroundGenerationScales = selectorMaterialBackgroundGenerationScales;
		}
	}

	private static final class GenerationScratch {
		final BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos();
		final PatternContext patternContext = new PatternContext(cursor);
		private double[] geomeValues = new double[0];
		private ServerLevel samplerLevel;
		private ResourceKey<Level> samplerDimension;
		private BakedGeomeConfig samplerConfig;
		private Optional<GeologySampler> geologySampler = Optional.empty();

		double[] geomeValues(int count) {
			if (geomeValues.length != count) {
				geomeValues = new double[count];
			}
			return geomeValues;
		}

		Optional<GeologySampler> geologySampler(ServerLevel level, ResourceKey<Level> dimension) {
			BakedGeomeConfig activeConfig = Level.OVERWORLD.equals(dimension)
					? GeomeConfig.baked() : GeomeConfig.baked(dimension);
			if (level != samplerLevel || !dimension.equals(samplerDimension)
					|| activeConfig != samplerConfig) {
				samplerLevel = level;
				samplerDimension = dimension;
				samplerConfig = activeConfig;
				geologySampler = level == null ? Optional.empty() : OreSpawnApi.createSampler(level);
			}
			return geologySampler;
		}
	}

	private static final class PatternContext implements OreGenerationContext {
		private final BlockPos.MutableBlockPos cursor;
		private final BlockPos.MutableBlockPos airCursor = new BlockPos.MutableBlockPos();
		private WorldGenLevel world;
		private ChunkAccess chunk;
		private Random random;
		private final Random implicitOutputRandom = new Random(0L);
		private BakedOre ore;
		private int geome;
		private ResourceKey<Level> dimension;
		private long worldSeed;
		private int chunkX;
		private int chunkZ;
		private boolean nativeChunkReads;
		private Optional<GeologySampler> geologySampler = Optional.empty();
		private int originX;
		private int originY;
		private int originZ;
		private int minY;
		private int maxY;
		private int quantity;
		private BakedOutputBundle ordinaryOutput;
		private BakedOutputBundle identifiedOutput;
		private long identifiedOutputIdentity;
		private boolean hasIdentifiedOutput;

		PatternContext(BlockPos.MutableBlockPos cursor) {
			this.cursor = cursor;
		}

		void initialize(WorldGenLevel world, ChunkAccess chunk, Random random, BakedOre ore, int geome,
				ResourceKey<Level> dimension, long worldSeed,
				int attemptIndex,
				Optional<GeologySampler> geologySampler,
				int originX, int originY, int originZ, int minY, int maxY, int quantity) {
			this.world = world;
			this.chunk = chunk;
			this.nativeChunkReads = world == null || world.getClass() == WorldGenRegion.class;
			this.random = random;
			this.ore = ore;
			this.geome = geome;
			this.dimension = dimension;
			this.worldSeed = worldSeed;
			ChunkPos chunkPos = chunk.getPos();
			this.chunkX = chunkPos.x;
			this.chunkZ = chunkPos.z;
			this.geologySampler = geologySampler;
			this.originX = originX;
			this.originY = originY;
			this.originZ = originZ;
			this.minY = minY;
			this.maxY = maxY;
			this.quantity = quantity;
			long attemptIdentity = ordinaryOutputIdentity(chunkPos, attemptIndex, ore.ruleId, ore.channel);
			this.ordinaryOutput = ore.outputSource(worldSeed, dimension, attemptIdentity);
			this.identifiedOutput = null;
			this.hasIdentifiedOutput = false;
		}

		@Override public Random random() { return random; }
		@Override public int originX() { return originX; }
		@Override public int originY() { return originY; }
		@Override public int originZ() { return originZ; }
		@Override public int minY() { return minY; }
		@Override public int maxY() { return maxY; }
		@Override public int quantity() { return quantity; }
		@Override public int spread() { return ore.spread; }
		@Override public int verticalSpread() { return ore.verticalSpread; }
		@Override public int nodeSize() { return ore.nodeSize; }
		@Override public long worldSeed() { return worldSeed; }
		@Override public ResourceLocation dimension() { return dimension.location(); }
		@Override public int chunkX() { return chunkX; }
		@Override public int chunkZ() { return chunkZ; }
		@Override public Optional<GeologySampler> geologySampler() { return geologySampler; }

		@Override
		public boolean inside(int x, int y, int z) {
			if (y < minY || y > maxY || y < chunk.getMinBuildHeight()
					|| y >= chunk.getMaxBuildHeight()) return false;
			if (world == null) return insideChunk(chunk, x, y, z);
			cursor.set(x, y, z);
			return world.ensureCanWrite(cursor);
		}

		@Override
		public boolean isFluid(int x, int y, int z, Fluid fluid) {
			if (!inside(x, y, z)) return false;
			cursor.set(x, y, z);
			BlockState state = stateAt(cursor);
			return state.getFluidState().getType() == fluid;
		}

		@Override
		public boolean tryPlace(int x, int y, int z) {
			return tryPlaceWithOutput(x, y, z, ordinaryOutput);
		}

		@Override
		public boolean tryPlace(int x, int y, int z, long outputIdentity) {
			if (!hasIdentifiedOutput || identifiedOutputIdentity != outputIdentity) {
				identifiedOutputIdentity = outputIdentity;
				identifiedOutput = ore.outputSource(worldSeed, dimension, outputIdentity);
				hasIdentifiedOutput = true;
			}
			return tryPlaceWithOutput(x, y, z, identifiedOutput);
		}

		private boolean tryPlaceWithOutput(int x, int y, int z, BakedOutputBundle outputSource) {
			if (!inside(x, y, z)) return false;
			cursor.set(x, y, z);
			BlockState existing = stateAt(cursor);
			if (!ore.accepts(existing, random, ore.hostConfig)) return false;
			if (ore.discardChanceOnAirExposure > 0.0D
					&& random.nextDouble() < ore.discardChanceOnAirExposure
					&& isAdjacentToAir(x, y, z)) {
				return false;
			}
			BlockState output = outputSource.outputAt(y, randomForOutput(y, outputSource));
			if (world == null) chunk.setBlockState(cursor, output, false);
			else world.setBlock(cursor.immutable(), output, GENERATION_WRITE_FLAGS);
			return true;
		}

		private Random randomForOutput(int y, BakedOutputBundle source) {
			boolean implicit = source == null
					? ore.deepOutput == null && y <= ore.deepOutputMaxY
					: source.deepOutput == null && y <= source.deepOutputMaxY;
			if (!implicit) return random;
			// These choices used to draw nothing. Do not shift later veins or other rules.
			implicitOutputRandom.setSeed(mix(worldSeed ^ ore.outputSalt, cursor.asLong(), 0L));
			return implicitOutputRandom;
		}

		private boolean isAdjacentToAir(int x, int y, int z) {
			return isAir(x + 1, y, z) || isAir(x - 1, y, z)
					|| isAir(x, y + 1, z) || isAir(x, y - 1, z)
					|| isAir(x, y, z + 1) || isAir(x, y, z - 1);
		}

		private boolean isAir(int x, int y, int z) {
			if (y < chunk.getMinBuildHeight() || y >= chunk.getMaxBuildHeight()) {
				return false;
			}
			if (world == null && !insideChunk(chunk, x, y, z)) {
				return false;
			}
			if (world instanceof WorldGenRegion && !((WorldGenRegion) world).hasChunk(x >> 4, z >> 4)) {
				return false;
			}
			airCursor.set(x, y, z);
			return stateAt(airCursor).isAir();
		}

		private BlockState stateAt(BlockPos position) {
			// Native region reads resolve this same chunk again for every ore cell.
			// Keep custom world views and neighbouring chunk reads on their own path.
			if (nativeChunkReads && (position.getX() >> 4) == chunkX && (position.getZ() >> 4) == chunkZ) {
				return chunk.getBlockState(position);
			}
			return world == null ? chunk.getBlockState(position) : world.getBlockState(position);
		}
	}

	private static void markChanged(ChunkAccess chunk) {
        if (chunk instanceof LevelChunk) ((LevelChunk) chunk).setUnsaved(true);
        else if (chunk instanceof net.minecraft.world.level.chunk.ProtoChunk)
            ((net.minecraft.world.level.chunk.ProtoChunk) chunk).setUnsaved(true);
    }

	private static long chunkKey(ChunkPos pos) {
		return ((long) pos.x & 0xFFFFFFFFL) | (((long) pos.z & 0xFFFFFFFFL) << 32);
	}

}
