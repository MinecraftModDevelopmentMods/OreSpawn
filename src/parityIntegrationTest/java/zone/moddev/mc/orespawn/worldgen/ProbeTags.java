package zone.moddev.mc.orespawn.worldgen;

import java.util.*;
import net.minecraft.block.Block;
import net.minecraft.tags.*;
import net.minecraft.util.ResourceLocation;
import net.minecraft.world.biome.Biome;
import net.minecraft.world.biome.BiomeGenerationSettings;
import net.minecraft.world.gen.GenerationStage;
import net.minecraft.world.gen.feature.ConfiguredFeature;
import net.minecraft.world.server.ServerWorld;

/** Gives both benchmark candidates the same coral ordering without changing tag membership. */
final class ProbeTags {
    private ProbeTags() { }
    static void stabilizeCorals() {
        ITagCollectionSupplier old = TagCollectionManager.getInstance();
        Map<ResourceLocation, ITag<Block>> tags = new LinkedHashMap<>(BlockTags.getAllTags().getAllTags());
        for (String name : new String[]{"coral_blocks", "corals", "wall_corals"}) {
            ResourceLocation id = new ResourceLocation("minecraft", name);
            List<Block> blocks = new ArrayList<>(BlockTags.getAllTags().getTagOrEmpty(id).getValues());
            blocks.sort(Comparator.comparing(block -> block.getRegistryName().toString()));
            tags.put(id, ITag.fromSet(new LinkedHashSet<>(blocks)));
        }
        TagRegistryManager.resetAll(ITagCollectionSupplier.of(ITagCollection.of(tags),
                old.getItems(), old.getFluids(), old.getEntityTypes()));
    }
    static void stabilizeFossils() {
        // Unlike 1.15, native 1.16 fossils already use the seeded feature RNG throughout.
    }
    static void captureFirst(ServerWorld world, ConfiguredFeature<?, ?> capture) {
        for (Biome biome : world.registryAccess().registryOrThrow(net.minecraft.util.registry.Registry.BIOME_REGISTRY)) {
            BiomeGenerationSettings old = biome.getGenerationSettings();
            BiomeGenerationSettings.Builder builder = new BiomeGenerationSettings.Builder().surfaceBuilder(old.getSurfaceBuilder());
            for (GenerationStage.Carving step : GenerationStage.Carving.values())
                old.getCarvers(step).forEach(carver -> builder.addCarver(step, carver.get()));
            int local = GenerationStage.Decoration.RAW_GENERATION.ordinal();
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
