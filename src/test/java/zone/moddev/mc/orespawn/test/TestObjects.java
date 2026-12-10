package zone.moddev.mc.orespawn.test;

import java.lang.reflect.Field;

/** Creates empty fixture objects without starting the server their constructors need. */
public final class TestObjects {
    public static net.minecraft.world.level.LevelHeightAccessor height(int minY, int height) {
        return new net.minecraft.world.level.LevelHeightAccessor() {
            public int getHeight() { return height; }
            public int getMinBuildHeight() { return minY; }
        };
    }

    private TestObjects() { }

    public static <T> T allocate(Class<T> type) throws ReflectiveOperationException {
        // Reflection keeps Eclipse's normal restrictions on internal JRE imports intact.
        Class<?> allocator = Class.forName("sun.misc.Unsafe");
        Field singleton = allocator.getDeclaredField("theUnsafe");
        singleton.setAccessible(true);
        return type.cast(allocator.getMethod("allocateInstance", Class.class)
                .invoke(singleton.get(null), type));
    }
}
