package zone.moddev.mc.orespawn.worldgen;

import java.util.Arrays;
import java.util.Random;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class DryHeightLatticeTest {
    @Test void reconstructsVanillaTopsIncludingWetColumnsAndExactZero() {
        Random random = new Random(714507356L);
        double[] density = new double[825];
        int[] seas = {0, 1, 32, 63, 64, 103, 255, 256};
        for (int trial = 0; trial < 48; trial++) {
            for (int i = 0; i < density.length; i++) {
                int y = i % 33;
                switch (trial % 6) {
                    case 0: density[i] = 82 - y * 8 + random.nextGaussian() * 32; break;
                    case 1: density[i] = random.nextGaussian() * 1e-13D; break;
                    case 2: density[i] = -1; break;
                    case 3: density[i] = 1; break;
                    case 4: density[i] = (random.nextInt(3) - 1) * 0.25D; break;
                    default: density[i] = random.nextGaussian() * 100; break;
                }
            }
            int sea = seas[trial / 6];
            assertArrayEquals(fullColumnScan(density, sea), DryHeightLattice.dryTops(density, sea),
                    "Interpolation/sea parity on matrix " + trial);
        }
    }

    @Test void unsupportedInputsFallBack() {
        assertNull(DryHeightLattice.dryTops(new double[824], 63));
        double[] valid = new double[825];
        assertNull(DryHeightLattice.dryTops(valid, -1));
        assertNull(DryHeightLattice.dryTops(valid, 257));
        valid[50] = Double.NaN;
        assertNull(DryHeightLattice.dryTops(valid, 63));
        valid[50] = Double.POSITIVE_INFINITY;
        assertNull(DryHeightLattice.dryTops(valid, 63));
    }

    // Deliberately scan one complete column at a time. No coarse-corner
    // culls, pending masks, or cutoff from a nearby column.
    private static short[] fullColumnScan(double[] field, int sea) {
        short[] result = new short[256];
        Arrays.fill(result, (short)-1);
        for (int z = 0; z < 16; z++) for (int x = 0; x < 16; x++) {
            int start = ((x >> 2) * 5 + (z >> 2)) * 33;
            for (int y = 255; y >= 0; y--) {
                int a = start + (y >> 3);
                double nw = base(field, a, y), sw = base(field, a + 33, y);
                double ne = base(field, a + 5 * 33, y), se = base(field, a + 6 * 33, y);
                double west = advance(nw, (ne - nw) / 4, x & 3);
                double east = advance(sw, (se - sw) / 4, x & 3);
                double dz = (east - west) / 4;
                if (advance(west - dz, dz, 1 + (z & 3)) > 0) {
                    result[z * 16 + x] = (short)y;
                    break;
                }
                if (y < sea) break;
            }
        }
        return result;
    }

    private static double base(double[] array, int i, int y) {
        return advance(array[i], (array[i + 1] - array[i]) / 8, y & 7);
    }

    private static double advance(double start, double step, int times) {
        while (times-- > 0) start += step;
        return start;
    }
}
