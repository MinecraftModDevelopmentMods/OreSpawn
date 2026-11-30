package zone.moddev.mc.orespawn.client;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.lang.reflect.Method;
import java.util.HashSet;
import java.util.List;
import java.util.OptionalLong;
import java.util.Properties;
import java.util.Set;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screen.CreateWorldScreen;
import net.minecraft.client.gui.screen.MainMenuScreen;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.widget.Widget;
import net.minecraft.client.gui.widget.button.Button;
import net.minecraft.client.resources.I18n;
import net.minecraft.util.text.TextFormatting;
import net.minecraft.util.datafix.codec.DatapackCodec;
import net.minecraft.util.registry.DynamicRegistries;
import net.minecraft.util.registry.Registry;
import net.minecraft.world.Difficulty;
import net.minecraft.world.GameRules;
import net.minecraft.world.GameType;
import net.minecraft.world.WorldSettings;
import net.minecraft.world.gen.settings.DimensionGeneratorSettings;
import net.minecraftforge.client.event.GuiScreenEvent;
import net.minecraftforge.client.event.RenderWorldLastEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.event.TickEvent;
import zone.moddev.mc.orespawn.worldgen.WorldGeologyProfile;
import zone.moddev.mc.orespawn.worldgen.WorldGeologyProfileManager;

/** Build-only client probe. It is compiled and packaged outside every release artifact. */
@Mod(ClientProbeTestMod.MODID)
@Mod.EventBusSubscriber(modid = ClientProbeTestMod.MODID, value = Dist.CLIENT)
public final class ClientProbeTestMod {
	static final String MODID = "clientprobe";
	private static final String WORLD_DIRECTORY = "client-smoke-world";
	private static volatile ClientProbeTestMod instance;
	private final Set<String> editorRoutes = new HashSet<>();
	private final Set<String> attemptedButtons = new HashSet<>();
	private Widget worldSettingsButton;
	private int state;
	private int stateTicks;
	private int firstWorldFrames;
	private int reloadWorldFrames;
	private int editorFrames;
	private boolean worldSettingsOpened;
	private boolean longEditorRoundTrip;
	private boolean vanillaOreSourcesVerified;
	private final Set<String> vanillaOreLifecycleChecks = new HashSet<>();
	private List<Widget> worldCreationButtons;
	private Method hideWindow;

	public ClientProbeTestMod() {
		instance = this;
		if (Boolean.getBoolean("clientprobe.hidden")) {
			try {
				hideWindow = Class.forName("org.lwjgl.glfw.GLFW").getMethod("glfwHideWindow", long.class);
			} catch (ReflectiveOperationException failure) {
				throw new IllegalStateException("Could not hide the automatic client probe", failure);
			}
		}
	}

	@SubscribeEvent
	public static void onScreenInitialized(GuiScreenEvent.InitGuiEvent.Post event) {
		ClientProbeTestMod probe = instance;
		if (probe == null || !Boolean.getBoolean("clientprobe.enabled")) return;
		if (!(event.getGui() instanceof CreateWorldScreen)) return;
		probe.worldCreationButtons = event.getWidgetList();
		for (Widget button : event.getWidgetList()) {
			if (isWorldSettingsButton(button)) probe.worldSettingsButton = button;
		}
	}

	@SubscribeEvent
	public static void onScreenDrawn(GuiScreenEvent.DrawScreenEvent.Post event) {
		ClientProbeTestMod probe = instance;
		if (probe != null && Boolean.getBoolean("clientprobe.enabled")
				&& isOreSpawnEditor(event.getGui())) probe.editorFrames++;
	}

	@SubscribeEvent
	public static void onWorldRendered(RenderWorldLastEvent event) {
		ClientProbeTestMod probe = instance;
		if (probe == null || !Boolean.getBoolean("clientprobe.enabled")) return;
		if (probe.state == 6) probe.firstWorldFrames++;
		if (probe.state == 8) probe.reloadWorldFrames++;
	}

