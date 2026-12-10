package zone.moddev.mc.orespawn.worldgen;

import static org.junit.jupiter.api.Assertions.*;
import static zone.moddev.mc.orespawn.test.TestObjects.allocate;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraftforge.event.world.ChunkDataEvent;
import net.minecraftforge.event.TickEvent;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import zone.moddev.mc.orespawn.test.Forge36TestBootstrap;

class OreRetrogenManagerTest {
    private ServerLevel level;
    private LevelChunk chunk;

    @BeforeAll
    static void bootstrap() { Forge36TestBootstrap.registerVanilla(); }

    @BeforeEach
    void start() throws Exception {
        OreRetrogenManager.clear();
        level = world(0);
        chunk = chunk(level, -20, 21);
        settings(true, false, false, 777);
    }

    @AfterEach
    void stop() { OreRetrogenManager.clear(); }

    @Test
    void nativeLoadMarkersSurviveRepeatedSavesAndRestartsEvenWhenDisabled() throws Exception {
        CompoundTag disk = marker(777);
        for (int restart = 0; restart < 5; restart++) {
            OreRetrogenManager.clear();
            settings(restart % 2 == 0, false, false, 777);
            level = world(0); chunk = chunk(level, -20, 21);
            load(chunk, disk);
            assertEquals(0, OreRetrogenManager.queuedCount());
            for (int save = 0; save < 3; save++) {
                disk = save(chunk);
                assertEquals(777, revision(disk));
            }
        }
    }

    @Test
    void completionSurvivesRepeatedSavesAndProcessRestarts() throws Exception {
        CompoundTag disk = marker(777);
        for (int restart = 0; restart < 5; restart++) {
            OreRetrogenManager.clear();
            settings(true, false, false, 777);
            load(chunk, disk);
            assertEquals(0, OreRetrogenManager.queuedCount());
            for (int save = 0; save < 3; save++) {
                disk = save(chunk);
                assertEquals(777, revision(disk), "A normal save must retain completed work");
            }
        }
    }

    @Test
    void disabledRetrogenStillPreservesTheSavedMarker() throws Exception {
        settings(false, false, false, 888);
        load(chunk, marker(777));
        assertEquals(777, revision(save(chunk)));
        assertEquals(0, OreRetrogenManager.queuedCount());
    }

    @Test
    void disableSaveRestartAndReenableDoesNotRepeatCompletedWork() throws Exception {
        settings(false, false, false, 777);
        load(chunk, marker(777));
        CompoundTag disk = save(chunk);
        OreRetrogenManager.clear();
        settings(true, false, false, 777);
        load(chunk, disk);
        assertEquals(0, OreRetrogenManager.queuedCount());
    }

    @Test
    void changingSettingsDoesNotStampAnUnprocessedRevision() throws Exception {
        load(chunk, marker(777));
        settings(true, false, false, 888);
        assertEquals(777, revision(save(chunk)));
    }

    @Test
    void anExplicitNewRevisionQueuesWithoutPretendingItHasFinished() throws Exception {
        settings(true, false, false, 888);
        load(chunk, marker(777));
        assertEquals(1, OreRetrogenManager.queuedCount());
        assertEquals(777, revision(save(chunk)));
    }

    @Test
    void forceStillQueuesMarkedChunksButDoesNotEraseTheirMarker() throws Exception {
        settings(true, true, false, 777);
        load(chunk, marker(777));
        load(chunk, marker(777));
        assertEquals(1, OreRetrogenManager.queuedCount());
        assertEquals(777, revision(save(chunk)));
    }

    @Test
    void anAbsentMarkerIsNotCompletionAtRevisionZero() throws Exception {
        settings(true, false, false, 0);
        load(chunk, new CompoundTag());
        assertEquals(1, OreRetrogenManager.queuedCount());
        assertFalse(save(chunk).contains("OreSpawn"));
    }

