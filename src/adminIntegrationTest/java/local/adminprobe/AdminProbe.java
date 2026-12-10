package local.adminprobe;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import net.minecraft.world.level.block.state.BlockState;
import zone.moddev.mc.orespawn.commands.admin.AdminSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.ItemStack;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.TextComponent;
import net.minecraft.world.level.Level;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fmlserverevents.FMLServerAboutToStartEvent;
import net.minecraftforge.fmlserverevents.FMLServerStartedEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.event.TickEvent;
import zone.moddev.mc.orespawn.commands.admin.AdminJobs;
import zone.moddev.mc.orespawn.commands.admin.DiagnosticCatalog;
import zone.moddev.mc.orespawn.commands.admin.DiagnosticFiles;
import zone.moddev.mc.orespawn.commands.admin.DiagnosticStates;
import zone.moddev.mc.orespawn.commands.admin.EditJournal;
import zone.moddev.mc.orespawn.worldgen.WorldGeologyProfileManager;

/** Destructive fixtures are confined to the explicitly named disposable save. */
@Mod("admintoolsprobe")
public final class AdminProbe {
    private MinecraftServer server;
    private ServerLevel world;
    private LevelChunk chunk;
    private Sender sender;
    private int stage, ticks, loaded, maxObservedVisits, scheduledBefore, dropsBefore;
    private String pending, baseline, profile, rng, clearId, corruptId, token, initialConflict, retrogenBefore;
    private BlockState depositState;
    private EditJournal journal;
    private boolean ready;
    private net.minecraft.world.level.chunk.ChunkStatus statusBeforeRepeat;
    private final JsonObject evidence = new JsonObject();
    private final com.google.gson.JsonArray ambientDrops = new com.google.gson.JsonArray();
    private int scheduledAtEnd, dropsAtEnd;
    private String rngAtEnd;
    private long adminWindowStart;
    private final java.util.List<Long> activeTickNanos = new java.util.ArrayList<>();
    private static final int CX = -40, CZ = -40;
    private int lightingWaitTicks;
    private static final com.mojang.brigadier.Command<net.minecraft.commands.CommandSourceStack> PROBE_ALIAS = context -> 666;
    private LevelChunk loadedChunk() {
        return world.getChunkSource().hasChunk(CX, CZ)
                ? (LevelChunk) world.getChunkSource().getChunkNow(CX, CZ) : null;
    }
    private int execute(Object target, String command) {
        Sender output = target instanceof Sender ? (Sender) target : new Sender("player-probe", 4);
        net.minecraft.commands.CommandSource feedback = new net.minecraft.commands.CommandSource() {
            public void sendMessage(Component text, UUID id) { output.sendMessage(text); }
            public boolean acceptsSuccess() { return true; }
            public boolean acceptsFailure() { return true; }
            public boolean shouldInformAdmins() { return false; }
        };
        net.minecraft.commands.CommandSourceStack source = new net.minecraft.commands.CommandSourceStack(feedback,
                output.getPositionVector(), net.minecraft.world.phys.Vec2.ZERO, world, output.permission,
                output.name, output.getDisplayName(), server, target instanceof Entity ? (Entity) target : null);
        return server.getCommands().performCommand(source, command);
    }

