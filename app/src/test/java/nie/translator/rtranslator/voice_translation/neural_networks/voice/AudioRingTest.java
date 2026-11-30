package nie.translator.rtranslator.voice_translation.neural_networks.voice;

import static org.junit.Assert.*;

import org.junit.Test;

public class AudioRingTest {
    /** A fake microphone: sample values count up 1, 2, 3...; each read may be capped (a short read). */
    static final class Mic implements AudioRing.Source {
        final float[] buf; float next = 1; int cap = Integer.MAX_VALUE;
        Mic(float[] buf) { this.buf = buf; }
        public int read(int off, int size) {
            int n = Math.min(size, cap);
            for (int i = 0; i < n; i++) buf[off + i] = next++;
            return n;
        }
    }

    @Test public void plainReads() {
        float[] b = new float[10]; AudioRing r = new AudioRing(10); Mic m = new Mic(b);
        assertEquals(3, r.step(m, 3)); assertEquals(3, r.step(m, 3));
        assertEquals(0, r.head); assertEquals(6, r.tail);
        assertArrayEquals(new float[]{1, 2, 3, 4, 5, 6}, r.copy(b, r.head, r.tail), 0);
    }

    @Test public void wrapOverwritesOldest() {
        float[] b = new float[10]; AudioRing r = new AudioRing(10); Mic m = new Mic(b);
        for (int i = 0; i < 4; i++) r.step(m, 3);   // 12 samples into 10
        assertEquals(2, r.tail);
        assertEquals(3, r.head);
        // the newest samples, in order, end with 12 and never contain unwritten or stale ones
        float[] got = r.copy(b, r.head, r.tail);
        assertEquals(12f, got[got.length - 1], 0);
        for (int i = 1; i < got.length; i++) assertEquals(got[i - 1] + 1, got[i], 0);
    }

    @Test public void shortReadAtEndDoesNotWrap() {
        float[] b = new float[10]; AudioRing r = new AudioRing(10); Mic m = new Mic(b);
        r.step(m, 3); r.step(m, 3); r.step(m, 3);   // tail 9
        m.cap = 0; m.cap = 0;
        m.cap = Integer.MAX_VALUE; r.step(m, 3);    // wraps: tail 2
        m.cap = 2;
        int n = r.step(m, 9);                      // tail 2 + 9 >= 10: read toEnd=8 capped to 2
        assertEquals(2, n);
        assertEquals(4, r.tail);                   // did not jump to 0 and take old audio
        float[] got = r.copy(b, r.head, r.tail);
        for (int i = 1; i < got.length; i++) assertEquals(got[i - 1] + 1, got[i], 0);
    }

    @Test public void failedReadKeepsState() {
        float[] b = new float[10]; AudioRing r = new AudioRing(10); Mic m = new Mic(b);
        r.step(m, 4); m.cap = 0;
        assertEquals(0, r.step(m, 4));
        assertEquals(4, r.tail); assertEquals(0, r.head);
    }

    @Test public void manyRandomReadsStayConsistent() {
        java.util.Random rnd = new java.util.Random(7);
        float[] b = new float[97]; AudioRing r = new AudioRing(97); Mic m = new Mic(b);
        for (int k = 0; k < 5000; k++) {
            m.cap = rnd.nextInt(5) == 0 ? rnd.nextInt(20) + 1 : Integer.MAX_VALUE;
            r.step(m, rnd.nextInt(40) + 1);
            float[] got = r.copy(b, r.head, r.tail);
            assertTrue(got.length < 97);
            if (got.length > 0) assertEquals(m.next - 1, got[got.length - 1], 0);
            for (int i = 1; i < got.length; i++) assertEquals(got[i - 1] + 1, got[i], 0);
        }
    }
}
