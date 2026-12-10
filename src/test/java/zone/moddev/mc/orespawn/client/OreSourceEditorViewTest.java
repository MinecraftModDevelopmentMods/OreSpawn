package zone.moddev.mc.orespawn.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.Tag;
import net.minecraft.tags.TagCollection;
import net.minecraft.tags.TagContainer;
import net.minecraft.core.Registry;
import net.minecraft.tags.StaticTags;
import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import zone.moddev.mc.orespawn.worldgen.WorldGeologyProfile;

class OreSourceEditorViewTest {
	private TagContainer previousTags;

	@org.junit.jupiter.api.BeforeAll
	static void bootstrap() { zone.moddev.mc.orespawn.test.Forge36TestBootstrap.registerVanilla(); }

	@BeforeEach
	void isolateTags() {
		TagContainer.Builder snapshot = new TagContainer.Builder();
		StaticTags.visitHelpers(helper -> snapshotCollection(snapshot, helper));
		previousTags = snapshot.build();
		installOreTags(false);
	}

	@AfterEach
	void restoreTags() { StaticTags.resetAll(previousTags); }

	@Test
	void showAllBeforeWorldLoadWithVanillaManagementOff() { assertVanillaRows(false, false); }

	@Test
	void showAllAfterWorldLoadWithVanillaManagementOff() { assertVanillaRows(false, true); }

	@Test
	void showAllBeforeWorldLoadWithVanillaManagementOn() { assertVanillaRows(true, false); }

	@Test
	void showAllAfterWorldLoadWithVanillaManagementOn() { assertVanillaRows(true, true); }

	@Test
	void reopeningAfterTagReloadKeepsTheSameRowsAndProfile() {
		for (boolean managed : new boolean[]{false, true}) {
			installOreTags(false);
			GeologyEditorSession session = session(managed);
			JsonObject before = session.profile().rootCopy();
			List<GeologyEditorSession.OreSourceGroup> first = session.oreSourceGroups();
			for (int reload = 0; reload < 3; reload++) {
				installOreTags(true);
				List<GeologyEditorSession.OreSourceGroup> reopened = session.oreSourceGroups();
				assertEquals(11, reopened.size());
				for (int row = 0; row < first.size(); row++) assertEquals(first.get(row).key, reopened.get(row).key);
				assertEquals(before, session.profile().rootCopy(), "Listing must not create policies or change generation settings");
			}
		}
	}

	@Test
	void actualPolicyRowsAreNotDuplicatedByPreviews() {
		for (boolean loaded : new boolean[]{false, true}) {
			installOreTags(loaded);
			JsonObject profile = session(false).profile().rootCopy();
			profile.getAsJsonObject("ore_source_policies").add("custom:coal|minecraft:overworld", parse(
					"{\"material\":\"custom:coal\",\"domain\":\"minecraft:overworld\",\"mode\":\"single\","
					+ "\"candidates\":[{\"source_id\":\"minecraft:coal_ore\",\"registry_id\":\"minecraft:coal_ore\","
					+ "\"loaded\":true,\"placement_active\":false}]}"));
			GeologyEditorSession session = new GeologyEditorSession(WorldGeologyProfile.fromJson(profile, WorldGeologyProfile.recommended(false)));
			JsonObject before = session.profile().rootCopy();
			assertEquals(11, session.oreSourceGroups().size());
			assertEquals(1, session.oreSourceGroups().stream().filter(group ->
					group.candidates.stream().anyMatch(candidate -> "minecraft:coal_ore".equals(candidate.registryId))).count());
			assertTrue(session.oreSourceGroups().stream().anyMatch(group -> "custom:coal".equals(group.material)));
			assertEquals(before, session.profile().rootCopy());
		}
	}

	@Test
	void previewsDoNotInventDeletedOrCustomisedNativeRules() {
		installOreTags(true);
		JsonObject profile = session(false).profile().rootCopy();
		JsonObject ores = profile.getAsJsonObject("ores");
		ores.remove("minecraft:coal_ore");
		ores.getAsJsonObject("minecraft:diamond_ore").addProperty("material", "custom:diamond");
		ores.getAsJsonObject("minecraft:iron_ore").addProperty("block", "minecraft:gold_ore");
		GeologyEditorSession session = new GeologyEditorSession(WorldGeologyProfile.fromJson(profile, WorldGeologyProfile.recommended(false)));
		JsonObject before = session.profile().rootCopy();
		assertEquals(8, session.oreSourceGroups().size());
		assertEquals(before, session.profile().rootCopy());
	}

	private void assertVanillaRows(boolean managed, boolean loaded) {
		installOreTags(loaded);
		GeologyEditorSession session = session(managed);
		JsonObject before = session.profile().rootCopy();
		List<GeologyEditorSession.OreSourceGroup> groups = session.oreSourceGroups();
		assertEquals(11, groups.size());
		assertEquals(11, groups.stream().map(group -> group.key).distinct().count());
		for (GeologyEditorSession.OreSourceGroup group : groups) {
			assertEquals(managed, group.hasManagedPlacementSource());
			assertFalse(OreSourceListScreen.showByDefault(group), "Hide Singles must still hide routine vanilla rows");
		}
		assertEquals(before, session.profile().rootCopy());
		assertEquals(managed, session.profile().manageVanillaOres());
	}

