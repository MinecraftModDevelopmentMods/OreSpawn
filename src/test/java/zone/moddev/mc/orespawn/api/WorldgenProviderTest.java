package zone.moddev.mc.orespawn.api;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Collections;

import com.google.gson.JsonObject;
import org.junit.jupiter.api.Test;

import net.minecraft.resources.ResourceLocation;

class WorldgenProviderTest {
	@Test
	void terrainHostContractRetainsNaturalSourceOrder() {
		ResourceLocation dimension = id("surfaceprobe:the_end");
		WorldgenProvider provider = WorldgenProvider.builder("surfaceprobe", 1)
				.terrainDimension(dimension, terrain -> terrain
						.hostBlock(id("minecraft:dirt"))
						.hostBlock(id("minecraft:grass_block"))
						.hostBlock(id("minecraft:coarse_dirt"))
						.hostBlock(id("minecraft:podzol"))
						.hostBlock(id("minecraft:rooted_dirt"))
						.hostBlock(id("minecraft:gravel"))
						.hostBlock(id("minecraft:sand"))
						.hostBlock(id("minecraft:red_sand"))
						.hostBlock(id("minecraft:clay"))
						.hostBlock(id("minecraft:terracotta")))
				.build();

		assertEquals("[\"minecraft:dirt\",\"minecraft:grass_block\","
				+ "\"minecraft:coarse_dirt\",\"minecraft:podzol\","
				+ "\"minecraft:rooted_dirt\",\"minecraft:gravel\","
				+ "\"minecraft:sand\",\"minecraft:red_sand\","
				+ "\"minecraft:clay\",\"minecraft:terracotta\"]",
				provider.toJson().getAsJsonObject("terrain_dimensions")
						.getAsJsonObject(dimension.toString())
						.getAsJsonArray("host_blocks").toString());
	}

	@Test
	void serializesTypedSchemaFiveProvider() {
		ResourceLocation overworld = id("minecraft:overworld");
		WorldgenProvider provider = WorldgenProvider.builder("examplemod", 4)
				.rock(id("examplemod:slate"), GeologyFamily.METAMORPHIC, rock -> rock
						.depth(20, 36).weight(1.25D).oreReplaceable(true))
				.ore(id("examplemod:tin_ore"), ore -> ore
						.material(id("orespawn:tin"))
						.output(id("examplemod:tin_ore"), 9.0D)
						.output(id("examplemod:rich_tin_ore"), 1.0D, -64, 24)
						.suppressVanilla(true).retrogen(false)
						.dimension(overworld, dimension -> dimension
						.yRange(-16, 96).attempts(6.5D).quantity(8)
						.pattern(OrePattern.CLUSTER)
						.placementChannel(id("orespawn:standard"))
						.heightDistribution(OreHeightDistribution.BOTTOM_TRIANGLE)
						.discardChanceOnAirExposure(0.75D)
						.hostFamily(GeologyFamily.METAMORPHIC)
						.hostBlock(id("minecraft:deepslate"), 0.75D)))
				.biome(id("minecraft:mountains"),
						Collections.singletonMap(id("orespawn:mountain_belt"), 2.0D))
				.build();

		JsonObject json = provider.toJson();
		assertEquals(5, json.get("schema_version").getAsInt());
		assertEquals("examplemod", json.get("provider_modid").getAsString());
		assertTrue(json.getAsJsonObject("rocks").has("examplemod:rock/examplemod/slate"));
		assertEquals("examplemod:slate", json.getAsJsonObject("rocks")
				.getAsJsonObject("examplemod:rock/examplemod/slate").get("block").getAsString());
		assertTrue(json.getAsJsonObject("ores").has("examplemod:ore/examplemod/tin_ore"));
		JsonObject ore = json.getAsJsonObject("ores").getAsJsonObject("examplemod:ore/examplemod/tin_ore");
		assertEquals(2, ore.getAsJsonArray("outputs").size());
		assertEquals("orespawn:tin", ore.get("material").getAsString());
		assertEquals("orespawn:standard", ore.getAsJsonObject("dimensions")
				.getAsJsonObject("minecraft:overworld").get("placement_channel").getAsString());
		assertFalse(ore.get("retrogen").getAsBoolean());
		assertEquals(0.75D, ore.getAsJsonObject("dimensions").getAsJsonObject("minecraft:overworld")
				.getAsJsonArray("host_blocks").get(0).getAsJsonObject().get("weight").getAsDouble());
		assertEquals("bottom_triangle", ore.getAsJsonObject("dimensions")
				.getAsJsonObject("minecraft:overworld").get("height_distribution").getAsString());
		assertEquals(0.75D, ore.getAsJsonObject("dimensions")
				.getAsJsonObject("minecraft:overworld")
				.get("discard_chance_on_air_exposure").getAsDouble());
		assertTrue(json.getAsJsonObject("biome_rules").has("minecraft:mountains"));

		json.getAsJsonObject("rocks").remove("examplemod:rock/examplemod/slate");
		assertTrue(provider.toJson().getAsJsonObject("rocks")
				.has("examplemod:rock/examplemod/slate"));
	}

