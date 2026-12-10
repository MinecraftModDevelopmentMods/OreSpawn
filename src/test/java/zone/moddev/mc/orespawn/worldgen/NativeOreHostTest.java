package zone.moddev.mc.orespawn.worldgen;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.google.gson.JsonObject;
import com.google.gson.JsonElement;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.Tag;
import net.minecraft.tags.TagCollection;
import net.minecraft.tags.TagContainer;
import net.minecraft.tags.StaticTags;
import net.minecraft.core.Registry;
import net.minecraft.resources.ResourceLocation;
import zone.moddev.mc.orespawn.test.Forge36TestBootstrap;

class NativeOreHostTest {
	private static final ResourceLocation NETHERRACK = new ResourceLocation("minecraft:base_stone_nether");
	private TagContainer previous;

	@BeforeAll
	static void bootstrap() throws Exception {
		Forge36TestBootstrap.registerVanilla();
		if (zone.moddev.mc.orespawn.init.OreSpawnPatterns.registry() == null) {
			// Plain JUnit does not run Forge's event-class transformer. Invoke the registry factory directly.
			java.lang.reflect.Field types = zone.moddev.mc.orespawn.init.OreSpawnPatterns.class.getDeclaredField("TYPES");
			types.setAccessible(true);
			Method create = net.minecraftforge.registries.DeferredRegister.class.getDeclaredMethod(
					"createRegistry", net.minecraftforge.event.RegistryEvent.NewRegistry.class);
			create.setAccessible(true);
			create.invoke(types.get(null), zone.moddev.mc.orespawn.test.TestObjects.allocate(net.minecraftforge.event.RegistryEvent.NewRegistry.class));
		}
		zone.moddev.mc.orespawn.init.OreSpawnPatterns.registry().register(
				zone.moddev.mc.orespawn.api.OrePatternType.create(
						zone.moddev.mc.orespawn.api.StandardPatternSettings.CODEC,
						settings -> context -> false)
						.setRegistryName("example", "host_test"));
	}

	@BeforeEach
	void isolateTags() {
		// Save actual collections, not named wrappers that would rebind to themselves.
		TagContainer.Builder snapshot = new TagContainer.Builder();
		StaticTags.visitHelpers(helper -> snapshotCollection(snapshot, helper));
		previous = snapshot.build();
		install(Collections.emptySet(), false);
	}

	@AfterEach
	void restoreTags() {
		StaticTags.resetAll(previous);
	}

	@Test
	void plainStoneHostDoesNotAcceptTheFlattenedIgneousBlocks() throws Exception {
		Method add = OreSpawnOreGeneration.class.getDeclaredMethod("addBlocks", Map.class, Map.class, JsonElement.class);
		add.setAccessible(true);
		Map<Block, Double> hosts = new IdentityHashMap<>();
		JsonArray blocks = new JsonArray();
		blocks.add("minecraft:stone");
		Map<net.minecraft.world.level.block.state.BlockState, Double> exact = new IdentityHashMap<>();
		add.invoke(null, hosts, exact, blocks);
		assertEquals(Collections.singletonMap(Blocks.STONE, 1.0D), hosts);
		assertTrue(exact.isEmpty(), "A bare stone ID must not broaden into other flattened rocks");
	}

	@Test
	void forge37ShipsTheDefaultQuartzHost() throws Exception {
		try (InputStream input = getClass().getResourceAsStream("/data/minecraft/tags/blocks/base_stone_nether.json")) {
			assertNotNull(input, "Forge must supply the tag used by saved quartz defaults");
			JsonObject json = new JsonParser().parse(new InputStreamReader(input, StandardCharsets.UTF_8))
					.getAsJsonObject();
			Set<String> values = new java.util.HashSet<>();
			for (com.google.gson.JsonElement value : json.getAsJsonArray("values")) values.add(value.getAsString());
			assertEquals(Set.of("minecraft:netherrack", "minecraft:basalt", "minecraft:blackstone"), values);
		}
	}

	@Test
	void unknownHostsDoNotGuessOrRegisterATag() throws Exception {
		assertTrue(resolve(OreSpawnOreGeneration.class, new ResourceLocation("example:missing")).isEmpty());
		assertTrue(resolve(FluidDepositFeature.class, new ResourceLocation("example:missing")).isEmpty());
		assertTrue(BlockTags.getAllTags().getAllTags().isEmpty());
	}

	@Test
	void loadedTagsRemainAuthoritativeForOresAndFluids() throws Exception {
		install(Collections.singleton(Blocks.END_STONE), true);
		assertEquals(Collections.singleton(Blocks.END_STONE), resolve(OreSpawnOreGeneration.class, NETHERRACK));
		assertEquals(Collections.singleton(Blocks.END_STONE), resolve(FluidDepositFeature.class, NETHERRACK));
	}

	@Test
	void deliberatelyEmptyTagsRemainEmpty() throws Exception {
		install(Collections.emptySet(), true);
		assertTrue(resolve(OreSpawnOreGeneration.class, NETHERRACK).isEmpty());
		assertTrue(resolve(FluidDepositFeature.class, NETHERRACK).isEmpty());
	}

