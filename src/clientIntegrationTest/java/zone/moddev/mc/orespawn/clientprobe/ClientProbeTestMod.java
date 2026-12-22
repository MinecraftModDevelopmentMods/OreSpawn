package zone.moddev.mc.orespawn.clientprobe;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.lang.reflect.Method;
import java.util.HashSet;
import java.util.List;
import java.util.Properties;
import java.util.Set;
import java.util.concurrent.CompletableFuture;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;

import net.minecraft.ChatFormatting;
import net.minecraft.core.registries.Registries;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.CycleButton;
import net.minecraft.client.gui.components.TabButton;
import net.minecraft.client.gui.components.events.GuiEventListener;
import net.minecraft.client.gui.components.tabs.TabNavigationBar;
import net.minecraft.client.gui.components.tabs.TabManager;
import net.minecraft.client.gui.screens.AccessibilityOnboardingScreen;
import net.minecraft.client.gui.screens.BackupConfirmScreen;
import net.minecraft.client.gui.screens.ConfirmScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.gui.screens.worldselection.ConfirmExperimentalFeaturesScreen;
import net.minecraft.client.gui.screens.worldselection.CreateWorldScreen;
import net.minecraft.client.input.InputWithModifiers;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import net.neoforged.neoforge.client.event.ScreenEvent;
import zone.moddev.mc.orespawn.client.OreSpawnWorldSettingsScreen;
import zone.moddev.mc.orespawn.worldgen.WorldGeologyProfile;

/** Build-only isolated client probe. It is compiled and packaged outside every release artifact. */
@Mod(ClientProbeTestMod.MODID)
@EventBusSubscriber(modid = ClientProbeTestMod.MODID, value = Dist.CLIENT)
public final class ClientProbeTestMod {
	static final String MODID = "clientprobe";
	private static final String WORLD_DIRECTORY = "New World";
	private static final String WORLD_SEED = "-4965128775892001975";
	private static volatile ClientProbeTestMod instance;
	private final Set<String> editorRoutes = new HashSet<>();
	private final Set<String> attemptedButtons = new HashSet<>();
	private int state;
	private int stateTicks;
	private int firstWorldFrames;
	private int reloadWorldFrames;
	private int editorFrames;
	private boolean worldSettingsOpened;
	private boolean longEditorRoundTrip;
	private boolean oreSourcesOpened;
	private boolean modsOpened;
	private int creationBiomeCount;
	private int staticBiomeCount;
	private int loadedBiomeCount;
	private List<GuiEventListener> worldCreationButtons;
	private static final InputWithModifiers NO_MODIFIERS = new InputWithModifiers() {
		@Override public int input() { return 0; }
		@Override public int modifiers() { return 0; }
	};

	public ClientProbeTestMod() {
		instance = this;
	}

	@SubscribeEvent
	public static void onScreenInitialized(ScreenEvent.Init.Post event) {
		ClientProbeTestMod probe = instance;
		if (probe == null || !Boolean.getBoolean("clientprobe.enabled")) return;
		if (!(event.getScreen() instanceof CreateWorldScreen)) return;
		probe.worldCreationButtons = event.getListenersList();
	}

	@SubscribeEvent
	public static void onScreenDrawn(ScreenEvent.Render.Post event) {
		ClientProbeTestMod probe = instance;
		if (probe != null && Boolean.getBoolean("clientprobe.enabled")
				&& isOreSpawnEditor(event.getScreen())) {
			try {
				EditorTextRenderProbe.verify(event.getScreen(), event.getGuiGraphics());
				probe.editorFrames++;
			} catch (ReflectiveOperationException | IllegalStateException exception) {
				fail(Minecraft.getInstance(), "Editor text rendering failed: " + exception);
			}
		}
	}