	@Test
	void serializesCompleteDeclarativeProviderSurface() {
		ResourceLocation dimension = id("examplemod:crystal_caverns");
		WorldgenProvider.FormationDefinition formations = WorldgenProvider.FormationDefinition.builder()
				.horizontalSize(FormationPreset.HUGE)
				.waviness(FormationPreset.CUSTOM)
				.customValue("waviness_amplitude", 180.0D)
				.build();
		WorldgenProvider.FluidDepositDefinition brine = WorldgenProvider.FluidDepositDefinition.builder(
				id("examplemod:fluid_deposit/brine"), id("examplemod:brine"))
				.dimension(id("minecraft:overworld"), rule -> rule
						.yRange(-32, 24).attempts(0.05D).radius(10, 18)
						.verticalRadius(3, 8).maxLobes(5).minSolidCover(3).minSolidShell(2)
						.hostFamily(GeologyFamily.SEDIMENTARY).biomeDictionary("OCEAN"))
				.build();

		WorldgenProvider provider = WorldgenProvider.builder("examplemod", 2)
				.geome(id("examplemod:crystal_basin"), geome -> geome
						.baseWeight(0.8D).familyWeight(GeologyFamily.IGNEOUS_INTRUSIVE, 2.0D))
				.biome(id("examplemod:crystal_fields"), Collections.singletonMap(
						id("examplemod:crystal_basin"), 3.0D))
				.terrainDimension(dimension, terrain -> terrain
						.biomeNamespace("examplemod").hostTag(id("examplemod:base_stone")))
				.fluidDeposit(brine)
				.template(id("examplemod:huge_crystals"), template -> template
						.requiresMod("examplemod").formations(formations).fluidDeposit(brine))
				.build();

		JsonObject json = provider.toJson();
		assertTrue(json.getAsJsonObject("geomes").has("examplemod:crystal_basin"));
		assertTrue(json.getAsJsonObject("biome_rules").has("examplemod:crystal_fields"));
		assertTrue(json.getAsJsonObject("terrain_dimensions").has(dimension.toString()));
		JsonObject template = json.getAsJsonObject("templates")
				.getAsJsonObject("examplemod:huge_crystals").getAsJsonObject("profile");
		assertEquals("huge", template.getAsJsonObject("formations")
				.get("horizontal_size").getAsString());
		assertEquals(3, template.getAsJsonObject("fluid_deposits")
				.getAsJsonObject("examplemod:fluid_deposit/brine")
				.getAsJsonObject("dimensions").getAsJsonObject("minecraft:overworld")
				.get("min_solid_cover").getAsInt());
		assertEquals(2, template.getAsJsonObject("fluid_deposits")
				.getAsJsonObject("examplemod:fluid_deposit/brine")
				.getAsJsonObject("dimensions").getAsJsonObject("minecraft:overworld")
				.get("min_solid_shell").getAsInt());
	}