    public AdminProbe() { MinecraftForge.EVENT_BUS.register(this); }
    @SubscribeEvent public void before(FMLServerAboutToStartEvent event) {
        if (Boolean.getBoolean("admin.probe.collision")) event.getServer().getCommands().getDispatcher().register(
                net.minecraft.commands.Commands.literal("clearchunks").executes(PROBE_ALIAS));
    }
    @SubscribeEvent public void start(FMLServerStartedEvent event) throws Exception {
        server = event.getServer(); world = server.overworld();
        // Observe calls made by diagnostics without opening java.util internals to a mod module.
        for (java.lang.reflect.Field field : net.minecraft.world.level.Level.class.getDeclaredFields()) {
            if (field.getType() == java.util.Random.class) { field.setAccessible(true); field.set(world, new CountingRandom()); }
        }
        if (!world.getServer().getWorldPath(net.minecraft.world.level.storage.LevelResource.ROOT).normalize().getFileName().toString().equals("admin-tools-test")) throw new AssertionError("Not a disposable save");
        sender = new Sender("admin-probe", 4);
        for (int x = CX - 2; x <= CX + 2; x++) for (int z = CZ - 2; z <= CZ + 2; z++) { world.setChunkForced(x, z, true); world.getChunk(x, z); }
        chunk = loadedChunk();
        net.minecraft.nbt.CompoundTag rules = world.getGameRules().createTag();
        rules.putString("randomTickSpeed", "0"); world.getServer().getCommands().performCommand(world.getServer().createCommandSourceStack(), "gamerule randomTickSpeed 0");
        world.getGameRules().getRule(net.minecraft.world.level.GameRules.RULE_DAYLIGHT).set(false, server);
        world.setWeatherParameters(999999, 0, false, false);
        net.minecraft.tags.TagContainer oldTags = net.minecraft.tags.SerializationTags.getInstance();
        java.util.Map<net.minecraft.resources.ResourceLocation, net.minecraft.tags.Tag<net.minecraft.world.level.block.Block>> tags =
                new java.util.LinkedHashMap<>(net.minecraft.tags.BlockTags.getAllTags().getAllTags());
        tags.put(new net.minecraft.resources.ResourceLocation("forge:ores/admin_probe"),
                net.minecraft.tags.Tag.fromSet(java.util.Collections.singleton(Blocks.LIGHT_BLUE_WOOL)));
        java.util.Map<net.minecraft.resources.ResourceKey<? extends net.minecraft.core.Registry<?>>, net.minecraft.tags.TagCollection<?>> collections = new java.util.HashMap<>(oldTags.collections);
        collections.put(net.minecraft.core.Registry.BLOCK_REGISTRY, net.minecraft.tags.TagCollection.of(tags));
        net.minecraft.tags.StaticTags.resetAll(new net.minecraft.tags.TagContainer(collections));
        Path checkpoint = java.nio.file.Paths.get("restart-checkpoint.json");
        if (Files.isRegularFile(checkpoint)) {
            JsonObject saved = DiagnosticFiles.read(checkpoint);
            baseline = saved.get("baseline").getAsString(); clearId = saved.get("backup").getAsString();
            stage = 30; pending = begin("orespawn undo " + clearId);
        } else {
            if (!chunk.getBlockEntities().isEmpty()) throw new AssertionError("Fixture chunk unexpectedly has a block entity");
            for (int index = 0; index < 65536; index++) put(index, index < 256 ? Blocks.BEDROCK.defaultBlockState()
                    : index < 32768 ? Blocks.STONE.defaultBlockState() : Blocks.AIR.defaultBlockState());
            put(8 << 8, Blocks.DIAMOND_ORE.defaultBlockState()); put((8 << 8) + 1, Blocks.GOLD_BLOCK.defaultBlockState());
            put((8 << 8) + 2, Blocks.LIGHT_BLUE_WOOL.defaultBlockState());
            put((8 << 8) + 4, Blocks.LAVA.defaultBlockState());
            put((8 << 8) + 6, Blocks.GRASS_BLOCK.defaultBlockState());
            put((8 << 8) + 7, Blocks.OAK_LEAVES.defaultBlockState()
                    .setValue(net.minecraft.world.level.block.LeavesBlock.PERSISTENT, true)
                    .setValue(net.minecraft.world.level.block.LeavesBlock.DISTANCE, 7));
            put((8 << 8) + 8, Blocks.OAK_LOG.defaultBlockState());
            put(250 << 8, Blocks.GRASS_BLOCK.defaultBlockState());
            for (java.util.Map.Entry<String, com.google.gson.JsonElement> entry : WorldGeologyProfileManager.activeProfile().toJson().getAsJsonObject("fluid_deposits").entrySet()) {
                JsonObject rule = entry.getValue().getAsJsonObject();
                if (rule.has("block")) {
                    net.minecraft.world.level.block.Block block = net.minecraftforge.registries.ForgeRegistries.BLOCKS.getValue(new net.minecraft.resources.ResourceLocation(rule.get("block").getAsString()));
                    if (block != null && block != Blocks.AIR) { depositState = block.defaultBlockState(); put((8 << 8) + 3, depositState); break; }
                }
            }
            world.setBlock(pos((8 << 8) + 5), Blocks.CHEST.defaultBlockState(), 2);
            ((ChestBlockEntity) world.getBlockEntity(pos((8 << 8) + 5))).setItem(0, new ItemStack(Items.COAL, 37));
            net.minecraft.world.level.biome.Biome[] biomeCells = new net.minecraft.world.level.biome.Biome[1024];
            for (int y = 0; y < 64; y++) for (int z = 0; z < 4; z++) for (int x = 0; x < 4; x++)
                biomeCells[(y << 4) | (z << 2) | x] = z == 0 && y < 2
                        ? world.registryAccess().registryOrThrow(net.minecraft.core.Registry.BIOME_REGISTRY).get(net.minecraft.world.level.biome.Biomes.PLAINS) : world.registryAccess().registryOrThrow(net.minecraft.core.Registry.BIOME_REGISTRY).get(net.minecraft.world.level.biome.Biomes.DESERT);
            java.lang.reflect.Field biomeField = net.minecraftforge.fml.util.ObfuscationReflectionHelper.findField(
                    LevelChunk.class, "f_62773_");
            net.minecraft.core.Registry<net.minecraft.world.level.biome.Biome> biomeRegistry = world.registryAccess().registryOrThrow(net.minecraft.core.Registry.BIOME_REGISTRY);
            biomeField.set(chunk, new net.minecraft.world.level.chunk.ChunkBiomeContainer(biomeRegistry, world,
                    java.util.Arrays.stream(biomeCells).mapToInt(biomeRegistry::getId).toArray()));
            net.minecraft.world.level.levelgen.Heightmap.primeHeightmaps(chunk, java.util.EnumSet.allOf(net.minecraft.world.level.levelgen.Heightmap.Types.class)); chunk.setUnsaved(true);
            initialLight = world.getChunkSource().getLightEngine().lightChunk(chunk, false);
            stage = -1; ready = true; return;
        }
        ready = true;
    }

