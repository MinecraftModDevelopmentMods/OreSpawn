package zone.moddev.mc.orespawn.worldgen;

import java.util.List;
import java.util.Random;
import java.util.function.Predicate;
import java.util.stream.Stream;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.sounds.SoundSource;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.world.phys.AABB;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.world.DifficultyInstance;
import net.minecraft.world.level.dimension.DimensionType;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.TickList;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.BiomeManager;
import net.minecraft.world.level.border.WorldBorder;
import net.minecraft.world.level.chunk.ChunkSource;
import net.minecraft.world.level.chunk.ChunkStatus;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.server.level.WorldGenRegion;
import net.minecraft.world.level.levelgen.feature.StructureFeature;
import net.minecraft.world.level.levelgen.structure.StructureStart;
import net.minecraft.world.level.lighting.LevelLightEngine;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.storage.LevelData;

/** Lets native decoration recognise background water without redirecting its writes. */
final class NativeAquiferView implements WorldGenLevel {
    private final WorldGenLevel world;
    private final BlockState nativeFluid, selectedFluid;
    private final boolean directFluidReads;

    NativeAquiferView(WorldGenLevel world, BlockState nativeFluid, BlockState selectedFluid) {
        this.world = world;
        this.nativeFluid = nativeFluid;
        this.selectedFluid = selectedFluid;
        this.directFluidReads = world.getClass() == WorldGenRegion.class;
    }

    @Override public BlockState getBlockState(BlockPos pos) {
        BlockState state = world.getBlockState(pos);
        return state.equals(selectedFluid) ? nativeFluid : state;
    }
    @Override public boolean isStateAtPosition(BlockPos pos, Predicate<BlockState> predicate) { return predicate.test(getBlockState(pos)); }
    @Override public boolean isFluidAtPosition(BlockPos pos, Predicate<FluidState> predicate) { return predicate.test(getFluidState(pos)); }
    @Override public FluidState getFluidState(BlockPos pos) {
        BlockState state = world.getBlockState(pos);
        if (state.equals(selectedFluid)) return nativeFluid.getFluidState();
        // A custom world view may give fluids their own lookup; preserve that contract.
        return directFluidReads ? state.getFluidState() : world.getFluidState(pos);
    }
    @Override public BlockEntity getBlockEntity(BlockPos pos) { return world.getBlockEntity(pos); }
    @Override public boolean setBlock(BlockPos pos, BlockState state, int flags, int depth) { return world.setBlock(pos, state, flags, depth); }
    @Override public boolean removeBlock(BlockPos pos, boolean moving) { return world.removeBlock(pos, moving); }
    @Override public boolean destroyBlock(BlockPos pos, boolean drops, Entity entity, int depth) { return world.destroyBlock(pos, drops, entity, depth); }
    @Override public boolean addFreshEntity(Entity entity) { return world.addFreshEntity(entity); }
    @Override public net.minecraft.core.RegistryAccess registryAccess() { return world.registryAccess(); }
    @Override public ServerLevel getLevel() { return world.getLevel(); }
    @Override public long getSeed() { return world.getSeed(); }
    @Override public Stream<? extends StructureStart<?>> startsForFeature(SectionPos pos, StructureFeature<?> structure) { return world.startsForFeature(pos, structure); }
    @Override public TickList<Block> getBlockTicks() { return world.getBlockTicks(); }
    @Override public TickList<Fluid> getLiquidTicks() { return world.getLiquidTicks(); }
    @Override public LevelData getLevelData() { return world.getLevelData(); }
    @Override public DifficultyInstance getCurrentDifficultyAt(BlockPos pos) { return world.getCurrentDifficultyAt(pos); }
    @Override public ChunkSource getChunkSource() { return world.getChunkSource(); }
    @Override public Random getRandom() { return world.getRandom(); }
    @Override public void blockUpdated(BlockPos pos, Block block) { world.blockUpdated(pos, block); }
    @Override public void playSound(Player player, BlockPos pos, SoundEvent sound, SoundSource category, float volume, float pitch) { world.playSound(player, pos, sound, category, volume, pitch); }
    @Override public void addParticle(ParticleOptions particle, double x, double y, double z, double dx, double dy, double dz) { world.addParticle(particle, x, y, z, dx, dy, dz); }
    @Override public void levelEvent(Player player, int event, BlockPos pos, int data) { world.levelEvent(player, event, pos, data); }
    @Override public ChunkAccess getChunk(int x, int z, ChunkStatus status, boolean load) { return world.getChunk(x, z, status, load); }
    // WorldGenRegion deliberately accepts unfinished chunks through this overload.
    // LevelReader's default asks for FULL instead, which is unsafe during decoration.
    @Override public ChunkAccess getChunk(int x, int z) { return world.getChunk(x, z); }
    @Override public boolean hasChunk(int x, int z) { return world.hasChunk(x, z); }
    @Override public int getHeight(Heightmap.Types type, int x, int z) { return world.getHeight(type, x, z); }
    @Override public int getSkyDarken() { return world.getSkyDarken(); }
    @Override public BiomeManager getBiomeManager() { return world.getBiomeManager(); }
    @Override public Biome getUncachedNoiseBiome(int x, int y, int z) { return world.getUncachedNoiseBiome(x, y, z); }
    @Override public boolean isClientSide() { return world.isClientSide(); }
    @net.minecraftforge.api.distmarker.OnlyIn(net.minecraftforge.api.distmarker.Dist.CLIENT)
    @Override public float getShade(net.minecraft.core.Direction direction, boolean shade) { return world.getShade(direction, shade); }
    @Override public int getSeaLevel() { return world.getSeaLevel(); }
    @Override public DimensionType dimensionType() { return world.dimensionType(); }
    @Override public LevelLightEngine getLightEngine() { return world.getLightEngine(); }
    @Override public WorldBorder getWorldBorder() { return world.getWorldBorder(); }
    @Override public List<? extends Player> players() { return world.players(); }
    @Override public List<Entity> getEntities(Entity entity, AABB box, Predicate<? super Entity> filter) { return world.getEntities(entity, box, filter); }
    @Override public <T extends Entity> List<T> getEntitiesOfClass(Class<T> type, AABB box, Predicate<? super T> filter) { return world.getEntitiesOfClass(type, box, filter); }
    @Override public int getMinBuildHeight() { return world.getMinBuildHeight(); }
    @Override public int getHeight() { return world.getHeight(); }
    @Override public net.minecraft.server.MinecraftServer getServer() { return world.getServer(); }
    @Override public boolean ensureCanWrite(BlockPos pos) { return world.ensureCanWrite(pos); }
    @Override public <T extends Entity> List<T> getEntities(net.minecraft.world.level.entity.EntityTypeTest<Entity, T> type,
            AABB box, Predicate<? super T> filter) { return world.getEntities(type, box, filter); }
    @Override public void gameEvent(Entity entity, net.minecraft.world.level.gameevent.GameEvent event, BlockPos pos) { world.gameEvent(entity, event, pos); }
}