	@Test
	void serializesBiomePaletteDimensionMaterialsAndAutoTemplate() {
		ResourceLocation overworld = id("minecraft:overworld");
		WorldgenProvider.BiomeSurfaceDefinition surface =
				WorldgenProvider.BiomeSurfaceDefinition.builder()
						.topBlock(id("minecraft:cake"))
						.fillerBlock(id("minecraft:white_wool"))
						.underwaterBlock(id("minecraft:sand"))
						.fillerDepth(4)
						.build();
		WorldgenProvider provider = WorldgenProvider.builder("examplemod", 1)
				.biomePalette(id("examplemod:palette/cake"), overworld, palette -> palette
						.mode(BiomePlacementMode.REPLACE)
						.scope(BiomeReplacementScope.MINECRAFT_ONLY)
						.regionSize(BiomeRegionSize.LARGE)
						.coverage(0.8D)
						.biome(id("minecraft:plains"), biome -> biome
								.weight(3.0D)
								.similarBiome(id("minecraft:forest"))
								.temperature(0.1D, 1.5D)
								.surface(surface)))
				.dimensionMaterials(id("examplemod:materials/overworld"), overworld,
						materials -> materials.defaultFluid(id("minecraft:water"))
								.deepAquiferFluid(id("minecraft:lava"), -54)
								.snowBlock(id("minecraft:snow_block"))
								.iceBlock(id("minecraft:ice")))
				.template(id("examplemod:cake"), template -> template
						.autoSelect(true).autoSelectPriority(50)
						.profile(profileDefaults()))
				.build();

		JsonObject json = provider.toJson();
		JsonObject palette = json.getAsJsonObject("biome_palettes")
				.getAsJsonObject("examplemod:palette/cake");
		assertEquals("replace", palette.get("mode").getAsString());
		assertEquals("large", palette.get("region_size").getAsString());
		assertEquals("minecraft:cake", palette.getAsJsonObject("biomes")
				.getAsJsonObject("minecraft:plains").getAsJsonObject("surface")
				.get("top_block").getAsString());
		JsonObject materials = json.getAsJsonObject("dimension_materials")
				.getAsJsonObject("examplemod:materials/overworld");
		assertEquals("minecraft:water", materials.get("default_fluid").getAsString());
		JsonObject template = json.getAsJsonObject("templates")
				.getAsJsonObject("examplemod:cake");
		assertTrue(template.get("auto_select").getAsBoolean());
		assertEquals(50, template.get("auto_select_priority").getAsInt());
	}

	@Test
	void serializesCodecBackedPatternWithoutLeakingMutableSettings() {
		JsonObject settings = new JsonObject();
		settings.addProperty("radius", 12);
		WorldgenProvider provider = WorldgenProvider.builder("examplemod", 1)
				.ore(id("examplemod:crystal_ore"), ore -> ore.dimension(id("minecraft:overworld"), dimension -> dimension
						.pattern(id("examplemod:sheet"), settings)
						.hostTag(id("minecraft:base_stone_overworld"))))
				.build();
		settings.addProperty("radius", 99);

		JsonObject pattern = provider.toJson().getAsJsonObject("ores")
				.getAsJsonObject("examplemod:ore/examplemod/crystal_ore")
				.getAsJsonObject("dimensions").getAsJsonObject("minecraft:overworld")
				.getAsJsonObject("pattern");
		assertEquals("examplemod:sheet", pattern.get("type").getAsString());
		assertEquals(12, pattern.getAsJsonObject("settings").get("radius").getAsInt());
	}

	@Test
	void rejectsDefinitionsOutsideProviderNamespace() {
		assertThrows(IllegalStateException.class, () -> WorldgenProvider.builder("examplemod", 1)
				.rock(id("minecraft:not_owned"), id("minecraft:calcite"),
						GeologyFamily.METAMORPHIC, rock -> { })
				.build());
	}

