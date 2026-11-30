package zone.moddev.mc.orespawn.worldgen;

import java.util.List;
import java.util.Random;
import java.util.function.Predicate;
import java.util.stream.Stream;
import net.minecraft.block.Block;
import net.minecraft.block.BlockState;
import net.minecraft.entity.Entity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.fluid.Fluid;
import net.minecraft.fluid.FluidState;
import net.minecraft.particles.IParticleData;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.SoundCategory;
import net.minecraft.util.SoundEvent;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.SectionPos;
import net.minecraft.world.DifficultyInstance;
import net.minecraft.world.DimensionType;
import net.minecraft.world.ISeedReader;
import net.minecraft.world.ITickList;
import net.minecraft.world.biome.Biome;
import net.minecraft.world.biome.BiomeManager;
import net.minecraft.world.border.WorldBorder;
import net.minecraft.world.chunk.AbstractChunkProvider;
import net.minecraft.world.chunk.ChunkStatus;
import net.minecraft.world.chunk.IChunk;
import net.minecraft.world.gen.Heightmap;
import net.minecraft.world.gen.WorldGenRegion;
import net.minecraft.world.gen.feature.structure.Structure;
import net.minecraft.world.gen.feature.structure.StructureStart;
import net.minecraft.world.lighting.WorldLightManager;
import net.minecraft.world.server.ServerWorld;
import net.minecraft.world.storage.IWorldInfo;

/** Lets native decoration recognise background water without redirecting its writes. */
final class NativeAquiferView implements ISeedReader {
    private final ISeedReader world;
    private final BlockState nativeFluid, selectedFluid;
    private final boolean directFluidReads;

    NativeAquiferView(ISeedReader world, BlockState nativeFluid, BlockState selectedFluid) {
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
    @Override public FluidState getFluidState(BlockPos pos) {
        BlockState state = world.getBlockState(pos);
        if (state.equals(selectedFluid)) return nativeFluid.getFluidState();
        // A custom world view may give fluids their own lookup; preserve that contract.
        return directFluidReads ? state.getFluidState() : world.getFluidState(pos);
    }
    @Override public TileEntity getBlockEntity(BlockPos pos) { return world.getBlockEntity(pos); }
    @Override public boolean setBlock(BlockPos pos, BlockState state, int flags, int depth) { return world.setBlock(pos, state, flags, depth); }
    @Override public boolean removeBlock(BlockPos pos, boolean moving) { return world.removeBlock(pos, moving); }
    @Override public boolean destroyBlock(BlockPos pos, boolean drops, Entity entity, int depth) { return world.destroyBlock(pos, drops, entity, depth); }
    @Override public boolean addFreshEntity(Entity entity) { return world.addFreshEntity(entity); }
    @Override public net.minecraft.util.registry.DynamicRegistries registryAccess() { return world.registryAccess(); }
    @Override public ServerWorld getLevel() { return world.getLevel(); }
    @Override public long getSeed() { return world.getSeed(); }
    @Override public Stream<? extends StructureStart<?>> startsForFeature(SectionPos pos, Structure<?> structure) { return world.startsForFeature(pos, structure); }
    @Override public ITickList<Block> getBlockTicks() { return world.getBlockTicks(); }
    @Override public ITickList<Fluid> getLiquidTicks() { return world.getLiquidTicks(); }
    @Override public IWorldInfo getLevelData() { return world.getLevelData(); }
    @Override public DifficultyInstance getCurrentDifficultyAt(BlockPos pos) { return world.getCurrentDifficultyAt(pos); }
    @Override public AbstractChunkProvider getChunkSource() { return world.getChunkSource(); }
    @Override public Random getRandom() { return world.getRandom(); }
    @Override public void blockUpdated(BlockPos pos, Block block) { world.blockUpdated(pos, block); }
    @Override public void playSound(PlayerEntity player, BlockPos pos, SoundEvent sound, SoundCategory category, float volume, float pitch) { world.playSound(player, pos, sound, category, volume, pitch); }
    @Override public void addParticle(IParticleData particle, double x, double y, double z, double dx, double dy, double dz) { world.addParticle(particle, x, y, z, dx, dy, dz); }
    @Override public void levelEvent(PlayerEntity player, int event, BlockPos pos, int data) { world.levelEvent(player, event, pos, data); }
    @Override public IChunk getChunk(int x, int z, ChunkStatus status, boolean load) { return world.getChunk(x, z, status, load); }
    @Override public boolean hasChunk(int x, int z) { return world.hasChunk(x, z); }
    @Override public int getHeight(Heightmap.Type type, int x, int z) { return world.getHeight(type, x, z); }
    @Override public int getSkyDarken() { return world.getSkyDarken(); }
    @Override public BiomeManager getBiomeManager() { return world.getBiomeManager(); }
    @Override public Biome getUncachedNoiseBiome(int x, int y, int z) { return world.getUncachedNoiseBiome(x, y, z); }
    @Override public boolean isClientSide() { return world.isClientSide(); }
    @net.minecraftforge.api.distmarker.OnlyIn(net.minecraftforge.api.distmarker.Dist.CLIENT)
    @Override public float getShade(net.minecraft.util.Direction direction, boolean shade) { return world.getShade(direction, shade); }
    @Override public int getSeaLevel() { return world.getSeaLevel(); }
    @Override public DimensionType dimensionType() { return world.dimensionType(); }
    @Override public WorldLightManager getLightEngine() { return world.getLightEngine(); }
    @Override public WorldBorder getWorldBorder() { return world.getWorldBorder(); }
    @Override public List<? extends PlayerEntity> players() { return world.players(); }
    @Override public List<Entity> getEntities(Entity entity, AxisAlignedBB box, Predicate<? super Entity> filter) { return world.getEntities(entity, box, filter); }
    @Override public <T extends Entity> List<T> getEntitiesOfClass(Class<? extends T> type, AxisAlignedBB box, Predicate<? super T> filter) { return world.getEntitiesOfClass(type, box, filter); }
}