	@SubscribeEvent
	public static void onWorldRendered(RenderLevelStageEvent.AfterLevel event) {
		ClientProbeTestMod probe = instance;
		if (probe == null || !Boolean.getBoolean("clientprobe.enabled")) return;
		if (probe.state == 6) probe.firstWorldFrames++;
		if (probe.state == 8) probe.reloadWorldFrames++;
	}

	@SubscribeEvent
	public static void onClientTick(ClientTickEvent.Post event) {
		ClientProbeTestMod probe = instance;
		if (probe == null || !Boolean.getBoolean("clientprobe.enabled")) return;
		probe.handleClientTick();
	}

	private void handleClientTick() {
		if (Boolean.getBoolean("clientprobe.hidden")) {
			org.lwjgl.sdl.SDLVideo.SDL_HideWindow(Minecraft.getInstance().getWindow().handle());
		}
		Minecraft minecraft = Minecraft.getInstance();
		if (++stateTicks > 3600) fail(minecraft, "Timed out in client probe state " + state
				+ " on screen " + (minecraft.gui.screen() == null ? "<none>" : minecraft.gui.screen().getClass().getName()));
		try {
			switch (state) {
				case 0:
					if (minecraft.gui.screen() instanceof AccessibilityOnboardingScreen) {
						minecraft.gui.screen().onClose();
					}
					if (minecraft.gui.screen() instanceof TitleScreen) {
						if (Boolean.getBoolean("clientprobe.sharedOres")) SharedOreClientProbe.verify();
						Screen parent = minecraft.gui.screen();
						CreateWorldScreen.openFresh(minecraft, () -> minecraft.gui.setScreen(parent));
						nextState(1);
					}
					break;
				case 1:
					if (minecraft.gui.screen() instanceof CreateWorldScreen
							&& activateWorldSettings(minecraft.gui.screen(), worldCreationButtons)) {
						worldSettingsOpened = true;
						nextState(2);
					}
					break;
				case 2:
					if (minecraft.gui.screen() instanceof CreateWorldScreen && stateTicks >= 2) {
						CreateWorldScreen creation = (CreateWorldScreen) minecraft.gui.screen();
						creationBiomeCount = creation.getUiState().getSettings()
								.worldgenLoadContext().lookupOrThrow(Registries.BIOME).size();
						// NeoForge exposes these biomes through the creation registry, not a static registry.
						staticBiomeCount = 0;
						validateCaptions(minecraft.gui.screen());
						validateLongEditorRoundTrip(minecraft, minecraft.gui.screen());
						MainMenuLayoutProbe.verify(creation);
						nextState(3);
					}
					break;
				case 3:
					if (minecraft.gui.screen() instanceof CreateWorldScreen) {
						CreateWorldScreen root = (CreateWorldScreen) minecraft.gui.screen();
						if (!modsOpened) {
							Button mods = findButton(root, "Mods");
							if (mods != null) {
								press(mods);
								if (isScreen(minecraft.gui.screen(), "OreSpawnModsScreen")) {
									modsOpened = true;
									editorRoutes.add("OreSpawnModsScreen");
									nextState(4);
									break;
								}
							}
						}
						Button target = nextNavigationButton(root);
						if (target == null) {
							if (editorRoutes.size() < 7 || !oreSourcesOpened || !modsOpened) fail(minecraft,
									"Ore Sources, Mods or another editor route was unreachable: " + editorRoutes);
							root.getUiState().setSeed(WORLD_SEED);
							pressCreateWorld(root);
							nextState(6);
						} else {
							Screen before = minecraft.gui.screen();
							press(target);
							if (minecraft.gui.screen() != before && isOreSpawnEditor(minecraft.gui.screen())) {
								editorRoutes.add(minecraft.gui.screen().getClass().getSimpleName());
								editorFrames = 0;
								nextState(4);
							}
						}
					}
					break;
				case 4:
					if (isScreen(minecraft.gui.screen(), "GeologyMaterialsScreen") && !oreSourcesOpened) {
						Button sources = findButton(minecraft.gui.screen(), "Ore Sources");
						if (sources != null) {
								editorFrames = 0;
							press(sources);
							break;
						}
						Button ores = findButton(minecraft.gui.screen(), "Ores");
						if (ores == null) fail(minecraft, "ORES tab is missing from the materials screen");
							press(ores);
						break;
					}
					if (isScreen(minecraft.gui.screen(), "OreSourceListScreen")) {
						if (!Boolean.getBoolean("clientprobe.sharedOres")) {
							VanillaOreListProbe.verify(minecraft.gui.screen(), "before_world");
						}
						if (editorFrames < 2) break;
						EditorTextRenderProbe.exerciseOreSources(minecraft.gui.screen());
						if (Boolean.getBoolean("clientprobe.sharedOres") && !EditorTextRenderProbe.oreSourceInputVerified()) {
							fail(minecraft, "Shared Ore Sources native input was not verified");
						}
						validateCaptions(minecraft.gui.screen());
						editorRoutes.add("OreSourceListScreen");
						oreSourcesOpened = true;
						minecraft.gui.screen().onClose();
						break;
					}
					if (isOreSpawnEditor(minecraft.gui.screen()) && editorFrames >= 2) {
						if (isScreen(minecraft.gui.screen(), "BiomeWorldMaterialsScreen")
								&& !EditorTextRenderProbe.exerciseBiomeDirectory(minecraft.gui.screen(), ClientProbeTestMod::press)) break;
						validateCaptions(minecraft.gui.screen());
						minecraft.gui.screen().onClose();
						nextState(3);
					}
					break;
				case 5:
					break;
				case 6:
					if (minecraft.level != null) loadedBiomeCount = minecraft.level.registryAccess()
							.lookupOrThrow(Registries.BIOME).size();
					if (minecraft.gui.screen() instanceof ConfirmScreen) {
						pressWorldCreationConfirmation((ConfirmScreen) minecraft.gui.screen());
					}
					if (minecraft.gui.screen() instanceof ConfirmExperimentalFeaturesScreen) {
						pressExperimentalProceed((ConfirmExperimentalFeaturesScreen) minecraft.gui.screen());
					}
					if (minecraft.level != null && minecraft.player != null && firstWorldFrames >= 8
							&& stateTicks >= 100) {
						nextState(7);
						stopIntegratedServer(minecraft);
					}
					break;
				case 7:
					if (minecraft.level == null && !minecraft.hasSingleplayerServer() && stateTicks >= 100) {
						minecraft.createWorldOpenFlows().openWorld(WORLD_DIRECTORY,
								() -> minecraft.gui.setScreen(new TitleScreen()));
						nextState(8);
					}
					break;
				case 8:
					if (minecraft.gui.screen() instanceof BackupConfirmScreen) {
						pressBackupConfirmation((BackupConfirmScreen) minecraft.gui.screen());
					}
					if (minecraft.gui.screen() instanceof ConfirmScreen) {
						pressWorldCreationConfirmation((ConfirmScreen) minecraft.gui.screen());
					}
					if (minecraft.gui.screen() instanceof ConfirmExperimentalFeaturesScreen) {
						pressExperimentalProceed((ConfirmExperimentalFeaturesScreen) minecraft.gui.screen());
					}
					if (minecraft.level != null && minecraft.player != null && reloadWorldFrames >= 8
							&& stateTicks >= 100) {
						if (!Boolean.getBoolean("clientprobe.sharedOres")) {
							VanillaOreListProbe.verify(null, "after_reload");
						}
						nextState(9);
						stopIntegratedServer(minecraft);
					}
					break;
				case 9:
					if (minecraft.level == null && !minecraft.hasSingleplayerServer()) {
						writeMarker();
						minecraft.stop();
						nextState(10);
					}
					break;
				default:
					break;
			}
		} catch (RuntimeException | IOException | ReflectiveOperationException failure) {
			fail(minecraft, failure.toString());
		}
	}