	@Test
	void profileViewIsImmutableAndNamespaced() {
		JsonObject root = new JsonObject();
		root.addProperty("schema_version", 3);
		root.addProperty("selected_template", "examplemod:large_layers");
		JsonObject rocks = new JsonObject();
		rocks.add("minecraft:calcite", new JsonObject());
		root.add("rocks", rocks);
		root.add("ores", new JsonObject());
		root.add("terrain_dimensions", new JsonObject());
		JsonObject palettes = new JsonObject();
		palettes.add("examplemod:overworld", new JsonObject());
		root.add("biome_palettes", palettes);
		JsonObject materials = new JsonObject();
		materials.add("examplemod:overworld", new JsonObject());
		root.add("dimension_materials", materials);

		GeologyProfileView view = new GeologyProfileView(root);
		root.getAsJsonObject("rocks").remove("minecraft:calcite");
		assertTrue(view.rockIds().contains(id("minecraft:calcite")));
		assertTrue(view.biomePaletteIds().contains(id("examplemod:overworld")));
		assertTrue(view.dimensionMaterialIds().contains(id("examplemod:overworld")));
		assertEquals(id("examplemod:large_layers"), view.selectedTemplate().orElseThrow());
		assertThrows(UnsupportedOperationException.class,
				() -> view.rockIds().add(id("minecraft:stone")));
		assertFalse(view.toJson() == view.toJson());
	}

	@Test
	void rejectsInvalidOrePlacementEarly() {
		assertThrows(IllegalStateException.class, () -> WorldgenProvider.OreDimensionDefinition
				.builder(id("minecraft:overworld")).attempts(-1.0D)
				.hostTag(id("minecraft:base_stone_overworld")).build());
		assertThrows(IllegalStateException.class, () -> WorldgenProvider.OreDimensionDefinition
				.builder(id("minecraft:overworld")).discardChanceOnAirExposure(1.01D)
				.hostTag(id("minecraft:base_stone_overworld")).build());
	}

	@Test
	void serializesRangedQuantityAndBroadDimensionSelector() {
		WorldgenProvider.OreDimensionDefinition placement = WorldgenProvider.OreDimensionDefinition
				.builder(OreDimensionSelector.ALL_EXCEPT_NETHER_AND_END.id())
				.yRange(0, 127).attempts(5.0D).quantityRange(4, 11)
				.hostTag(id("minecraft:stone_ore_replaceables")).build();
		assertEquals(4, placement.minQuantity());
		assertEquals(11, placement.maxQuantity());
		assertEquals(8, placement.quantity());

		WorldgenProvider provider = WorldgenProvider.builder("examplemod", 1)
				.ore(id("examplemod:copper_ore"), ore -> ore.dimensionSelector(
						OreDimensionSelector.ALL_EXCEPT_NETHER_AND_END, placement))
				.build();
		JsonObject ore = provider.toJson().getAsJsonObject("ores")
				.getAsJsonObject("examplemod:ore/examplemod/copper_ore");
		assertFalse(ore.has("dimensions"));
		JsonObject rule = ore
				.getAsJsonObject("dimension_selectors")
				.getAsJsonObject("orespawn:all_except_nether_end");
		assertEquals(4, rule.get("min_quantity").getAsInt());
		assertEquals(11, rule.get("max_quantity").getAsInt());
		assertFalse(rule.has("quantity"));
	}