    private java.util.concurrent.CompletableFuture<?> initialLight;
    private void beginChecks() throws Exception {
            require(world.getBrightness(net.minecraft.world.level.LightLayer.BLOCK, pos((8 << 8) + 4)) == 15, "Lava-light fixture was not established");
            baseline = hash(); profile = WorldGeologyProfileManager.activeProfile().toJson().toString();
            loaded = world.getChunkSource().getLoadedChunksCount(); rng = randomState();
            ProbeOperator unsafePlayer = new ProbeOperator(); unsafePlayer.setPos(CX * 16 + 8, 130, CZ * 16 + 8);
            require(execute(unsafePlayer, "orespawn clearchunk --center " + CX + " " + CZ) == 0, "Survival operator accepted");
            world.players().add(unsafePlayer);
            try { require(execute(sender, "orespawn clearchunk --center " + CX + " " + CZ) == 0, "Occupied Survival chunk accepted"); }
            finally { world.players().remove(unsafePlayer); }
            evidence.addProperty("survival_operator_and_occupant_rejected", true);
            require(execute(new Sender("non-op", 0), "orespawn survey") == 0, "Non-operator survey accepted");
            require(execute(new Sender("level-two", 2), "orespawn clearchunk") == 0, "Level-two clear accepted");
            loaded = world.getChunkSource().getLoadedChunksCount(); rng = randomState();
            retrogenBefore = zone.moddev.mc.orespawn.worldgen.OreRetrogenManager.diagnosticStatus(world, new net.minecraft.world.level.ChunkPos(CX, CZ)).toString();
            scheduledBefore = scheduled(); dropsBefore = drops();
            command("orespawn help"); command("orespawn status verbose"); command("orespawn chunk --center " + CX + " " + CZ);
            command("orespawn retrogen status --center " + CX + " " + CZ);
            for (java.util.Map.Entry<String, com.google.gson.JsonElement> entry : WorldGeologyProfileManager.activeProfile().toJson().getAsJsonObject("ores").entrySet()) {
                JsonObject rule = entry.getValue().getAsJsonObject();
                if ("minecraft:iron_ore".equals(rule.has("block") ? rule.get("block").getAsString() : entry.getKey())) {
                    command("orespawn explain " + entry.getKey() + " " + (CX * 16) + " 8 " + (CZ * 16));
                    JsonObject explanation = zone.moddev.mc.orespawn.worldgen.OreSpawnOreGeneration.diagnosticRule(world, pos(8 << 8), new net.minecraft.resources.ResourceLocation(entry.getKey()));
                    boolean managed = WorldGeologyProfileManager.activeProfile().manageVanillaOres();
                    if (rule.has("native_generation") && rule.get("native_generation").getAsBoolean()) {
                        if (!managed) require(!explanation.get("in_effective_placement_budget").getAsBoolean()
                                && "vanilla_management_off".equals(explanation.get("reason").getAsString()), "OFF explanation is incorrect");
                        else if (!Boolean.getBoolean("admin.probe.stack")) require(explanation.get("in_effective_placement_budget").getAsBoolean(), "ON explanation omitted native placement");
                        evidence.addProperty("native_explanation_manage_vanilla", managed);
                    }
                    break;
                }
            }
            if (Boolean.getBoolean("admin.probe.collision")) require(server.getCommands().getDispatcher().getRoot().getChild("clearchunks").getCommand() == PROBE_ALIAS, "Alias collision overwritten");
            require(rng.equals(randomState()), "Immediate diagnostics consumed world RNG");
            String cancelled = begin("orespawn survey 8 --center " + CX + " " + CZ);
            command("orespawn cancel " + cancelled);
            pending = begin("orespawn survey 0 --center " + CX + " " + CZ + " --y 0 15");
            String surveyRandom = randomState(); AdminJobs.tick();
            require(surveyRandom.equals(randomState()), "Survey step consumed world RNG");
    }