	@SubscribeEvent
	public static void onClientTick(TickEvent.ClientTickEvent event) {
		ClientProbeTestMod probe = instance;
		if (probe == null || event.phase != TickEvent.Phase.END
				|| !Boolean.getBoolean("clientprobe.enabled")) return;
		probe.handleClientTick();
	}

	private static void verifyDummyOreSources() {
		GeologyEditorSession session = new GeologyEditorSession(
				zone.moddev.mc.orespawn.worldgen.GeomeConfig.globalProfile());
		GeologyEditorSession.OreSourceGroup sulfur = session.oreSourceGroups().stream()
				.filter(group -> "orespawn:sulfur".equals(group.material))
				.findFirst().orElseThrow(() -> new IllegalStateException("Shared Sulfur group is missing"));
		Set<String> owners = new HashSet<>();
		for (GeologyEditorSession.OreSourceCandidate candidate : sulfur.candidates) owners.add(candidate.owner);
		if (!owners.contains("baseminerals") || !owners.contains("electricadvantage")
				|| sulfur.outputCandidates().size() != 3) {
			throw new IllegalStateException("The manual profile must expose both providers and all three outputs");
		}
		System.out.println("ORE_SOURCES_CLIENT_PROBE providers=2 outputs=3 verified=true");
	}

	private void handleClientTick() {
		Minecraft minecraft = Minecraft.getInstance();
		if (stateTicks % 200 == 0) System.out.println("CLIENT_PROBE state=" + state
				+ " screen=" + (minecraft.screen == null ? "none" : minecraft.screen.getClass().getName()));
		if (++stateTicks > 3600) fail(minecraft, "Timed out in client probe state " + state);
		try {
			if (hideWindow != null) {
				try { hideWindow.invoke(null, minecraft.getWindow().getWindow()); }
				catch (ReflectiveOperationException failure) {
					throw new IllegalStateException("Could not hide the automatic client probe", failure);
				}
			}
			switch (state) {
				case 0:
					if (minecraft.screen instanceof MainMenuScreen) {
						if (Boolean.getBoolean("clientprobe.oreSources")) verifyDummyOreSources();
						minecraft.setScreen(CreateWorldScreen.create(minecraft.screen));
						nextState(1);
					}
					break;
				case 1:
					if (worldSettingsButton == null && minecraft.screen instanceof CreateWorldScreen) {
						for (Widget candidate : widgets(minecraft.screen)) {
							if (isWorldSettingsButton(candidate)) worldSettingsButton = candidate;
						}
					}
					if (worldSettingsButton == null && worldCreationButtons != null) {
						for (Widget candidate : worldCreationButtons) {
							if (isWorldSettingsButton(candidate)) worldSettingsButton = candidate;
						}
					}
					if (minecraft.screen instanceof CreateWorldScreen && worldSettingsButton != null) {
						// Forge 36 invokes the target-native OreSpawn button callback directly.
						((net.minecraft.client.gui.widget.button.Button) worldSettingsButton).onPress();
						nextState(2);
					}
					break;
				case 2:
					if (minecraft.screen instanceof OreSpawnWorldSettingsScreen && editorFrames >= 2) {
						worldSettingsOpened = true;
						validateCaptions((OreSpawnWorldSettingsScreen) minecraft.screen);
						validateLongEditorRoundTrip(minecraft, minecraft.screen);
						validateVanillaOreLifecycle(minecraft, "before_world");
						String localizedCaption = System.getProperty("clientprobe.recommendedCaption", "");
						if (!localizedCaption.isEmpty()) {
							String actual = I18n.get("button.orespawn.recommended");
							if (!localizedCaption.equals(actual)) {
								throw new IllegalStateException("Unexpected Recommended Defaults caption: " + actual);
							}
							Properties values = new Properties();
							values.setProperty("recommended", actual);
							try (FileOutputStream output = new FileOutputStream("client-locale-pass.properties")) {
								values.store(output, "OreSpawn localized editor check");
							}
							minecraft.stop();
							nextState(10);
							break;
						}
						nextState(3);
					}
					break;
				case 3:
					if (minecraft.screen instanceof OreSpawnWorldSettingsScreen) {
						OreSpawnWorldSettingsScreen root = (OreSpawnWorldSettingsScreen) minecraft.screen;
						Button target = nextNavigationButton(root);
						if (target == null) {
							if (editorRoutes.size() < 5) fail(minecraft,
									"Only exercised " + editorRoutes.size() + " editor routes: " + editorRoutes);
							((Screen) root).onClose();
							nextState(5);
						} else {
							Screen before = minecraft.screen;
							target.onPress();
							if (minecraft.screen != before && isOreSpawnEditor(minecraft.screen)) {
								editorRoutes.add(minecraft.screen.getClass().getSimpleName());
								editorFrames = 0;
								nextState(4);
							}
						}
					}
					break;
				case 4:
					if (isOreSpawnEditor(minecraft.screen) && editorFrames >= 2) {
						if (minecraft.screen instanceof GeologyMaterialsScreen)
							validateOreSourcesRoute(minecraft, minecraft.screen);
						validateCaptions(minecraft.screen);
						minecraft.screen.onClose();
						nextState(3);
					}
					break;
				case 5:
					if (minecraft.screen instanceof CreateWorldScreen) {
						createWorld(minecraft);
						nextState(6);
					}
					break;
				case 6:
					if (minecraft.level != null && minecraft.player != null && firstWorldFrames >= 8
							&& stateTicks >= 100) {
						stopIntegratedServer(minecraft);
						nextState(7);
					}
					break;
				case 7:
					if (minecraft.level == null && !minecraft.hasSingleplayerServer() && stateTicks >= 20) {
						validateVanillaOreLifecycle(minecraft, "after_world");
						minecraft.loadLevel(WORLD_DIRECTORY);
						nextState(8);
					}
					break;
				case 8:
					if (minecraft.level != null && minecraft.player != null && reloadWorldFrames >= 8
							&& stateTicks >= 100) {
						stopIntegratedServer(minecraft);
						nextState(9);
					}
					break;
				case 9:
					if (minecraft.level == null && !minecraft.hasSingleplayerServer()) {
						validateVanillaOreLifecycle(minecraft, "after_reload");
						writeMarker();
						minecraft.stop();
						nextState(10);
					}
					break;
				default:
					break;
			}
		} catch (RuntimeException | IOException failure) {
			fail(minecraft, failure.toString());
		}
	}

