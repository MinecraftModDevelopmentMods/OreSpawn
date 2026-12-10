package local.parityprobe;

import java.lang.reflect.Method;
import java.util.BitSet;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;

/** Keeps test-only access outside the production module's packages. */
final class ProbeAccess {
    static final class CountingRandom extends java.util.Random {
        long calls;
        CountingRandom() { super(918247L); }
        @Override protected int next(int bits) { calls++; return super.next(bits); }
    }
    static void setRandom(net.minecraft.server.level.ServerLevel world, java.util.Random random) throws ReflectiveOperationException {
        for (java.lang.reflect.Field field : net.minecraft.world.level.Level.class.getDeclaredFields()) {
            if (field.getType() == java.util.Random.class) { field.setAccessible(true); field.set(world, random); return; }
        }
        throw new NoSuchFieldException("Native world Random");
    }
    static void applyProfile(zone.moddev.mc.orespawn.worldgen.WorldGeologyProfile profile) {
        call("WorldGeologyProfileManager", "applyBenchmarkProfile", new Class<?>[]{zone.moddev.mc.orespawn.worldgen.WorldGeologyProfile.class}, profile);
    }
    @SuppressWarnings("unchecked")
    static boolean placeLake(WorldGenLevel world, NoiseBasedChunkGenerator generator, net.minecraft.core.BlockPos origin,
            net.minecraft.world.level.levelgen.feature.configurations.BlockStateConfiguration config) {
        try {
        java.lang.reflect.Field field = Class.forName("zone.moddev.mc.orespawn.worldgen.VanillaLakeCompatibility").getDeclaredField("FEATURE");
        field.setAccessible(true);
        net.minecraft.world.level.levelgen.feature.Feature<net.minecraft.world.level.levelgen.feature.configurations.BlockStateConfiguration> feature =
                (net.minecraft.world.level.levelgen.feature.Feature<net.minecraft.world.level.levelgen.feature.configurations.BlockStateConfiguration>) field.get(null);
        return feature.place(new net.minecraft.world.level.levelgen.feature.FeaturePlaceContext<>(world, generator, new java.util.Random(610), origin, config));
        } catch (ReflectiveOperationException failure) { throw new IllegalStateException(failure); }
    }
    private static Object call(String type, String name, Class<?>[] parameters, Object... values) {
        try {
            Method method = Class.forName("zone.moddev.mc.orespawn.worldgen." + type).getDeclaredMethod(name, parameters);
            method.setAccessible(true); return method.invoke(null, values);
        } catch (ReflectiveOperationException failure) { throw new IllegalStateException("Could not run native probe " + name, failure); }
    }
    static BitSet captureMask(ChunkAccess chunk, BlockState fluid, int sea) {
        return (BitSet) call("AquiferMaterialSubstitution", "captureMask", new Class<?>[]{ChunkAccess.class, BlockState.class, int.class}, chunk, fluid, sea);
    }
    static int index(int x, int y, int z) { return (y * 16 + z) * 16 + x; }
    static boolean apply(WorldGenLevel world, ChunkAccess chunk) {
        return (Boolean) call("AquiferMaterialSubstitution", "apply", new Class<?>[]{WorldGenLevel.class, ChunkAccess.class}, world, chunk);
    }
    static void clear() { call("AquiferMaterialSubstitution", "clear", new Class<?>[0]); }
    static int pendingCount() { return (Integer) call("AquiferMaterialSubstitution", "pendingCount", new Class<?>[0]); }
    static boolean nativeStoneVariant(BlockState state) {
        return (Boolean) call("NaturalFormations", "nativeStoneVariant", new Class<?>[]{BlockState.class}, state);
    }
    static int terrainTop(NoiseBasedChunkGenerator generator, int x, int z, int lx, int lz) {
        Object data = call("NativeDensityTerrain", "chunk", new Class<?>[]{NoiseBasedChunkGenerator.class, int.class, int.class}, generator, x, z);
        try {
            Method method = data.getClass().getDeclaredMethod("terrainTop", int.class, int.class);
            method.setAccessible(true); return (Integer) method.invoke(data, lx, lz);
        } catch (ReflectiveOperationException failure) { throw new IllegalStateException(failure); }
    }
}
