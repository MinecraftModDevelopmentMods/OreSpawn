package zone.moddev.mc.orespawn.worldgen;

import java.util.Collections;
import java.util.List;
import java.util.ArrayList;
import net.minecraft.world.level.levelgen.feature.*;
import net.minecraft.world.level.levelgen.feature.configurations.*;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Set;

import com.google.common.collect.ImmutableSet;

import net.minecraft.data.worldgen.Features;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.levelgen.feature.ConfiguredFeature;
import net.minecraft.world.level.levelgen.feature.configurations.SpringConfiguration;

final class VanillaSpringCompatibility {
	private static final Map<SpringConfiguration, Set<Block>> ORIGINAL_HOSTS = new IdentityHashMap<>();

	private VanillaSpringCompatibility() {
		throw new IllegalAccessError("Not an instantiable class");
	}

	static synchronized void refresh(BakedGeomeConfig config) {
		Set<Block> rocks = Collections.newSetFromMap(new IdentityHashMap<>());
		if (config != null) {
			config.addRockBlocks(rocks);
		}
		refreshBlocks(rocks);
	}

	static synchronized void refreshBlocks(Iterable<Block> rocks) {
		update(vanillaSpring(Features.SPRING_LAVA), rocks);
		update(vanillaSpring(Features.SPRING_WATER), rocks);
	}

	static SpringConfiguration vanillaSpring(ConfiguredFeature<?, ?> root) {
		return root.getFeatures().map(ConfiguredFeature::config)
				.filter(SpringConfiguration.class::isInstance)
				.map(SpringConfiguration.class::cast).findFirst()
				.orElseThrow(() -> new IllegalStateException("Vanilla spring configuration is missing"));
	}

	private static void update(SpringConfiguration spring, Iterable<Block> rocks) {
		Set<Block> original = ORIGINAL_HOSTS.computeIfAbsent(spring, ignored -> spring.validBlocks);
		spring.validBlocks = merge(original, rocks);
	}

	static Set<Block> merge(Set<Block> original, Iterable<Block> additionalBlocks) {
		Set<Block> seen = Collections.newSetFromMap(new IdentityHashMap<>());
		ImmutableSet.Builder<Block> merged = ImmutableSet.builder();
		for (Block block : original) {
			if (seen.add(block)) merged.add(block);
		}
		for (Block block : additionalBlocks) {
			if (seen.add(block)) merged.add(block);
		}
		// SpringConfiguration.CODEC casts this field to ImmutableSet in 1.17.1.
		return merged.build();
	}
    static boolean rewriteFeatureList(List<java.util.function.Supplier<ConfiguredFeature<?, ?>>> features) {
        return rewriteFeatureList(features, true, false);
    }

    static boolean rewriteFeatureList(List<java.util.function.Supplier<ConfiguredFeature<?, ?>>> features,
            boolean lakes, boolean aquifers) {
        boolean changed = false;
        for (int i = 0; i < features.size(); i++) {
            java.util.function.Supplier<ConfiguredFeature<?, ?>> original = features.get(i);
            java.util.function.Supplier<ConfiguredFeature<?, ?>> value = rewrite(original, lakes, aquifers);
            if (value != original) { features.set(i, value); changed = true; }
        }
        return changed;
    }

    private static java.util.function.Supplier<ConfiguredFeature<?, ?>> rewrite(
            java.util.function.Supplier<ConfiguredFeature<?, ?>> source, boolean lakes, boolean aquifers) {
        ConfiguredFeature<?, ?> original = source.get();
        ConfiguredFeature<?, ?> result = rewrite(original, lakes, aquifers);
        return result == original ? source : () -> result;
    }

    private static ConfiguredFeature<?, ?> rewrite(ConfiguredFeature<?, ?> root, boolean lakes, boolean aquifers) {
        if (root == null || root.feature() == NativeAquaticCompatibility.FEATURE
                || root.feature() == VanillaLakeCompatibility.FEATURE) return root;
        ConfiguredFeature<?, ?> leaf = root;
        // Keep the lake wrapper available when a saved profile later enables formations.
        if (lakes && root.feature() == Feature.LAKE && root.config() instanceof BlockStateConfiguration)
            leaf = VanillaLakeCompatibility.FEATURE.configured((BlockStateConfiguration) root.config());
        if (aquifers && NativeAquaticCompatibility.accepts(root.feature())) {
            ConfiguredFeature<?, ?> delegate = leaf;
            return NativeAquaticCompatibility.FEATURE.configured(new NativeAquaticCompatibility.Config(() -> delegate));
        }
        if (leaf != root) return leaf;
        Object config = root.config();
        if (config instanceof DecoratedFeatureConfiguration) {
            DecoratedFeatureConfiguration value = (DecoratedFeatureConfiguration) config;
            java.util.function.Supplier<ConfiguredFeature<?, ?>> child = rewrite(value.feature, lakes, aquifers);
            return child == value.feature ? root : configured(root.feature(), new DecoratedFeatureConfiguration(child, value.decorator));
        }
        if (config instanceof RandomFeatureConfiguration) {
            RandomFeatureConfiguration value = (RandomFeatureConfiguration) config;
            boolean changed = false;
            List<WeightedConfiguredFeature> choices = new ArrayList<>();
            for (WeightedConfiguredFeature choice : value.features) {
                ConfiguredFeature<?, ?> original = choice.feature.get();
                ConfiguredFeature<?, ?> child = rewrite(original, lakes, aquifers);
                changed |= child != original;
                choices.add(child == original ? choice : new WeightedConfiguredFeature(child, choice.chance));
            }
            ConfiguredFeature<?, ?> original = value.defaultFeature.get();
            ConfiguredFeature<?, ?> fallback = rewrite(original, lakes, aquifers);
            return !changed && fallback == original ? root
                    : configured(root.feature(), new RandomFeatureConfiguration(choices, fallback));
        }
        if (config instanceof SimpleRandomFeatureConfiguration) {
            SimpleRandomFeatureConfiguration value = (SimpleRandomFeatureConfiguration) config;
            boolean changed = false;
            List<java.util.function.Supplier<ConfiguredFeature<?, ?>>> choices = new ArrayList<>();
            for (java.util.function.Supplier<ConfiguredFeature<?, ?>> original : value.features) {
                java.util.function.Supplier<ConfiguredFeature<?, ?>> child = rewrite(original, lakes, aquifers);
                choices.add(child); changed |= child != original;
            }
            return changed ? configured(root.feature(), new SimpleRandomFeatureConfiguration(choices)) : root;
        }
        if (config instanceof RandomBooleanFeatureConfiguration) {
            RandomBooleanFeatureConfiguration value = (RandomBooleanFeatureConfiguration) config;
            java.util.function.Supplier<ConfiguredFeature<?, ?>> yes = rewrite(value.featureTrue, lakes, aquifers);
            java.util.function.Supplier<ConfiguredFeature<?, ?>> no = rewrite(value.featureFalse, lakes, aquifers);
            return yes == value.featureTrue && no == value.featureFalse ? root
                    : configured(root.feature(), new RandomBooleanFeatureConfiguration(yes, no));
        }
        return root;
    }

    @SuppressWarnings({"rawtypes", "unchecked"})
    private static ConfiguredFeature<?, ?> configured(Feature feature, FeatureConfiguration config) {
        return feature.configured(config);
    }
}
