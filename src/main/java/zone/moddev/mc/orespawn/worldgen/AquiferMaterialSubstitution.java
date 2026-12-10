package zone.moddev.mc.orespawn.worldgen;

import net.minecraft.world.level.levelgen.feature.FeaturePlaceContext;
import net.minecraft.world.level.levelgen.feature.Feature;
import java.util.BitSet;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.Level;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.ProtoChunk;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

/**
 * Replaces recorded Overworld terrain fluid at the start of decoration, after
 * native density, surface and cave generation. Matching lighting properties
 * keep the section writes compatible with native height and light data.
 * The mask intersects native density with the fluid still present before decoration,
 * leaving later lakes, springs and decorators outside this pass.
 */
public final class AquiferMaterialSubstitution {
	private static final Logger LOGGER = LogManager.getLogger();
	private static final Map<NoiseBasedChunkGenerator, BlockState> NATIVE_FLUIDS =
			Collections.synchronizedMap(new IdentityHashMap<NoiseBasedChunkGenerator, BlockState>());
	private static final Map<ChunkGenerator, Plan> PLANS =
			Collections.synchronizedMap(new IdentityHashMap<ChunkGenerator, Plan>());
	private static final PendingMasks PENDING = new PendingMasks();

    private static final java.util.Set<net.minecraft.resources.ResourceLocation> DIMENSIONS = ConcurrentHashMap.newKeySet();
    private static final net.minecraft.core.BlockPos LIGHT_POS = new net.minecraft.core.BlockPos(0, 0, 0);
    private static final net.minecraft.world.level.BlockGetter LIGHT_READER = new net.minecraft.world.level.BlockGetter() {
        public int getHeight() { return 256; }
        public int getMinBuildHeight() { return 0; }
        public net.minecraft.world.level.block.entity.BlockEntity getBlockEntity(net.minecraft.core.BlockPos pos) { return null; }
        public BlockState getBlockState(net.minecraft.core.BlockPos pos) { return net.minecraft.world.level.block.Blocks.AIR.defaultBlockState(); }
        public net.minecraft.world.level.material.FluidState getFluidState(net.minecraft.core.BlockPos pos) { return net.minecraft.world.level.material.Fluids.EMPTY.defaultFluidState(); }
    };
    private static net.minecraft.world.level.levelgen.feature.ConfiguredFeature<?, ?> configured;
    private static final SubstitutionFeature FEATURE = new SubstitutionFeature();
    public static void registerFeatures(net.minecraftforge.registries.IForgeRegistry<net.minecraft.world.level.levelgen.feature.Feature<?>> registry) {
        registry.register(FEATURE);
        registry.register(NativeAquaticCompatibility.FEATURE);
        registry.register(VanillaLakeCompatibility.FEATURE);
    }
    public static void register() {
        configured = net.minecraft.core.Registry.register(
                net.minecraft.data.BuiltinRegistries.CONFIGURED_FEATURE,
                new net.minecraft.resources.ResourceLocation(zone.moddev.mc.orespawn.OreSpawn.MODID, "aquifer_substitution"),
                FEATURE.configured(net.minecraft.world.level.levelgen.feature.configurations.NoneFeatureConfiguration.INSTANCE));
    }
    public static void onBiomeLoading(net.minecraftforge.event.world.BiomeLoadingEvent event) {
        if (WorldgenBenchmark.isVanillaBaseline()) return;
        addTo(event.getGeneration().getFeatures(net.minecraft.world.level.levelgen.GenerationStep.Decoration.RAW_GENERATION));
        for (net.minecraft.world.level.levelgen.GenerationStep.Decoration step : net.minecraft.world.level.levelgen.GenerationStep.Decoration.values())
            VanillaSpringCompatibility.rewriteFeatureList(event.getGeneration().getFeatures(step), true, true);
    }
    static boolean addTo(java.util.List<java.util.function.Supplier<net.minecraft.world.level.levelgen.feature.ConfiguredFeature<?, ?>>> features) {
        if (configured == null || features.stream().anyMatch(value -> value.get().feature() == FEATURE)) return false;
        // Append within the first stage so existing raw features keep their seeded list positions.
        features.add(() -> configured);
        return true;
    }
    static boolean enabledFor(net.minecraft.resources.ResourceLocation dimension) { return DIMENSIONS.contains(dimension); }
    static net.minecraft.world.level.levelgen.feature.ConfiguredFeature<?, ?> configuredFeature() { return configured; }

    /** Native aquatic decorators still see the fluid used to build the terrain. Writes remain real. */
    static WorldGenLevel nativeDecorationView(WorldGenLevel world) {
        if (!(world.getLevel() instanceof ServerLevel)) return world;
        ChunkGenerator generator = ((ServerLevel) world.getLevel()).getChunkSource().getGenerator();
        Plan plan = PLANS.get(generator);
        if (plan == null || !plan.deferred) return world;
        return new NativeAquiferView(world, plan.nativeFluid, plan.selectedFluid);
    }