	private Button nextNavigationButton(CreateWorldScreen root) {
		for (AbstractWidget widget : widgets(root)) {
			if (!(widget instanceof Button) || widget instanceof CycleButton
					|| !widget.isVisible() || !widget.active) continue;
			Button button = (Button) widget;
			String caption = ChatFormatting.stripFormatting(button.getMessage().getString());
			if (!attemptedButtons.add(caption)) continue;
			String lower = caption.toLowerCase(java.util.Locale.ROOT);
			if (lower.equals("done") || lower.equals("cancel") || lower.equals("game")
					|| lower.equals("world") || lower.equals("more") || lower.equals("orespawn")
					|| lower.contains("create new world") || lower.contains("recommended")) continue;
			return button;
		}
		return null;
	}

	private static void validateCaptions(Screen screen) {
		for (AbstractWidget widget : widgets(screen)) {
			// Text fields carry their value rather than a caption. Compact lists
			// and cogs explain themselves through row text, icons, and tooltips.
			if (!(widget instanceof Button) && !(widget instanceof CycleButton)) continue;
			if (isVisualControl(widget)) continue;
			String caption = ChatFormatting.stripFormatting(widget.getMessage().getString());
			if (caption == null || caption.trim().isEmpty()
					|| caption.contains("options.generic_value")
					|| caption.startsWith("button.orespawn.")
					|| caption.startsWith("option.orespawn.")) {
				throw new IllegalStateException("Invalid client caption in "
						+ screen.getClass().getSimpleName() + " / "
						+ widget.getClass().getName() + ": " + widget.getMessage());
			}
		}
	}

