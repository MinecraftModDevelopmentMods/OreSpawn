package zone.moddev.mc.orespawn.worldgen;

import java.util.Arrays;

/** Dry-column tops from the native 1.10 5x5x33 density lattice, without a
 * 65,536-cell block primer. The caller supplies the original noise result,
 * and uses the full vanilla sampler if the lattice is not supported. */
final class DryHeightLattice {
    private static final int SIDE = 5, LEVELS = 33, COLUMNS = 16, PLANE = 0xffff;
    private static final double DXZ = .25D, DY = .125D;

    private DryHeightLattice() {}

    static short[] dryTops(double[] density, int seaLevel) {
        if (density == null || density.length != SIDE * SIDE * LEVELS || seaLevel < 0 || seaLevel > 256) return null;
        double largest = 1D;
        for (double value : density) {
            if (!Double.isFinite(value) || Math.abs(value) > 1e12D) return null;
            largest = Math.max(largest, Math.abs(value));
        }
        // Only bulk-accept/reject cells well away from zero. Keep vanilla's
        // exact incremental expression (including first subtract-and-add)
        // for any cell where floating point could affect the sign.
        double guard = largest * 1e-12D;
        int floor = Math.max(0, seaLevel - 1);
        short[] heights = new short[COLUMNS * COLUMNS];
        Arrays.fill(heights, (short)-1);
        for (int x = 0; x < 4; x++) for (int z = 0; z < 4; z++) {
            int nw = (x * SIDE + z) * LEVELS;
            int sw = nw + LEVELS, ne = nw + SIDE * LEVELS, se = ne + LEVELS;
            int pending = PLANE;
            for (int cell = 31; cell >= (floor >> 3) && pending != 0; cell--) {
                int yBase = cell * 8;
                double a = density[nw + cell], b = density[sw + cell];
                double c = density[ne + cell], d = density[se + cell];
                double ap = density[nw + cell + 1], bp = density[sw + cell + 1];
                double cp = density[ne + cell + 1], dp = density[se + cell + 1];
                double high = Math.max(Math.max(Math.max(a,b),Math.max(c,d)),Math.max(Math.max(ap,bp),Math.max(cp,dp)));
                if (high < -guard) continue;
                double low = Math.min(Math.min(Math.min(a,b),Math.min(c,d)),Math.min(Math.min(ap,bp),Math.min(cp,dp)));
                if (low > guard) {
                    int pixels = pending;
                    while (pixels != 0) {
                        int bit = Integer.numberOfTrailingZeros(pixels);
                        heights[index(x, z, bit)] = (short)(yBase + 7);
                        pixels &= pixels - 1;
                    }
                    break;
                }
                double ad = (ap - a) * DY, bd = (bp - b) * DY;
                double cd = (cp - c) * DY, dd = (dp - d) * DY;
                int found = 0;
                for (int y = yBase; y < yBase + 8; y++) {
                    if (y >= floor) {
                        double left = a, right = b;
                        double leftStep = (c - a) * DXZ, rightStep = (d - b) * DXZ;
                        for (int dx = 0; dx < 4; dx++) {
                            double rowStep = (right - left) * DXZ;
                            double value = left - rowStep;
                            for (int dz = 0; dz < 4; dz++) {
                                value += rowStep;
                                int bit = dx * 4 + dz, key = 1 << bit;
                                if ((pending & key) != 0 && value > 0D) {
                                    heights[index(x, z, bit)] = (short)y;
                                    found |= key;
                                }
                            }
                            left += leftStep;
                            right += rightStep;
                        }
                    }
                    a += ad; b += bd; c += cd; d += dd;
                }
                pending &= ~found;
            }
        }
        return heights;
    }

    private static int index(int coarseX, int coarseZ, int ordinal) {
        return (coarseZ * 4 + (ordinal & 3)) * COLUMNS + coarseX * 4 + (ordinal >> 2);
    }
}
