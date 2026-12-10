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

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import zone.moddev.mc.orespawn.OreSpawn;
import zone.moddev.mc.orespawn.api.CompiledOrePattern;
import zone.moddev.mc.orespawn.api.GeologySampler;
import zone.moddev.mc.orespawn.api.OreGenerationContext;
import zone.moddev.mc.orespawn.api.OreDimensionSelector;
import zone.moddev.mc.orespawn.api.OreSpawnApi;
import zone.moddev.mc.orespawn.api.OrePlacementContext;
import zone.moddev.mc.orespawn.init.OreSpawnPatterns;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.TagKey;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.levelgen.feature.Feature;
import net.minecraft.world.level.levelgen.feature.FeaturePlaceContext;
import net.minecraft.world.level.levelgen.feature.configurations.NoneFeatureConfiguration;
import net.minecraft.world.level.levelgen.placement.PlacedFeature;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.core.registries.BuiltInRegistries;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

/** One dynamic feature for every OreSpawn-managed ore and dimension. */
public final class OreSpawnOreGeneration extends Feature<NoneFeatureConfiguration> {
	private static final Logger LOGGER = LogManager.getLogger();
	public static final OreSpawnOreGeneration FEATURE = new OreSpawnOreGeneration();
	private static final BakedOre[] NO_ORES = new BakedOre[0];
	private static final Map<ResourceKey<Level>, BakedOre[]> EMPTY_DIMENSIONS = Collections.emptyMap();
	private static final Object CLASSIFIER_LOCK = new Object();

	private static Holder<PlacedFeature> placedFeature;
	private static volatile Map<ResourceKey<Level>, BakedOre[]> oresByDimension = EMPTY_DIMENSIONS;
	private static volatile Map<ResourceKey<Level>, Set<Block>> vanillaTakeoverOutputs = Collections.emptyMap();
	private static volatile BakedOre[] selectorOres = NO_ORES;
	private static volatile Set<Block> selectorVanillaTakeoverOutputs = Collections.emptySet();
	private static volatile BakedGeomeConfig geomeConfig;
	private static volatile GeomeGeology classifier;
	private static volatile long classifierSeed = Long.MIN_VALUE;
	private static final ThreadLocal<GenerationScratch> GENERATION_SCRATCH =
			ThreadLocal.withInitial(GenerationScratch::new);

	private OreSpawnOreGeneration() {
		super(NoneFeatureConfiguration.CODEC);
	}

	public static void registerConfiguredFeatures() {
		placedFeature = WorldgenFeatureHolders.direct(FEATURE);
		refreshWorldConfig();
	}

	public static void refreshWorldConfig() {
		geomeConfig = GeomeConfig.baked();
		BakedOres baked = bakeOres(WorldGeologyProfileManager.activeProfile().rootCopy(), geomeConfig);
		oresByDimension = baked.byDimension;
		vanillaTakeoverOutputs = baked.vanillaOutputs;
		selectorOres = baked.selectorOres;
		selectorVanillaTakeoverOutputs = baked.selectorVanillaOutputs;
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
		boolean changed = generateChunk(world, chunk, world.getBiome(scratch.cursor), dimension,
				world.getSeed(), scratch.randomSource.wrap(context.random()), ores, false, scratch);
		OreRetrogenManager.markGenerated(world.getLevel(), chunk.getPos());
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
		return generateChunk(null, chunk, level.getBiome(scratch.cursor), dimension, level.getSeed(),
				new Random(seed), ores, true, scratch);
	}

	private static void setCenter(BlockPos.MutableBlockPos cursor, ChunkAccess chunk) {
		ChunkPos chunkPos = chunk.getPos();
		cursor.set(chunkPos.getMinBlockX() + 8,
				Math.max(chunk.getMinBuildHeight(), 0), chunkPos.getMinBlockZ() + 8);
	}

