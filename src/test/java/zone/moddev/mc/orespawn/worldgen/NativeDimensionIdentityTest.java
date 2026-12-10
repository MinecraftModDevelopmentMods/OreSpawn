package zone.moddev.mc.orespawn.worldgen;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import java.lang.reflect.Constructor;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.core.Registry;
import net.minecraft.world.level.Level;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import zone.moddev.mc.orespawn.test.Forge36TestBootstrap;

class NativeDimensionIdentityTest {
    @BeforeAll static void bootstrap() { Forge36TestBootstrap.registerVanilla(); }

    @Test void anotherProcessIdentityCannotChangeTheWholeVeinOutput() throws Exception {
        ResourceKey<Level> first = key("example:underground");
        ResourceKey<Level> restarted = key("example:underground");
        ResourceLocation material = new ResourceLocation("orespawn:copper");
        ResourceLocation channel = OreSourcePolicies.STANDARD;
        assertEquals(OreSpawnOreGeneration.outputSelectionSample(42, first, material, channel, -37),
                OreSpawnOreGeneration.outputSelectionSample(42, restarted, material, channel, -37));
        assertNotEquals(OreSpawnOreGeneration.outputSelectionSample(42, first, material, channel, -37),
                OreSpawnOreGeneration.outputSelectionSample(42, key("example:other"), material, channel, -37));
    }

    @SuppressWarnings("unchecked")
    private static ResourceKey<Level> key(String id) throws Exception {
        // Two equal IDs with separate object identities model the keys recreated by a restart.
        Constructor<?> constructor = ResourceKey.class.getDeclaredConstructor(ResourceLocation.class, ResourceLocation.class);
        constructor.setAccessible(true);
        return (ResourceKey<Level>) constructor.newInstance(Registry.DIMENSION_REGISTRY.location(), new ResourceLocation(id));
    }
}