	@Test
	void quartzDefaultsUseTheShippedHostTag() throws Exception {
		Method defaults = GeomeConfig.class.getDeclaredMethod("defaultOreConfig");
		defaults.setAccessible(true);
		JsonObject ores = (JsonObject) defaults.invoke(null);
		JsonObject rule = ores.getAsJsonObject("minecraft:nether_quartz_ore")
				.getAsJsonObject("dimensions").getAsJsonObject("minecraft:the_nether");
		assertEquals("minecraft:base_stone_nether", rule.getAsJsonArray("host_tags").get(0).getAsString());
	}

	@Test
	void newNetherOreRulesUseTheShippedHostTag() throws Exception {
		assertEditorHost("OreEntryScreen");
	}

	@Test
	void newNetherFluidRulesUseTheShippedHostTag() throws Exception {
		assertEditorHost("FluidDepositEntryScreen");
	}

	@Test
	void explanationsAndPlacementUseTheRulesOwnFamilyConfig() throws Exception {
		JsonObject rule = rule();
		rule.remove("host_tags");
		JsonArray families = new JsonArray(); families.add("sedimentary"); rule.add("host_families", families);
		Object ore = bakeOres(rule, Collections.emptyMap()).values().iterator().next();
		Method accepts = ore.getClass().getDeclaredMethod("acceptsFamily", net.minecraft.world.level.block.state.BlockState.class);
		accepts.setAccessible(true);
		assertEquals(true, accepts.invoke(ore, Blocks.STONE.defaultBlockState()));
		assertEquals(false, accepts.invoke(ore, Blocks.DIORITE.defaultBlockState()));
		Method explicit = ore.getClass().getDeclaredMethod("explicitHostChance", net.minecraft.world.level.block.state.BlockState.class);
		explicit.setAccessible(true);
		assertEquals(null, explicit.invoke(ore, Blocks.STONE.defaultBlockState()));
	}

	@Test
	void tagRetryPreservesWorkingExplicitHosts() throws Exception {
		JsonObject rule = rule();
		JsonArray hosts = new JsonArray();
		hosts.add("minecraft:netherrack");
		rule.add("host_blocks", hosts);
		assertOreHostsRemainStable(rule);
	}

	private static Object bakeFluid() throws Exception {
		JsonObject rule = new JsonObject();
		rule.addProperty("min_y", 24);
		rule.addProperty("max_y", 28);
		rule.addProperty("frequency", 1);
		JsonArray tags = new JsonArray();
		tags.add("minecraft:base_stone_nether");
		rule.add("host_tags", tags);
		Method bake = FluidDepositFeature.class.getDeclaredMethod("bakeDeposit", BlockState.class,
				JsonObject.class, BakedGeomeConfig.class, java.util.Map.class);
		bake.setAccessible(true);
		return bake.invoke(null, Blocks.WATER.defaultBlockState(), rule, null, new HashMap<>());
	}

	private void install(Set<Block> blocks, boolean declared) {
		TagCollection<Block> collection = TagCollection.of(declared
				? Collections.singletonMap(NETHERRACK, Tag.fromSet(blocks)) : Collections.emptyMap());
		StaticTags.resetAll(new TagContainer.Builder().add(Registry.BLOCK_REGISTRY, collection).build());
	}

	private static <T> void snapshotCollection(TagContainer.Builder snapshot,
			net.minecraft.tags.StaticTagHelper<T> helper) {
		snapshot.add(helper.getKey(), helper.getAllTags());
	}

	private static void assertEditorHost(String name) throws Exception {
		Method defaults = Class.forName("zone.moddev.mc.orespawn.client." + name)
				.getDeclaredMethod("defaultDimension", String.class);
		defaults.setAccessible(true);
		JsonObject rule = (JsonObject) defaults.invoke(null, "minecraft:the_nether");
		assertEquals("minecraft:base_stone_nether", rule.getAsJsonArray("host_tags").get(0).getAsString());
	}

	@SuppressWarnings("unchecked")
	private static Set<Block> resolve(Class<?> owner, ResourceLocation id) throws Exception {
		Method resolver = owner.getDeclaredMethod("resolveTag", ResourceLocation.class);
		resolver.setAccessible(true);
		return (Set<Block>) resolver.invoke(null, id);
	}

    private void assertOreHostsRemainStable(JsonObject rule) throws Exception {
		Map<String, Object> early = bakeOres(rule, Collections.emptyMap());
		assertEquals(1, early.size());
		install(Collections.singleton(Blocks.END_STONE), true);
		Map<String, Object> ready = bakeOres(rule, early);
		assertEquals(hosts(early.values().iterator().next()), hosts(ready.values().iterator().next()));
		assertFalse(hosts(ready.values().iterator().next()).containsKey(Blocks.END_STONE));
	}

