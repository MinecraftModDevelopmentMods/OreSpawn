package zone.moddev.mc.orespawn.commands.admin;

import net.minecraft.server.MinecraftServer;
import net.minecraft.world.server.ServerWorld;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.chunk.IChunk;
import net.minecraft.world.gen.Heightmap;

/** Loaded-only access for jobs; none of these lookups may request new terrain. */
final class AdminWorldAccess {
    private AdminWorldAccess() { }
    static Chunk loaded(ServerWorld world, int x, int z) {
        return world.getChunkSource().getChunkNow(x, z);
    }
    static ServerWorld overworld(MinecraftServer server) {
        return server.overworld();
    }
    static int height(Chunk chunk, int x, int z) {
        return chunk.getHeight(Heightmap.Type.WORLD_SURFACE, x, z) + 1;
    }
    static void repairHeightmaps(Chunk chunk) {
        Heightmap.primeHeightmaps(chunk, java.util.EnumSet.allOf(Heightmap.Type.class));
        net.minecraft.world.lighting.WorldLightManager light = chunk.getLevel().getChunkSource().getLightEngine();
        net.minecraft.world.chunk.ChunkSection[] sections = chunk.getSections();
        for (int y = 0; y < sections.length; y++)
            light.updateSectionStatus(net.minecraft.util.math.SectionPos.of(chunk.getPos(), y),
                    net.minecraft.world.chunk.ChunkSection.isEmpty(sections[y]));
        chunk.setUnsaved(true);
    }

    static boolean checkLight(ServerWorld world, net.minecraft.util.math.BlockPos pos) {
        if (loaded(world, pos.getX() >> 4, pos.getZ() >> 4) == null) return false;
        world.getChunkSource().getLightEngine().checkBlock(pos);
        return true;
    }

    static net.minecraft.util.ResourceLocation biomeId(ServerWorld world, net.minecraft.world.biome.Biome biome) {
        return world.registryAccess().registryOrThrow(net.minecraft.util.registry.Registry.BIOME_REGISTRY).getKey(biome);
    }

    static String dimensionAlias(ServerWorld world) {
        if (world.dimension().equals(net.minecraft.world.World.OVERWORLD)) return "0";
        if (world.dimension().equals(net.minecraft.world.World.NETHER)) return "-1";
        if (world.dimension().equals(net.minecraft.world.World.END)) return "1";
        return world.dimension().location().toString();
    }
}