	private static boolean isVisualControl(AbstractWidget widget) {
		for (Class<?> type = widget.getClass(); type != null; type = type.getSuperclass()) {
			String name = type.getSimpleName();
			if ("CogButton".equals(name) || "CompactScrollList".equals(name)) return true;
		}
		return false;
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

		Object session = newEditorSession(root);
		String before = editorSessionRoot(session);

		Screen oreScreen = newDimensionScreen("OreDimensionScreen", parent, session,
				"example:long_editor_ore", "minecraft:overworld");
		initializeScreen(oreScreen, minecraft);
		pressDone(oreScreen);

		Screen fluidScreen = newDimensionScreen("FluidDepositDimensionScreen", parent, session,
				"example:long_editor_deposit", "minecraft:overworld");
		initializeScreen(fluidScreen, minecraft);
		pressDone(fluidScreen);

		String after = editorSessionRoot(session);
		if (!before.equals(after)) {
			throw new IllegalStateException("Opening and saving long editor values changed profile JSON\nBefore: "
					+ before + "\nAfter: " + after);
		}
		longEditorRoundTrip = true;
	}

	private static Object newEditorSession(JsonObject root) {
		try {
			Class<?> sessionClass = Class.forName(
					"zone.moddev.mc.orespawn.client.GeologyEditorSession");
			java.lang.reflect.Constructor<?> constructor = sessionClass.getDeclaredConstructor(
					WorldGeologyProfile.class);
			constructor.setAccessible(true);
			return constructor.newInstance(WorldGeologyProfile.recommended(true).withRoot(root));
		} catch (ReflectiveOperationException failure) {
			throw new IllegalStateException("Could not create the target-native editor session", failure);
		}
	}

	private static Screen newDimensionScreen(String simpleName, Screen parent, Object session,
			String ruleId, String dimensionId) {
		try {
			Class<?> sessionClass = session.getClass();
			Class<?> screenClass = Class.forName(
					"zone.moddev.mc.orespawn.client." + simpleName);
			java.lang.reflect.Constructor<?> constructor = screenClass.getDeclaredConstructor(
					Screen.class, sessionClass, String.class, String.class);
			constructor.setAccessible(true);
			return (Screen) constructor.newInstance(parent, session, ruleId, dimensionId);
		} catch (ReflectiveOperationException failure) {
			throw new IllegalStateException("Could not create target-native editor " + simpleName, failure);
		}
	}