    @SubscribeEvent(priority=net.minecraftforge.eventbus.api.EventPriority.HIGHEST)
    public void beforeEnd(TickEvent.ServerTickEvent event) throws Exception {
        if (!ready || event.phase != TickEvent.Phase.END) return;
        scheduledAtEnd = scheduled(); dropsAtEnd = drops(); rngAtEnd = randomState();
        adminWindowStart = System.nanoTime();
    }

    @SubscribeEvent public void entityJoined(net.minecraftforge.event.entity.EntityJoinWorldEvent event) {
        if (!ready || !(event.getEntity() instanceof net.minecraft.world.entity.item.ItemEntity)) return;
        JsonObject item = new JsonObject();
        item.addProperty("position", event.getEntity().getX() + "," + event.getEntity().getY() + "," + event.getEntity().getZ());
        com.google.gson.JsonArray trace = new com.google.gson.JsonArray();
        for (StackTraceElement frame : Thread.currentThread().getStackTrace()) {
            if (frame.getClassName().startsWith("zone.moddev.mc.orespawn.commands.admin."))
                throw new AssertionError("Admin command spawned an item drop: " + frame);
            if (trace.size() < 18) trace.add(new com.google.gson.JsonPrimitive(frame.toString()));
        }
        item.add("trace", trace);
        if (ambientDrops.size() < 20) ambientDrops.add(item);
    }

