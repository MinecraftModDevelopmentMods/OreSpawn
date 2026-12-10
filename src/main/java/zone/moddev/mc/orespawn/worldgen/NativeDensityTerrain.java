package zone.moddev.mc.orespawn.worldgen;

import java.lang.ref.WeakReference;
import java.util.Arrays;
import java.util.BitSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.WeakHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.NoiseColumn;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.util.Mth;
import net.minecraft.world.level.levelgen.Aquifer;
import net.minecraft.world.level.levelgen.Beardifier;
import net.minecraft.world.level.levelgen.NoiseModifier;
import net.minecraft.world.level.biome.BiomeSource;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import net.minecraft.world.level.levelgen.NoiseGeneratorSettings;

/** Caches native terrain predictions without loading chunks or consuming world randomness. */
final class NativeDensityTerrain {
    private static final Map<NoiseBasedChunkGenerator, Cache> CACHES = new WeakHashMap<>();
    private NativeDensityTerrain() { }

    static boolean supports(NoiseBasedChunkGenerator generator) {
        int height = generator.getGenDepth();
        return height > 0 && height <= 4096;
    }

    static synchronized Data chunk(NoiseBasedChunkGenerator generator, int x, int z) {
        Cache cache = CACHES.get(generator);
        NoiseGeneratorSettings settings = generator.settings.get();
        if (cache == null || cache.provider.get() != generator.getBiomeSource()
                || cache.settings != settings || cache.fluid != generator.defaultFluid) {
            cache = new Cache(generator);
            CACHES.put(generator, cache);
        }
        long key = ((long) x << 32) ^ (z & 0xffffffffL);
        Data data = cache.chunks.get(key);
        if (data == null) {
            data = new Data(generator, x, z);
            cache.chunks.put(key, data);
        }
        return data;
    }

    static synchronized void clear() { CACHES.clear(); }

    private static final class Cache {
        final WeakReference<BiomeSource> provider;
        final NoiseGeneratorSettings settings;
        final BlockState fluid;
        final Map<Long, Data> chunks = new LinkedHashMap<>(128, .75F, true) {
            @Override protected boolean removeEldestEntry(Map.Entry<Long, Data> entry) { return size() > 512; }
        };
        Cache(NoiseBasedChunkGenerator generator) {
            provider = new WeakReference<>(generator.getBiomeSource());
            settings = generator.settings.get();
            fluid = generator.defaultFluid;
        }
    }

    static final class Data {
        private final BitSet fluids;
        private final int[] heights = new int[256];
        private final int minY, height;

        Data(NoiseBasedChunkGenerator generator, int cx, int cz) {
            if (!supports(generator)) throw new IllegalArgumentException("Unsupported native generation height");
            minY = generator.getMinY();
            height = generator.getGenDepth();
            fluids = new BitSet(height * 256);
            Arrays.fill(heights, -1);
            LevelHeightAccessor bounds = new LevelHeightAccessor() {
                @Override public int getHeight() { return height; }
                @Override public int getMinBuildHeight() { return minY; }
            };
            BlockPos.MutableBlockPos position = new BlockPos.MutableBlockPos();
            NativeGrid grid = NativeGrid.supports(generator) ? new NativeGrid(generator, cx, cz) : null;
            for (int z = 0; z < 16; z++) for (int x = 0; x < 16; x++) {
                NoiseColumn column = grid == null ? generator.getBaseColumn(cx * 16 + x, cz * 16 + z, bounds) : null;
                boolean foundSurface = false;
                for (int y = minY + height - 1; y >= minY; y--) {
                    BlockState state = grid != null ? grid.state(x, y, z)
                            : column.getBlockState(position.set(cx * 16 + x, y, cz * 16 + z));
                    boolean fluid = !state.getFluidState().isEmpty();
                    if (fluid) fluids.set(((y - minY) * 16 + z) * 16 + x);
                    if (!foundSurface && !state.isAir()) {
                        foundSurface = true;
                        if (!fluid) heights[z * 16 + x] = y;
                    }
                }
            }
        }

        boolean nativeFluid(int x, int y, int z) {
            return y >= minY && y < minY + height && fluids.get(((y - minY) * 16 + z) * 16 + x);
        }

        int terrainTop(int x, int z) { return heights[z * 16 + x]; }
    }

    /** Shares neighbouring noise samples while leaving native aquifer and stone decisions intact. */
    private static final class NativeGrid {
        final NoiseBasedChunkGenerator generator;
        final int width, vertical, minY, baseX, baseZ;
        final double[][][] noise;
        final Aquifer aquifer;
        static boolean supports(NoiseBasedChunkGenerator generator) {
            int width = generator.settings.get().noiseSettings().noiseSizeHorizontal() * 4;
            int vertical = generator.settings.get().noiseSettings().noiseSizeVertical() * 4;
            return generator.getClass() == NoiseBasedChunkGenerator.class && width > 0 && width <= 16
                    && 16 % width == 0 && vertical > 0 && generator.getMinY() % vertical == 0
                    && generator.getGenDepth() % vertical == 0;
        }
        NativeGrid(NoiseBasedChunkGenerator generator, int cx, int cz) {
            this.generator = generator;
            width = generator.settings.get().noiseSettings().noiseSizeHorizontal() * 4;
            vertical = generator.settings.get().noiseSettings().noiseSizeVertical() * 4;
            minY = generator.getMinY(); baseX = cx * 16; baseZ = cz * 16;
            int minCell = minY / vertical, count = generator.getGenDepth() / vertical;
            noise = new double[16 / width + 1][16 / width + 1][count + 1];
            for (int x = 0; x < noise.length; x++) for (int z = 0; z < noise[x].length; z++)
                generator.fillNoiseColumn(noise[x][z], baseX / width + x, baseZ / width + z, minCell, count);
            aquifer = generator.getAquifer(minCell, count, new ChunkPos(cx, cz));
        }
        BlockState state(int x, int y, int z) {
            int cx = x / width, cz = z / width, cy = (y - minY) / vertical;
            double dx = (double) (x % width) / width, dz = (double) (z % width) / width;
            double dy = (double) ((y - minY) % vertical) / vertical;
            double density = Mth.lerp3(dy, dx, dz,
                    noise[cx][cz][cy], noise[cx][cz][cy + 1], noise[cx + 1][cz][cy], noise[cx + 1][cz][cy + 1],
                    noise[cx][cz + 1][cy], noise[cx][cz + 1][cy + 1], noise[cx + 1][cz + 1][cy], noise[cx + 1][cz + 1][cy + 1]);
            return generator.updateNoiseAndGenerateBaseState(Beardifier.NO_BEARDS, aquifer,
                    generator.getBaseStoneSource(), NoiseModifier.PASSTHROUGH, baseX + x, y, baseZ + z, density);
        }
    }
}
