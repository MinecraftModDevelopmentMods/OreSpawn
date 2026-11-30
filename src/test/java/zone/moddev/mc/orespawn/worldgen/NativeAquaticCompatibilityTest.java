package zone.moddev.mc.orespawn.worldgen;

import static org.junit.jupiter.api.Assertions.*;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.fluid.Fluids;
import net.minecraft.block.Blocks;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.ISeedReader;
import net.minecraft.world.biome.Biome;
import net.minecraft.world.gen.feature.ConfiguredFeature;
import net.minecraft.world.gen.feature.Feature;
import net.minecraft.world.gen.feature.LiquidsConfig;
import net.minecraft.world.gen.feature.NoFeatureConfig;
import net.minecraft.world.gen.placement.IPlacementConfig;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import zone.moddev.mc.orespawn.test.Forge36TestBootstrap;

class NativeAquaticCompatibilityTest {
    @BeforeAll static void bootstrap() { Forge36TestBootstrap.registerVanilla(); }
    @Test void fluidOnlyCompatibilityDoesNotChangeSpringsOrUnrelatedFeatures() {
        ConfiguredFeature<?, ?> kelp = Feature.KELP.configured(NoFeatureConfig.INSTANCE).decorated(net.minecraft.world.gen.placement.Placement.NOPE.configured(net.minecraft.world.gen.placement.NoPlacementConfig.INSTANCE));
        ConfiguredFeature<?, ?> spring = net.minecraft.world.gen.feature.Features.SPRING_WATER;
        List<java.util.function.Supplier<ConfiguredFeature<?, ?>>> features = new ArrayList<>(java.util.Arrays.asList(() -> kelp, () -> spring));
        assertTrue(VanillaSpringCompatibility.rewriteFeatureList(features, false, true));
        assertSame(NativeAquaticCompatibility.FEATURE,
                ((net.minecraft.world.gen.feature.DecoratedFeatureConfig) features.get(0).get().config()).feature.get().feature());
        assertSame(spring, features.get(1).get());
        assertFalse(VanillaSpringCompatibility.rewriteFeatureList(features, false, true));
        assertSame(Feature.KELP, ((net.minecraft.world.gen.feature.DecoratedFeatureConfig) kelp.config()).feature.get().feature(),
                "The saved original must remain unchanged");
    }
    @Test void onlyKnownNativeAquaticDecoratorsReceiveTheNativeView() {
        for (Feature<?> feature : new Feature<?>[]{Feature.LAKE, Feature.SEAGRASS, Feature.KELP, Feature.SEA_PICKLE,
                Feature.CORAL_TREE, Feature.CORAL_CLAW, Feature.CORAL_MUSHROOM, Feature.TREE,
                Feature.ICEBERG, Feature.BLUE_ICE, Feature.RANDOM_PATCH,
                Feature.DISK, Feature.FREEZE_TOP_LAYER}) assertTrue(NativeAquaticCompatibility.accepts(feature));
        for (Feature<?> feature : new Feature<?>[]{Feature.SPRING, Feature.ORE,
                StoneReplacer.FEATURE, NativeAquaticCompatibility.FEATURE}) assertFalse(NativeAquaticCompatibility.accepts(feature));
    }

    @Test void liquidCarverSeagrassRetainsItsExactWaterContext() {
        // Cave-floor seagrass uses SIMPLE_BLOCK, not the ordinary SEAGRASS feature.
        ConfiguredFeature<?, ?> original = net.minecraft.world.gen.feature.Features.SEAGRASS_SIMPLE;
        List<java.util.function.Supplier<ConfiguredFeature<?, ?>>> features =
                new ArrayList<>(java.util.Collections.singletonList(() -> original));
        assertTrue(VanillaSpringCompatibility.rewriteFeatureList(features, false, true));
        ConfiguredFeature<?, ?> child = ((net.minecraft.world.gen.feature.DecoratedFeatureConfig)
                features.get(0).get().config()).feature.get();
        assertSame(NativeAquaticCompatibility.FEATURE, child.feature());
        assertSame(Feature.SIMPLE_BLOCK,
                ((NativeAquaticCompatibility.Config) child.config()).delegate.get().feature());
        assertSame(original, net.minecraft.world.gen.feature.Features.SEAGRASS_SIMPLE);
    }

    @Test void nativeReadViewKeepsWritesAndRandomnessOnTheRealWorld() {
        BlockPos position = new BlockPos(-17, 40, 31);
        java.util.Random random = new java.util.Random(17);
        java.util.concurrent.atomic.AtomicReference<Object[]> write = new java.util.concurrent.atomic.AtomicReference<>();
        ISeedReader world = (ISeedReader) java.lang.reflect.Proxy.newProxyInstance(ISeedReader.class.getClassLoader(),
                new Class<?>[]{ISeedReader.class}, (proxy, method, arguments) -> {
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
        ISeedReader world = (ISeedReader) java.lang.reflect.Proxy.newProxyInstance(ISeedReader.class.getClassLoader(),
                new Class<?>[]{ISeedReader.class}, (proxy, method, arguments) -> {
                    if (method.getName().equals("getBlockState")) return Blocks.STONE.defaultBlockState();
                    if (method.getName().equals("getFluidState")) return Fluids.LAVA.defaultFluidState();
                    throw new AssertionError("Unexpected operation: " + method);
                });
        NativeAquiferView view = new NativeAquiferView(world, Blocks.WATER.defaultBlockState(), Blocks.LAVA.defaultBlockState());
        assertSame(Fluids.LAVA.defaultFluidState(), view.getFluidState(new BlockPos(0, 0, 0)));
    }
}