    @SubscribeEvent(priority=net.minecraftforge.eventbus.api.EventPriority.LOWEST)
    public void tick(TickEvent.ServerTickEvent event) {
        if (!ready || event.phase != TickEvent.Phase.END) return;
        try {
            if (stage == -1) {
                if (!initialLight.isDone()) { require(++lightingWaitTicks < 400, "Initial lighting timed out"); return; }
                initialLight.join(); stage = 0; beginChecks(); return;
            }
            long elapsed = System.nanoTime() - adminWindowStart;
            if (pending != null && !AdminJobs.jobs(pending).has("status")) activeTickNanos.add(elapsed);
            if (++ticks > 10000) throw new AssertionError("Qualification timed out");
            require(scheduled() <= scheduledAtEnd, "Admin tick scheduled an update flood");
            require(drops() <= dropsAtEnd, "Admin tick spawned item drops");
            require(randomState().equals(rngAtEnd), "Admin tick consumed world RNG");
            JsonObject result = AdminJobs.jobs(pending);
            if (result.has("maximum_block_visits_per_tick")) maxObservedVisits = Math.max(maxObservedVisits, result.get("maximum_block_visits_per_tick").getAsInt());
            if (stage == 19 && result.has("edited_cells") && result.get("edited_cells").getAsInt() > 0 && !result.has("status")) {
                for (int x = CX - 2; x <= CX + 2; x++) for (int z = CZ - 2; z <= CZ + 2; z++) world.setChunkForced(x, z, false); stage = 20; return;
            }
            if (stage == 11 && result.has("edited_cells") && result.get("edited_cells").getAsInt() > 0 && !result.has("status")) {
                command("orespawn cancel " + pending);
                require(!hash().equals(baseline), "Cancelled edit never wrote blocks");
                stage = 15;
                return;
            }
            if (stage == 15 && result.has("status") && "written".equals(result.has("export") ? result.get("export").getAsString() : "")) {
                require("cancelled".equals(result.get("status").getAsString()), "Cancellation cleanup failed: " + result);
                int observedLight = world.getBrightness(net.minecraft.world.level.LightLayer.BLOCK, pos((8 << 8) + 4));
                int expectedLight = nativeLight(pos((8 << 8) + 4));
                evidence.addProperty("cancel_observed_block_light", observedLight);
                evidence.addProperty("cancel_native_expected_block_light", expectedLight);
                require(chunk.getBlockState(pos((8 << 8) + 4)).getBlock() == Blocks.AIR, "Cancellation fixture emitter was not removed");
                require(observedLight == expectedLight, "Cancellation left inconsistent block light");
                JsonObject checkpoint = new JsonObject(); checkpoint.addProperty("baseline", baseline); checkpoint.addProperty("backup", pending);
                DiagnosticFiles.write(java.nio.file.Paths.get("restart-checkpoint.json").toAbsolutePath(), checkpoint);
                evidence.addProperty("partial_cancel", true); complete("initial"); return;
            }
            if (!result.has("status") || !"written".equals(result.has("export") ? result.get("export").getAsString() : "")) return;
            String status = result.get("status").getAsString();
            if (stage == 0) {
                require("complete".equals(status), "Survey failed: " + result);
                JsonObject saved = DiagnosticFiles.read(AdminJobs.root(world).resolve("reports").resolve(pending).resolve("report.json"));
                require(saved.getAsJsonObject("counts").get("sampled_volume").getAsInt() == 4096, "Wrong volume");
                require(saved.getAsJsonObject("counts").getAsJsonObject("blocks").get(DiagnosticStates.key(Blocks.DIAMOND_ORE.defaultBlockState())).getAsInt() == 1, "Wrong ore count");
                long plains = 0, desert = 0;
                for (java.util.Map.Entry<String, com.google.gson.JsonElement> count : saved.getAsJsonObject("counts").getAsJsonObject("by_biome").entrySet()) {
                    if (count.getKey().startsWith("minecraft:plains\t")) plains += count.getValue().getAsLong();
                    if (count.getKey().startsWith("minecraft:desert\t")) desert += count.getValue().getAsLong();
                }
                require(plains == 512 && desert == 3584, "Survey lost the vertical biome boundary");
                evidence.addProperty("exact_3d_biome_counts", true);
                require(hash().equals(baseline) && profile.equals(WorldGeologyProfileManager.activeProfile().toJson().toString()), "Read-only mutation");
                require(loaded == world.getChunkSource().getLoadedChunksCount(), "Read-only chunk load");
                require(retrogenBefore.equals(zone.moddev.mc.orespawn.worldgen.OreRetrogenManager.diagnosticStatus(world, new net.minecraft.world.level.ChunkPos(CX, CZ)).toString()), "Read-only retrogen bookkeeping changed");
                evidence.addProperty("read_only_hash_profile_rng_loaded_count", true);
                stage = 13; pending = begin("orespawn survey 1 --center 999999 999999");
            } else if (stage == 13) {
                require("partial".equals(status) && result.get("sampled_chunks").getAsInt() == 0, "Unloaded area did not report partial coverage");
                require(world.getChunkSource().getLoadedChunksCount() == loaded, "Survey loaded an absent chunk");
                stage = 14; pending = begin("orespawn survey 0 --center " + CX + " " + CZ + " --block minecraft:light_blue_wool");
            } else if (stage == 14) {
                JsonObject saved = DiagnosticFiles.read(AdminJobs.root(world).resolve("reports").resolve(pending).resolve("report.json"));
                require(saved.getAsJsonObject("counts").get("sampled_volume").getAsInt() == 1, "Metadata filter counted the wrong cells");
                evidence.addProperty("unloaded_coverage_metadata_filter_and_read_cancel", true);
                stage = 1; pending = preview();
            } else if (stage == 1) {
                token = result.get("confirmation_token").getAsString();
                put((8 << 8) + 10, Blocks.GOLD_BLOCK.defaultBlockState());
                stage = 2; pending = begin("orespawn clearchunk confirm " + token);
            } else if (stage == 2) {
                require("failed".equals(status) && result.get("edited_cells").getAsInt() == 0, "Stale preview wrote blocks");
                put((8 << 8) + 10, Blocks.STONE.defaultBlockState()); stage = 3; pending = preview();
            } else if (stage == 3) {
                token = result.get("confirmation_token").getAsString();
                require(execute(new Sender("other-operator", 4), "orespawn clearchunk confirm " + token) == 0, "Foreign token accepted");
                stage = 4; pending = begin("orespawn clearchunk confirm " + token);
                Path occupied = AdminJobs.root(world).resolve("backups").resolve(pending).resolve("journal.json");
                JsonObject sentinel = new JsonObject(); sentinel.addProperty("negative_fixture", "occupied backup target"); DiagnosticFiles.write(occupied, sentinel);
            } else if (stage == 4) {
                require("failed".equals(status) && hash().equals(baseline), "Backup failure did not fail closed");
                evidence.addProperty("stale_foreign_token_and_backup_failure", true);
                stage = 5; pending = preview();
            } else if (stage == 5) {
                settleProtectedLeaf();
                baseline = hash();
                token = result.get("confirmation_token").getAsString(); stage = 6;
                pending = begin("orespawn clearchunk confirm " + token); clearId = pending;
            } else if (stage == 6) {
                require("complete".equals(status) && !hash().equals(baseline), "Clear did not complete: " + result);
                journal = EditJournal.read(DiagnosticFiles.readBackup(AdminJobs.root(world).resolve("backups").resolve(clearId).resolve("journal.json")));
                DiagnosticCatalog catalog = new DiagnosticCatalog(WorldGeologyProfileManager.activeProfile().toJson());
                for (EditJournal.Cell cell : journal.cells) require(catalog.removable(DiagnosticStates.resolve(cell.before), false), "Protected state in journal");
                require(chunk.getBlockState(pos(8 << 8)).getBlock() == Blocks.DIAMOND_ORE, "Ore removed");
                require(chunk.getBlockState(pos((8 << 8) + 1)).getBlock() == Blocks.GOLD_BLOCK, "Unknown block removed");
                require(chunk.getBlockState(pos((8 << 8) + 2)).getBlock() == Blocks.LIGHT_BLUE_WOOL, "Tagged ore state removed");
                if (depositState != null) {
                    require(chunk.getBlockState(pos((8 << 8) + 3)).equals(depositState), "Configured fluid deposit removed");
                    evidence.addProperty("real_fluid_deposit_preserved", true);
                }
                inventory();
                require(chunk.getSections()[15].isEmpty() && !chunk.getSections()[15].isRandomlyTicking(), "Empty-section/random-tick accounting differs");
                corruptId = UUID.randomUUID().toString();
                JsonObject corrupt = new JsonObject(); corrupt.addProperty("format", 1); corrupt.addProperty("sha256", "bad"); corrupt.add("payload", journal.json());
                DiagnosticFiles.write(AdminJobs.root(world).resolve("backups").resolve(corruptId).resolve("journal.json"), corrupt);
                stage = 7; pending = begin("orespawn undo " + corruptId);
            } else if (stage == 7) {
                require("failed".equals(status), "Corrupt backup accepted");
                put(journal.cells.get(0).index, Blocks.GOLD_BLOCK.defaultBlockState()); initialConflict = hash();
                stage = 8; pending = begin("orespawn undo " + clearId);
            } else if (stage == 8) {
                require("failed".equals(status) && hash().equals(initialConflict), "Undo conflict overwrote an edit");
                put(journal.cells.get(0).index, Blocks.AIR.defaultBlockState());
                put((8 << 8) + 7, chunk.getBlockState(pos((8 << 8) + 7))
                        .setValue(net.minecraft.world.level.block.LeavesBlock.DISTANCE, 7));
                stage = 9; pending = begin("orespawn undo " + clearId);
            } else if (stage == 9) {
                require("preview".equals(status), "Undo preview failed: " + result);
                settleProtectedLeaf();
                evidence.addProperty("native_leaf_distance_clear_and_undo", true);
                stage = 10; pending = begin("orespawn undo " + clearId + " confirm " + result.get("confirmation_token").getAsString());
            } else if (stage == 10) {
                require("complete".equals(status) && hash().equals(baseline), "Undo did not restore exact states: " + result);
                require(!chunk.getSections()[15].isEmpty() && chunk.getSections()[15].isRandomlyTicking(), "Undo lost section/random-tick accounting");
                require(world.getBrightness(net.minecraft.world.level.LightLayer.BLOCK, pos((8 << 8) + 4)) == 15, "Undo did not restore emitted light");
                inventory(); evidence.addProperty("clear_undo_corruption_conflicts_inventory", true);
                statusBeforeRepeat = chunk.getStatus();
                stage = 16; pending = begin("orespawn undo " + clearId);
            } else if (stage == 16) {
                require("preview".equals(status), "Repeated undo preview failed");
                stage = 17; pending = begin("orespawn undo " + clearId + " confirm " + result.get("confirmation_token").getAsString());
            } else if (stage == 17) {
                require("complete".equals(status) && result.get("edited_cells").getAsInt() == 0, "Repeated undo changed cells");
                require(hash().equals(baseline) && chunk.getStatus() == statusBeforeRepeat, "Repeated undo changed states or lighting flags");
                evidence.addProperty("idempotent_undo", true);
                stage = 24; pending = begin("orespawn clearchunk --center " + CX + " " + CZ + " --y 0 0");
            } else if (stage == 24) {
                require("preview".equals(status) && result.get("removal_cells").getAsInt() == 0, "Expected an empty clearing selection");
                statusBeforeRepeat = chunk.getStatus();
                stage = 25; pending = begin("orespawn clearchunk confirm " + result.get("confirmation_token").getAsString());
            } else if (stage == 25) {
                require("complete".equals(status) && result.get("edited_cells").getAsInt() == 0 && chunk.getStatus() == statusBeforeRepeat,
                        "Empty clear changed blocks or lighting flags");
                evidence.addProperty("empty_selection_and_random_tick_accounting", true);
                stage = 18; pending = preview();
            } else if (stage == 18) {
                stage = 19; pending = begin("orespawn clearchunk confirm " + result.get("confirmation_token").getAsString());
            } else if (stage == 20) {
                require("failed".equals(status) && loadedChunk() == null, "Unload did not stop the edit");
                clearId = pending; chunk = (LevelChunk) world.getChunk(CX, CZ);
                // The command must not load neighbours. The fixture explicitly keeps its lighting area available.
                for (int x = CX - 2; x <= CX + 2; x++) for (int z = CZ - 2; z <= CZ + 2; z++)
                    { world.setChunkForced(x, z, true); world.getChunk(x, z); }
                require(zone.moddev.mc.orespawn.commands.admin.AdminLighting.isPending(world, chunk)
                        || world.getBrightness(net.minecraft.world.level.LightLayer.BLOCK, pos((8 << 8) + 4)) == nativeLight(pos((8 << 8) + 4)),
                        "Interrupted chunk lost its lighting recovery marker");
                stage = 26; return;
            } else if (stage == 26) {
                if (zone.moddev.mc.orespawn.commands.admin.AdminLighting.isPending(world, chunk)) {
                    require(++lightingWaitTicks < 400, "Interrupted lighting cleanup did not finish with its area loaded");
                    return;
                }
                require(world.getBrightness(net.minecraft.world.level.LightLayer.BLOCK, pos((8 << 8) + 4)) == nativeLight(pos((8 << 8) + 4)),
                        "Reloaded chunk lighting was not repaired");
                stage = 21; pending = begin("orespawn undo " + clearId);
            } else if (stage == 21) {
                require("preview".equals(status), "Unload recovery preview failed: " + result);
                stage = 22; pending = begin("orespawn undo " + clearId + " confirm " + result.get("confirmation_token").getAsString());
            } else if (stage == 22) {
                require("complete".equals(status) && hash().equals(baseline), "Unload recovery did not restore blocks");
                evidence.addProperty("chunk_unload_interrupt_and_recovery", true);
                JsonObject wrongWorld = journal.json(); wrongWorld.addProperty("world", "another-world");
                corruptId = UUID.randomUUID().toString();
                DiagnosticFiles.backup(AdminJobs.root(world).resolve("backups").resolve(corruptId).resolve("journal.json"), wrongWorld);
                stage = 23; pending = begin("orespawn undo " + corruptId);
            } else if (stage == 23) {
                require("failed".equals(status) && hash().equals(baseline), "Wrong-world journal was accepted");
                evidence.addProperty("world_bound_journal", true);
                stage = 12; pending = preview();
            } else if (stage == 12) {
                stage = 11; pending = begin("orespawn clearchunk confirm " + result.get("confirmation_token").getAsString());
            } else if (stage == 30) {
                require("preview".equals(status), "Restart recovery preview failed: " + result);
                stage = 31; pending = begin("orespawn undo " + clearId + " confirm " + result.get("confirmation_token").getAsString());
            } else if (stage == 31) {
                require("complete".equals(status) && hash().equals(baseline), "Restart recovery differs from original");
                require(world.getBrightness(net.minecraft.world.level.LightLayer.BLOCK, pos((8 << 8) + 4)) == 15, "Restart recovery did not restore emitted light");
                inventory(); evidence.addProperty("exact_restart_recovery", true); complete("reload");
            }
        } catch (Throwable failure) {
            failure.printStackTrace(); ready = false;
            try { evidence.addProperty("failed", failure.toString()); evidence.addProperty("stage", stage); DiagnosticFiles.write(java.nio.file.Paths.get("admin-probe-failed.json").toAbsolutePath(), evidence); } catch (Exception ignored) { }
            server.halt(false);
        }
    }

