package zone.moddev.mc.orespawn.worldgen;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import net.minecraft.world.WorldServer;
import net.minecraft.world.biome.Biome;
import net.minecraft.world.gen.ChunkProviderOverworld;
import net.minecraft.world.gen.ChunkProviderSettings;

/** Get the native noise lattice, then reconstruct only dry tops for opt-in
 * prediction queries. No loaded chunks, no coremod transformation, and no
 * general generator support. */
final class NativeDryHeightLattice {
    private static final Binding BINDING = Binding.resolve();

    private NativeDryHeightLattice() {}

    static short[] sample(WorldServer world, int chunkX, int chunkZ) {
        ChunkProviderOverworld vanilla = NaturalTerrainSurface.nativeGenerator(world);
        if (BINDING == null || vanilla == null || !vanilla.oceanBlock.getMaterial().isLiquid()) return null;
        return BINDING.sample(world, vanilla, chunkX, chunkZ);
    }

    private static final class Binding {
        final MethodHandle biomes, replaceBiomes, settings, density, calculate;
        Binding(MethodHandle biomes, MethodHandle replaceBiomes, MethodHandle settings, MethodHandle density, MethodHandle calculate) {
            this.biomes = biomes;
            this.replaceBiomes = replaceBiomes;
            this.settings = settings;
            this.density = density;
            this.calculate = calculate;
        }
        static Binding resolve() {
            try {
                Class<?> owner = ChunkProviderOverworld.class;
                MethodHandles.Lookup lookup = MethodHandles.lookup();
                Field biomeBuffer = field(owner, "biomesForGeneration", "field_185981_C", Biome[].class);
                Field settings = field(owner, "settings", "field_186000_s", ChunkProviderSettings.class);
                Field heightMap = field(owner, "heightMap", "field_185998_q", double[].class);
                Method calculate;
                try {
                    calculate = owner.getDeclaredMethod("generateHeightmap", int.class, int.class, int.class);
                } catch (NoSuchMethodException mapped) {
                    calculate = owner.getDeclaredMethod("func_185978_a", int.class, int.class, int.class);
                }
                if (calculate.getReturnType() != void.class) return null;
                calculate.setAccessible(true);
                return new Binding(lookup.unreflectGetter(biomeBuffer), lookup.unreflectSetter(biomeBuffer),
                        lookup.unreflectGetter(settings), lookup.unreflectGetter(heightMap), lookup.unreflect(calculate));
            } catch (ReflectiveOperationException | SecurityException unsupported) {
                return null;
            }
        }
        private static Field field(Class<?> owner, String dev, String srg, Class<?> type) throws ReflectiveOperationException {
            Field field;
            try {
                field = owner.getDeclaredField(dev);
            } catch (NoSuchFieldException mapped) {
                field = owner.getDeclaredField(srg);
            }
            if (field.getType() != type) throw new NoSuchFieldException(dev + " is not " + type.getName());
            field.setAccessible(true);
            return field;
        }
        short[] sample(WorldServer world, ChunkProviderOverworld vanilla, int chunkX, int chunkZ) {
            try {
                ChunkProviderSettings config = (ChunkProviderSettings) settings.invokeExact(vanilla);
                if (config == null) return null;
                Biome[] previous = (Biome[]) biomes.invokeExact(vanilla);
                Biome[] input = world.getBiomeProvider().getBiomesForGeneration(previous,
                        chunkX * 4 - 2, chunkZ * 4 - 2, 10, 10);
                replaceBiomes.invokeExact(vanilla, input);
                // Use the original method, including Forge's density hook, and
                // the same buffers/provider as setBlocksInChunk.
                calculate.invokeExact(vanilla, chunkX * 4, 0, chunkZ * 4);
                return DryHeightLattice.dryTops((double[]) density.invokeExact(vanilla), config.seaLevel);
            } catch (Throwable error) {
                if (error instanceof Error) throw (Error)error;
                if (error instanceof RuntimeException) throw (RuntimeException)error;
                throw new IllegalStateException("Could not sample vanilla density", error);
            }
        }
    }
}