	private Button nextNavigationButton(OreSpawnWorldSettingsScreen root) {
		for (Widget widget : widgets(root)) {
			if (!(widget instanceof Button) || widget instanceof CycleButton) continue;
			Button button = (Button) widget;
			String caption = TextFormatting.stripFormatting(button.getMessage().getString());
			if (!attemptedButtons.add(caption)) continue;
			if (I18n.get("gui.done").equals(caption) || I18n.get("gui.cancel").equals(caption)
					|| I18n.get("button.orespawn.recommended").equals(caption)) continue;
			return button;
		}
		return null;
	}

	private static void validateCaptions(Screen screen) {
		for (Widget widget : widgets(screen)) {
			// Lists draw their own rows, and the cog has a descriptive tooltip.
			// Neither uses a visible button caption.
			if (widget instanceof CompactScrollList || widget instanceof CogButton) continue;
			String caption = TextFormatting.stripFormatting(widget.getMessage().getString());
			if (caption == null || caption.trim().isEmpty()
					|| caption.contains("options.generic_value")
					|| caption.startsWith("button.orespawn.")
					|| caption.startsWith("option.orespawn.")) {
				throw new IllegalStateException("Invalid client caption: " + widget.getMessage());
			}
		}
	}

	private void validateOreSourcesRoute(Minecraft minecraft, Screen materials) {
		Button ores = buttonWithCaption(materials,
				net.minecraft.client.resources.I18n.get("tab.orespawn.ores"));
		if (ores == null) throw new IllegalStateException("Missing ORES tab");
		ores.onPress();
		Button sources = buttonWithCaption(materials,
				net.minecraft.client.resources.I18n.get("button.orespawn.ore_sources"));
		if (sources == null) {
			throw new IllegalStateException("Missing Ore Sources route from ORES");
		}
		sources.onPress();
		if (!(minecraft.screen instanceof OreSourceListScreen)) {
			throw new IllegalStateException("Ore Sources route did not open");
		}
		OreSourceListScreen opened = (OreSourceListScreen) minecraft.screen;
		if (!vanillaOreSourcesVerified && Boolean.getBoolean("clientprobe.vanillaOreSources")) {
			validateVanillaOreSources(opened);
			vanillaOreSourcesVerified = true;
		}
		Button addGroup = buttonWithCaption(opened, "+");
		if (addGroup == null) throw new IllegalStateException("Missing Add Group control");
		addGroup.onPress();
		int lists = 0;
		for (Widget widget : opened.qualificationButtons()) {
			if (widget instanceof CompactScrollList) lists++;
		}
		if (lists != 2) throw new IllegalStateException("Ore Sources must show both compact lists: " + lists);
		opened.onClose();
		if (minecraft.screen != materials) {
			throw new IllegalStateException("Ore Sources did not return to ORES");
		}
	}

