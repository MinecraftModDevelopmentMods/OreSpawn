package zone.moddev.mc.orespawn.commands.admin;

import static org.junit.jupiter.api.Assertions.*;
import static zone.moddev.mc.orespawn.test.TestObjects.allocate;
import java.lang.reflect.Field;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraftforge.event.world.ChunkDataEvent;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class AdminLightingTest {
    @org.junit.jupiter.api.BeforeAll static void bootstrap() {
        zone.moddev.mc.orespawn.test.Forge36TestBootstrap.registerVanilla();
    }
    @AfterEach void clear() { AdminLighting.clear(); }

    @Test void exactChangedCellsSurviveRepeatedSaveAndReload() throws Exception {
        ServerLevel world = allocate(ServerLevel.class);
        LevelChunk chunk = chunk(world, -20, 21);
        AdminLighting.changed(world, chunk, new BlockPos(-320, 0, 336));
        AdminLighting.changed(world, chunk, new BlockPos(-305, 255, 351));
        CompoundTag data = save(chunk);
        for (int restart = 0; restart < 3; restart++) {
            AdminLighting.clear();
            AdminLighting.onLoad(new ChunkDataEvent.Load(chunk, data, net.minecraft.world.level.chunk.ChunkStatus.ChunkType.LEVELCHUNK));
            assertTrue(AdminLighting.isPending(world, chunk));
            data = save(chunk);
            assertArrayEquals(new int[]{0, 65535}, data.getCompound("OreSpawnAdminLighting").getIntArray("cells"));
        }
        pendingFuture(java.util.concurrent.CompletableFuture.completedFuture(null));
        assertTrue(AdminLighting.complete(world, chunk));
        assertFalse(save(chunk).contains("OreSpawnAdminLighting"));
    }

    @Test void worldsAndChunksRemainIndependent() throws Exception {
        ServerLevel a = allocate(ServerLevel.class), b = allocate(ServerLevel.class);
        LevelChunk first = chunk(a, -1, -1), second = chunk(b, -1, -1), neighbour = chunk(a, -2, -1);
        AdminLighting.changed(a, first, new BlockPos(-1, 12, -1));
        assertTrue(AdminLighting.isPending(a, first));
        assertFalse(AdminLighting.isPending(b, second));
        assertFalse(AdminLighting.isPending(a, neighbour));
        assertFalse(save(second).contains("OreSpawnAdminLighting"));
        assertFalse(save(neighbour).contains("OreSpawnAdminLighting"));
    }

    @Test void absentMalformedAndOutOfRangeMarkersNeverResumeEdits() throws Exception {
        ServerLevel world = allocate(ServerLevel.class);
        LevelChunk chunk = chunk(world, 0, 0);
        for (int[] cells : new int[][]{new int[0], {-1}, {65536}, {0, 65536}}) {
            AdminLighting.changed(world, chunk, new BlockPos(1, 1, 1));
            CompoundTag data = new CompoundTag(), marker = new CompoundTag();
            marker.putInt("format", 1); marker.putIntArray("cells", cells);
            data.put("OreSpawnAdminLighting", marker);
            AdminLighting.onLoad(new ChunkDataEvent.Load(chunk, data, net.minecraft.world.level.chunk.ChunkStatus.ChunkType.LEVELCHUNK));
            assertFalse(AdminLighting.isPending(world, chunk));
        }
        AdminLighting.changed(world, chunk, new BlockPos(1, 1, 1));
        AdminLighting.onLoad(new ChunkDataEvent.Load(chunk, new CompoundTag(), net.minecraft.world.level.chunk.ChunkStatus.ChunkType.LEVELCHUNK));
        assertFalse(AdminLighting.isPending(world, chunk));
        assertEquals(0, AdminLighting.tick(System.nanoTime() + 1000000, 16384));
    }

    @Test void asyncBarrierRetainsItsMarkerUntilTheNativeFutureCompletes() throws Exception {
        ServerLevel world = allocate(ServerLevel.class);
        LevelChunk chunk = chunk(world, 0, 0);
        AdminLighting.changed(world, chunk, new BlockPos(0, 15, 0));
        java.util.concurrent.CompletableFuture<Void> nativeWork = new java.util.concurrent.CompletableFuture<>();
        pendingFuture(nativeWork);
        assertFalse(AdminLighting.complete(world, chunk));
        assertTrue(save(chunk).getCompound("OreSpawnAdminLighting").getBoolean("relight_required"));
        nativeWork.complete(null);
        assertTrue(AdminLighting.complete(world, chunk));
        assertFalse(save(chunk).contains("OreSpawnAdminLighting"));
    }

    @Test void anEmptyCellListStillRestoresAnUnfinishedNativeLightBarrier() throws Exception {
        ServerLevel world = allocate(ServerLevel.class);
        LevelChunk chunk = chunk(world, 0, 0);
        CompoundTag data = new CompoundTag(), marker = new CompoundTag();
        marker.putInt("format", 1); marker.putIntArray("cells", new int[0]);
        marker.putBoolean("relight_required", true); data.put("OreSpawnAdminLighting", marker);
        AdminLighting.onLoad(new ChunkDataEvent.Load(chunk, data, net.minecraft.world.level.chunk.ChunkStatus.ChunkType.LEVELCHUNK));
        assertTrue(AdminLighting.isPending(world, chunk));
        pendingFuture(java.util.concurrent.CompletableFuture.completedFuture(null));
        assertTrue(AdminLighting.complete(world, chunk));
    }

    private static void pendingFuture(java.util.concurrent.CompletableFuture<?> future) throws Exception {
        Field field = AdminLighting.class.getDeclaredField("PENDING"); field.setAccessible(true);
        java.util.Map<?, ?> pending = (java.util.Map<?, ?>) field.get(null);
        assertEquals(1, pending.size());
        Object entry = pending.values().iterator().next();
        set(entry.getClass(), entry, "light", future);
    }

    @Test void failedNativeLightingKeepsTheRecoveryMarker() throws Exception {
        ServerLevel world = allocate(ServerLevel.class);
        LevelChunk chunk = chunk(world, 0, 0);
        AdminLighting.changed(world, chunk, new BlockPos(0, 15, 0));
        java.util.concurrent.CompletableFuture<Void> nativeWork = new java.util.concurrent.CompletableFuture<>();
        nativeWork.completeExceptionally(new IllegalStateException("worker failed"));
        pendingFuture(nativeWork);
        assertThrows(java.util.concurrent.CompletionException.class, () -> AdminLighting.complete(world, chunk));
        assertTrue(save(chunk).getCompound("OreSpawnAdminLighting").getBoolean("relight_required"));
    }

    @Test void anotherEditCannotReuseAnOlderLightBarrier() throws Exception {
        ServerLevel world = allocate(ServerLevel.class);
        LevelChunk chunk = chunk(world, 0, 0);
        AdminLighting.changed(world, chunk, new BlockPos(0, 15, 0));
        pendingFuture(java.util.concurrent.CompletableFuture.completedFuture(null));
        AdminLighting.changed(world, chunk, new BlockPos(1, 15, 0));
        Field field = AdminLighting.class.getDeclaredField("PENDING"); field.setAccessible(true);
        Object pending = ((java.util.Map<?, ?>) field.get(null)).values().iterator().next();
        Field light = pending.getClass().getDeclaredField("light"); light.setAccessible(true);
        assertNull(light.get(pending));
        assertArrayEquals(new int[]{3840, 3841}, save(chunk).getCompound("OreSpawnAdminLighting").getIntArray("cells"));
    }

    @Test void aHotReloadRetainsCleanupWithoutResumingTheInterruptedEdit() throws Exception {
        ServerLevel world = allocate(ServerLevel.class);
        LevelChunk first = chunk(world, -1, 2), reloaded = chunk(world, -1, 2);
        AdminLighting.changed(world, first, new BlockPos(-16, 15, 32));
        AdminLighting.recover(world, first);
        AdminLighting.onChunkAvailable(new net.minecraftforge.event.world.ChunkEvent.Load(reloaded));
        assertArrayEquals(new int[]{3840}, save(reloaded).getCompound("OreSpawnAdminLighting").getIntArray("cells"));
        Field field = AdminLighting.class.getDeclaredField("PENDING"); field.setAccessible(true);
        Object pending = ((java.util.Map<?, ?>) field.get(null)).values().iterator().next();
        Field retained = pending.getClass().getDeclaredField("chunk"); retained.setAccessible(true);
        assertSame(reloaded, retained.get(pending));
    }

    private static CompoundTag save(LevelChunk chunk) {
        CompoundTag data = new CompoundTag();
        AdminLighting.onSave(new ChunkDataEvent.Save(chunk, chunk.getLevel(), data));
        return data;
    }
    private static LevelChunk chunk(ServerLevel world, int x, int z) throws Exception {
        LevelChunk chunk = allocate(LevelChunk.class);
        set(LevelChunk.class, chunk, "level", world);
        set(LevelChunk.class, chunk, "chunkPos", new net.minecraft.world.level.ChunkPos(x, z));
        return chunk;
    }
    private static void set(Class<?> type, Object target, String name, Object value) throws Exception {
        Field field = type.getDeclaredField(name); field.setAccessible(true); field.set(target, value);
    }
}
