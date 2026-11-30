package zone.moddev.mc.orespawn.worldgen;

import java.util.function.Supplier;
import java.util.stream.Stream;
import com.mojang.serialization.Codec;
import net.minecraft.world.gen.feature.ConfiguredFeature;
import net.minecraft.world.gen.feature.Feature;
import net.minecraft.world.gen.feature.IFeatureConfig;
import zone.moddev.mc.orespawn.OreSpawn;

/** Keeps native water checks and the original configured feature together through saves. */
final class NativeAquaticCompatibility extends ContextFeature<NativeAquaticCompatibility.Config> {
    static final NativeAquaticCompatibility FEATURE = new NativeAquaticCompatibility();
    private NativeAquaticCompatibility() {
        super(Config.CODEC);
        setRegistryName(OreSpawn.MODID, "native_aquatic");
    }
    static boolean accepts(Feature<?> feature) {
        return feature == Feature.LAKE || feature == Feature.SEAGRASS || feature == Feature.KELP || feature == Feature.SEA_PICKLE
                || feature == Feature.CORAL_TREE || feature == Feature.CORAL_CLAW || feature == Feature.CORAL_MUSHROOM
                || feature == Feature.TREE || feature == Feature.ICEBERG || feature == Feature.BLUE_ICE
                || feature == Feature.RANDOM_PATCH || feature == Feature.DISK || feature == Feature.FREEZE_TOP_LAYER
                // The liquid carver's cave-floor seagrass checks exact water above and around it.
                || feature == Feature.SIMPLE_BLOCK;
    }
    @Override boolean place(FeaturePlaceContext<Config> context) {
        return context.config().delegate.get().place(AquiferMaterialSubstitution.nativeDecorationView(context.level()),
                context.chunkGenerator(), context.random(), context.origin());
    }
    static final class Config implements IFeatureConfig {
        static final Codec<Config> CODEC = ConfiguredFeature.CODEC.fieldOf("delegate")
                .xmap(Config::new, value -> value.delegate).codec();
        final Supplier<ConfiguredFeature<?, ?>> delegate;
        Config(Supplier<ConfiguredFeature<?, ?>> delegate) { this.delegate = delegate; }
        @Override public Stream<ConfiguredFeature<?, ?>> getFeatures() { return delegate.get().getFeatures(); }
    }
}