	@Test
	void oreBiomeFiltersMatchFluidBuilderForDimensionsAndSelectors() {
		ResourceLocation overworld = id("minecraft:overworld");
		ResourceLocation plains = id("minecraft:plains");
		ResourceLocation darkForest = id("minecraft:dark_forest");
		WorldgenProvider.OreDimensionDefinition explicit = WorldgenProvider.OreDimensionDefinition
				.builder(overworld)
				.enabled(false)
				.hostTag(id("minecraft:stone_ore_replaceables"))
				.biome(plains)
				.biomeDictionary("FOREST")
				.excludeBiome(darkForest)
				.excludeBiomeDictionary("SPOOKY")
				.build();
		WorldgenProvider.OreDimensionDefinition selector = WorldgenProvider.OreDimensionDefinition
				.builder(OreDimensionSelector.ALL_EXCEPT_NETHER_AND_END.id())
				.hostTag(id("minecraft:stone_ore_replaceables"))
				.biome(plains)
				.biomeDictionary("FOREST")
				.excludeBiome(darkForest)
				.excludeBiomeDictionary("SPOOKY")
				.build();

		assertEquals(Collections.singleton(plains), explicit.biomeIds());
		assertEquals(Collections.singleton(darkForest), explicit.excludedBiomeIds());
		assertEquals(Collections.singleton("FOREST"), explicit.biomeDictionary());
		assertEquals(Collections.singleton("SPOOKY"), explicit.excludedBiomeDictionary());
		assertThrows(UnsupportedOperationException.class,
				() -> explicit.biomeIds().add(id("minecraft:forest")));

		WorldgenProvider provider = WorldgenProvider.builder("examplemod", 1)
				.ore(id("examplemod:filtered_ore"), ore -> ore
						.dimension(explicit)
						.dimensionSelector(OreDimensionSelector.ALL_EXCEPT_NETHER_AND_END,
								selector))
				.build();
		JsonObject ore = provider.toJson().getAsJsonObject("ores")
				.getAsJsonObject("examplemod:ore/examplemod/filtered_ore");
		assertFalse(ore.getAsJsonObject("dimensions").getAsJsonObject(overworld.toString())
				.get("enabled").getAsBoolean());
		assertTrue(ore.getAsJsonObject("dimension_selectors").getAsJsonObject(
				OreDimensionSelector.ALL_EXCEPT_NETHER_AND_END.id().toString())
				.get("enabled").getAsBoolean());
		for (JsonObject rule : new JsonObject[] {
				ore.getAsJsonObject("dimensions").getAsJsonObject(overworld.toString()),
				ore.getAsJsonObject("dimension_selectors").getAsJsonObject(
						OreDimensionSelector.ALL_EXCEPT_NETHER_AND_END.id().toString()) }) {
			assertEquals("[\"minecraft:plains\"]", rule.getAsJsonArray("biome_ids").toString());
			assertEquals("[\"minecraft:dark_forest\"]",
					rule.getAsJsonArray("excluded_biome_ids").toString());
			assertEquals("[\"FOREST\"]", rule.getAsJsonArray("biome_dictionary").toString());
			assertEquals("[\"SPOOKY\"]",
					rule.getAsJsonArray("excluded_biome_dictionary").toString());
		}
		ore.getAsJsonObject("dimensions").getAsJsonObject(overworld.toString())
				.getAsJsonArray("biome_ids").add("minecraft:forest");
		assertEquals("[\"minecraft:plains\"]", provider.toJson().getAsJsonObject("ores")
				.getAsJsonObject("examplemod:ore/examplemod/filtered_ore")
				.getAsJsonObject("dimensions").getAsJsonObject(overworld.toString())
				.getAsJsonArray("biome_ids").toString());
	}

	@Test
	void rejectsInvalidQuantityRangesEarly() {
		assertThrows(IllegalStateException.class, () -> WorldgenProvider.OreDimensionDefinition
				.builder(id("minecraft:overworld")).quantityRange(12, 4)
				.hostTag(id("minecraft:base_stone_overworld")).build());
		assertThrows(IllegalStateException.class, () -> WorldgenProvider.OreDimensionDefinition
				.builder(id("minecraft:overworld")).quantityRange(1, 65)
				.hostTag(id("minecraft:base_stone_overworld")).build());
	}

	@Test
	void rejectsInvalidFluidPlacementEarly() {
		assertThrows(IllegalStateException.class, () -> WorldgenProvider.FluidDepositDimensionDefinition
				.builder(id("minecraft:overworld")).attempts(-1.0D)
				.hostTag(id("minecraft:stone_ore_replaceables")).build());
		assertThrows(IllegalStateException.class, () -> WorldgenProvider.FluidDepositDimensionDefinition
				.builder(id("minecraft:overworld")).radius(12, 5)
				.hostTag(id("minecraft:stone_ore_replaceables")).build());
		assertThrows(IllegalStateException.class, () -> WorldgenProvider.FluidDepositDimensionDefinition
				.builder(id("minecraft:overworld")).minSolidShell(-1)
				.hostTag(id("minecraft:stone_ore_replaceables")).build());
		assertThrows(IllegalStateException.class, () -> WorldgenProvider.FluidDepositDimensionDefinition
				.builder(id("minecraft:overworld")).build());
	}

