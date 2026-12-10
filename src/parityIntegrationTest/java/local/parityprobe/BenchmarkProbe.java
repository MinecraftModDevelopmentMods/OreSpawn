package local.parityprobe;

import zone.moddev.mc.orespawn.worldgen.*;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.lang.management.ManagementFactory;
import java.lang.management.ThreadMXBean;
import java.security.MessageDigest;
import java.util.Locale;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.Level;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fmlserverevents.FMLServerStartedEvent;

/** The same fixture runs unchanged against the frozen and candidate player jars. */
public final class BenchmarkProbe {
    BenchmarkProbe() { MinecraftForge.EVENT_BUS.register(this); }
    @SubscribeEvent(priority=EventPriority.HIGHEST)
    public void worldLoaded(net.minecraftforge.event.world.WorldEvent.Load event) {
        if (event.getWorld() instanceof ServerLevel) {
            ProbeTags.stabilizeCorals(); ProbeTags.stabilizeFossils();
            ProbeTags.stabilizeLichen((ServerLevel) event.getWorld());
        }
    }
    @SubscribeEvent(priority=EventPriority.LOWEST)
    public void run(FMLServerStartedEvent event) {
        try {
            ServerLevel world = event.getServer().getLevel(Level.OVERWORLD);
            ParityProbe.require(world.getServer().getWorldPath(net.minecraft.world.level.storage.LevelResource.ROOT).normalize().getFileName().toString().equals("benchmark-parity-world"), "Not a disposable benchmark");
            ProbeTags.stabilizeCorals();
            ThreadMXBean cpu = ManagementFactory.getThreadMXBean();
            ParityProbe.require(cpu.isCurrentThreadCpuTimeSupported(), "No generation-thread CPU clock");
            cpu.setThreadCpuTimeEnabled(true);
            GenerationClock generationClock = new GenerationClock(cpu);
            if (net.minecraftforge.fml.ModList.get().isLoaded("modernmetals"))
                square(world, 6, -20, 2); // The seed/chunk that previously crashed air-exposure checks.
            net.minecraft.world.level.block.Block substitute = System.getProperty("parity.mode", "").equals("fluidbench")
                    ? net.minecraftforge.registries.ForgeRegistries.BLOCKS.getValue(new net.minecraft.resources.ResourceLocation("parityprobe:water")) : null;
            int warmups = Integer.getInteger("parity.benchmarkWarmups", 5);
            ParityProbe.require(warmups >= 5 && warmups <= 24, "Warm-up count outside 5..24");
            for (int warmup = 0; warmup < warmups; warmup++) {
                square(world, -128 - warmup * 64, 128, 5);
                generationClock.read();
            }
            if (Boolean.getBoolean("parity.benchmarkBarrier")) {
                java.nio.file.Files.writeString(java.nio.file.Path.of("benchmark-ready.txt"), "warm-up complete\n");
                long deadline = System.nanoTime() + 60_000_000_000L;
                while (!java.nio.file.Files.exists(java.nio.file.Path.of("benchmark-go.txt"))) {
                    ParityProbe.require(System.nanoTime() < deadline, "CPU partition controller did not respond");
                    Thread.sleep(20);
                }
            }
            JsonArray passes = new JsonArray();
            for (int pass = 0; pass < 5; pass++) {
                int cx = -256 - pass * 32, cz = 256;
                long compilation = ManagementFactory.getCompilationMXBean().getTotalCompilationTime();
                long gcCount = gcCount(), gcMillis = gcMillis();
                long processCpu = ((com.sun.management.OperatingSystemMXBean) ManagementFactory.getOperatingSystemMXBean()).getProcessCpuTime();
                int retired = generationClock.retired.size();
                long sampleStartedMillis = System.currentTimeMillis();
                long cpuStarted = generationClock.read(), started = System.nanoTime();
                square(world, cx, cz, 5);
                long nanos = System.nanoTime() - started, cpuNanos = generationClock.read() - cpuStarted;
                long sampleEndedMillis = System.currentTimeMillis();
                ParityProbe.require(generationClock.retired.size() == retired, "A generation worker retired during the CPU measurement");
                JsonObject result = new JsonObject(); result.addProperty("pass", pass);
                result.addProperty("elapsed_ns", nanos); result.addProperty("generation_thread_cpu_ns", cpuNanos);
                result.addProperty("sample_start_epoch_ms", sampleStartedMillis);
                result.addProperty("sample_end_epoch_ms", sampleEndedMillis);
                result.addProperty("pending_block_ticks_diagnostic", world.getBlockTicks().size());
                result.addProperty("pending_fluid_ticks_diagnostic", world.getLiquidTicks().size());
                result.addProperty("whole_jvm_cpu_ns_diagnostic", ((com.sun.management.OperatingSystemMXBean) ManagementFactory.getOperatingSystemMXBean()).getProcessCpuTime() - processCpu);
                result.addProperty("jit_compilation_ms_diagnostic", ManagementFactory.getCompilationMXBean().getTotalCompilationTime() - compilation);
                result.addProperty("gc_count_diagnostic", gcCount() - gcCount);
                result.addProperty("gc_ms_diagnostic", gcMillis() - gcMillis);
                result.add("generation_threads", new com.google.gson.Gson().toJsonTree(generationClock.names));
                result.addProperty("generated_chunks", 121); result.addProperty("measured_chunks", 81);
                MessageDigest blocks = MessageDigest.getInstance("SHA-256"), biomes = MessageDigest.getInstance("SHA-256");
                java.util.Map<net.minecraft.world.level.block.state.BlockState, byte[]> stateKeys = new java.util.IdentityHashMap<>();
                long structureReferences = 0;
                BlockPos.MutableBlockPos position = new BlockPos.MutableBlockPos();
                for (int z = cz - 4; z <= cz + 4; z++) for (int x = cx - 4; x <= cx + 4; x++) {
                    LevelChunk chunk = world.getChunk(x, z);
                    for (it.unimi.dsi.fastutil.longs.LongSet references : chunk.getAllReferences().values())
                        structureReferences += references.size();
                    for (int y = 0; y < 256; y++) for (int lz = 0; lz < 16; lz++) for (int lx = 0; lx < 16; lx++) {
                        net.minecraft.world.level.block.state.BlockState state = chunk.getBlockState(position.set(x * 16 + lx, y, z * 16 + lz));
                        if (state.getBlock() == substitute) state = net.minecraft.world.level.block.Blocks.WATER.defaultBlockState();
                        blocks.update(stateKeys.computeIfAbsent(state, value -> net.minecraft.commands.arguments.blocks.BlockStateParser
                                .serialize(value).getBytes(java.nio.charset.StandardCharsets.UTF_8))); blocks.update((byte) 0);
                    }
                    for (int y = 0; y < 64; y++) for (int zq = 0; zq < 4; zq++) for (int xq = 0; xq < 4; xq++) {
                        net.minecraft.world.level.biome.Biome biome = chunk.getBiomes().getNoiseBiome(x * 4 + xq, y, z * 4 + zq);
                        biomes.update(world.registryAccess().registryOrThrow(net.minecraft.core.Registry.BIOME_REGISTRY).getKey(biome).toString().getBytes(java.nio.charset.StandardCharsets.UTF_8)); biomes.update((byte) 0);
                    }
                }
                result.addProperty("blocks_sha256", hex(blocks.digest())); result.addProperty("biomes_sha256", hex(biomes.digest()));
                result.addProperty("structure_references", structureReferences);
                passes.add(result); System.out.println("PARITY_BENCHMARK_PASS " + result);
            }
            JsonObject report = new JsonObject(); report.add("passes", passes); report.addProperty("passed", true);
            report.addProperty("java", System.getProperty("java.version")); report.addProperty("processors", Runtime.getRuntime().availableProcessors());
            report.addProperty("cpu_scope", "Server thread and native Worker-Main world-generation pool, plus WorldGen workers if supplied by an integration; excludes GC, JIT and modloading workers");
            report.addProperty("fixture_stabilization", "Ordered coral tags; native secondary lichen spreading disabled because it mutates a shared direction array. Seeded first lichen placement remains. Identical fixture in controls and candidates");
            report.addProperty("warmup_chunks", warmups * 121);
            report.add("profile", WorldGeologyProfileManager.activeProfile().toJson());
            ParityProbe.write(java.nio.file.Paths.get("benchmark.json"), report);
            event.getServer().halt(false);
        } catch (Throwable failure) { failure.printStackTrace(); event.getServer().halt(false); }
    }
    private static void square(ServerLevel world, int cx, int cz, int radius) {
        for (int z = cz - radius; z <= cz + radius; z++) for (int x = cx - radius; x <= cx + radius; x++) world.getChunk(x, z);
    }
    private static long gcCount() {
        long total = 0;
        for (java.lang.management.GarbageCollectorMXBean gc : ManagementFactory.getGarbageCollectorMXBeans())
            total += Math.max(0, gc.getCollectionCount());
        return total;
    }
    private static long gcMillis() {
        long total = 0;
        for (java.lang.management.GarbageCollectorMXBean gc : ManagementFactory.getGarbageCollectorMXBeans())
            total += Math.max(0, gc.getCollectionTime());
        return total;
    }
    private static String hex(byte[] bytes) {
        StringBuilder result = new StringBuilder(); for (byte value : bytes) result.append(String.format(Locale.ROOT, "%02x", value & 255)); return result.toString();
    }
    private static final class GenerationClock {
        final ThreadMXBean clock;
        final java.util.Map<Long, String> names = new java.util.LinkedHashMap<>();
        final java.util.Map<Long, Long> counters = new java.util.LinkedHashMap<>();
        final java.util.Set<Long> retired = new java.util.HashSet<>();
        GenerationClock(ThreadMXBean clock) { this.clock = clock; }
        long read() {
            for (long id : clock.getAllThreadIds()) {
                java.lang.management.ThreadInfo thread = clock.getThreadInfo(id);
                if (thread == null) continue;
                String name = thread.getThreadName();
                if (name.equals("Server thread") || name.startsWith("Worker-Main-")
                        || name.startsWith("WorldGen-Worker-") || name.startsWith("WorldGen-Scheduler-")) names.put(id, name);
            }
            // Follow worker identities, not a possibly temporary task name, and never subtract a vanished thread's lifetime CPU.
            for (long id : names.keySet()) {
                long current = clock.getThreadCpuTime(id);
                if (current < 0) retired.add(id);
                else counters.put(id, Math.max(counters.getOrDefault(id, 0L), current));
            }
            return counters.values().stream().mapToLong(Long::longValue).sum();
        }
    }
}