	private static GeologyEditorSession session(boolean managed) {
		JsonObject root = WorldGeologyProfile.recommended(false).rootCopy();
		root.addProperty("manage_vanilla_ores", managed);
		try {
			java.lang.reflect.Method defaults = zone.moddev.mc.orespawn.worldgen.GeomeConfig.class
					.getDeclaredMethod("defaultOreConfig");
			defaults.setAccessible(true);
			root.add("ores", (JsonObject) defaults.invoke(null));
		} catch (ReflectiveOperationException failure) {
			throw new AssertionError(failure);
		}
		root.add("ore_source_policies", new JsonObject());
		return new GeologyEditorSession(WorldGeologyProfile.fromJson(root, WorldGeologyProfile.recommended(false)));
	}

	private void installOreTags(boolean loaded) {
		Map<ResourceLocation, Tag<Block>> tags = new HashMap<>();
		if (loaded) {
			String[] ores = {"coal", "copper", "diamond", "emerald", "gold", "iron", "lapis", "netherite_scrap", "quartz", "redstone"};
			Block[] blocks = {Blocks.COAL_ORE, Blocks.COPPER_ORE, Blocks.DIAMOND_ORE, Blocks.EMERALD_ORE, Blocks.GOLD_ORE,
					Blocks.IRON_ORE, Blocks.LAPIS_ORE, Blocks.ANCIENT_DEBRIS, Blocks.NETHER_QUARTZ_ORE, Blocks.REDSTONE_ORE};
			for (int index = 0; index < ores.length; index++)
				tags.put(new ResourceLocation("forge:ores/" + ores[index]), Tag.fromSet(Collections.singleton(blocks[index])));
		}
		Map<net.minecraft.resources.ResourceKey<? extends Registry<?>>, TagCollection<?>> collections = new HashMap<>(previousTags.collections);
		collections.put(Registry.BLOCK_REGISTRY, TagCollection.of(tags));
		StaticTags.resetAll(new TagContainer(collections));
	}

	@Test
	void netherPreviewsIncludeTheNativeGoldAndAncientDebrisWithoutEnablingGeneration() {
		JsonObject profile = parse("{\"manage_vanilla_ores\":false,\"ores\":{}}");
		for (String block : new String[]{"nether_gold_ore", "nether_quartz_ore", "ancient_debris"})
			profile.getAsJsonObject("ores").add("minecraft:" + block,
					parse("{\"native_generation\":true,\"dimensions\":{\"minecraft:the_nether\":{}}}"));
		String before = profile.toString();
		java.util.List<GeologyEditorSession.OreSourceGroup> groups = new java.util.ArrayList<>();
		OreSourceEditorView.addVanillaPreviews(profile, groups);
		assertEquals(3, groups.size());
		for (GeologyEditorSession.OreSourceGroup group : groups) {
			assertFalse(group.hasManagedPlacementSource());
			assertEquals("1.17.1", group.candidates.get(0).ownerVersion);
			assertEquals("minecraft:the_nether", group.domain);
		}
		assertEquals(before, profile.toString());
	}

	@Test
	void oldInferredChannelShowsOnceWithoutRewritingTheSavedChoice() {
		JsonObject profile = parse("{\"ores\":{\"example:copper\":{\"dimensions\":"
				+ "{\"minecraft:overworld\":{\"pattern\":\"orespawn:precision\"}}}}}");
		JsonObject saved = parse("{\"domain\":\"minecraft:overworld\","
				+ "\"placement_sources\":{\"orespawn:precision\":\"example:copper\"},"
				+ "\"candidates\":[{\"source_id\":\"example:copper\",\"placement_channel\":\"orespawn:standard\",\"loaded\":true},"
				+ "{\"source_id\":\"example:copper\",\"placement_channel\":\"orespawn:precision\",\"loaded\":false}]}");
		String before = saved.toString();

		JsonObject view = OreSourceEditorView.policy(profile, saved);
		assertEquals(1, view.getAsJsonArray("candidates").size());
		assertTrue(view.getAsJsonObject("placement_sources").has("orespawn:standard"));
		assertFalse(view.getAsJsonObject("placement_sources").has("orespawn:precision"));
		assertEquals(before, saved.toString());
	}

	private static <T> void snapshotCollection(TagContainer.Builder snapshot, net.minecraft.tags.StaticTagHelper<T> helper) {
		snapshot.add(helper.getKey(), helper.getAllTags());
	}

	private static JsonObject parse(String json) {
		return new JsonParser().parse(json).getAsJsonObject();
	}
}
