package zone.moddev.mc.orespawn.clientprobe;

import java.lang.reflect.Field;
import java.lang.reflect.Method;

import com.mojang.blaze3d.platform.InputConstants;

import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.input.MouseButtonInfo;
import net.minecraft.client.resources.language.I18n;
import zone.moddev.mc.orespawn.worldgen.WorldGeologyProfile;
import zone.moddev.mc.orespawn.worldgen.WorldGeologyProfileManager;

/** Check the same filter and row clicks before and after the game loads its block tags. */
final class VanillaOreListProbe {
	private VanillaOreListProbe() { }

	static void verify(Screen screen, String phase) {
		try {
			if (screen == null) screen = loadedWorldEditor();
			Object session = field(screen, "session");
			String before = field(session, "root").toString();
			int initial = size(field(screen, "groupList"));
			press(screen, "button.orespawn.show_all");
			AbstractWidget groups = (AbstractWidget) field(screen, "groupList");
			int total = size(groups);
			if (total != 11) throw new IllegalStateException("Expected 11 vanilla ore groups, found " + total);

			Object previous = field(screen, "selectedKey");
			click(screen, groups.getX() + 6, groups.getY() + 22);
			if (previous.equals(field(screen, "selectedKey")) || size(field(screen, "outputList")) == 0) {
				throw new IllegalStateException("Selecting a vanilla ore did not open its outputs");
			}
			press(screen, "button.orespawn.ore_source.hide_single");
			if (size(field(screen, "groupList")) != initial || !before.equals(field(session, "root").toString())) {
				throw new IllegalStateException("Viewing vanilla ores changed the filter result or the profile");
			}
			System.out.println("VANILLA_ORE_LIST_PASS " + phase + " rows=" + total + " original=" + initial);
		} catch (ReflectiveOperationException e) {
			throw new IllegalStateException("Could not inspect the Ore Sources screen", e);
		}
	}

	private static Screen loadedWorldEditor() throws ReflectiveOperationException {
		Class<?> session = Class.forName("zone.moddev.mc.orespawn.client.GeologyEditorSession");
		var constructor = session.getDeclaredConstructor(WorldGeologyProfile.class);
		constructor.setAccessible(true);
		var editor = Class.forName("zone.moddev.mc.orespawn.client.OreSourceListScreen")
				.getDeclaredConstructor(Screen.class, session);
		editor.setAccessible(true);
		Screen screen = (Screen) editor.newInstance(null, constructor.newInstance(WorldGeologyProfileManager.activeProfile()));
		screen.init(426, 265);
		return screen;
	}

	private static int size(Object list) throws ReflectiveOperationException {
		Method size = list.getClass().getDeclaredMethod("size");
		size.setAccessible(true);
		return (int) size.invoke(list);
	}

	private static Object field(Object owner, String name) throws ReflectiveOperationException {
		Field field = owner.getClass().getDeclaredField(name);
		field.setAccessible(true);
		return field.get(owner);
	}

	private static void press(Screen screen, String key) {
		for (var child : screen.children()) {
			if (child instanceof AbstractWidget button && button.getMessage().getString().equals(I18n.get(key))) {
				click(screen, button.getX() + 4, button.getY() + 6);
				return;
			}
		}
		throw new IllegalStateException("Missing filter button: " + key);
	}

	private static void click(Screen screen, double x, double y) {
		MouseButtonEvent event = new MouseButtonEvent(x, y, new MouseButtonInfo(InputConstants.MOUSE_BUTTON_LEFT, 0));
		if (!screen.mouseClicked(event, false)) throw new IllegalStateException("Click rejected at " + x + ", " + y);
		screen.mouseReleased(event);
	}
}
