package zone.moddev.mc.orespawn.api;

import net.minecraft.util.ResourceLocation;

/** Optional read-only queries on the active world generation thread. No chunk loads. */
public interface NaturalTerrainSampler extends GeologySampler {
    /** First free Y above dry base terrain (up to 256), -1 for wet/empty,
     * or -2 when this generator cannot be predicted exactly. Not the populated surface. */
    int naturalSurfaceY(int x, int z);

    /** Same geome as sampleColumn(x,z,surfaceY), without preparing rock formations. */
    ResourceLocation geomeAt(int x, int z, int surfaceY);

    /** Exact natural column; may calculate height on first use. Null means
     * unsupported generator. Wet/empty columns report surfaceY() == -1. */
    GeologyColumn naturalColumn(int x,int z);

    /** Opt in to the equivalent native density-lattice dry-height query where
     * supported. The standard primer path remains the fallback. */
    default GeologyColumn naturalColumn(int x, int z, boolean acceleratedHeight) {
        return naturalColumn(x, z);
    }
}
