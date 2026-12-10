package local.parityprobe;

import zone.moddev.mc.orespawn.worldgen.*;

import com.google.gson.JsonObject;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.security.MessageDigest;
import java.util.BitSet;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.Map;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.RegistryEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fmlserverevents.FMLServerAboutToStartEvent;
import net.minecraftforge.fmlserverevents.FMLServerStartedEvent;
import net.minecraftforge.fmlserverevents.FMLServerStoppingEvent;
import net.minecraftforge.fml.javafmlmod.FMLJavaModLoadingContext;
import zone.moddev.mc.orespawn.api.*;

/** Checks native terrain, the sampler and fluid provenance in real generated chunks. */
final class GenerationProbe {
    private final String mode, fluid = System.getProperty("parity.fluid", "native");
    private final Map<Long, BitSet> masks = new java.util.concurrent.ConcurrentHashMap<>();
    private net.minecraft.world.level.levelgen.feature.Feature<net.minecraft.world.level.levelgen.feature.configurations.NoneFeatureConfiguration> capture;
    private Block water, luminous;
    private ServerLevel savedWorld;
    private int savedCenterX, savedCenterZ;
    private JsonObject savedResult;
    GenerationProbe(String mode) {
        this.mode = mode;
        MinecraftForge.EVENT_BUS.register(this);
        if (mode.equals("fluids")) {
            TestLiquid[] waterFluids = testFluids("water"), luminousFluids = testFluids("luminous_water");
            FMLJavaModLoadingContext.get().getModEventBus().addGenericListener(net.minecraft.world.level.material.Fluid.class,
                (RegistryEvent.Register<net.minecraft.world.level.material.Fluid> event) -> event.getRegistry().registerAll(
                        waterFluids[0], waterFluids[1], luminousFluids[0], luminousFluids[1]));
            FMLJavaModLoadingContext.get().getModEventBus().addGenericListener(Block.class,
                (RegistryEvent.Register<Block> event) -> {
                    water = new TestWater(0, waterFluids[0]).setRegistryName("parityprobe", "water");
                    luminous = new TestWater(8, luminousFluids[0]).setRegistryName("parityprobe", "luminous_water");
                    for (TestLiquid liquid : waterFluids) liquid.block = water;
                    for (TestLiquid liquid : luminousFluids) liquid.block = luminous;
                    event.getRegistry().registerAll(water, luminous);
                });
        }
        if (mode.equals("fluids") && !System.getProperty("parity.mode", "").equals("fluidbench")) {
            capture = new net.minecraft.world.level.levelgen.feature.Feature<net.minecraft.world.level.levelgen.feature.configurations.NoneFeatureConfiguration>(net.minecraft.world.level.levelgen.feature.configurations.NoneFeatureConfiguration.CODEC) {
                @Override public boolean place(net.minecraft.world.level.levelgen.feature.FeaturePlaceContext<net.minecraft.world.level.levelgen.feature.configurations.NoneFeatureConfiguration> context) {
                    net.minecraft.world.level.WorldGenLevel region = context.level();
                    net.minecraft.world.level.chunk.ChunkGenerator generator = context.chunkGenerator();
                    BlockPos origin = context.origin();
                    net.minecraft.world.level.chunk.ChunkAccess chunk = region.getChunk(origin.getX() >> 4, origin.getZ() >> 4);
                    masks.put(chunk.getPos().toLong(), ProbeAccess.captureMask(chunk,
                            ((NoiseBasedChunkGenerator) generator).defaultFluid, generator.getSeaLevel()));
                    return true;
                }
            };
            capture.setRegistryName("parityprobe", "capture_native_fluid");
            FMLJavaModLoadingContext.get().getModEventBus().addGenericListener(net.minecraft.world.level.levelgen.feature.Feature.class,
                    (RegistryEvent.Register<net.minecraft.world.level.levelgen.feature.Feature<?>> event) -> event.getRegistry().register(capture));
        }
        if (mode.equals("formations")) RockFormationRegistry.register(new ResourceLocation("parityprobe:band"),
                json -> context -> new RockFormationColumn() {
                    public FormationMaterial at(int y) {
                        return y >= 15 && y <= 40 ? new FormationMaterial(Blocks.POLISHED_GRANITE.defaultBlockState(),
                                GeologyFamily.IGNEOUS_INTRUSIVE) : null;
                    }
                });
    }

