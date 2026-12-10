package zone.moddev.mc.orespawn.commands.admin;

import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.levelgen.Heightmap;

/** Loaded-only access for jobs; none of these lookups may request new terrain. */
final class AdminWorldAccess {
    private AdminWorldAccess() { }
    static net.minecraft.world.level.chunk.LevelChunkSection section(net.minecraft.world.level.chunk.LevelChunkSection[] sections, int index) {
        // Since 1.17 the constructor takes a section coordinate, not its block Y.
        if (sections[index] == null) sections[index] = new net.minecraft.world.level.chunk.LevelChunkSection(index);
        return sections[index];
    }
    static LevelChunk loaded(ServerLevel world, int x, int z) {
        return world.getChunkSource().getChunkNow(x, z);
    }
    static ServerLevel overworld(MinecraftServer server) {
        return server.overworld();
    }
    static int height(LevelChunk chunk, int x, int z) {
        return chunk.getHeight(Heightmap.Types.WORLD_SURFACE, x, z) + 1;
    }
    static void repairHeightmaps(LevelChunk chunk) {
        Heightmap.primeHeightmaps(chunk, java.util.EnumSet.allOf(Heightmap.Types.class));
        net.minecraft.world.level.lighting.LevelLightEngine light = chunk.getLevel().getChunkSource().getLightEngine();
        net.minecraft.world.level.chunk.LevelChunkSection[] sections = chunk.getSections();
        for (int y = 0; y < sections.length; y++)
            light.updateSectionStatus(net.minecraft.core.SectionPos.of(chunk.getPos(), y),
                    net.minecraft.world.level.chunk.LevelChunkSection.isEmpty(sections[y]));
        chunk.setUnsaved(true);
    }

    static boolean checkLight(ServerLevel world, net.minecraft.core.BlockPos pos) {
        if (loaded(world, pos.getX() >> 4, pos.getZ() >> 4) == null) return false;
        world.getChunkSource().getLightEngine().checkBlock(pos);
        return true;
    }

    static net.minecraft.resources.ResourceLocation biomeId(ServerLevel world, net.minecraft.world.level.biome.Biome biome) {
        return world.registryAccess().registryOrThrow(net.minecraft.core.Registry.BIOME_REGISTRY).getKey(biome);
    }

    static String dimensionAlias(ServerLevel world) {
        if (world.dimension().equals(net.minecraft.world.level.Level.OVERWORLD)) return "0";
        if (world.dimension().equals(net.minecraft.world.level.Level.NETHER)) return "-1";
        if (world.dimension().equals(net.minecraft.world.level.Level.END)) return "1";
        return world.dimension().location().toString();
    }
}
