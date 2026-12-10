package zone.moddev.mc.orespawn.worldgen;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static zone.moddev.mc.orespawn.test.TestObjects.allocate;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.chunk.ChunkStatus;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraftforge.event.world.ChunkDataEvent;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import zone.moddev.mc.orespawn.test.Forge36TestBootstrap;

class RetrogenSaveRegressionTest {
    @BeforeAll static void bootstrap() { Forge36TestBootstrap.registerVanilla(); }
    @AfterEach void reset() { OreRetrogenManager.clear(); }

    @Test void completedMarkersSurviveRestartsAndRepeatedSaves() throws Exception { roundTrip(true); }
    @Test void disabledRetrogenDoesNotEraseCompletedMarkers() throws Exception { roundTrip(false); }

    private static void roundTrip(boolean enabled) throws Exception {
        CompoundTag disk = new CompoundTag();
        CompoundTag marker = new CompoundTag();
        marker.putInt("generation_revision", 777);
        disk.put("OreSpawn", marker);
        for (int restart = 0; restart < 5; restart++) {
            OreRetrogenManager.clear();
            Class<?> settings = Class.forName(OreRetrogenManager.class.getName() + "$Settings");
            Constructor<?> constructor = settings.getDeclaredConstructor(boolean.class, boolean.class,
                    boolean.class, int.class, int.class);
            constructor.setAccessible(true);
            set(OreRetrogenManager.class, null, "settings", constructor.newInstance(enabled, false, false, 1, 777));
            ServerLevel level = allocate(ServerLevel.class);
            set(Level.class, level, "dimension", Level.OVERWORLD);
            LevelChunk chunk = allocate(LevelChunk.class);
            set(LevelChunk.class, chunk, "level", level);
            set(LevelChunk.class, chunk, "chunkPos", new ChunkPos(-20, 21));
            OreRetrogenManager.onChunkLoad(new ChunkDataEvent.Load(chunk, disk, ChunkStatus.ChunkType.LEVELCHUNK));
            assertEquals(0, OreRetrogenManager.queuedCount());
            for (int save = 0; save < 3; save++) {
                disk = new CompoundTag();
                OreRetrogenManager.onChunkSave(new ChunkDataEvent.Save(chunk, level, disk));
                assertEquals(777, disk.getCompound("OreSpawn").getInt("generation_revision"),
                        "Saving a loaded chunk must preserve the revision it actually completed");
            }
        }
    }

    private static void set(Class<?> owner, Object instance, String name, Object value) throws Exception {
        for (Class<?> type = owner; type != null; type = type.getSuperclass()) {
            try {
                Field field = type.getDeclaredField(name);
                field.setAccessible(true);
                field.set(instance, value);
                return;
            } catch (NoSuchFieldException missing) { }
        }
        throw new NoSuchFieldException(name);
    }
}