	private static void validateVanillaOreSources(OreSourceListScreen screen) {
		WorldGeologyProfile pending = WorldGeologyProfileManager.pendingNewWorldProfile();
		if (pending.manageVanillaOres()) {
			throw new IllegalStateException("The standalone Show All check must run with vanilla management off");
		}
		validateVanillaOreRows(screen);
		GeologyEditorSession session = new GeologyEditorSession(pending);
		JsonObject before = session.profile().rootCopy();
		for (GeologyEditorSession.OreSourceGroup group : session.oreSourceGroups()) {
			if (group.hasManagedPlacementSource() || !"keep_separate".equals(group.mode)) {
				throw new IllegalStateException("Show All should not put OreSpawn in charge of vanilla generation");
			}
		}
		if (!before.equals(session.profile().rootCopy())) {
			throw new IllegalStateException("Listing vanilla ores must not change the profile");
		}
		System.out.println("VANILLA_ORE_SOURCES_PASS management=off rows=10 profile=unchanged");
	}

	private void validateVanillaOreLifecycle(Minecraft minecraft, String phase) {
		if (!Boolean.getBoolean("clientprobe.vanillaOreSources")) return;
		Screen parent = minecraft.screen;
		WorldGeologyProfile global = zone.moddev.mc.orespawn.worldgen.GeomeConfig.globalProfile();
		JsonObject globalBefore = global.rootCopy();
		JsonObject activeBefore = WorldGeologyProfileManager.activeProfile().rootCopy();
		if (!"before_world".equals(phase) && !net.minecraft.tags.BlockTags.getAllTags()
				.getAvailableTags().contains(new net.minecraft.util.ResourceLocation("forge:ores/coal"))) {
			throw new IllegalStateException("Post-world check did not retain Forge's loaded ore tags");
		}
		for (boolean managed : new boolean[]{false, true}) {
			JsonObject root = global.rootCopy();
			root.addProperty("manage_vanilla_ores", managed);
			GeologyEditorSession session = new GeologyEditorSession(WorldGeologyProfile.fromJson(root, global));
			JsonObject before = session.profile().rootCopy();
			OreSourceListScreen screen = new OreSourceListScreen(parent, session);
			minecraft.setScreen(screen);
			validateVanillaOreRows(screen);
			for (GeologyEditorSession.OreSourceGroup group : session.oreSourceGroups()) {
				if (group.hasManagedPlacementSource() != managed)
					throw new IllegalStateException("Listing changed vanilla placement eligibility");
			}
			if (!before.equals(session.profile().rootCopy()))
				throw new IllegalStateException("Show All changed the editor profile");
			minecraft.setScreen(parent);
			String check = phase + ":" + managed;
			vanillaOreLifecycleChecks.add(check);
			System.out.println("VANILLA_ORE_LIFECYCLE_PASS " + check + " rows=10 profile=unchanged");
		}
		if (!globalBefore.equals(global.rootCopy())
				|| !activeBefore.equals(WorldGeologyProfileManager.activeProfile().rootCopy()))
			throw new IllegalStateException("Browsing Ore Sources changed a live generation profile");
	}