    private static final class SubstitutionFeature extends Feature<net.minecraft.world.level.levelgen.feature.configurations.NoneFeatureConfiguration> {
        SubstitutionFeature() {
            super(net.minecraft.world.level.levelgen.feature.configurations.NoneFeatureConfiguration.CODEC);
            setRegistryName(zone.moddev.mc.orespawn.OreSpawn.MODID, "aquifer_substitution");
        }
        @Override public boolean place(FeaturePlaceContext<net.minecraft.world.level.levelgen.feature.configurations.NoneFeatureConfiguration> context) {
            return !WorldgenBenchmark.isVanillaBaseline() && enabledFor(context.level().getLevel().dimension().location()) && apply(context.level(), DecorationChunks.current(context.level(), context.origin()));
        }
    }

	private AquiferMaterialSubstitution() {
	}

	static void configure(ServerLevel world, BlockState selected) {
		DIMENSIONS.remove(world.dimension().location());
        ChunkGenerator raw = world.getChunkSource().getGenerator();
		if (raw == null || raw.getClass() != NoiseBasedChunkGenerator.class) {
			PLANS.remove(raw);
			PENDING.remove(raw);
			return;
		}

		NoiseBasedChunkGenerator generator = (NoiseBasedChunkGenerator) raw;
		BlockState nativeFluid;
		synchronized (NATIVE_FLUIDS) {
			nativeFluid = NATIVE_FLUIDS.get(generator);
			if (nativeFluid == null) {
				nativeFluid = generator.defaultFluid;
				NATIVE_FLUIDS.put(generator, nativeFluid);
			}
		}
		generator.defaultFluid = nativeFluid;
		PLANS.remove(raw);
		PENDING.remove(raw);

		if (selected == null || sameState(selected, nativeFluid)) return;
		if (NativeDensityTerrain.supports(generator) && lightCompatible(nativeFluid, selected)) {
			PLANS.put(raw, new Plan(nativeFluid, selected, true));
            DIMENSIONS.add(world.dimension().location());
			return;
		}

		generator.defaultFluid = selected;
		PLANS.put(raw, new Plan(nativeFluid, selected, false));
		LOGGER.warn("Dimension '{}' uses aquifer fluid '{}' with opacity/light {}/{} instead of "
				+ "native '{}' at {}/{}; using the compatible generator path, which may generate more slowly",
				world.dimension().location(), selected, selected.getLightBlock(LIGHT_READER, LIGHT_POS), selected.getLightEmission(),
				nativeFluid, nativeFluid.getLightBlock(LIGHT_READER, LIGHT_POS), nativeFluid.getLightEmission());
	}

    private static final Map<ChunkAccess, Boolean> CAPTURED =
            Collections.synchronizedMap(new java.util.WeakHashMap<ChunkAccess, Boolean>());

    static void capture(ChunkGenerator generator, ChunkAccess chunk) {
        Plan plan = PLANS.get(generator);
        if (plan == null || !plan.deferred || generator.getClass() != NoiseBasedChunkGenerator.class) return;
        // Do not reinterpret later lake water if a decorated chunk is visited again.
        if (CAPTURED.put(chunk, Boolean.TRUE) != null) return;
        NoiseBasedChunkGenerator nativeGenerator = (NoiseBasedChunkGenerator) generator;
        BitSet mask = captureMask(chunk, plan.nativeFluid, nativeGenerator.getSeaLevel());
        NativeDensityTerrain.Data density = NativeDensityTerrain.chunk(nativeGenerator, chunk.getPos().x, chunk.getPos().z);
        for (int index = mask.nextSetBit(0); index >= 0; index = mask.nextSetBit(index + 1))
            if (!density.nativeFluid(localX(index), localY(index), localZ(index))) mask.clear(index);
        if (!mask.isEmpty()) PENDING.put(generator, chunk.getPos().x, chunk.getPos().z,
                new Pending(plan.nativeFluid, plan.selectedFluid, mask));
    }

	static boolean apply(WorldGenLevel region, ChunkAccess chunk) {
		if (!(region.getLevel() instanceof ServerLevel)) return false;
        ServerLevel world = (ServerLevel) region.getLevel();
		ChunkGenerator generator = ((ServerLevel) world).getChunkSource().getGenerator();
		capture(generator, chunk);
		Pending pending = PENDING.take(generator, chunk.getPos().x, chunk.getPos().z);
		if (pending == null) return false;

		LevelChunkSection[] sections = chunk.getSections();
		int changed = applyToSections(pending, sections);
		if (changed > 0 && chunk instanceof LevelChunk) ((LevelChunk) chunk).setUnsaved(true);
        else if (changed > 0 && chunk instanceof ProtoChunk) ((ProtoChunk) chunk).setUnsaved(true);
		return changed > 0;
	}

	static int applyToSections(Pending pending, LevelChunkSection[] sections) {
		int changed = 0;
		for (int index = pending.mask.nextSetBit(0); index >= 0;
				index = pending.mask.nextSetBit(index + 1)) {
			int y = localY(index);
			LevelChunkSection section = sections[y >> 4];
			if (section == null) continue;
			int x = localX(index);
			int z = localZ(index);
			BlockState current = section.getBlockState(x, y & 15, z);
			if (!sameState(current, pending.nativeFluid)) continue;
			section.setBlockState(x, y & 15, z, pending.selectedFluid);
			changed++;
		}
		return changed;
	}