    @SubscribeEvent(priority=EventPriority.LOWEST)
    public void configure(FMLServerAboutToStartEvent event) {
        if (mode.equals("fluids")) ParityProbe.require(water.defaultBlockState().getFluidState().getType() != Fluids.WATER
                && !water.defaultBlockState().getFluidState().is(net.minecraft.tags.FluidTags.WATER),
                "The acceptance fluid must have its own identity and must not inherit the water tag");
        JsonObject root = WorldGeologyProfileManager.activeProfile().rootCopy();
        root.addProperty("manage_vanilla_ores", false);
        if (mode.equals("formations")) {
            JsonObject terrain = new JsonObject();
            terrain.add("minecraft:overworld", WorldgenProvider.TerrainDimensionDefinition.builder(new ResourceLocation("minecraft:overworld"))
                    .hostBlock(new ResourceLocation("minecraft:stone")).hostBlock(new ResourceLocation("minecraft:granite"))
                    .hostBlock(new ResourceLocation("minecraft:diorite")).hostBlock(new ResourceLocation("minecraft:andesite")).build().toJson());
            root.add("terrain_dimensions", terrain);
            JsonObject formations = new JsonObject(), rule = new JsonObject(), materials = new JsonObject(), material = new JsonObject();
            rule.addProperty("type", "parityprobe:band"); rule.addProperty("algorithm_revision", 1);
            material.addProperty("block", "minecraft:polished_granite"); material.addProperty("family", "igneous_intrusive");
            materials.add("body", material); rule.add("materials", materials); formations.add("parityprobe:band", rule);
            JsonObject quartz = new com.google.gson.JsonParser().parse("{\"type\":\"orespawn:quartz_vein\",\"algorithm_revision\":1,\"chance\":1,\"spacing_chunks\":8,\"radius_min\":26,\"radius_max\":28,\"min_y\":24,\"max_y\":24,\"height\":30,\"priority\":1,\"materials\":{\"vein_quartz\":{\"block\":\"minecraft:quartz_block\"}}}").getAsJsonObject();
            formations.add("parityprobe:quartz", quartz); root.add("rock_formations", formations);
        } else {
            JsonObject materials = new JsonObject(), rule = new JsonObject();
            rule.addProperty("dimension", "minecraft:overworld"); rule.addProperty("enabled", true);
            rule.addProperty("default_fluid", fluid.equals("native") ? "minecraft:water" : "parityprobe:" + fluid);
            materials.add("parityprobe:materials", rule); root.add("dimension_materials", materials);
        }
        ProbeAccess.applyProfile(WorldGeologyProfileManager.activeProfile().withRoot(root));
    }

    @SubscribeEvent(priority=EventPriority.LOWEST)
    public void worldLoaded(net.minecraftforge.event.world.WorldEvent.Load event) {
        if (!(event.getWorld() instanceof ServerLevel)) return;
        ProbeTags.stabilizeCorals();
        ProbeTags.stabilizeFossils();
        if (capture != null) ProbeTags.captureFirst((ServerLevel) event.getWorld(),
                capture.configured(net.minecraft.world.level.levelgen.feature.configurations.NoneFeatureConfiguration.INSTANCE));
    }