	private static void validateVanillaOreRows(OreSourceListScreen screen) {
		if (firstList(screen).size() != 0) {
			throw new IllegalStateException("Routine vanilla ores should start hidden");
		}
		Button showAll = buttonWithCaption(screen, I18n.get("button.orespawn.show_all"));
		if (showAll == null) throw new IllegalStateException("Missing Show All control");
		showAll.onPress();
		CompactScrollList groups = firstList(screen);
		String[] expected = { "Coal", "Diamond", "Emerald", "Gold", "Gold", "Iron", "Lapis", "Netherite Scrap", "Quartz", "Redstone" };
		if (groups.size() != expected.length) {
			throw new IllegalStateException("Show All should list ten target-native vanilla ore groups, found " + groups.size());
		}
		for (int row = 0; row < expected.length; row++) {
			if (!groups.rowText(row).startsWith(expected[row] + " - ")) {
				throw new IllegalStateException("Unexpected vanilla ore row: " + groups.rowText(row));
			}
		}
		Button hideSingles = buttonWithCaption(screen, I18n.get("button.orespawn.ore_source.hide_single"));
		if (hideSingles == null) throw new IllegalStateException("Missing Hide Singles control");
		hideSingles.onPress();
		if (firstList(screen).size() != 0) throw new IllegalStateException("Hide Singles should hide vanilla ores");
	}

	private static CompactScrollList firstList(Screen screen) {
		for (Widget widget : widgets(screen)) {
			if (widget instanceof CompactScrollList) return (CompactScrollList) widget;
		}
		throw new IllegalStateException("Missing Groups list");
	}

	private static Button buttonWithCaption(Screen screen, String caption) {
		for (Widget widget : widgets(screen)) {
			if (widget instanceof Button && caption.equals(
					TextFormatting.stripFormatting(widget.getMessage().getString()))) {
				return (Button) widget;
			}
		}
		return null;
	}