    private String preview() { return begin("orespawn clearchunk --center " + CX + " " + CZ); }
    private void command(String command) { require(execute(sender, command) > 0, "Command rejected: " + command); }
    private String begin(String command) {
        Set<String> before = new HashSet<>(); AdminJobs.jobs(null).entrySet().forEach(e -> before.add(e.getKey()));
        command(command);
        for (java.util.Map.Entry<String, com.google.gson.JsonElement> entry : AdminJobs.jobs(null).entrySet())
            if (!before.contains(entry.getKey())) return entry.getKey();
        throw new AssertionError("No new job for " + command);
    }
    private BlockPos pos(int index) { return new BlockPos(CX * 16 + (index & 15), index >>> 8, CZ * 16 + ((index >>> 4) & 15)); }
    private void settleProtectedLeaf() {
        BlockPos leaf = pos((8 << 8) + 7);
        require(chunk.getBlockState(leaf).getValue(net.minecraft.world.level.block.LeavesBlock.DISTANCE) == 7,
                "The leaf-distance fixture already settled");
        Blocks.OAK_LEAVES.tick(chunk.getBlockState(leaf), world, leaf, new java.util.Random(0));
        require(chunk.getBlockState(leaf).getValue(net.minecraft.world.level.block.LeavesBlock.DISTANCE) == 1,
                "Native leaf update did not find its supporting log");
    }
    private void put(int index, BlockState state) {
        LevelChunkSection[] sections = chunk.getSections(); int section = index >>> 12;
        if (sections[section] == null) sections[section] = new LevelChunkSection(section);
        sections[section].setBlockState(index & 15, (index >>> 8) & 15, (index >>> 4) & 15, state); chunk.setUnsaved(true);
    }
    private String hash() throws Exception {
        MessageDigest hash = MessageDigest.getInstance("SHA-256");
        for (int i = 0; i < 65536; i++) { hash.update(DiagnosticStates.key(chunk.getBlockState(pos(i))).getBytes("UTF-8")); hash.update((byte) 0); }
        StringBuilder result = new StringBuilder(); for (byte item : hash.digest()) result.append(String.format("%02x", item & 255)); return result.toString();
    }
    private String randomState() throws Exception {
        return String.valueOf(((CountingRandom) world.random).calls);
    }
    private static final class CountingRandom extends java.util.Random {
        long calls;
        CountingRandom() { super(672193L); }
        @Override protected int next(int bits) { calls++; return super.next(bits); }
    }
    private void inventory() {
        ChestBlockEntity chest = (ChestBlockEntity) world.getBlockEntity(pos((8 << 8) + 5));
        require(chest != null && chest.getItem(0).getCount() == 37, "Inventory changed");
    }
    private int nativeLight(BlockPos position) {
        // The fixture has one emitter in otherwise opaque terrain; no sky light is involved.
        return chunk.getBlockState(position).getBlock() == Blocks.LAVA ? 15 : 0;
    }
    private int scheduled() {
        java.util.List<?> entries = world.getBlockTicks().fetchTicksInChunk(chunk.getPos(), false, false);
        return entries == null ? 0 : entries.size();
    }
    private int drops() {
        int count = 0;
        return (int) java.util.stream.StreamSupport.stream(world.getEntities().getAll().spliterator(), false).filter(entity -> entity instanceof net.minecraft.world.entity.item.ItemEntity).count();
    }
    private void complete(String phase) throws Exception {
        ready = false; evidence.addProperty("passed", true); evidence.addProperty("phase", phase);
        evidence.addProperty("max_visits", maxObservedVisits); require(maxObservedVisits <= 16384, "Visit budget exceeded");
        evidence.addProperty("profile", DiagnosticFiles.fingerprint(WorldGeologyProfileManager.activeProfile().toJson()));
        evidence.add("ambient_item_spawns", ambientDrops);
        evidence.addProperty("per_admin_tick_rng_scheduled_updates_and_drops", true);
        java.util.Collections.sort(activeTickNanos);
        require(!activeTickNanos.isEmpty(), "No active-job timing captured");
        evidence.addProperty("active_job_ticks", activeTickNanos.size());
        evidence.addProperty("active_job_tick_p95_ms", activeTickNanos.get((int) Math.ceil(activeTickNanos.size() * .95) - 1) / 1000000.0);
        evidence.addProperty("active_job_tick_max_ms", activeTickNanos.get(activeTickNanos.size() - 1) / 1000000.0);
        DiagnosticFiles.write(java.nio.file.Paths.get("admin-probe-" + System.getProperty("admin.probe.phase", phase) + ".json").toAbsolutePath(), evidence);
        System.out.println("ADMIN_TOOLS_PASS " + phase + " " + evidence); server.halt(false);
    }
    private static void require(boolean condition, String message) { if (!condition) throw new AssertionError(message); }
    private final class Sender implements AdminSource {
        final String name; final int permission;
        Sender(String name, int permission) { this.name = name; this.permission = permission; }
        public String getName() { return name; }
        public Component getDisplayName() { return new TextComponent(name); }
        public void sendMessage(Component text) { System.out.println("ADMIN_FEEDBACK " + text.getString()); }
        public boolean canUseCommand(int required, String command) { return permission >= required; }
        public BlockPos getPosition() { return pos(10 << 8); }
        public Vec3 getPositionVector() { return new Vec3(CX * 16, 10, CZ * 16); }
        public ServerLevel getEntityWorld() { return world; }
        public Entity getCommandSenderEntity() { return null; }
        public boolean sendCommandFeedback() { return true; }
                public MinecraftServer getServer() { return server; }
    }

    private final class ProbeOperator extends net.minecraft.server.level.ServerPlayer {
        ProbeOperator() {
            super(AdminProbe.this.server, AdminProbe.this.world,
                    new com.mojang.authlib.GameProfile(UUID.randomUUID(), "AdminModeProbe"));
        }
        @Override public void sendMessage(Component text, UUID id) { System.out.println("ADMIN_PLAYER_FEEDBACK " + text.getString()); }
    }
}