    private static JsonObject rule() {
		JsonObject rule = new JsonObject();
		rule.addProperty("min_y", 0);
		rule.addProperty("max_y", 127);
		rule.addProperty("frequency", 1);
		rule.addProperty("quantity", 14);
		rule.addProperty("pattern", "example:host_test");
		JsonArray tags = new JsonArray();
		tags.add(NETHERRACK.toString());
		rule.add("host_tags", tags);
		return rule;
	}

    private static JsonObject profile(String section, String key, JsonObject rule) {
		JsonObject root = new JsonObject();
		JsonObject entries = new JsonObject();
		JsonObject entry = new JsonObject();
		JsonObject dimensions = new JsonObject();
		dimensions.add("minecraft:the_nether", rule);
		entry.add("dimensions", dimensions);
		entry.addProperty("block", section.equals("ores") ? "minecraft:iron_ore" : "minecraft:water");
		entries.add(key, entry);
		root.add(section, entries);
		return root;
	}

    private static Map<String, Object> bakeOres(JsonObject rule, Map<String, Object> previous) throws Exception {
		Method bake = OreSpawnOreGeneration.class.getDeclaredMethod("bakeOres", JsonObject.class,
				BakedGeomeConfig.class, Map.class, Map.class);
		bake.setAccessible(true);
		Map<String, Object> resolved = new HashMap<>();
		bake.invoke(null, profile("ores", "example:ore", rule), config(), previous, resolved);
		return resolved;
	}

    private static Map<String, Object> bakeFluids(JsonObject rule, Map<String, Object> previous) throws Exception {
		Method bake = FluidDepositFeature.class.getDeclaredMethod("bakeDeposits", JsonObject.class,
				Map.class, Map.class);
		bake.setAccessible(true);
		Map<String, Object> resolved = new HashMap<>();
		bake.invoke(null, profile("fluid_deposits", "example:fluid", rule), previous, resolved);
		return resolved;
	}

    private static Map<Block, Double> hosts(Object ore) throws Exception {
		java.lang.reflect.Field field = ore.getClass().getDeclaredField("hostBlocks");
		field.setAccessible(true);
		return (Map<Block, Double>) field.get(ore);
	}

    private static BakedGeomeConfig config() {
		BakedGeomeConfig.GeomeDefinition[] geomes = {
				new BakedGeomeConfig.GeomeDefinition("example:geome", 1,
						new double[] { 1, 1, 1, 1 })
		};
		BakedGeomeConfig.RockEntry[] rocks = {
				new BakedGeomeConfig.RockEntry(Blocks.STONE.defaultBlockState(), RockFamily.SEDIMENTARY,
						64, 64, 0, 255, 1, true, new double[] { 1 })
		};
		FormationSettings formations = new FormationSettings(FormationSettings.Algorithm.STABLE_LAYERS,
				256, 100, 8, 48, 64, 12, 2, 0.85);
		return new BakedGeomeConfig(geomes, 384, 1.15, 0.9, 0.45,
				Collections.emptyMap(), Collections.emptyMap(), rocks, formations);
	}

    @Test
    void tagRetryPreservesWorkingFamilyHosts() throws Exception {
		JsonObject rule = rule();
		JsonArray families = new JsonArray();
		families.add("sedimentary");
		rule.add("host_families", families);
		assertOreHostsRemainStable(rule);
	}

    @Test
    void tagOnlyOreRulesRetryLoadedTagsAndRespectAnEmptyOverride() throws Exception {
		Map<String, Object> early = bakeOres(rule(), Collections.emptyMap());
		assertTrue(early.isEmpty());
		install(Collections.singleton(Blocks.NETHERRACK), true);
		Map<String, Object> ready = bakeOres(rule(), early);
		assertEquals(1, ready.size());
		assertTrue(hosts(ready.values().iterator().next()).containsKey(Blocks.NETHERRACK));
		install(Collections.emptySet(), true);
		assertTrue(bakeOres(rule(), ready).isEmpty());
	}

    @Test
    void fluidTagRetryPreservesWorkingExplicitHosts() throws Exception {
		JsonObject rule = rule();
		JsonArray hosts = new JsonArray();
		hosts.add("minecraft:netherrack");
		rule.add("host_blocks", hosts);
		Map<String, Object> early = bakeFluids(rule, Collections.emptyMap());
		assertEquals(1, early.size());
		install(Collections.singleton(Blocks.END_STONE), true);
		Map<String, Object> ready = bakeFluids(rule, early);
		assertEquals(early, ready, "A working deposit must retain its original host selection");
	}

    @Test
    void tagOnlyFluidRulesRetryLoadedTagsAndRespectAnEmptyOverride() throws Exception {
		Map<String, Object> early = bakeFluids(rule(), Collections.emptyMap());
		assertTrue(early.isEmpty());
		install(Collections.singleton(Blocks.NETHERRACK), true);
		Map<String, Object> ready = bakeFluids(rule(), early);
		assertEquals(1, ready.size());
		install(Collections.emptySet(), true);
		assertTrue(bakeFluids(rule(), ready).isEmpty());
	}
}