	private void validateLongEditorRoundTrip(Minecraft minecraft, Screen parent) {
		JsonObject root = WorldGeologyProfile.recommended(true).rootCopy();
		JsonObject ores = new JsonObject();
		JsonObject ore = new JsonObject();
		ore.addProperty("enabled", true);
		ore.addProperty("block", "minecraft:diamond_ore");
		JsonObject oreDimensions = new JsonObject();
		JsonObject oreRule = new JsonObject();
		oreRule.addProperty("enabled", true);
		oreRule.addProperty("min_y", 0);
		oreRule.addProperty("max_y", 64);
		oreRule.addProperty("frequency", 1.0D);
		oreRule.addProperty("quantity", 8);
		oreRule.addProperty("discard_chance_on_air_exposure", 0.0D);
		oreRule.addProperty("pattern", "vein");
		oreRule.addProperty("height_distribution", "uniform");
		oreRule.addProperty("spread", 8);
		oreRule.addProperty("vertical_spread", 4);
		oreRule.addProperty("node_size", 4);
		oreRule.add("host_families", new JsonArray());
		oreRule.add("host_blocks", values(
				"example:ore_host_block_identifier_longer_than_thirty_two_characters"));
		oreRule.add("host_tags", values(
				"forge:ore_host_tag_identifier_longer_than_thirty_two_characters",
				"forge:second_ore_host_tag_in_the_same_comma_separated_list"));
		oreDimensions.add("minecraft:overworld", oreRule);
		ore.add("dimensions", oreDimensions);
		ores.add("example:long_editor_ore", ore);
		root.add("ores", ores);

		JsonObject deposits = new JsonObject();
		JsonObject deposit = new JsonObject();
		deposit.addProperty("enabled", true);
		deposit.addProperty("block", "minecraft:water");
		JsonObject fluidDimensions = new JsonObject();
		JsonObject fluidRule = new JsonObject();
		fluidRule.addProperty("enabled", true);
		fluidRule.addProperty("min_y", 0);
		fluidRule.addProperty("max_y", 48);
		fluidRule.addProperty("frequency", 0.08D);
		fluidRule.addProperty("min_radius", 5);
		fluidRule.addProperty("max_radius", 12);
		fluidRule.addProperty("min_vertical_radius", 2);
		fluidRule.addProperty("max_vertical_radius", 5);
		fluidRule.addProperty("max_lobes", 4);
		fluidRule.addProperty("min_solid_cover", 2);
		fluidRule.addProperty("min_solid_shell", 1);
		fluidRule.add("host_families", new JsonArray());
		fluidRule.add("host_blocks", values(
				"example:fluid_host_block_identifier_longer_than_thirty_two_characters"));
		fluidRule.add("host_tags", values(
				"forge:fluid_host_tag_identifier_longer_than_thirty_two_characters",
				"forge:second_fluid_host_tag_in_the_same_comma_separated_list"));
		fluidRule.add("biome_ids", values(
				"example:included_biome_identifier_longer_than_thirty_two_characters"));
		fluidRule.add("excluded_biome_ids", values(
				"example:excluded_biome_identifier_longer_than_thirty_two_characters"));
		fluidRule.add("biome_dictionary", values(
				"INCLUDED_DICTIONARY_VALUE_LONGER_THAN_THIRTY_TWO_CHARACTERS",
				"SECOND_INCLUDED_DICTIONARY_VALUE_IN_THE_COMMA_LIST"));
		fluidRule.add("excluded_biome_dictionary", values(
				"EXCLUDED_DICTIONARY_VALUE_LONGER_THAN_THIRTY_TWO_CHARACTERS"));
		fluidRule.add("geomes", new JsonObject());
		fluidDimensions.add("minecraft:overworld", fluidRule);
		deposit.add("dimensions", fluidDimensions);
		deposits.add("example:long_editor_deposit", deposit);
		root.add("fluid_deposits", deposits);
		// Keep the synthetic profile in the editor's canonical shape so this
		// assertion is about preservation of the eight long text fields rather
		// than the session adding an unrelated optional empty section.
		root.add("geomes", new JsonObject());

		GeologyEditorSession session = new GeologyEditorSession(
				WorldGeologyProfile.recommended(true).withRoot(root));
		String before = session.root().toString();

		OreDimensionScreen oreScreen = new OreDimensionScreen(parent, session,
				"example:long_editor_ore", "minecraft:overworld");
		initializeScreen(oreScreen, minecraft);
		pressDone(oreScreen);

		FluidDepositDimensionScreen fluidScreen = new FluidDepositDimensionScreen(parent, session,
				"example:long_editor_deposit", "minecraft:overworld");
		initializeScreen(fluidScreen, minecraft);
		pressDone(fluidScreen);

		String after = session.root().toString();
		if (!before.equals(after)) {
			throw new IllegalStateException("Opening and saving long editor values changed profile JSON\nBefore: "
					+ before + "\nAfter: " + after);
		}
		longEditorRoundTrip = true;
	}

	private static JsonArray values(String... entries) {
		JsonArray result = new JsonArray();
		for (String entry : entries) result.add(new JsonPrimitive(entry));
		return result;
	}

	private static void initializeScreen(Screen screen, Minecraft minecraft) {
		for (Method method : Screen.class.getDeclaredMethods()) {
			Class<?>[] parameters = method.getParameterTypes();
			if (parameters.length != 3 || parameters[0] != Minecraft.class
					|| parameters[1] != int.class || parameters[2] != int.class
					|| method.getReturnType() != void.class) continue;
			try {
				method.setAccessible(true);
				method.invoke(screen, minecraft, 640, 480);
				return;
			} catch (ReflectiveOperationException failure) {
				throw new IllegalStateException("Could not initialize target-native editor", failure);
			}
		}
		throw new IllegalStateException("Could not locate Forge 36 Screen initialization method");
	}

