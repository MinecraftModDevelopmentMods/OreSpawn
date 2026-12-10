package zone.moddev.mc.orespawn.worldgen;

import net.minecraft.world.level.levelgen.feature.FeaturePlaceContext;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.WorldGenRegion;
import net.minecraft.world.level.levelgen.feature.Feature;
import net.minecraft.world.level.levelgen.feature.configurations.BlockStateConfiguration;
import zone.moddev.mc.orespawn.api.FormationSample;
import zone.moddev.mc.orespawn.api.GeologyColumn;
import zone.moddev.mc.orespawn.api.GeologySampler;
import zone.moddev.mc.orespawn.api.OreSpawnApi;

/** Restores only a native lava lake's plain-stone rim where it covered a planned formation. */
final class VanillaLakeCompatibility extends Feature<BlockStateConfiguration> {
    static final VanillaLakeCompatibility FEATURE = new VanillaLakeCompatibility();
    private VanillaLakeCompatibility() {
        super(BlockStateConfiguration.CODEC);
        setRegistryName(zone.moddev.mc.orespawn.OreSpawn.MODID, "native_lake_rim");
    }

    @Override public boolean place(FeaturePlaceContext<BlockStateConfiguration> context) {
        WorldGenLevel world = context.level();
        if (context.config().state.getBlock() != Blocks.LAVA
                || !(world.getLevel() instanceof ServerLevel)
                || !NaturalFormations.enabledForPlacement(world.getLevel()))
            return delegate(context);
        Optional<GeologySampler> sampler = OreSpawnApi.createSampler((ServerLevel) world.getLevel());
        if (!sampler.isPresent()) return delegate(context);
        BlockPos origin = context.origin();
        while (origin.getY() > 5 && world.isEmptyBlock(origin)) origin = origin.below();
        if (origin.getY() <= 4) return delegate(context);
        // Unlike 1.10's WorldGenLakes, this native feature does not subtract eight from X/Z.
        origin = origin.below(4);
        Map<BlockPos, BlockState> original = new LinkedHashMap<>();
        for (int x = 0; x < 16; x++) for (int z = 0; z < 16; z++) {
            GeologyColumn column = null;
            for (int y = 0; y < 8; y++) {
                BlockPos at = origin.offset(x, y, z);
                if (!readable(world, at)) continue;
                BlockState state = world.getBlockState(at);
                if (NaturalFormations.material(state) == null || world.getBlockEntity(at) != null) continue;
                if (column == null) column = sampler.get().sampleColumn(at.getX(), at.getZ(), 64);
                Optional<FormationSample> sample = column.formationAt(at.getY());
                if (sample.isPresent() && sample.get().material().state().equals(state)) original.put(at, state);
            }
        }
        boolean generated = delegate(context);
        for (Map.Entry<BlockPos, BlockState> entry : original.entrySet()) {
            BlockPos at = entry.getKey();
            if (readable(world, at) && world.getBlockState(at).equals(Blocks.STONE.defaultBlockState())
                    && world.getBlockEntity(at) == null) world.setBlock(at, entry.getValue(), 2);
        }
        return generated;
    }

    private static boolean delegate(FeaturePlaceContext<BlockStateConfiguration> context) {
        return Feature.LAKE.place(new FeaturePlaceContext<>(AquiferMaterialSubstitution.nativeDecorationView(context.level()),
                context.chunkGenerator(), context.random(), context.origin(), context.config()));
    }

    private static boolean readable(WorldGenLevel world, BlockPos at) {
        return at.getY() >= 0 && at.getY() < 256 && (world instanceof WorldGenRegion
                ? ((WorldGenRegion) world).hasChunk(at.getX() >> 4, at.getZ() >> 4)
                : ((ServerLevel) world.getLevel()).getChunkSource().hasChunk(at.getX() >> 4, at.getZ() >> 4));
    }
}