    @Test
    void aStringMarkerIsNotCompletionAtRevisionZero() throws Exception {
        settings(true, false, false, 0);
        CompoundTag disk = new CompoundTag();
        CompoundTag root = new CompoundTag();
        root.putString("generation_revision", "0");
        disk.put("OreSpawn", root);
        load(chunk, disk);
        assertEquals(1, OreRetrogenManager.queuedCount());
    }

    @Test
    void negativeMarkersAreNotTreatedAsCompletedWork() {
        load(chunk, marker(-1));
        assertEquals(1, OreRetrogenManager.queuedCount());
        assertFalse(save(chunk).contains("OreSpawn"));
    }

    @Test
    void negativeCoordinatesDoNotShareCompletion() throws Exception {
        load(chunk, marker(777));
        LevelChunk other = chunk(level, 21, -20);
        load(other, new CompoundTag());
        assertEquals(1, OreRetrogenManager.queuedCount());
        assertFalse(save(other).contains("OreSpawn"));
        assertEquals(777, revision(save(chunk)));
    }

    @Test
    void differentDimensionsDoNotShareCompletion() throws Exception {
        load(chunk, marker(777));
        LevelChunk other = chunk(world(-1), -20, 21);
        load(other, new CompoundTag());
        assertFalse(save(other).contains("OreSpawn"));
        assertEquals(777, revision(save(chunk)));
    }

    @Test
    void separateWorldsWithTheSameDimensionDoNotShareCompletion() throws Exception {
        load(chunk, marker(777));
        LevelChunk other = chunk(world(0), -20, 21);
        assertFalse(save(other).contains("OreSpawn"));
        assertEquals(777, revision(save(chunk)));
    }

    @Test
    void reloadingTheSameChunkInOneSessionKeepsItsMarker() throws Exception {
        load(chunk, marker(777));
        CompoundTag disk = save(chunk);
        LevelChunk reloaded = chunk(level, -20, 21);
        load(reloaded, disk);
        assertEquals(0, OreRetrogenManager.queuedCount());
        assertEquals(777, revision(save(reloaded)));
    }

    @Test
    void shutdownClearsAllRememberedCompletion() {
        load(chunk, marker(777));
        OreRetrogenManager.clear();
        assertFalse(save(chunk).contains("OreSpawn"));
        assertEquals(0, OreRetrogenManager.queuedCount());
    }

    @Test
    void bedrockOnlyRetrogenAlsoRetainsCompletion() throws Exception {
        settings(false, false, true, 777);
        load(chunk, marker(777));
        assertEquals(0, OreRetrogenManager.queuedCount());
        assertEquals(777, revision(save(chunk)));
    }

    @Test
    void turningOffQueuedWorkDoesNotMarkItComplete() throws Exception {
        load(chunk, new CompoundTag());
        settings(false, false, false, 888);
        OreRetrogenManager.onServerTick(new TickEvent.ServerTickEvent(TickEvent.Phase.END));
        assertEquals(0, OreRetrogenManager.queuedCount());
        assertFalse(save(chunk).contains("OreSpawn"));
    }

    @Test
    void freshlyGeneratedChunksKeepTheRevisionTheyActuallyCompleted() throws Exception {
        markGenerated(level, chunk.getPos());
        settings(true, false, false, 888);
        assertEquals(777, revision(save(chunk)));
    }

    @Test
    void freshGenerationDoesNotMarkAnotherWorldAtTheSameCoordinates() throws Exception {
        markGenerated(level, chunk.getPos());
        assertFalse(save(chunk(world(0), -20, 21)).contains("OreSpawn"));
        assertEquals(777, revision(save(chunk)));
    }

    @Test
    void anUnmarkedReloadDoesNotInheritOldSessionBookkeeping() {
        load(chunk, marker(777));
        load(chunk, new CompoundTag());
        assertEquals(1, OreRetrogenManager.queuedCount());
        assertFalse(save(chunk).contains("OreSpawn"));
    }