    @SubscribeEvent(priority=EventPriority.LOWEST)
    public void run(FMLServerStartedEvent event) {
        if (System.getProperty("parity.mode", "").equals("fluidbench")) return;
        try {
            ServerLevel world = event.getServer().getLevel(Level.OVERWORLD);
            ParityProbe.require(world.getServer().getWorldPath(net.minecraft.world.level.storage.LevelResource.ROOT).normalize().getFileName().toString().equals("generation-parity-world"), "Not a disposable world");
            ProbeTags.stabilizeCorals(); ProbeTags.stabilizeFossils();
            NoiseBasedChunkGenerator generator = (NoiseBasedChunkGenerator) world.getChunkSource().getGenerator();
            if (mode.equals("fluids")) {
                ParityProbe.require(fluid.equals("luminous_water") ? generator.defaultFluid.getBlock() == luminous
                        : generator.defaultFluid.getBlock() == Blocks.WATER, "Wrong aquifer generator path");
            }
            // Spawn prepares a wide feature halo. Keep exact comparisons outside it.
            net.minecraft.core.Registry<net.minecraft.world.level.biome.Biome> biomes = world.registryAccess().registryOrThrow(net.minecraft.core.Registry.BIOME_REGISTRY);
            BlockPos ocean = generator.getBiomeSource().findBiomeHorizontal(4096, 64, -4096, 2048,
                    biome -> biome == biomes.get(net.minecraft.world.level.biome.Biomes.OCEAN) || biome == biomes.get(net.minecraft.world.level.biome.Biomes.DEEP_OCEAN),
                    new java.util.Random(471));
            ParityProbe.require(ocean != null, "No remote ocean test site");
            int centerX = ocean.getX() >> 4, centerZ = ocean.getZ() >> 4;
            if (mode.equals("formations")) {
                BlockPos dry = generator.getBiomeSource().findBiomeHorizontal(0, 64, 0, 2048,
                        biome -> biome == biomes.get(net.minecraft.world.level.biome.Biomes.PLAINS), new java.util.Random(471));
                ParityProbe.require(dry != null, "No plains test site");
                centerX = dry.getX() >> 4; centerZ = dry.getZ() >> 4;
            }
            for (int z = centerZ - 5; z <= centerZ + 5; z++) for (int x = centerX - 5; x <= centerX + 5; x++) world.getChunk(x, z);
            int loaded = world.getChunkSource().getLoadedChunksCount();
            java.util.Random originalRandom = world.random;
            ProbeAccess.CountingRandom rng = new ProbeAccess.CountingRandom();
            ProbeAccess.setRandom(world, rng);
            GeologySampler sampler = mode.equals("formations") ? OreSpawnApi.createSampler(world).get() : null;
            long formations = 0, quartz = 0, custom = 0, waterCells = 0, scheduled = 0;
            MessageDigest digest = MessageDigest.getInstance("SHA-256"), stable = MessageDigest.getInstance("SHA-256");
            Map<BlockState, byte[]> keys = new IdentityHashMap<>();
            Map<String, Long> counts = new java.util.TreeMap<>();
            BlockPos.MutableBlockPos position = new BlockPos.MutableBlockPos();
            for (int z = centerZ - 4; z <= centerZ + 4; z++) for (int x = centerX - 4; x <= centerX + 4; x++) {
                LevelChunk chunk = world.getChunk(x, z);
                java.util.List<?> updates = world.getLiquidTicks().fetchTicksInChunk(chunk.getPos(), false, false);
                scheduled += updates == null ? 0 : updates.size();
                for (int lz = 0; lz < 16; lz++) for (int lx = 0; lx < 16; lx++) {
                    GeologyColumn column = sampler == null ? null : sampler.sampleColumn(x * 16 + lx, z * 16 + lz, 64);
                    int floor = generator.getBaseHeight(x * 16 + lx, z * 16 + lz, net.minecraft.world.level.levelgen.Heightmap.Types.OCEAN_FLOOR_WG, world) - 1;
                    int expected = floor < generator.getSeaLevel() - 1 ? -1 : floor;
                    ParityProbe.require(ProbeAccess.terrainTop(generator, x, z, lx, lz) == expected,
                            "Cached terrain height differs from native density interpolation at " + x + "," + z + ":" + lx + "," + lz);
                    for (int y = 0; y < 256; y++) {
                        BlockState state = chunk.getBlockState(position.set(x * 16 + lx, y, z * 16 + lz));
                        counts.merge(state.getBlock().getRegistryName().toString(), 1L, Long::sum);
                        if (mode.equals("formations")) {
                            if (state.getBlock() == Blocks.POLISHED_GRANITE || state.getBlock() == Blocks.QUARTZ_BLOCK) {
                                ParityProbe.require(column.formationAt(y).isPresent() && column.rockAt(y).equals(state), "Sampler differs from generated formation at " + position);
                                formations++; if (state.getBlock() == Blocks.QUARTZ_BLOCK) quartz++;
                            }
                            if (y >= 15 && y <= 40 && ProbeAccess.nativeStoneVariant(state)) throw new AssertionError("Unreplaced native stone " + state + " at " + position
                                    + " planned=" + column.rockAt(y) + " height=" + chunk.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.WORLD_SURFACE, lx, lz)
                                    + " starts=" + chunk.getAllStarts().size() + " references=" + chunk.getAllReferences().size());
                        } else {
                            if (state.getBlock() == water || state.getBlock() == luminous) {
                                custom++;
                                if (state.getBlock() == water && !System.getProperty("parity.phase", "Fresh").equals("Reload")) {
                                    BitSet mask = masks.get(chunk.getPos().toLong());
                                    ParityProbe.require(y < world.getSeaLevel() && mask != null && mask.get(ProbeAccess.index(lx, y, lz)), "Replaced a later lake/spring or unrecorded cell");
                                }
                                state = Blocks.WATER.defaultBlockState();
                            } else if (state.getBlock() == Blocks.WATER) waterCells++;
                        }
                        final BlockState normalized = state;
                        digest.update(keys.computeIfAbsent(state, ignored -> net.minecraft.commands.arguments.blocks.BlockStateParser
                                .serialize(normalized).getBytes(java.nio.charset.StandardCharsets.UTF_8))); digest.update((byte) 0);
                        BlockState permanent = state.getBlock() == Blocks.BROWN_MUSHROOM || state.getBlock() == Blocks.RED_MUSHROOM
                                ? Blocks.AIR.defaultBlockState() : state;
                        stable.update(keys.computeIfAbsent(permanent, value -> net.minecraft.commands.arguments.blocks.BlockStateParser
                                .serialize(value).getBytes(java.nio.charset.StandardCharsets.UTF_8))); stable.update((byte) 0);
                    }
                }
                if (mode.equals("fluids")) ParityProbe.require(!ProbeAccess.apply(world, chunk), "Consumed an aquifer mask twice");
            }
            ParityProbe.require(loaded == world.getChunkSource().getLoadedChunksCount(), "Sampler or substitution loaded chunks");
            ParityProbe.require(rng.calls == 0, "Sampler consumed generation randomness");
            ProbeAccess.setRandom(world, originalRandom);
            ParityProbe.write(Paths.get("counts-" + System.getProperty("parity.phase", "Fresh") + ".json"), new com.google.gson.Gson().toJsonTree(counts).getAsJsonObject());
            if (mode.equals("formations")) ParityProbe.require(formations > 0 && quartz > 0, "No generated test formations or built-in quartz veins: formations=" + formations + " quartz=" + quartz);
            else if (!fluid.equals("native")) ParityProbe.require(custom > 0 && waterCells > 0, "No substituted aquifer or preserved native lake/spring water");
            JsonObject result = new JsonObject(); result.addProperty("passed", true); result.addProperty("formations", formations);
            result.addProperty("quartz", quartz); result.addProperty("substituted", custom); result.addProperty("native_water", waterCells);
            result.addProperty("pending_fluid_ticks", scheduled); result.addProperty("normalized_blocks_sha256", hex(digest.digest()));
            result.addProperty("stable_terrain_sha256", hex(stable.digest()));
            result.addProperty("reload_normalizes_only_fragile_mushrooms", true);
            result.addProperty("sampler_no_rng_or_chunk_load", true);
            result.addProperty("center_x", centerX); result.addProperty("center_z", centerZ);
            String phase = System.getProperty("parity.phase", "Fresh");
            if (mode.equals("formations") && phase.equals("Fresh"))
                result.addProperty("lake_rim_restored", checkLakeRim(world, generator, centerX + 64, centerZ));
            if (phase.equals("Reload")) {
                JsonObject before = new com.google.gson.JsonParser().parse(new String(Files.readAllBytes(Paths.get("generation-Fresh.json")), java.nio.charset.StandardCharsets.UTF_8)).getAsJsonObject();
                ParityProbe.require(before.get("stable_terrain_sha256").equals(result.get("stable_terrain_sha256")), "Reload changed existing terrain beyond ordinary mushroom support updates");
            }
            if (mode.equals("fluids")) {
                ProbeAccess.clear();
                ParityProbe.require(generator.defaultFluid.getBlock() == Blocks.WATER && ProbeAccess.pendingCount() == 0, "Shutdown failed to restore aquifer state");
            }
            ParityProbe.write(Paths.get("generation-" + phase + ".json"), result);
            savedWorld = world; savedCenterX = centerX; savedCenterZ = centerZ; savedResult = result;
            System.out.println("GENERATION_PARITY_PASS " + result);
        } catch (Throwable failure) { failure.printStackTrace(); }
        event.getServer().halt(false);
    }

    private static int checkLakeRim(ServerLevel world, NoiseBasedChunkGenerator generator,
            int chunkX, int chunkZ) {
        // This sealed, artificial site is outside the generation-hash sample.
        for (int z = chunkZ - 1; z <= chunkZ + 1; z++)
            for (int x = chunkX - 1; x <= chunkX + 1; x++) world.getChunk(x, z);
        BlockPos origin = new BlockPos(chunkX * 16, 30, chunkZ * 16);
        Map<BlockPos, BlockState> original = new java.util.LinkedHashMap<>();
        GeologySampler sampler = OreSpawnApi.createSampler(world).get();
        for (int z = -1; z <= 16; z++) for (int x = -1; x <= 16; x++) {
            GeologyColumn column = sampler.sampleColumn(origin.getX() + x, origin.getZ() + z, 64);
            for (int y = 20; y <= 40; y++) {
                BlockPos at = new BlockPos(origin.getX() + x, y, origin.getZ() + z);
                BlockState state = column.formationAt(y).get().material().state();
                original.put(at, state); world.setBlock(at, state, 2);
            }
        }
        net.minecraft.world.level.levelgen.feature.configurations.BlockStateConfiguration config = new net.minecraft.world.level.levelgen.feature.configurations.BlockStateConfiguration(Blocks.LAVA.defaultBlockState());
        ParityProbe.require(net.minecraft.world.level.levelgen.feature.Feature.LAKE.place(
                new net.minecraft.world.level.levelgen.feature.FeaturePlaceContext<>(world, generator, new java.util.Random(610), origin, config)), "Native test lake was rejected");
        Map<BlockPos, BlockState> nativeResult = new java.util.LinkedHashMap<>();
        for (BlockPos at : original.keySet()) nativeResult.put(at, world.getBlockState(at));
        for (Map.Entry<BlockPos, BlockState> entry : original.entrySet()) world.setBlock(entry.getKey(), entry.getValue(), 2);
        ParityProbe.require(ProbeAccess.placeLake(world, generator, origin, config), "Wrapped test lake was rejected");
        int restored = 0, lava = 0, air = 0;
        for (Map.Entry<BlockPos, BlockState> entry : nativeResult.entrySet()) {
            BlockState expected = entry.getValue();
            if (expected.equals(Blocks.STONE.defaultBlockState())) { expected = original.get(entry.getKey()); restored++; }
            if (expected.getBlock() == Blocks.LAVA) lava++;
            if (expected.isAir()) air++;
            ParityProbe.require(expected.equals(world.getBlockState(entry.getKey())),
                    "Lake changed its cavity, lava or formation rim at " + entry.getKey());
        }
        ParityProbe.require(restored > 0 && lava > 0 && air > 0, "Lake test did not exercise its rim and cavity");
        return restored;
    }

    @SubscribeEvent(priority=EventPriority.LOWEST)
    public void stopping(FMLServerStoppingEvent event) throws Exception {
        if (savedResult == null) return;
        // The server may finish one tick after shutdown is requested. Snapshot after it,
        // immediately before the normal save, rather than treating falling plants as retrogen.
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        Map<BlockState, byte[]> keys = new IdentityHashMap<>();
        BlockPos.MutableBlockPos position = new BlockPos.MutableBlockPos();
        for (int z = savedCenterZ - 4; z <= savedCenterZ + 4; z++) for (int x = savedCenterX - 4; x <= savedCenterX + 4; x++) {
            LevelChunk chunk = savedWorld.getChunk(x, z);
            for (int lz = 0; lz < 16; lz++) for (int lx = 0; lx < 16; lx++) for (int y = 0; y < 256; y++) {
                BlockState current = chunk.getBlockState(position.set(x * 16 + lx, y, z * 16 + lz));
                if (mode.equals("fluids") && (current.getBlock() == water || current.getBlock() == luminous)) current = Blocks.WATER.defaultBlockState();
                final BlockState state = current;
                digest.update(keys.computeIfAbsent(state, ignored -> net.minecraft.commands.arguments.blocks.BlockStateParser
                        .serialize(state).getBytes(java.nio.charset.StandardCharsets.UTF_8))); digest.update((byte) 0);
            }
        }
        savedResult.addProperty("saved_blocks_sha256", hex(digest.digest()));
        savedResult.addProperty("snapshot_stage", "server_stopping_before_save");
        Files.write(Paths.get("generation-" + System.getProperty("parity.phase", "Fresh") + ".json"),
                savedResult.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }
    private static String hex(byte[] bytes) {
        StringBuilder result = new StringBuilder(); for (byte value : bytes) result.append(String.format(java.util.Locale.ROOT, "%02x", value & 255)); return result.toString();
    }
    private static final class TestWater extends LiquidBlock {
        TestWater(int light, net.minecraft.world.level.material.FlowingFluid fluid) { super(() -> fluid, Block.Properties.copy(Blocks.WATER).lightLevel(state -> light)); }
    }

    private static TestLiquid[] testFluids(String name) {
        TestLiquid still = new TestLiquid(true), flowing = new TestLiquid(false);
        for (TestLiquid liquid : new TestLiquid[]{still, flowing}) { liquid.still = still; liquid.flowing = flowing; }
        still.setRegistryName(new ResourceLocation("parityprobe", name));
        flowing.setRegistryName(new ResourceLocation("parityprobe", "flowing_" + name));
        for (TestLiquid liquid : new TestLiquid[]{still, flowing})
            for (net.minecraft.world.level.material.FluidState state : liquid.getStateDefinition().getPossibleStates())
                net.minecraft.world.level.material.Fluid.FLUID_STATE_REGISTRY.add(state);
        return new TestLiquid[]{still, flowing};
    }

    /** Water-like flow, but neither a native water identity nor a water-tag member. */
    private static final class TestLiquid extends net.minecraft.world.level.material.WaterFluid {
        private final boolean source;
        private TestLiquid still, flowing;
        private Block block;
        TestLiquid(boolean source) { this.source = source; }
        @Override public net.minecraft.world.level.material.Fluid getSource() { return still; }
        @Override public net.minecraft.world.level.material.Fluid getFlowing() { return flowing; }
        @Override protected void createFluidStateDefinition(net.minecraft.world.level.block.state.StateDefinition.Builder<net.minecraft.world.level.material.Fluid, net.minecraft.world.level.material.FluidState> builder) {
            super.createFluidStateDefinition(builder); builder.add(LEVEL);
        }
        @Override public int getAmount(net.minecraft.world.level.material.FluidState state) { return source ? 8 : state.getValue(LEVEL); }
        @Override public boolean isSource(net.minecraft.world.level.material.FluidState state) { return source; }
        @Override public boolean isSame(net.minecraft.world.level.material.Fluid fluid) { return fluid == still || fluid == flowing; }
        @Override public BlockState createLegacyBlock(net.minecraft.world.level.material.FluidState state) {
            return block.defaultBlockState().setValue(LiquidBlock.LEVEL, getLegacyLevel(state));
        }
    }
}