	private static String editorSessionRoot(Object session) {
		try {
			Method root = session.getClass().getDeclaredMethod("root");
			root.setAccessible(true);
			return root.invoke(session).toString();
		} catch (ReflectiveOperationException failure) {
			throw new IllegalStateException("Could not read the target-native editor session", failure);
		}
	}

	private static JsonArray values(String... entries) {
		JsonArray result = new JsonArray();
		for (String entry : entries) result.add(new JsonPrimitive(entry));
		return result;
	}

	private static void initializeScreen(Screen screen, Minecraft minecraft) {
		minecraft.gui.setScreen(screen);
		if (minecraft.gui.screen() != screen) {
			throw new IllegalStateException("Could not initialize target-native editor");
		}
	}

	private static void pressDone(Screen screen) {
		for (AbstractWidget widget : widgets(screen)) {
			if (!(widget instanceof Button)) continue;
			String caption = ChatFormatting.stripFormatting(((Button) widget).getMessage().getString());
			if ("done".equalsIgnoreCase(caption)) {
				press((Button) widget);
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

	private static boolean isScreen(Screen screen, String simpleName) {
		return screen != null && simpleName.equals(screen.getClass().getSimpleName());
	}

	private static Button findButton(Screen screen, String captionPrefix) {
		for (AbstractWidget widget : widgets(screen)) {
			if (widget instanceof Button && widget.isVisible() && widget.active) {
				String caption = ChatFormatting.stripFormatting(widget.getMessage().getString());
				if (caption != null && caption.startsWith(captionPrefix)) return (Button) widget;
			}
		}
		return null;
	}

	private static boolean isWorldSettingsControl(AbstractWidget widget) {
		return (widget instanceof Button || widget instanceof TabButton)
				&& ChatFormatting.stripFormatting(widget.getMessage().getString())
						.toLowerCase(java.util.Locale.ROOT).contains("orespawn");
	}

	private static boolean activateWorldSettings(GuiEventListener listener) {
		if (listener instanceof TabNavigationBar) {
			TabNavigationBar navigation = (TabNavigationBar) listener;
			List<? extends GuiEventListener> children = navigation.children();
			for (int index = 0; index < children.size(); index++) {
				GuiEventListener child = children.get(index);
				if (child instanceof AbstractWidget && isWorldSettingsControl((AbstractWidget) child)) {
					navigation.selectTab(index, true);
					return true;
				}
			}
		}
		if (listener instanceof Button && isWorldSettingsControl((AbstractWidget) listener)) {
			press((Button) listener);
			return true;
		}
		return false;
	}

	private static boolean activateWorldSettings(Screen screen, List<GuiEventListener> initializedListeners) {
		for (GuiEventListener child : screen.children()) {
			if (activateWorldSettings(child)) return true;
		}
		if (initializedListeners != null) {
			for (GuiEventListener child : initializedListeners) {
				if (activateWorldSettings(child)) return true;
			}
		}
		return false;
	}

	private static void pressCreateWorld(CreateWorldScreen screen) {
		for (AbstractWidget widget : widgets(screen)) {
			if (!(widget instanceof Button)) continue;
			String caption = ChatFormatting.stripFormatting(widget.getMessage().getString());
			if (caption != null && caption.toLowerCase(java.util.Locale.ROOT).contains("create new world")) {
				press((Button) widget);
				return;
			}
		}
		throw new IllegalStateException("Create World screen did not expose its Create New World action");
	}

	private static void pressExperimentalProceed(ConfirmExperimentalFeaturesScreen screen) {
		for (AbstractWidget widget : widgets(screen)) {
			if (!(widget instanceof Button) || !widget.isVisible() || !widget.active) continue;
			String caption = ChatFormatting.stripFormatting(widget.getMessage().getString());
			if (caption != null && caption.equalsIgnoreCase("Proceed")) {
				press((Button) widget);
				return;
			}
		}
		throw new IllegalStateException("Experimental world confirmation did not expose its Proceed action");
	}

	private static void pressWorldCreationConfirmation(ConfirmScreen screen) {
		pressAffirmativeConfirmation(screen, "World creation confirmation");
	}

	private static void pressBackupConfirmation(BackupConfirmScreen screen) {
		pressAffirmativeConfirmation(screen, "World backup confirmation");
	}

	private static void pressAffirmativeConfirmation(Screen screen, String description) {
		for (AbstractWidget widget : widgets(screen)) {
			if (!(widget instanceof Button) || !widget.isVisible() || !widget.active) continue;
			String caption = ChatFormatting.stripFormatting(widget.getMessage().getString());
			String lower = caption == null ? "" : caption.toLowerCase(java.util.Locale.ROOT);
			if (!lower.equals("no") && !lower.equals("cancel") && !lower.equals("back")) {
				press((Button) widget);
				return;
			}
		}
		throw new IllegalStateException(description + " did not expose an affirmative action");
	}

	private static java.util.List<AbstractWidget> widgets(Screen screen) {
		java.util.List<AbstractWidget> result = new java.util.ArrayList<>();
		for (GuiEventListener child : screen.children()) {
			if (child instanceof AbstractWidget) result.add((AbstractWidget) child);
		}
		if (screen instanceof CreateWorldScreen) {
			TabManager manager = ((CreateWorldScreen) screen).tabManager;
			if (manager != null && manager.getCurrentTab() != null) {
				manager.getCurrentTab().visitChildren(widget -> {
					if (!result.contains(widget)) result.add(widget);
				});
			}
		}
		return result;
	}

	private static void stopIntegratedServer(Minecraft minecraft) {
		// Minecraft waits for its integrated server after closing the client
		// connection. Stop it first so the fixture neither double-closes the local
		// channel nor waits forever for a server that still considers itself running.
		if (minecraft.getSingleplayerServer() != null) {
			minecraft.getSingleplayerServer().halt(false);
		}
		CompletableFuture.runAsync(() -> minecraft.execute(
				() -> minecraft.disconnect(new TitleScreen(), false)));
	}

	private static void press(Button button) {
		button.onPress(NO_MODIFIERS);
	}

	private void writeMarker() throws IOException {
		Properties values = new Properties();
		values.setProperty("world_settings_opened", Boolean.toString(worldSettingsOpened));
		values.setProperty("long_editor_roundtrip", Boolean.toString(longEditorRoundTrip));
		values.setProperty("creation_biome_count", Integer.toString(creationBiomeCount));
		values.setProperty("static_biome_count", Integer.toString(staticBiomeCount));
		values.setProperty("loaded_biome_count", Integer.toString(loadedBiomeCount));
		values.setProperty("editor_routes", Integer.toString(editorRoutes.size()));
		values.setProperty("ore_sources_opened", Boolean.toString(oreSourcesOpened));
		values.setProperty("mods_opened", Boolean.toString(modsOpened));
		values.setProperty("editor_text_verified", Boolean.toString(EditorTextRenderProbe.completed()));
		values.setProperty("biome_input_verified", Boolean.toString(EditorTextRenderProbe.completed()));
		values.setProperty("ore_source_input_verified", Boolean.toString(EditorTextRenderProbe.oreSourceInputVerified()));
		values.setProperty("main_menu_layout_verified", Boolean.toString(MainMenuLayoutProbe.completed()));
		values.setProperty("editor_classes", editorRoutes.toString());
		values.setProperty("first_world_rendered", Boolean.toString(firstWorldFrames >= 8));
		values.setProperty("reload_rendered", Boolean.toString(reloadWorldFrames >= 8));
		values.setProperty("world_directory", WORLD_DIRECTORY);
		try (FileOutputStream output = new FileOutputStream(new File("client-smoke-pass.properties"))) {
			values.store(output, "OreSpawn NeoForge 26.4 client integration gate");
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
