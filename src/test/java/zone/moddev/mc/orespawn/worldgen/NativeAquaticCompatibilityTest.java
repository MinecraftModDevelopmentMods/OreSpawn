package zone.moddev.mc.orespawn.worldgen;

import static org.junit.jupiter.api.Assertions.*;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.levelgen.feature.ConfiguredFeature;
import net.minecraft.world.level.levelgen.feature.Feature;
import net.minecraft.world.level.levelgen.feature.configurations.SpringConfiguration;
import net.minecraft.world.level.levelgen.feature.configurations.NoneFeatureConfiguration;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import zone.moddev.mc.orespawn.test.Forge36TestBootstrap;

class NativeAquaticCompatibilityTest {
    @BeforeAll static void bootstrap() { Forge36TestBootstrap.registerVanilla(); }
    @Test void fluidOnlyCompatibilityDoesNotChangeSpringsOrUnrelatedFeatures() {
        ConfiguredFeature<?, ?> kelp = Feature.KELP.configured(NoneFeatureConfiguration.INSTANCE).decorated(net.minecraft.world.level.levelgen.placement.FeatureDecorator.NOPE.configured(net.minecraft.world.level.levelgen.feature.configurations.NoneDecoratorConfiguration.INSTANCE));
        ConfiguredFeature<?, ?> spring = net.minecraft.data.worldgen.Features.SPRING_WATER;
        List<java.util.function.Supplier<ConfiguredFeature<?, ?>>> features = new ArrayList<>(java.util.Arrays.asList(() -> kelp, () -> spring));
        assertTrue(VanillaSpringCompatibility.rewriteFeatureList(features, false, true));
        assertSame(NativeAquaticCompatibility.FEATURE,
                ((net.minecraft.world.level.levelgen.feature.configurations.DecoratedFeatureConfiguration) features.get(0).get().config()).feature.get().feature());
        assertSame(spring, features.get(1).get());
        assertFalse(VanillaSpringCompatibility.rewriteFeatureList(features, false, true));
        assertSame(Feature.KELP, ((net.minecraft.world.level.levelgen.feature.configurations.DecoratedFeatureConfiguration) kelp.config()).feature.get().feature(),
                "The saved original must remain unchanged");
    }
    @Test void onlyKnownNativeAquaticDecoratorsReceiveTheNativeView() {
        for (Feature<?> feature : new Feature<?>[]{Feature.LAKE, Feature.SEAGRASS, Feature.KELP, Feature.SEA_PICKLE,
                Feature.CORAL_TREE, Feature.CORAL_CLAW, Feature.CORAL_MUSHROOM, Feature.TREE,
                Feature.ICEBERG, Feature.BLUE_ICE, Feature.RANDOM_PATCH,
                Feature.DISK, Feature.FREEZE_TOP_LAYER, Feature.DRIPSTONE_CLUSTER,
                Feature.LARGE_DRIPSTONE, Feature.SMALL_DRIPSTONE}) assertTrue(NativeAquaticCompatibility.accepts(feature));
        for (Feature<?> feature : new Feature<?>[]{Feature.SPRING, Feature.ORE,
                StoneReplacer.FEATURE, NativeAquaticCompatibility.FEATURE}) assertFalse(NativeAquaticCompatibility.accepts(feature));
    }

    @Test void liquidCarverSeagrassRetainsItsExactWaterContext() {
        // Cave-floor seagrass uses SIMPLE_BLOCK, not the ordinary SEAGRASS feature.
        ConfiguredFeature<?, ?> original = net.minecraft.data.worldgen.Features.SEAGRASS_SIMPLE;
        List<java.util.function.Supplier<ConfiguredFeature<?, ?>>> features =
                new ArrayList<>(java.util.Collections.singletonList(() -> original));
        assertTrue(VanillaSpringCompatibility.rewriteFeatureList(features, false, true));
        ConfiguredFeature<?, ?> child = ((net.minecraft.world.level.levelgen.feature.configurations.DecoratedFeatureConfiguration)
                features.get(0).get().config()).feature.get();
        while (child.feature() == Feature.DECORATED)
            child = ((net.minecraft.world.level.levelgen.feature.configurations.DecoratedFeatureConfiguration) child.config()).feature.get();
        assertSame(NativeAquaticCompatibility.FEATURE, child.feature());
        assertSame(Feature.SIMPLE_BLOCK,
                ((NativeAquaticCompatibility.Config) child.config()).delegate.get().feature());
        assertSame(original, net.minecraft.data.worldgen.Features.SEAGRASS_SIMPLE);
    }

