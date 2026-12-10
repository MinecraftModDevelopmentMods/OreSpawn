package local.parityprobe;

import com.google.gson.JsonObject;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.IdentityHashMap;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Registry;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fmlserverevents.FMLServerStartedEvent;
import zone.moddev.mc.orespawn.worldgen.WorldGeologyProfileManager;

/** Compares saved chunks before the first server tick, including across the jar upgrade. */
final class UpgradeProbe {
    UpgradeProbe() { MinecraftForge.EVENT_BUS.register(this); }
    @SubscribeEvent public void started(FMLServerStartedEvent event) {
        try {
            ServerLevel world = event.getServer().overworld();
            ParityProbe.require(world.getServer().getWorldPath(net.minecraft.world.level.storage.LevelResource.ROOT)
                    .normalize().getFileName().toString().equals("upgrade-parity-world"), "Not a disposable upgrade world");
            String phase = System.getProperty("parity.phase", "Fresh");
            JsonObject profile = WorldGeologyProfileManager.activeProfile().toJson();
            ParityProbe.require(!profile.getAsJsonObject("retrogen").get("enabled").getAsBoolean(), "Upgrade check requires retrogen OFF");
            if (phase.equals("Fresh")) {
                // Finish neighbouring decoration before measuring the saved inner square.
                for (int z = 249; z <= 263; z++) for (int x = -263; x <= -249; x++) world.getChunk(x, z);
            }
            MessageDigest blocks = MessageDigest.getInstance("SHA-256"), biomes = MessageDigest.getInstance("SHA-256");
            Map<BlockState, byte[]> states = new IdentityHashMap<>();
            BlockPos.MutableBlockPos at = new BlockPos.MutableBlockPos();
            for (int z = 252; z <= 260; z++) for (int x = -260; x <= -252; x++) {
                LevelChunk chunk = world.getChunk(x, z);
                for (int y = 0; y < 256; y++) for (int lz = 0; lz < 16; lz++) for (int lx = 0; lx < 16; lx++) {
                    BlockState state = chunk.getBlockState(at.set(x * 16 + lx, y, z * 16 + lz));
                    blocks.update(states.computeIfAbsent(state, value -> net.minecraft.commands.arguments.blocks.BlockStateParser.serialize(value).getBytes(StandardCharsets.UTF_8)));
                    blocks.update((byte) 0);
                }
                for (int y = 0; y < 64; y++) for (int zq = 0; zq < 4; zq++) for (int xq = 0; xq < 4; xq++) {
                    biomes.update(world.registryAccess().registryOrThrow(Registry.BIOME_REGISTRY)
                            .getKey(chunk.getBiomes().getNoiseBiome(x * 4 + xq, y, z * 4 + zq)).toString().getBytes(StandardCharsets.UTF_8));
                    biomes.update((byte) 0);
                }
            }
            JsonObject result = new JsonObject();
            result.addProperty("blocks_sha256", hex(blocks.digest())); result.addProperty("biomes_sha256", hex(biomes.digest()));
            result.addProperty("measured_chunks", 81); result.addProperty("phase", phase);
            String reference = System.getProperty("parity.upgradeReference", phase.equals("Fresh") ? "" : "upgrade-Fresh.json");
            if (!reference.isEmpty()) {
                JsonObject first = new com.google.gson.JsonParser().parse(Files.readString(Path.of(reference))).getAsJsonObject();
                for (String key : new String[]{"blocks_sha256", "biomes_sha256"})
                    ParityProbe.require(first.get(key).equals(result.get(key)), "Existing chunks changed after upgrade: " + key);
            }
            result.addProperty("passed", true); ParityProbe.write(Path.of("upgrade-" + phase + ".json"), result);
            System.out.println("UPGRADE_PARITY_PASS " + result);
        } catch (Throwable failure) { failure.printStackTrace(); }
        event.getServer().halt(false);
    }
    private static String hex(byte[] bytes) {
        StringBuilder text = new StringBuilder(); for (byte value : bytes) text.append(String.format(java.util.Locale.ROOT, "%02x", value & 255)); return text.toString();
    }
}
