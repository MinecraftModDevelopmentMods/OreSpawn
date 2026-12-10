package zone.moddev.mc.orespawn.worldgen;

import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.status.ChunkType;
import net.minecraft.world.level.chunk.LevelChunk;
import net.neoforged.neoforge.event.level.ChunkDataEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/** Bounded, marker-based ore and flat-bedrock retrogen with no reflected internals. */
public final class OreRetrogenManager {
	private static final String ROOT_TAG = "OreSpawn";
	private static final String REVISION_TAG = "generation_revision";
	private static final ConcurrentLinkedQueue<QueuedChunk> QUEUE = new ConcurrentLinkedQueue<>();
	private static final Set<ChunkKey> QUEUED = ConcurrentHashMap.newKeySet();
	private static final Map<ChunkKey, Integer> COMPLETE = new ConcurrentHashMap<>();
	private static volatile Settings settings = Settings.DISABLED;

	private OreRetrogenManager() {
	}

	public static void refreshWorldConfig() {
		WorldGeologyProfile profile = WorldGeologyProfileManager.activeProfile();
		settings = new Settings(profile.oreRetrogenEnabled(), profile.forceOreRetrogen(),
				profile.flatBedrockRetrogenEnabled(), profile.retrogenChunksPerTick(),
				profile.generationRevision());
	}

	public static void onChunkLoad(ChunkDataEvent.Load event) {
		Settings current = settings;
		if (event.getType() != ChunkType.LEVELCHUNK
				|| !(event.getLevel() instanceof ServerLevel)
				|| !(event.getChunk() instanceof LevelChunk)) return;
		ServerLevel level = (ServerLevel) event.getLevel();
		LevelChunk chunk = (LevelChunk) event.getChunk();
		ChunkKey key = new ChunkKey(level, chunk.getPos().toLong());
		CompoundTag marker = event.getData().getCompound(ROOT_TAG);
		Integer revision = marker.contains(REVISION_TAG, 3) && marker.getInt(REVISION_TAG) >= 0
				? marker.getInt(REVISION_TAG) : null;
		// Minecraft builds fresh NBT on every save, so keep loaded markers even while retrogen is off.
		if (revision == null) COMPLETE.remove(key);
		else COMPLETE.put(key, revision);
		if ((!current.oreEnabled && !current.bedrockEnabled)
				|| (!current.force && revision != null && revision == current.revision)) return;
		enqueue(level, chunk, false);
	}

	public static void onChunkSave(ChunkDataEvent.Save event) {
		if (!(event.getLevel() instanceof ServerLevel)) return;
		ServerLevel level = (ServerLevel) event.getLevel();
		ChunkKey key = new ChunkKey(level, event.getChunk().getPos().toLong());
		Integer revision = COMPLETE.get(key);
		if (revision == null) return;
		CompoundTag marker = event.getData().getCompound(ROOT_TAG);
		marker.putInt(REVISION_TAG, revision);
		event.getData().put(ROOT_TAG, marker);
	}

	public static void onServerTick(ServerTickEvent.Post event) {
		for (int i = 0; i < settings.chunksPerTick; i++) {
			QueuedChunk queued = QUEUE.poll();
			if (queued == null) return;
			try {
				Settings current = settings;
				if (!current.oreEnabled && !current.bedrockEnabled) continue;
				if (queued.level.getChunkSource().getChunkNow(
						queued.chunk.getPos().x, queued.chunk.getPos().z) != queued.chunk) continue;
				Integer revision = COMPLETE.get(queued.key);
				if (!queued.explicit && !current.force && revision != null && revision == current.revision) continue;
				if (current.oreEnabled) OreSpawnOreGeneration.retrogen(queued.level, queued.chunk);
				if (current.bedrockEnabled) FlatBedrockFeature.flattenChunk(queued.level, queued.chunk);
				COMPLETE.put(queued.key, current.revision);
				queued.chunk.setUnsaved(true);
			} finally {
				QUEUED.remove(queued.key);
			}
		}
	}

	static void markGenerated(ServerLevel level, ChunkPos chunk) {
		COMPLETE.put(new ChunkKey(level, chunk.toLong()), settings.revision);
	}

	public static int queueLoadedArea(ServerLevel level, ChunkPos center, int radius) {
		int count = 0;
		for (int x = center.x - radius; x <= center.x + radius; x++) {
			for (int z = center.z - radius; z <= center.z + radius; z++) {
				LevelChunk chunk = level.getChunkSource().getChunkNow(x, z);
				if (chunk != null && enqueue(level, chunk, true)) count++;
			}
		}
		return count;
	}

	public static int queuedCount() {
		return QUEUE.size();
	}

	public static void clear() {
		QUEUE.clear();
		QUEUED.clear();
		COMPLETE.clear();
		settings = Settings.DISABLED;
	}

	private static boolean enqueue(ServerLevel level, LevelChunk chunk, boolean explicit) {
		ChunkKey key = new ChunkKey(level, chunk.getPos().toLong());
		if (!QUEUED.add(key)) return false;
		QUEUE.add(new QueuedChunk(level, chunk, key, explicit));
		return true;
	}

	private static final class Settings {
		static final Settings DISABLED = new Settings(false, false, false, 1, 0);
		final boolean oreEnabled;
		final boolean force;
		final boolean bedrockEnabled;
		final int chunksPerTick;
		final int revision;
		Settings(boolean oreEnabled, boolean force, boolean bedrockEnabled,
				int chunksPerTick, int revision) {
			this.oreEnabled = oreEnabled;
			this.force = force;
			this.bedrockEnabled = bedrockEnabled;
			this.chunksPerTick = chunksPerTick;
			this.revision = revision;
		}
	}

	private static final class QueuedChunk {
		final ServerLevel level;
		final LevelChunk chunk;
		final ChunkKey key;
		final boolean explicit;
		QueuedChunk(ServerLevel level, LevelChunk chunk, ChunkKey key, boolean explicit) {
			this.level = level;
			this.chunk = chunk;
			this.key = key;
			this.explicit = explicit;
		}
	}

	private static final class ChunkKey {
		final ServerLevel level;
		final long position;
		ChunkKey(ServerLevel level, long position) {
			this.level = level;
			this.position = position;
		}
		@Override public int hashCode() { return (31 * System.identityHashCode(level)) + Long.hashCode(position); }
		@Override public boolean equals(Object value) {
			if (this == value) return true;
			if (!(value instanceof ChunkKey)) return false;
			ChunkKey other = (ChunkKey) value;
			return position == other.position && level == other.level;
		}
	}
}
