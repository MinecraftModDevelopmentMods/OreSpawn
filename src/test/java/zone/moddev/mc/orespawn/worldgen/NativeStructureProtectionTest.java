package zone.moddev.mc.orespawn.worldgen;

import static org.junit.jupiter.api.Assertions.*;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.chunk.ProtoChunk;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.UpgradeData;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.server.level.WorldGenRegion;
import net.minecraft.world.level.levelgen.feature.Feature;
import net.minecraft.world.level.levelgen.structure.StructureStart;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureManager;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import zone.moddev.mc.orespawn.test.Forge36TestBootstrap;
import zone.moddev.mc.orespawn.test.TestObjects;

class NativeStructureProtectionTest {
    @BeforeAll static void bootstrap() { Forge36TestBootstrap.registerVanilla(); }

    @Test void localStartsAndNeighbourReferencesProtectTheirExactBounds() throws Exception {
        WorldGenRegion region = region();
        ChunkAccess center = region.getChunk(-1, -1), neighbour = region.getChunk(0, -1);
        BoundingBox local = new BoundingBox(-16, 20, -16, -1, 40, -1);
        BoundingBox crossing = new BoundingBox(-8, 30, -8, 10, 50, 10);
        center.setStartForFeature(net.minecraft.world.level.levelgen.feature.StructureFeature.WOODLAND_MANSION, start(local));
        neighbour.setStartForFeature(net.minecraft.world.level.levelgen.feature.StructureFeature.MINESHAFT, start(crossing));
        center.addReferenceForFeature(net.minecraft.world.level.levelgen.feature.StructureFeature.MINESHAFT, ChunkPos.asLong(0, -1));
        List<?> boxes = boxes(region, center);
        assertEquals(2, boxes.size()); assertTrue(boxes.contains(local)); assertTrue(boxes.contains(crossing));
        Method protectedAt = NaturalFormations.class.getDeclaredMethod("protectedAt", List.class, int.class, int.class, int.class);
        protectedAt.setAccessible(true);
        assertEquals(true, protectedAt.invoke(null, boxes, -16, 20, -16));
        assertEquals(true, protectedAt.invoke(null, boxes, 10, 50, 10));
        assertEquals(false, protectedAt.invoke(null, boxes, 11, 50, 10));
    }

    @Test void anUnavailableStartFailsClosedWithoutRequestingAnotherChunk() throws Exception {
        WorldGenRegion region = region(); ChunkAccess center = region.getChunk(-1, -1);
        center.addReferenceForFeature(net.minecraft.world.level.levelgen.feature.StructureFeature.WOODLAND_MANSION, ChunkPos.asLong(200, -200));
        assertNull(boxes(region, center));
        assertFalse(region.hasChunk(200, -200));
    }

    @Test void aMissingReferencedStartIsNotTreatedAsUnprotectedTerrain() throws Exception {
        WorldGenRegion region = region(); ChunkAccess center = region.getChunk(-1, -1);
        center.addReferenceForFeature(net.minecraft.world.level.levelgen.feature.StructureFeature.WOODLAND_MANSION, ChunkPos.asLong(0, -1));
        assertNull(boxes(region, center));
    }

    @SuppressWarnings("unchecked")
    private static List<?> boxes(WorldGenRegion region, ChunkAccess chunk) throws Exception {
        Method method = NaturalFormations.class.getDeclaredMethod("structures", net.minecraft.world.level.WorldGenLevel.class, ChunkAccess.class);
        method.setAccessible(true); return (List<?>) method.invoke(null, region, chunk);
    }
    private static StructureStart start(BoundingBox box) {
        return new StructureStart(net.minecraft.world.level.levelgen.feature.StructureFeature.WOODLAND_MANSION, new ChunkPos(-1, -1), 0, 47) {
            @Override public void generatePieces(net.minecraft.core.RegistryAccess registries, ChunkGenerator generator, StructureManager templates, ChunkPos pos, Biome biome, net.minecraft.world.level.levelgen.feature.configurations.FeatureConfiguration config, net.minecraft.world.level.LevelHeightAccessor height) { }
            @Override protected BoundingBox createBoundingBox() { return box; }
            @Override public boolean isValid() { return true; }
        };
    }
    private static WorldGenRegion region() throws Exception {
        WorldGenRegion region = TestObjects.allocate(WorldGenRegion.class);
        List<ChunkAccess> chunks = new ArrayList<>();
        for (int z = -2; z <= 0; z++) for (int x = -2; x <= 0; x++)
            chunks.add(new ProtoChunk(new ChunkPos(x, z), UpgradeData.EMPTY, zone.moddev.mc.orespawn.test.TestObjects.height(0, 256)));
        set(region, "cache", chunks); set(region, "size", 3);
        set(region, "center", new ChunkPos(-1, -1));
        set(region, "firstPos", chunks.get(0).getPos()); set(region, "lastPos", chunks.get(8).getPos());
        return region;
    }
    private static void set(Object target, String name, Object value) throws Exception {
        Field field = WorldGenRegion.class.getDeclaredField(name); field.setAccessible(true); field.set(target, value);
    }
}