	static BitSet captureMask(ChunkAccess primer, BlockState nativeFluid, int seaLevel) {
        int maximumY = Math.max(0, Math.min(256, seaLevel));
		BitSet result = new BitSet(16 * 16 * maximumY);
        if (!nativeFluid.isAir() && (primer.getClass() == ProtoChunk.class || primer.getClass() == LevelChunk.class)) {
            LevelChunkSection[] sections = primer.getSections();
            for (int base = 0; base < maximumY; base += 16) {
                LevelChunkSection section = sections[base >> 4];
                if (section == null) continue;
                int height = Math.min(16, maximumY - base);
                for (int y = 0; y < height; y++) for (int z = 0; z < 16; z++) for (int x = 0; x < 16; x++) {
                    if (sameState(section.getBlockState(x, y, z), nativeFluid)) result.set(index(x, base + y, z));
                }
            }
            return result;
        }
        // Custom chunk views may reinterpret reads; do not bypass their implementation.
		net.minecraft.core.BlockPos.MutableBlockPos cursor = new net.minecraft.core.BlockPos.MutableBlockPos();
		for (int x = 0; x < 16; x++) {
			for (int z = 0; z < 16; z++) {
				for (int y = 0; y < maximumY; y++) {
					if (sameState(primer.getBlockState(cursor.set(x, y, z)), nativeFluid)) {
						result.set(index(x, y, z));
					}
				}
			}
		}
		return result;
	}

	static boolean lightCompatible(BlockState nativeFluid, BlockState selectedFluid) {
		return !nativeFluid.getBlock().hasDynamicShape() && !selectedFluid.getBlock().hasDynamicShape()
                && nativeFluid.getLightBlock(LIGHT_READER, LIGHT_POS) == selectedFluid.getLightBlock(LIGHT_READER, LIGHT_POS)
				&& nativeFluid.getLightEmission() == selectedFluid.getLightEmission();
	}

	static int index(int x, int y, int z) {
		// Y-major order keeps below-sea masks compact and visits section cells contiguously.
		return (y << 8) | (z << 4) | x;
	}

	static int localX(int index) { return index & 15; }
	static int localY(int index) { return index >> 8; }
	static int localZ(int index) { return (index >> 4) & 15; }

	static void clear() {
		synchronized (NATIVE_FLUIDS) {
			for (Map.Entry<NoiseBasedChunkGenerator, BlockState> entry : NATIVE_FLUIDS.entrySet()) {
				entry.getKey().defaultFluid = entry.getValue();
			}
			NATIVE_FLUIDS.clear();
		}
		DIMENSIONS.clear();
        PLANS.clear();
		PENDING.clear();
        CAPTURED.clear();
        NativeDensityTerrain.clear();
	}

	static int pendingCount() { return PENDING.size(); }

	private static boolean sameState(BlockState first, BlockState second) {
		return first == second || (first != null && first.equals(second));
	}

	private static final class Plan {
		final BlockState nativeFluid;
		final BlockState selectedFluid;
		final boolean deferred;

		Plan(BlockState nativeFluid, BlockState selectedFluid, boolean deferred) {
			this.nativeFluid = nativeFluid;
			this.selectedFluid = selectedFluid;
			this.deferred = deferred;
		}
	}

	static final class Pending {
		final BlockState nativeFluid;
		final BlockState selectedFluid;
		final BitSet mask;

		Pending(BlockState nativeFluid, BlockState selectedFluid, BitSet mask) {
			this.nativeFluid = nativeFluid;
			this.selectedFluid = selectedFluid;
			this.mask = (BitSet) mask.clone();
		}
	}

	static final class PendingMasks {
		private final Map<ChunkKey, Pending> masks = new ConcurrentHashMap<>();

		void put(ChunkGenerator generator, int x, int z, Pending pending) {
			masks.put(new ChunkKey(generator, x, z), pending);
		}

		Pending take(ChunkGenerator generator, int x, int z) {
			return masks.remove(new ChunkKey(generator, x, z));
		}

		void remove(ChunkGenerator generator) {
			for (ChunkKey key : masks.keySet()) {
				if (key.generator == generator) masks.remove(key);
			}
		}

		void clear() { masks.clear(); }
		int size() { return masks.size(); }
	}

	private static final class ChunkKey {
		final ChunkGenerator generator;
		final int x;
		final int z;

		ChunkKey(ChunkGenerator generator, int x, int z) {
			this.generator = generator;
			this.x = x;
			this.z = z;
		}

		@Override public int hashCode() {
			return ((31 * System.identityHashCode(generator)) + x) * 31 + z;
		}

		@Override public boolean equals(Object value) {
			if (this == value) return true;
			if (!(value instanceof ChunkKey)) return false;
			ChunkKey other = (ChunkKey) value;
			return generator == other.generator && x == other.x && z == other.z;
		}
	}
}