	private static void pressDone(Screen screen) {
		for (Widget widget : widgets(screen)) {
			if (!(widget instanceof Button)) continue;
			String caption = TextFormatting.stripFormatting(((Button) widget).getMessage().getString());
			if (I18n.get("gui.done").equals(caption)) {
				((Button) widget).onPress();
				return;
			}
		}
		throw new IllegalStateException("Editor did not expose its Done action: "
				+ screen.getClass().getSimpleName());
	}

	private static boolean isOreSpawnEditor(Screen screen) {
		return screen != null && screen.getClass().getName().startsWith(
				"zone.moddev.mc.orespawn.client.");
	}

	private static boolean isWorldSettingsButton(Widget widget) {
		return widget instanceof net.minecraft.client.gui.widget.button.Button
				&& TextFormatting.stripFormatting(widget.getMessage().getString())
						.toLowerCase(java.util.Locale.ROOT).contains("orespawn");
	}

	private static void createWorld(Minecraft minecraft) {
		DynamicRegistries.Impl registries = DynamicRegistries.builtin();
		DimensionGeneratorSettings generator = DimensionGeneratorSettings.makeDefault(
				registries.registryOrThrow(Registry.DIMENSION_TYPE_REGISTRY),
				registries.registryOrThrow(Registry.BIOME_REGISTRY),
				registries.registryOrThrow(Registry.NOISE_GENERATOR_SETTINGS_REGISTRY))
				.withSeed(false, OptionalLong.of(0L));
		WorldSettings settings = new WorldSettings("OreSpawn Client Smoke", GameType.CREATIVE,
				false, Difficulty.NORMAL, true, new GameRules(), DatapackCodec.DEFAULT);
		minecraft.createLevel(WORLD_DIRECTORY, settings, registries, generator);
	}

	private static java.util.List<Widget> widgets(Screen screen) {
		java.util.List<Widget> result = new java.util.ArrayList<>();
		for (net.minecraft.client.gui.IGuiEventListener child : screen.children()) {
			if (child instanceof Widget) result.add((Widget) child);
		}
		return result;
	}

	private static void stopIntegratedServer(Minecraft minecraft) {
		// Match Forge 36's target-native disconnect path. unloadWorld(Screen) clears
		// the integrated-server state as well as the client world; loadWorld(null) only
		// swaps the client world on this target and would leave reload stuck.
		if (minecraft.level != null) minecraft.level.disconnect();
		minecraft.clearLevel(new MainMenuScreen());
	}

	private void writeMarker() throws IOException {
		Properties values = new Properties();
		values.setProperty("world_settings_opened", Boolean.toString(worldSettingsOpened));
		values.setProperty("long_editor_roundtrip", Boolean.toString(longEditorRoundTrip));
		values.setProperty("vanilla_ore_sources_verified", Boolean.toString(vanillaOreSourcesVerified));
		values.setProperty("vanilla_ore_lifecycle_checks", Integer.toString(vanillaOreLifecycleChecks.size()));
		values.setProperty("editor_routes", Integer.toString(editorRoutes.size()));
		values.setProperty("editor_classes", editorRoutes.toString());
		values.setProperty("first_world_rendered", Boolean.toString(firstWorldFrames >= 8));
		values.setProperty("reload_rendered", Boolean.toString(reloadWorldFrames >= 8));
		values.setProperty("world_directory", WORLD_DIRECTORY);
		try (FileOutputStream output = new FileOutputStream(new File("client-smoke-pass.properties"))) {
			values.store(output, "OreSpawn Forge 1.16.5 client integration gate");
		}
	}

	private void nextState(int next) {
		state = next;
		stateTicks = 0;
	}

	private static void fail(Minecraft minecraft, String message) {
		try {
			Properties values = new Properties(); values.setProperty("failure", message);
			try (FileOutputStream output = new FileOutputStream(new File("client-smoke-failure.properties"))) {
				values.store(output, "OreSpawn client probe failure");
			}
		} catch (IOException ignored) {
		}
		minecraft.stop();
		throw new IllegalStateException(message);
	}
}
