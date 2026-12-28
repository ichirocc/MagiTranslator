package nie.translator.rtranslator.tools;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;

/**
 * The parts of speech waiting for the recognizer, oldest first. Without a limit a phone that falls behind for hours runs
 * out of memory and loses the whole conversation; past the limit the oldest parts are given up and told to the caller.
 * Plain Java: unit-tested without Android.
 */
public final class WaitingParts {
    /** one hour of speech (silence is not handed on), about 115 MB as 16 bit */
    public static final long MAX_SAMPLES = 3600L * 16000;
    /** the parts next in turn stay as they are; the ones behind them are kept as 16 bit */
    static final int UNPACKED = 2;

    private final long maxSamples;
    private final ArrayDeque<HeardPart> parts = new ArrayDeque<>();
    private long samples = 0;

    public WaitingParts() { this(MAX_SAMPLES); }

    WaitingParts(long maxSamples) { this.maxSamples = maxSamples; }

    /** @return the parts given up to make room, oldest first (never the new one); mostly empty */
    public synchronized List<HeardPart> add(HeardPart part) {
        parts.addLast(part);
        samples += part.samples;
        List<HeardPart> lost = new ArrayList<>();
        while (samples > maxSamples && parts.size() > 1) {
            HeardPart p = parts.pollFirst();
            samples -= p.samples;
            lost.add(p);
        }
        return lost;
    }

    /** whether this part should be packed: others wait before it */
    public synchronized boolean crowded() { return parts.size() > UNPACKED; }

    /** its turn has come (or it is not wanted any more). False: it had been given up */
    public synchronized boolean take(HeardPart part) {
        if (!parts.remove(part)) return false;
        samples -= part.samples;
        return true;
    }

    public synchronized List<HeardPart> all() { return new ArrayList<>(parts); }
}
