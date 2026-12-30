package nie.translator.rtranslator.tools;

import androidx.annotation.Nullable;

/**
 * A turn on the GPU or the TPU for a model that Java runs (LiteRT), from the app's coordinator (rtranslator-native
 * coordinator::enter): one job at a time on each device, hearing before translating, and of the devices given the one
 * expected to end first. {@link #take} waits, so never on the main thread.
 *
 * <pre>try (DeviceTurn t = DeviceTurn.take("plamo_read", DeviceTurn.TRANSLATION, tokens, DeviceTurn.TPU | DeviceTurn.CPU)) {
 *     if (t != null) { ... t.device ...; t.done(); }
 * }</pre>
 *
 * Without {@link #done} the work counts as failed; a device that failed twice in a row is no longer chosen while
 * another one is given.
 */
public final class DeviceTurn implements AutoCloseable {
    public static final int CPU = 1, GPU = 1 << 1, TPU = 1 << 2;
    public static final int HEARING = 0, TRANSLATION = 1, REHEARING = 2;

    /** the device to use: CPU, GPU or TPU */
    public final int device;
    private final long turn;   // -1: the native library has no coordinator, nothing to give back
    private boolean ok, closed;

    private DeviceTurn(int device, long turn) { this.device = device; this.turn = turn; }

    /** {@code units}: the size of the work (tokens, seconds of sound); null: work that can wait is put off (hot phone) */
    @Nullable
    public static DeviceTurn take(String job, int work, double units, int devices) {
        if ((devices & (CPU | GPU | TPU)) == 0) throw new IllegalArgumentException("no device");
        if (NativeLibs.available()) {
            try {
                long t = nativeEnter(job, work, units, devices);
                return t < 0 ? null : new DeviceTurn(1 << (int) (t & 3), t);
            } catch (UnsatisfiedLinkError ignored) { }
        }
        return new DeviceTurn(Integer.highestOneBit(devices), -1);
    }

    /** the work gave its result */
    public void done() { ok = true; }

    @Override
    public void close() {
        if (closed) return;
        closed = true;
        if (turn >= 0) nativeLeave(turn, ok);
    }

    private static native long nativeEnter(String job, int work, double units, int devices);
    private static native void nativeLeave(long turn, boolean ok);
}
