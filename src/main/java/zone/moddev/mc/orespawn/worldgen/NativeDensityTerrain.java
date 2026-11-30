package zone.moddev.mc.orespawn.worldgen;

import java.lang.ref.WeakReference;
import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.WeakHashMap;
import net.minecraft.util.math.MathHelper;
import net.minecraft.world.biome.provider.BiomeProvider;
import net.minecraft.world.gen.DimensionSettings;
import net.minecraft.world.gen.NoiseChunkGenerator;
import net.minecraft.world.gen.settings.NoiseSettings;
import net.minecraftforge.fml.common.ObfuscationReflectionHelper;

/** Shares native density columns without asking the world to load terrain. */
final class NativeDensityTerrain {
    private static final Map<NoiseChunkGenerator, Cache> CACHES = new WeakHashMap<>();
    private NativeDensityTerrain() { }

    static boolean supports(NoiseChunkGenerator generator) {
        NoiseSettings noise = generator.settings.get().noiseSettings();
        int width = noise.noiseSizeHorizontal() * 4, height = noise.noiseSizeVertical() * 4;
        return width > 0 && 16 % width == 0 && height > 0
                && noise.height() > 0 && noise.height() <= 256 && noise.height() % height == 0;
    }

    static synchronized Data chunk(NoiseChunkGenerator generator, int x, int z) {
        Cache cache = CACHES.get(generator);
        DimensionSettings settings = generator.settings.get();
        if (cache == null || cache.provider.get() != generator.biomeSource || cache.settings != settings) {
            cache = new Cache(generator.biomeSource, settings);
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
        final WeakReference<BiomeProvider> provider;
        final DimensionSettings settings;
        final Map<Long, Data> chunks = new LinkedHashMap<Long, Data>(128, .75F, true) {
            @Override protected boolean removeEldestEntry(Map.Entry<Long, Data> entry) { return size() > 512; }
        };
        Cache(BiomeProvider provider, DimensionSettings settings) {
            this.provider = new WeakReference<>(provider);
            this.settings = settings;
        }
    }

    private static final class NativeColumn {
        static final Method FILL = find();
        private static Method find() {
            try {
                Method method = NoiseChunkGenerator.class.getDeclaredMethod("fillNoiseColumn", double[].class, int.class, int.class);
                method.setAccessible(true);
                return method;
            } catch (NoSuchMethodException mappedWorkspace) {
                return ObfuscationReflectionHelper.findMethod(NoiseChunkGenerator.class,
                        "func_222548_a", double[].class, int.class, int.class);
            }
        }
    }

    static final class Data {
        private final double[][][] noise;
        private final short[] heights = new short[256];
        private final int cellWidth, cellHeight, height, seaLevel;

        Data(NoiseChunkGenerator generator, int cx, int cz) {
            NoiseSettings settings = generator.settings.get().noiseSettings();
            if (!supports(generator)) throw new IllegalArgumentException("Unsupported native noise grid");
            cellWidth = settings.noiseSizeHorizontal() * 4;
            cellHeight = settings.noiseSizeVertical() * 4;
            height = settings.height();
            seaLevel = generator.getSeaLevel();
            noise = new double[16 / cellWidth + 1][16 / cellWidth + 1][height / cellHeight + 1];
            Arrays.fill(heights, (short) -2);
            try {
                for (int x = 0; x < noise.length; x++) for (int z = 0; z < noise[x].length; z++)
                    NativeColumn.FILL.invoke(generator, noise[x][z], cx * (16 / cellWidth) + x, cz * (16 / cellWidth) + z);
            } catch (ReflectiveOperationException failure) {
                throw new IllegalStateException("Could not sample native density", failure);
            }
        }

        Data(int cellWidth, int cellHeight, int height, int seaLevel, double[][][] noise) {
            this.cellWidth = cellWidth; this.cellHeight = cellHeight; this.height = height;
            this.seaLevel = seaLevel; this.noise = noise;
            Arrays.fill(heights, (short) -2);
        }

        double density(int x, int y, int z) {
            if (y < 0 || y >= height) return Double.NEGATIVE_INFINITY;
            int nx = x / cellWidth, nz = z / cellWidth, ny = y / cellHeight;
            return MathHelper.lerp3((y % cellHeight) / (double) cellHeight,
                    (x % cellWidth) / (double) cellWidth, (z % cellWidth) / (double) cellWidth,
                    noise[nx][nz][ny], noise[nx][nz][ny + 1],
                    noise[nx + 1][nz][ny], noise[nx + 1][nz][ny + 1],
                    noise[nx][nz + 1][ny], noise[nx][nz + 1][ny + 1],
                    noise[nx + 1][nz + 1][ny], noise[nx + 1][nz + 1][ny + 1]);
        }

        boolean nativeFluid(int x, int y, int z) {
            return y >= 0 && y < height && y < seaLevel && !(density(x, y, z) > 0.0);
        }

        synchronized int terrainTop(int x, int z) {
            int index = z * 16 + x;
            if (heights[index] != -2) return heights[index];
            for (int y = height - 1; y >= 0; y--) {
                if (density(x, y, z) > 0.0) return heights[index] = (short) y;
                if (y < seaLevel) return heights[index] = -1;
            }
            return heights[index] = -1;
        }
    }
}
