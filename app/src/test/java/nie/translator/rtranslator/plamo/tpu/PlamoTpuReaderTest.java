package nie.translator.rtranslator.plamo.tpu;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class PlamoTpuReaderTest {
    static final int T = PlamoTpuReader.T, W = PlamoTpuReader.W, CACHE = PlamoTpuReader.CACHE;

    private static int[] run(int n, int start) {
        int[] a = new int[n];
        for (int i = 0; i < n; i++) a[i] = start + i;
        return a;
    }

    @Test
    public void keepsOnlyWholeLeadingChunksInsideTheCallersCount() {
        int[] held = run(300, 0), same = run(300, 0);
        assertEquals(2, PlamoTpuReader.keptChunks(held, same, 300));
        assertEquals(1, PlamoTpuReader.keptChunks(held, same, 2 * T - 1));
        assertEquals(0, PlamoTpuReader.keptChunks(held, same, 0));
        assertEquals(0, PlamoTpuReader.keptChunks(held, same, -5));
        int[] changed = run(300, 0);
        changed[T + 3] = -1;
        assertEquals(1, PlamoTpuReader.keptChunks(held, changed, 300));
        changed[5] = -1;
        assertEquals(0, PlamoTpuReader.keptChunks(held, changed, 300));
        assertEquals(0, PlamoTpuReader.keptChunks(new int[0], same, 300));
        assertEquals(0, PlamoTpuReader.keptChunks(run(T - 1, 0), same, 300));
        assertEquals(1, PlamoTpuReader.keptChunks(held, run(T, 0), 300));
    }

    @Test
    public void storePutsAChunksRowsAtItsPosition() {
        float[] k = new float[CACHE * W], v = new float[W * CACHE], ks = new float[T * W], vs = new float[W * T];
        for (int t = 0; t < T; t++) for (int i = 0; i < W; i++) { ks[t * W + i] = 1000 * t + i; vs[i * T + t] = -(1000 * t + i); }
        int p = 200, m = 30;
        PlamoTpuReader.store(k, v, ks, vs, p, m);
        for (int t = 0; t < CACHE; t++) for (int i = 0; i < W; i++) {
            boolean in = t >= p && t < p + m;
            assertEquals(in ? 1000 * (t - p) + i : 0, k[t * W + i], 0);
            assertEquals(in ? -(1000 * (t - p) + i) : 0, v[i * CACHE + t], 0);
        }
    }

    @Test
    public void clearFromEmptiesOnlyLaterPositions() {
        float[] k = new float[CACHE * W], v = new float[W * CACHE];
        java.util.Arrays.fill(k, 1f);
        java.util.Arrays.fill(v, 1f);
        PlamoTpuReader.clearFrom(k, v, T);
        for (int t = 0; t < CACHE; t++) for (int i = 0; i < W; i++) {
            assertEquals(t < T ? 1f : 0f, k[t * W + i], 0);
            assertEquals(t < T ? 1f : 0f, v[i * CACHE + t], 0);
        }
        PlamoTpuReader.clearFrom(k, v, 0);
        assertArrayEquals(new float[CACHE * W], k, 0);
        assertArrayEquals(new float[W * CACHE], v, 0);
    }
}
