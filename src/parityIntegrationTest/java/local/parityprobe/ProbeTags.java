package local.parityprobe;

import zone.moddev.mc.orespawn.worldgen.*;

import java.util.*;
import net.minecraft.world.level.block.Block;
import net.minecraft.tags.*;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.BiomeGenerationSettings;
import net.minecraft.world.level.levelgen.GenerationStep;
import net.minecraft.world.level.levelgen.feature.ConfiguredFeature;
import net.minecraft.server.level.ServerLevel;

/** Gives both benchmark candidates the same coral ordering without changing tag membership. */
final class ProbeTags {
    private ProbeTags() { }
    static void stabilizeCorals() {
        TagContainer old = SerializationTags.getInstance();
        Map<ResourceLocation, Tag<Block>> tags = new LinkedHashMap<>(BlockTags.getAllTags().getAllTags());
        for (String name : new String[]{"coral_blocks", "corals", "wall_corals"}) {
            ResourceLocation id = new ResourceLocation("minecraft", name);
            List<Block> blocks = new ArrayList<>(BlockTags.getAllTags().getTagOrEmpty(id).getValues());
            blocks.sort(Comparator.comparing(block -> block.getRegistryName().toString()));
            tags.put(id, Tag.fromSet(new LinkedHashSet<>(blocks)));
        }
        Map<net.minecraft.resources.ResourceKey<? extends net.minecraft.core.Registry<?>>, TagCollection<?>> collections = new HashMap<>(old.collections);
        collections.put(net.minecraft.core.Registry.BLOCK_REGISTRY, TagCollection.of(tags));
        StaticTags.resetAll(new TagContainer(collections));
    }
    static void stabilizeFossils() {
        // Unlike 1.15, native 1.17 fossils already use the seeded feature RNG throughout.
    }
    static void stabilizeLichen(ServerLevel world) {
        // Native secondary spreading shuffles a shared direction array in place.
        // Keep the seeded first placement, but disable that order-dependent extra spread in both benchmark jars.
        Class<?> type = net.minecraft.world.level.levelgen.feature.configurations.GlowLichenConfiguration.class;
        java.lang.reflect.Field spread = Arrays.stream(type.getDeclaredFields())
                .filter(field -> field.getType() == float.class).findFirst().orElseThrow();
        spread.setAccessible(true);
        Set<Object> seen = Collections.newSetFromMap(new IdentityHashMap<>());
        for (Biome biome : world.registryAccess().registryOrThrow(net.minecraft.core.Registry.BIOME_REGISTRY))
            for (List<java.util.function.Supplier<ConfiguredFeature<?, ?>>> step : biome.getGenerationSettings().features())
                for (java.util.function.Supplier<ConfiguredFeature<?, ?>> feature : step)
                    feature.get().getFeatures().forEach(nested -> {
                        Object config = nested.config();
                        if (type.isInstance(config) && seen.add(config)) {
                            try { spread.setFloat(config, 0); }
                            catch (IllegalAccessException failure) { throw new IllegalStateException(failure); }
                        }
                    });
        ParityProbe.require(!seen.isEmpty(), "No native lichen configuration found");
    }
    static void captureFirst(ServerLevel world, ConfiguredFeature<?, ?> capture) {
        for (Biome biome : world.registryAccess().registryOrThrow(net.minecraft.core.Registry.BIOME_REGISTRY)) {
            BiomeGenerationSettings old = biome.getGenerationSettings();
            BiomeGenerationSettings.Builder builder = new BiomeGenerationSettings.Builder().surfaceBuilder(old.getSurfaceBuilder());
            for (GenerationStep.Carving step : GenerationStep.Carving.values())
                old.getCarvers(step).forEach(carver -> builder.addCarver(step, carver.get()));
            int local = GenerationStep.Decoration.RAW_GENERATION.ordinal();
            int count = Math.max(old.features().size(), local + 1);
            for (int step = 0; step < count; step++) {
                if (step == local) builder.addFeature(step, () -> capture);
                if (step < old.features().size())
                    for (java.util.function.Supplier<ConfiguredFeature<?, ?>> feature : old.features().get(step))
                        if (feature.get().feature() != capture.feature()) builder.addFeature(step, feature);
            }
            old.structures().forEach(structure -> builder.addStructureStart(structure.get()));
            biome.generationSettings = builder.build();
        }
    }
}
