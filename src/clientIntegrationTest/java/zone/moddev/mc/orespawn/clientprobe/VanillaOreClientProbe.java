package zone.moddev.mc.orespawn.clientprobe;

import com.google.gson.JsonObject;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.events.GuiEventListener;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.resources.language.I18n;
import zone.moddev.mc.orespawn.worldgen.GeomeConfig;
import zone.moddev.mc.orespawn.worldgen.WorldGeologyProfile;
import zone.moddev.mc.orespawn.worldgen.WorldGeologyProfileManager;

/** Checks the actual Show All control without applying any editor changes to a world. */
final class VanillaOreClientProbe {
    static int checks;
    private VanillaOreClientProbe() { }

    static void verify(Minecraft minecraft, String phase) {
        if (!Boolean.getBoolean("clientprobe.vanillaOreSources")) return;
        Screen parent = minecraft.screen;
        WorldGeologyProfile global = GeomeConfig.globalProfile();
        JsonObject globalBefore = global.rootCopy(), activeBefore = WorldGeologyProfileManager.activeProfile().rootCopy();
        if (!phase.equals("before_world") && !net.minecraft.tags.BlockTags.getAllTags().getAvailableTags()
                .contains(new net.minecraft.resources.ResourceLocation("forge:ores/coal"))) throw new IllegalStateException("Missing loaded ore tags");
        try {
            Class<?> editor = Class.forName("zone.moddev.mc.orespawn.client.GeologyEditorSession");
            Constructor<?> sessionConstructor = editor.getDeclaredConstructor(WorldGeologyProfile.class);
            sessionConstructor.setAccessible(true);
            Constructor<?> screenConstructor = Class.forName("zone.moddev.mc.orespawn.client.OreSourceListScreen").getDeclaredConstructor(Screen.class, editor);
            screenConstructor.setAccessible(true);
            for (boolean managed : new boolean[]{false, true}) {
                JsonObject root = global.rootCopy(); root.addProperty("manage_vanilla_ores", managed);
                // Keep this focused check identical when real ore providers are installed.
                root.getAsJsonObject("ores").entrySet().removeIf(entry -> !entry.getValue().isJsonObject()
                        || !entry.getValue().getAsJsonObject().has("native_generation")
                        || !entry.getValue().getAsJsonObject().get("native_generation").getAsBoolean());
                root.add("ore_source_policies", new JsonObject());
                Object session = sessionConstructor.newInstance(WorldGeologyProfile.fromJson(root, global));
                JsonObject before = ((WorldGeologyProfile) call(session, "profile")).rootCopy();
                Screen screen = (Screen) screenConstructor.newInstance(parent, session);
                minecraft.setScreen(screen);
                require((Integer) call(field(screen, "groupList"), "size") == 0, "Routine rows should start hidden");
                button(screen, "button.orespawn.show_all").onPress();
                Object list = field(screen, "groupList");
                String[] expected = {"Coal", "Copper", "Diamond", "Emerald", "Gold", "Gold", "Iron", "Lapis", "Netherite Scrap", "Quartz", "Redstone"};
                require((Integer) call(list, "size") == expected.length, "Expected eleven vanilla ore groups");
                for (int i = 0; i < expected.length; i++) {
                    Method row = method(list.getClass(), "rowText", int.class);
                    require(((String) row.invoke(list, i)).startsWith(expected[i] + " - "), "Unexpected row " + i);
                }
                for (Object group : (List<?>) call(session, "oreSourceGroups"))
                    require((Boolean) call(group, "hasManagedPlacementSource") == managed, "Listing changed generation eligibility");
                button(screen, "button.orespawn.ore_source.hide_single").onPress();
                require((Integer) call(field(screen, "groupList"), "size") == 0, "Hide Singles did not hide routine ores");
                require(before.equals(((WorldGeologyProfile) call(session, "profile")).rootCopy()), "Listing changed the editor profile");
                minecraft.setScreen(parent); checks++;
                System.out.println("VANILLA_ORE_LIFECYCLE_PASS " + phase + ":" + managed + " rows=11 profile=unchanged");
            }
            require(globalBefore.equals(global.rootCopy()) && activeBefore.equals(WorldGeologyProfileManager.activeProfile().rootCopy()), "Browsing changed live generation settings");
        } catch (ReflectiveOperationException failure) { throw new IllegalStateException("Could not inspect Ore Sources", failure); }
        finally { minecraft.setScreen(parent); }
    }
    private static Object call(Object target, String name) throws ReflectiveOperationException { return method(target.getClass(), name).invoke(target); }
    private static Method method(Class<?> type, String name, Class<?>... args) throws NoSuchMethodException {
        for (Class<?> current = type; current != null; current = current.getSuperclass()) {
            try { Method method = current.getDeclaredMethod(name, args); method.setAccessible(true); return method; }
            catch (NoSuchMethodException ignored) { }
        }
        throw new NoSuchMethodException(name);
    }
    private static Object field(Object target, String name) throws ReflectiveOperationException {
        Field field = target.getClass().getDeclaredField(name); field.setAccessible(true); return field.get(target);
    }
    private static Button button(Screen screen, String key) {
        for (GuiEventListener child : screen.children()) if (child instanceof Button && ((AbstractWidget) child).getMessage().getString().equals(I18n.get(key))) return (Button) child;
        throw new IllegalStateException("Missing control " + key);
    }
    private static void require(boolean condition, String message) { if (!condition) throw new IllegalStateException(message); }
}