	private static ResourceLocation id(String value) {
		return new ResourceLocation(value);
	}

	private static JsonObject profileDefaults() {
		JsonObject profile = new JsonObject();
		profile.addProperty("manage_vanilla_ores", true);
		return profile;
	}
	@Test
	void derivesStablePlacementChannelsAndExposesImmutableMaterial() {
		WorldgenProvider.OreDimensionDefinition standard = WorldgenProvider.OreDimensionDefinition
				.builder(id("minecraft:overworld")).hostBlock(id("minecraft:stone")).build();
		WorldgenProvider.OreDimensionDefinition custom = WorldgenProvider.OreDimensionDefinition
				.builder(id("minecraft:overworld"))
				.pattern(id("realisticdeposits:stratiform"), new JsonObject())
				.hostBlock(id("minecraft:stone")).build();
		WorldgenProvider.OreDefinition ore = WorldgenProvider.OreDefinition
				.builder(id("examplemod:iron"), id("examplemod:iron_ore"))
				.material(id("orespawn:iron")).dimension(standard).build();

		assertEquals(id("orespawn:iron"), ore.material().get());
		assertEquals(id("orespawn:standard"), standard.placementChannel());
		assertEquals(id("realisticdeposits:stratiform"), custom.placementChannel());
	}

	@Test
	void serializesBackgroundControllerAndExistingWorldMergePolicy() {
		WorldgenProvider.OreDimensionDefinition placement = WorldgenProvider.OreDimensionDefinition
				.builder(id("minecraft:overworld"))
				.hostBlock(id("minecraft:stone"))
				.backgroundGenerationScale(0.25D)
				.build();
		WorldgenProvider provider = WorldgenProvider.builder("examplemod", 1)
				.mergeNewEntriesIntoExistingWorlds(false)
				.ore(id("examplemod:iron_controller"), id("minecraft:iron_ore"), ore -> ore
						.retrogen(false).dimension(placement))
				.build();

		assertFalse(provider.mergeNewEntriesIntoExistingWorlds());
		assertEquals(0.25D, placement.backgroundGenerationScale().getAsDouble());
		JsonObject json = provider.toJson();
		assertFalse(json.get("merge_new_entries_into_existing_worlds").getAsBoolean());
		assertEquals(0.25D, json.getAsJsonObject("ores")
				.getAsJsonObject("examplemod:iron_controller")
				.getAsJsonObject("dimensions").getAsJsonObject("minecraft:overworld")
				.get("background_generation_scale").getAsDouble());
	}

	@Test
	void backgroundControllerDefaultsAreNonControllingAndBoundsAreValidated() {
		WorldgenProvider.OreDimensionDefinition ordinary = WorldgenProvider.OreDimensionDefinition
				.builder(id("minecraft:overworld")).hostBlock(id("minecraft:stone")).build();
		assertFalse(ordinary.backgroundGenerationScale().isPresent());
		assertTrue(WorldgenProvider.builder("examplemod", 1)
				.ore(id("examplemod:ordinary"), id("minecraft:iron_ore"), ore -> ore.dimension(ordinary))
				.build().mergeNewEntriesIntoExistingWorlds());
		assertThrows(IllegalStateException.class, () -> WorldgenProvider.OreDimensionDefinition
				.builder(id("minecraft:overworld")).hostBlock(id("minecraft:stone"))
				.backgroundGenerationScale(-0.01D).build());
		assertThrows(IllegalStateException.class, () -> WorldgenProvider.OreDimensionDefinition
				.builder(id("minecraft:overworld")).hostBlock(id("minecraft:stone"))
				.backgroundGenerationScale(1.01D).build());
	}
}