	private static boolean generateChunk(WorldGenLevel world, ChunkAccess chunk, Holder<Biome> biome,
			ResourceKey<Level> dimension, long worldSeed, Random random, BakedOre[] ores,
			boolean retrogenOnly, GenerationScratch scratch) {
		ChunkPos chunkPos = chunk.getPos();
		int centerX = chunkPos.getMinBlockX() + 8;
		int centerZ = chunkPos.getMinBlockZ() + 8;
		ResourceKey<Biome> biomeKey = biome.unwrapKey().orElse(null);
		int geome = -1;
		if (Level.OVERWORLD.equals(dimension)) {
			ResourceLocation biomeId = biomeKey == null ? null : biomeKey.location();
			geome = classifier(worldSeed).classifyColumn(biome.value(), biomeId, centerX, centerZ,
					scratch.geomeValues(geomeConfig.geomeCount()));
		}

		boolean changed = false;
		for (BakedOre ore : ores) {
			if (retrogenOnly && !ore.retrogen) continue;
			if (!ore.acceptsBiome(biomeKey)) {
				continue;
			}
			double frequency = ore.frequency;
			if (geome >= 0) {
				frequency *= ore.geomeWeights[geome];
			}
			int attempts = attemptsForFrequency(random, frequency);
			for (int attempt = 0; attempt < attempts; attempt++) {
				changed |= placeAttempt(world, chunk, random, ore, geome,
						dimension, worldSeed, attempt, scratch);
			}
		}
		if (changed) {
			chunk.setUnsaved(true);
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

	private static boolean placeAttempt(WorldGenLevel world, ChunkAccess chunk, Random random,
			BakedOre ore, int geome, ResourceKey<Level> dimension, long worldSeed, int attempt,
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
		scratch.patternContext.initialize(world, chunk, random, ore, geome,
				dimension.location(), worldSeed,
				ore.arbitrationSources.length == 0 ? null
						: ore.outputSource(worldSeed, chunk.getPos().toLong(), attempt),
				x, y, z, minY, maxY,
				quantity);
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

	private static boolean insideChunk(ChunkAccess chunk, int x, int y, int z) {
		ChunkPos pos = chunk.getPos();
		return x >= pos.getMinBlockX() && x <= pos.getMaxBlockX()
				&& z >= pos.getMinBlockZ() && z <= pos.getMaxBlockZ()
				&& y >= chunk.getMinBuildHeight() && y < chunk.getMaxBuildHeight();
	}

	private static BakedOres bakeOres(JsonObject profile, BakedGeomeConfig config) {
		if (!profile.has("ores") || !profile.get("ores").isJsonObject()) {
			return BakedOres.EMPTY;
		}
		boolean manageVanillaOres = bool(profile, "manage_vanilla_ores", false);
		Map<TagKey<Block>, Set<Block>> resolvedTags = new HashMap<>();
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
			Block output = oreId == null ? null : BuiltInRegistries.BLOCK.get(oreId);
			JsonObject dimensions = objectOrEmpty(oreJson, "dimensions");
			JsonObject selectors = objectOrEmpty(oreJson, "dimension_selectors");
			if (output == null || output == Blocks.AIR || (dimensions.size() == 0 && selectors.size() == 0)) {
				reportBakeProblem("Ignoring invalid OreSpawn-managed ore '{}'", oreEntry.getKey());
				continue;
			}
			BlockState deepOutput = blockState(oreJson, "deep_output", output.defaultBlockState());
			if (deepOutput == null) {
				reportBakeProblem("Ignoring OreSpawn-managed ore '{}' because its deep output is invalid",
						oreEntry.getKey());
				continue;
			}
			int deepOutputMaxY = integer(oreJson, "deep_output_max_y", -1);
			BakedOutput[] outputs = bakeOutputs(oreJson, output.defaultBlockState());
			// Omitted deep settings leave the weighted outputs in charge.
			if (!oreJson.has("deep_output") && !oreJson.has("deep_output_max_y")) {
				for (BakedOutput candidate : outputs) {
					if (candidate.state != output.defaultBlockState()) { deepOutput = null; break; }
				}
			}
			ResourceLocation ruleId = resource(oreEntry.getKey());
			if (ruleId == null) ruleId = oreId;
			outputBundles.put(ruleId.toString(), new BakedOutputBundle(
					output.defaultBlockState(), deepOutput, deepOutputMaxY, outputs));
			boolean importedVanilla = !nativeGeneration && isImportedVanillaOre(ruleId, output, oreJson);
			// Keep imported settings, but let vanilla place its own ores while management is off.
			if (!oreEnabled || (!manageVanillaOres && (nativeGeneration || importedVanilla))) continue;
			ResourceLocation material = OreSourcePolicies.material(profile, oreJson, output);
			BakedOreRule rule = new BakedOreRule(ruleId, output,
					manageVanillaOres && (importedVanilla || suppressVanilla), nativeGeneration, importedVanilla);

			for (Entry<String, JsonElement> dimensionEntry : dimensions.entrySet()) {
				ResourceLocation dimensionId = resource(dimensionEntry.getKey());
				if (dimensionId == null) {
					reportBakeProblem("Ignoring invalid dimension '{}' for OreSpawn-managed ore '{}'",
							dimensionEntry.getKey(), oreEntry.getKey());
					continue;
				}
				ResourceKey<Level> dimensionKey = ResourceKey.create(Registries.DIMENSION, dimensionId);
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
				BakedOre baked = bakeOre(ruleId, material, dimensionId,
						output.defaultBlockState(), deepOutput, deepOutputMaxY, outputs,
						dimension, dimensionConfig, resolvedTags, retrogen);
				if (baked != null) {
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
				rule.selector = bakeOre(ruleId, material, selectorId,
						output.defaultBlockState(), deepOutput, deepOutputMaxY, outputs,
						selector, config, resolvedTags, retrogen);
				if (rule.selector == null) {
					reportBakeProblem("Ignoring invalid selector rule for OreSpawn-managed ore '{}'",
							oreEntry.getKey());
				}
			}
			rules.add(rule);
		}

		Map<ResourceKey<Level>, BakedOre[]> result = new HashMap<>();
		Map<ResourceKey<Level>, Set<Block>> vanillaOutputs = new HashMap<>();
		for (ResourceKey<Level> dimension : explicitDimensions) {
			List<BakedOre> combined = new ArrayList<>();
			Set<Block> suppressed = Collections.newSetFromMap(new IdentityHashMap<Block, Boolean>());
			for (BakedOreRule rule : rules) {
				BakedOre selected = selectRule(rule.explicit, rule.explicitDimensions,
						rule.selector, dimension);
				if (selected != null) {
					combined.add(selected);
					if (rule.suppressVanilla) rule.addSuppressedOutputs(suppressed);
				}
			}
			combined = arbitrate(profile, combined, outputBundles);
			combined = preferImportedVanilla(rules, combined);
			result.put(dimension, combined.toArray(new BakedOre[combined.size()]));
			vanillaOutputs.put(dimension, Collections.unmodifiableSet(suppressed));
		}
		List<BakedOre> selectorList = new ArrayList<>();
		Set<Block> selectorOutputs = Collections.newSetFromMap(new IdentityHashMap<Block, Boolean>());
		for (BakedOreRule rule : rules) {
			if (rule.selector == null) continue;
			selectorList.add(rule.selector);
			if (rule.suppressVanilla) rule.addSuppressedOutputs(selectorOutputs);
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
				Collections.unmodifiableMap(immutableVanillaOutputs), selectorResult,
				Collections.unmodifiableSet(selectorOutputs));
	}

	static boolean isImportedVanillaOre(ResourceLocation ruleId, Block output, JsonObject ore) {
		return (ruleId != null && ruleId.getPath().startsWith("legacy/")
				|| "legacy".equals(string(ore, "source_mod", "")))
				&& VanillaOreFeatureGate.vanillaOreFamily(output) != null;
	}

	private static List<BakedOre> preferImportedVanilla(List<BakedOreRule> rules, List<BakedOre> selected) {
		Map<ResourceLocation, BakedOreRule> byId = new HashMap<>();
		for (BakedOreRule rule : rules) byId.put(rule.ruleId, rule);
		Set<Block> importedFamilies = Collections.newSetFromMap(new IdentityHashMap<>());
		for (BakedOre ore : selected) {
			BakedOreRule rule = byId.get(ore.ruleId);
			if (rule != null && rule.importedVanilla) {
				importedFamilies.add(VanillaOreFeatureGate.vanillaOreFamily(rule.output));
			}
		}
		if (importedFamilies.isEmpty()) return selected;
		List<BakedOre> result = new ArrayList<>();
		for (BakedOre ore : selected) {
			BakedOreRule rule = byId.get(ore.ruleId);
			// Apply this after Ore Sources so an explicit saved placement choice wins.
			if (rule == null || !rule.nativeGeneration
					|| !importedFamilies.contains(VanillaOreFeatureGate.vanillaOreFamily(rule.output))) {
				result.add(ore);
			}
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
					OreSourcePolicies.key(ore.material, ore.policyDomain), ignored -> new ArrayList<>()).add(ore);
		}
		Map<String, List<BakedOre>> replacements = new HashMap<>();
		for (Entry<String, List<BakedOre>> entry : groups.entrySet()) {
			String key = entry.getKey();
			if (!policies.has(key) || !policies.get(key).isJsonObject()) continue;
			JsonObject policy = policies.getAsJsonObject(key);
			if (!"consolidated".equals(string(policy, "mode", "keep_separate"))) continue;
			List<BakedSource> sources = new ArrayList<>();
			for (Entry<String, Double> output : positiveWeights(objectOrEmpty(policy, "outputs")).entrySet()) {
				BakedOutputBundle bundle = outputBundles.get(output.getKey());
				if (bundle == null) bundle = candidateBundle(policy, output.getKey());
				if (bundle != null) sources.add(new BakedSource(bundle, output.getValue()));
			}
			Map<String, BakedOre> available = new HashMap<>();
			for (BakedOre ore : entry.getValue()) available.put(ore.ruleId.toString(), ore);
			List<BakedOre> selected = new ArrayList<>();
			JsonObject placements = objectOrEmpty(policy, "placement_sources");
			for (Entry<String, JsonElement> placement : placements.entrySet()) {
				ResourceLocation channel = resource(placement.getKey());
				String sourceId;
				try { sourceId = placement.getValue().getAsString(); }
				catch (RuntimeException invalid) { continue; }
				BakedOre ore = available.get(sourceId);
				boolean retainedAlias = ore != null && channel != null
						&& !placements.has(OreSourcePolicies.STANDARD.toString())
						&& legacyChannelSelection(profile, ore.ruleId, ore.policyDomain, channel, ore.channel);
				if (ore != null && channel != null && (channel.equals(ore.channel) || retainedAlias)
						&& !sources.isEmpty()) {
					selected.add(ore.withSources(sources));
				}
			}
			replacements.put(key, selected);
		}
		if (replacements.isEmpty()) return original;
		List<BakedOre> result = new ArrayList<>();
		Set<String> emitted = new HashSet<>();
		for (BakedOre ore : original) {
			String key = ore.material == null ? null
					: OreSourcePolicies.key(ore.material, ore.policyDomain);
			List<BakedOre> selected = key == null ? null : replacements.get(key);
			if (selected == null) result.add(ore);
			else if (emitted.add(key)) result.addAll(selected);
		}
		return result;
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
			Block block = id == null ? null : BuiltInRegistries.BLOCK.get(id);
			if (block == null || block == Blocks.AIR) return null;
			BlockState state = block.defaultBlockState();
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
		if (WorldGeologyProfileManager.activeServer() == null) {
			LOGGER.debug(message, arguments);
		} else {
			LOGGER.warn(message, arguments);
		}
	}

	static Holder<PlacedFeature> placedFeature() {
		return placedFeature;
	}

	private static JsonObject objectOrEmpty(JsonObject root, String key) {
		return root.has(key) && root.get(key).isJsonObject() ? root.getAsJsonObject(key) : new JsonObject();
	}

	private static BakedOre bakeOre(ResourceLocation ruleId, ResourceLocation material,
			ResourceLocation domain, BlockState output, BlockState deepOutput, int deepOutputMaxY,
			BakedOutput[] outputs,
			JsonObject json, BakedGeomeConfig config, Map<TagKey<Block>, Set<Block>> resolvedTags,
			boolean retrogen) {
		int minY = integer(json, "min_y", -64);
		int maxY = integer(json, "max_y", 320);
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
		addBlocks(hostBlocks, json.get("host_blocks"));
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
		if (hostBlocks.isEmpty() && familyMask == 0) {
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
		Set<ResourceKey<Biome>> excludedBiomes = resolveBiomes(json,
				"excluded_biome_ids", "excluded_biome_dictionary");
		return new BakedOre(ruleId, material, domain,
				OreSourcePolicies.placementChannel(json), output, deepOutput, deepOutputMaxY, outputs,
				minY, maxY, Math.min(64.0D, frequency), minQuantity, maxQuantity,
				pattern, heightDistribution, discardChanceOnAirExposure,
				spread, verticalSpread, nodeSize,
				hostBlocks, familyMask, geomeWeights, includedBiomes, excludedBiomes, retrogen);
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
			Block block = id == null ? null : BuiltInRegistries.BLOCK.get(id);
			double weight = decimal(value, "weight", 1.0D);
			int minY = integer(value, "min_y", Integer.MIN_VALUE);
			int maxY = integer(value, "max_y", Integer.MAX_VALUE);
			if (block != null && block != Blocks.AIR && weight > 0.0D && minY <= maxY) {
				result.add(new BakedOutput(block.defaultBlockState(), weight, minY, maxY));
			}
		}
		return result.isEmpty()
				? new BakedOutput[] { new BakedOutput(fallback, 1.0D, Integer.MIN_VALUE, Integer.MAX_VALUE) }
				: result.toArray(new BakedOutput[result.size()]);
	}

	private static void addBlocks(Map<Block, Double> target, JsonElement element) {
		if (element == null || !element.isJsonArray()) {
			return;
		}
		for (JsonElement value : element.getAsJsonArray()) {
			JsonObject object = value.isJsonObject() ? value.getAsJsonObject() : null;
			ResourceLocation id = resource(object == null ? value.getAsString() : string(object, "block", ""));
			Block block = id == null ? null : BuiltInRegistries.BLOCK.get(id);
			if (block != null && block != Blocks.AIR) {
				target.put(block, Math.max(0.0D, Math.min(1.0D,
						object == null ? 1.0D : decimal(object, "weight", 1.0D))));
			}
		}
	}

	private static void addTags(Map<Block, Double> target, JsonElement element,
			Map<TagKey<Block>, Set<Block>> resolvedTags) {
		if (element == null || !element.isJsonArray()) {
			return;
		}
		for (JsonElement value : element.getAsJsonArray()) {
			JsonObject object = value.isJsonObject() ? value.getAsJsonObject() : null;
			ResourceLocation id = resource(object == null ? value.getAsString() : string(object, "tag", ""));
			if (id == null) {
				continue;
			}
			TagKey<Block> tag = TagKey.create(Registries.BLOCK, id);
			Set<Block> blocks = resolvedTags.computeIfAbsent(tag, OreSpawnOreGeneration::resolveTag);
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
				if (id != null) result.add(ResourceKey.create(Registries.BIOME, id));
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

	private static Set<Block> resolveTag(TagKey<Block> tag) {
		Set<Block> result = Collections.newSetFromMap(new IdentityHashMap<Block, Boolean>());
		for (Block block : BuiltInRegistries.BLOCK.stream().toList()) {
			if (block.defaultBlockState().is(tag)) {
				result.add(block);
			}
		}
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
			return ResourceLocation.parse(value);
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

	private static BlockState blockState(JsonObject json, String key, BlockState fallback) {
		if (!json.has(key)) {
			return fallback;
		}
		ResourceLocation id = resource(string(json, key, ""));
		Block block = id == null ? null : BuiltInRegistries.BLOCK.get(id);
		return block == null || block == Blocks.AIR ? null : block.defaultBlockState();
	}

	private static final class BakedOre {
		final ResourceLocation ruleId;
		final long outputSalt;
		final ResourceLocation material;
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
		final int familyMask;
		final double[] geomeWeights;
		final Set<ResourceKey<Biome>> includedBiomes;
		final Set<ResourceKey<Biome>> excludedBiomes;
		final boolean retrogen;
		final BakedSource[] arbitrationSources;
		final long sourceSalt;

		BakedOre(ResourceLocation ruleId, ResourceLocation material,
				ResourceLocation policyDomain, ResourceLocation channel,
				BlockState output, BlockState deepOutput, int deepOutputMaxY, BakedOutput[] outputs,
				int minY, int maxY, double frequency, int minQuantity, int maxQuantity,
				CompiledOrePattern pattern, OreHeightDistribution heightDistribution,
				double discardChanceOnAirExposure,
				int spread, int verticalSpread, int nodeSize,
				Map<Block, Double> hostBlocks, int familyMask, double[] geomeWeights,
				Set<ResourceKey<Biome>> includedBiomes,
				Set<ResourceKey<Biome>> excludedBiomes, boolean retrogen) {
			this(ruleId, material, policyDomain, channel, output, deepOutput, deepOutputMaxY, outputs,
					minY, maxY, frequency, minQuantity, maxQuantity, pattern, heightDistribution,
					discardChanceOnAirExposure, spread, verticalSpread, nodeSize, hostBlocks,
					familyMask, geomeWeights, includedBiomes, excludedBiomes, retrogen,
					new BakedSource[0]);
		}

		private BakedOre(ResourceLocation ruleId, ResourceLocation material,
				ResourceLocation policyDomain, ResourceLocation channel,
				BlockState output, BlockState deepOutput, int deepOutputMaxY, BakedOutput[] outputs,
				int minY, int maxY, double frequency, int minQuantity, int maxQuantity,
				CompiledOrePattern pattern, OreHeightDistribution heightDistribution,
				double discardChanceOnAirExposure,
				int spread, int verticalSpread, int nodeSize,
				Map<Block, Double> hostBlocks, int familyMask, double[] geomeWeights,
				Set<ResourceKey<Biome>> includedBiomes,
				Set<ResourceKey<Biome>> excludedBiomes, boolean retrogen,
				BakedSource[] arbitrationSources) {
			this.ruleId = ruleId;
			this.outputSalt = (ruleId == null ? 0L : (long) ruleId.hashCode() << 32)
					^ (policyDomain == null ? 0L : policyDomain.hashCode());
			this.material = material;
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
			this.familyMask = familyMask;
			this.geomeWeights = geomeWeights;
			this.includedBiomes = includedBiomes;
			this.excludedBiomes = excludedBiomes;
			this.retrogen = retrogen;
			this.arbitrationSources = arbitrationSources;
			this.sourceSalt = material == null ? 0L
					: ((long) material.hashCode() << 32) ^ channel.hashCode();
		}

		BakedOre withSources(List<BakedSource> sources) {
			return new BakedOre(ruleId, material, policyDomain, channel,
					output, deepOutput, deepOutputMaxY, outputs, minY, maxY, frequency,
					minQuantity, maxQuantity, pattern, heightDistribution, discardChanceOnAirExposure,
				spread, verticalSpread, nodeSize, hostBlocks, familyMask, geomeWeights,
				includedBiomes, excludedBiomes, retrogen,
					sources.toArray(new BakedSource[sources.size()]));
		}

		BakedOutputBundle outputSource(long worldSeed, long chunkIdentity, int attempt) {
			if (arbitrationSources.length == 0) return null;
			double total = 0.0D;
			for (BakedSource source : arbitrationSources) total += source.weight;
			long sample = mix(worldSeed ^ sourceSalt, chunkIdentity, attempt);
			double choice = (sample >>> 11) * 0x1.0p-53 * total;
			for (BakedSource source : arbitrationSources) {
				choice -= source.weight;
				if (choice < 0.0D) return source.bundle;
			}
			return arbitrationSources[arbitrationSources.length - 1].bundle;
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

		boolean accepts(BlockState state, Random random, BakedGeomeConfig config) {
			Double chance = hostBlocks.get(state.getBlock());
			if (chance != null) {
				return chance >= 1.0D || random.nextDouble() < chance;
			}
			RockFamily family = config.familyOf(state);
			return family != null && config.isOreReplaceable(state)
					&& (familyMask & (1 << family.ordinal())) != 0;
		}

		boolean acceptsBiome(ResourceKey<Biome> biome) {
			return OreSpawnOreGeneration.acceptsBiome(includedBiomes, excludedBiomes, biome);
		}
	}

	private static final class BakedOreRule {
		final ResourceLocation ruleId;
		final Block output;
		final boolean suppressVanilla;
		final boolean nativeGeneration;
		final boolean importedVanilla;
		final Map<ResourceKey<Level>, BakedOre> explicit = new HashMap<>();
		final Set<ResourceKey<Level>> explicitDimensions = new HashSet<>();
		BakedOre selector;

		BakedOreRule(ResourceLocation ruleId, Block output, boolean suppressVanilla,
				boolean nativeGeneration, boolean importedVanilla) {
			this.ruleId = ruleId;
			this.output = output;
			this.suppressVanilla = suppressVanilla;
			this.nativeGeneration = nativeGeneration;
			this.importedVanilla = importedVanilla;
		}

		void addSuppressedOutputs(Set<Block> outputs) {
			outputs.add(output);
			if (importedVanilla) outputs.add(VanillaOreFeatureGate.vanillaOreFamily(output));
		}
	}

	private static final class BakedSource {
		final BakedOutputBundle bundle;
		final double weight;

		BakedSource(BakedOutputBundle bundle, double weight) {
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
				NO_ORES, Collections.emptySet());

		final Map<ResourceKey<Level>, BakedOre[]> byDimension;
		final Map<ResourceKey<Level>, Set<Block>> vanillaOutputs;
		final BakedOre[] selectorOres;
		final Set<Block> selectorVanillaOutputs;

		BakedOres(Map<ResourceKey<Level>, BakedOre[]> byDimension,
				Map<ResourceKey<Level>, Set<Block>> vanillaOutputs, BakedOre[] selectorOres,
				Set<Block> selectorVanillaOutputs) {
			this.byDimension = byDimension;
			this.vanillaOutputs = vanillaOutputs;
			this.selectorOres = selectorOres;
			this.selectorVanillaOutputs = selectorVanillaOutputs;
		}
	}

	private static final class GenerationScratch {
		final RandomSourceAdapter randomSource = new RandomSourceAdapter();
		final BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos();
		final PatternContext patternContext = new PatternContext(cursor);
		private double[] geomeValues = new double[0];

		double[] geomeValues(int count) {
			if (geomeValues.length != count) {
				geomeValues = new double[count];
			}
			return geomeValues;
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
		private BakedOutputBundle selectedOutput;
		private BakedOutputBundle identifiedOutput;
		private long identifiedOutputIdentity;
		private boolean hasIdentifiedOutput;
		private ResourceLocation dimension;
		private long worldSeed;
		private int chunkX;
		private int chunkZ;
		private net.minecraft.server.MinecraftServer samplerServer;
		private ResourceLocation samplerDimension;
		private Optional<GeologySampler> sampler = Optional.empty();
		private int geome;
		private int originX;
		private int originY;
		private int originZ;
		private int minY;
		private int maxY;
		private int quantity;

		PatternContext(BlockPos.MutableBlockPos cursor) {
			this.cursor = cursor;
		}

		void initialize(WorldGenLevel world, ChunkAccess chunk, Random random, BakedOre ore, int geome,
				ResourceLocation dimension, long worldSeed, BakedOutputBundle selectedOutput,
				int originX, int originY, int originZ, int minY, int maxY, int quantity) {
			this.world = world;
			this.chunk = chunk;
			this.random = random;
			this.ore = ore;
			this.selectedOutput = selectedOutput;
			this.identifiedOutput = null;
			this.hasIdentifiedOutput = false;
			this.dimension = dimension;
			this.worldSeed = worldSeed;
			this.chunkX = chunk.getPos().x;
			this.chunkZ = chunk.getPos().z;
			this.geome = geome;
			this.originX = originX;
			this.originY = originY;
			this.originZ = originZ;
			this.minY = minY;
			this.maxY = maxY;
			this.quantity = quantity;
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
		@Override public ResourceLocation dimension() { return dimension; }
		@Override public int chunkX() { return chunkX; }
		@Override public int chunkZ() { return chunkZ; }
		@Override public Optional<GeologySampler> geologySampler() {
			net.minecraft.server.MinecraftServer server = WorldGeologyProfileManager.activeServer();
			if (server != samplerServer || !dimension.equals(samplerDimension)) {
				samplerServer = server;
				samplerDimension = dimension;
				sampler = Optional.empty();
				if (server != null) {
					for (ServerLevel level : server.getAllLevels()) {
						if (dimension.equals(level.dimension().location())) {
							sampler = OreSpawnApi.createSampler(level);
							break;
						}
					}
				}
			}
			return sampler;
		}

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
			BlockState state = world == null ? chunk.getBlockState(cursor) : world.getBlockState(cursor);
			return state.getFluidState().getType() == fluid;
		}

		@Override
		public boolean tryPlace(int x, int y, int z) {
			// The ordinary pattern path runs for every candidate block in a vein.
			if (!inside(x, y, z)) return false;
			cursor.set(x, y, z);
			BlockState existing = world == null ? chunk.getBlockState(cursor) : world.getBlockState(cursor);
			if (!ore.accepts(existing, random, geomeConfig)) return false;
			if (ore.discardChanceOnAirExposure > 0.0D
					&& random.nextDouble() < ore.discardChanceOnAirExposure
					&& isAdjacentToAir(x, y, z)) {
				return false;
			}
			BlockState output = selectedOutput == null
					? ore.outputAt(y, randomForOutput(y, null)) : selectedOutput.outputAt(y, randomForOutput(y, selectedOutput));
			if (world == null) chunk.setBlockState(cursor, output, false);
			else world.setBlock(cursor, output, 2);
			return true;
		}

		@Override
		public boolean tryPlace(int x, int y, int z, long outputIdentity) {
			if (!hasIdentifiedOutput || identifiedOutputIdentity != outputIdentity) {
				identifiedOutputIdentity = outputIdentity;
				identifiedOutput = ore.outputSource(worldSeed, outputIdentity, 0);
				hasIdentifiedOutput = true;
			}
			return tryPlaceWithOutput(x, y, z, identifiedOutput);
		}

		private boolean tryPlaceWithOutput(int x, int y, int z,
				BakedOutputBundle outputSource) {
			if (!inside(x, y, z)) return false;
			cursor.set(x, y, z);
			BlockState existing = world == null ? chunk.getBlockState(cursor) : world.getBlockState(cursor);
			if (!ore.accepts(existing, random, geomeConfig)) return false;
			if (ore.discardChanceOnAirExposure > 0.0D
					&& random.nextDouble() < ore.discardChanceOnAirExposure
					&& isAdjacentToAir(x, y, z)) {
				return false;
			}
			BlockState output = outputSource == null
					? ore.outputAt(y, randomForOutput(y, null)) : outputSource.outputAt(y, randomForOutput(y, outputSource));
			if (world == null) chunk.setBlockState(cursor, output, false);
			else world.setBlock(cursor, output, 2);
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
			airCursor.set(x, y, z);
			return (world == null ? chunk.getBlockState(airCursor) : world.getBlockState(airCursor)).isAir();
		}
	}

}