    @Test void nativeReadViewKeepsWritesAndRandomnessOnTheRealWorld() {
        BlockPos position = new BlockPos(-17, 40, 31);
        java.util.Random random = new java.util.Random(17);
        java.util.concurrent.atomic.AtomicReference<Object[]> write = new java.util.concurrent.atomic.AtomicReference<>();
        WorldGenLevel world = (WorldGenLevel) java.lang.reflect.Proxy.newProxyInstance(WorldGenLevel.class.getClassLoader(),
                new Class<?>[]{WorldGenLevel.class}, (proxy, method, arguments) -> {
                    switch (method.getName()) {
                        case "getBlockState": return Blocks.LAVA.defaultBlockState();
                        case "getRandom": return random;
                        case "setBlock": write.set(arguments); return true;
                        default: throw new AssertionError("Unexpected operation: " + method);
                    }
                });
        NativeAquiferView view = new NativeAquiferView(world, Blocks.WATER.defaultBlockState(), Blocks.LAVA.defaultBlockState());
        assertSame(Blocks.WATER.defaultBlockState(), view.getBlockState(position));
        assertSame(Blocks.WATER.defaultBlockState().getFluidState(), view.getFluidState(position));
        assertSame(random, view.getRandom());
        assertTrue(view.setBlock(position, Blocks.LAVA.defaultBlockState(), 2));
        assertSame(position, write.get()[0]);
        assertSame(Blocks.LAVA.defaultBlockState(), write.get()[1]);
        assertEquals(2, write.get()[2]);
    }

    @Test void customWorldFluidLookupsAreNotReplacedWithBlockStateDefaults() {
        WorldGenLevel world = (WorldGenLevel) java.lang.reflect.Proxy.newProxyInstance(WorldGenLevel.class.getClassLoader(),
                new Class<?>[]{WorldGenLevel.class}, (proxy, method, arguments) -> {
                    if (method.getName().equals("getBlockState")) return Blocks.STONE.defaultBlockState();
                    if (method.getName().equals("getFluidState")) return Fluids.LAVA.defaultFluidState();
                    throw new AssertionError("Unexpected operation: " + method);
                });
        NativeAquiferView view = new NativeAquiferView(world, Blocks.WATER.defaultBlockState(), Blocks.LAVA.defaultBlockState());
        assertSame(Fluids.LAVA.defaultFluidState(), view.getFluidState(new BlockPos(0, 0, 0)));
    }
    @Test void nativeDecorationKeepsTheRegionsUnfinishedChunkLookup() {
        net.minecraft.world.level.chunk.ChunkAccess chunk = new net.minecraft.world.level.chunk.ProtoChunk(
                new net.minecraft.world.level.ChunkPos(-2, 3), net.minecraft.world.level.chunk.UpgradeData.EMPTY,
                zone.moddev.mc.orespawn.test.TestObjects.height(0, 256));
        WorldGenLevel region = (WorldGenLevel) java.lang.reflect.Proxy.newProxyInstance(WorldGenLevel.class.getClassLoader(),
                new Class<?>[]{WorldGenLevel.class}, (proxy, method, arguments) -> {
                    assertEquals("getChunk", method.getName());
                    assertEquals(2, arguments.length, "Do not replace the region's native lookup with a FULL chunk request");
                    assertEquals(-2, arguments[0]); assertEquals(3, arguments[1]); return chunk;
                });
        NativeAquiferView view = new NativeAquiferView(region, Blocks.WATER.defaultBlockState(), Blocks.LAVA.defaultBlockState());
        assertSame(chunk, view.getChunk(-2, 3));
        assertSame(chunk, view.getChunk(new BlockPos(-17, 40, 48)));
    }
}