    @Test
    void savingKeepsOtherFieldsAlreadyInTheEventData() {
        load(chunk, marker(777));
        CompoundTag disk = marker(1);
        disk.getCompound("OreSpawn").putString("note", "keep this");
        OreRetrogenManager.onChunkSave(new ChunkDataEvent.Save(chunk, chunk.getLevel(), disk));
        assertEquals(777, revision(disk));
        assertEquals("keep this", disk.getCompound("OreSpawn").getString("note"));
    }

    @Test
    void loadingDoesNotMutateTheSavedNbt() {
        CompoundTag disk = marker(777);
        CompoundTag original = disk.copy();
        load(chunk, disk);
        assertEquals(original, disk);
    }

    @Test
    void theLargestRevisionRoundTripsWithoutOverflow() throws Exception {
        settings(true, false, false, Integer.MAX_VALUE);
        load(chunk, marker(Integer.MAX_VALUE));
        assertEquals(0, OreRetrogenManager.queuedCount());
        assertEquals(Integer.MAX_VALUE, revision(save(chunk)));
    }

    private static void load(LevelChunk chunk, CompoundTag data) {
        OreRetrogenManager.onChunkLoad(new ChunkDataEvent.Load(chunk, data,
                net.minecraft.world.level.chunk.ChunkStatus.ChunkType.LEVELCHUNK));
    }

    @Test void protoChunkDataDoesNotRestoreOrQueueAFullChunkMarker() {
        OreRetrogenManager.onChunkLoad(new ChunkDataEvent.Load(chunk, marker(777),
                net.minecraft.world.level.chunk.ChunkStatus.ChunkType.PROTOCHUNK));
        assertEquals(0, OreRetrogenManager.queuedCount());
        assertFalse(save(chunk).contains("OreSpawn"));
    }

    private static CompoundTag save(LevelChunk chunk) {
        CompoundTag data = new CompoundTag();
        OreRetrogenManager.onChunkSave(new ChunkDataEvent.Save(chunk, chunk.getLevel(), data));
        return data;
    }

    private static CompoundTag marker(int revision) {
        CompoundTag data = new CompoundTag();
        CompoundTag root = new CompoundTag();
        root.putInt("generation_revision", revision);
        data.put("OreSpawn", root);
        return data;
    }

    private static int revision(CompoundTag data) {
        assertTrue(data.getCompound("OreSpawn").contains("generation_revision", 3));
        return data.getCompound("OreSpawn").getInt("generation_revision");
    }

    private static void settings(boolean ore, boolean force, boolean bedrock, int revision) throws Exception {
        Class<?> type = Class.forName(OreRetrogenManager.class.getName() + "$Settings");
        Constructor<?> constructor = type.getDeclaredConstructor(boolean.class, boolean.class, boolean.class, int.class, int.class);
        constructor.setAccessible(true);
        Field field = OreRetrogenManager.class.getDeclaredField("settings");
        field.setAccessible(true);
        field.set(null, constructor.newInstance(ore, force, bedrock, 1, revision));
    }

    // These handlers only need chunk identity; no live server or save is opened.
    private static ServerLevel world(int dimension) throws Exception {
        ServerLevel level = allocate(ServerLevel.class);
        set(Level.class, level, "dimension", dimension == -1 ? Level.NETHER : Level.OVERWORLD);
        return level;
    }

    private static LevelChunk chunk(ServerLevel level, int x, int z) {
        try {
            LevelChunk chunk = allocate(LevelChunk.class);
            set(LevelChunk.class, chunk, "level", level);
            set(LevelChunk.class, chunk, "chunkPos", new ChunkPos(x, z));
            return chunk;
        } catch (Exception ex) { throw new AssertionError(ex); }
    }

    private static void markGenerated(ServerLevel world, ChunkPos position) throws Exception {
        OreRetrogenManager.markGenerated(world, position);
    }

    private static void set(Class<?> owner, Object target, String name, Object value) throws Exception {
        Field field = owner.getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }
}
