package nie.translator.rtranslator.voice_translation.neural_networks.voice;

/**
 * The ring-buffer arithmetic of {@link Recorder}, with no Android classes so it is unit-tested with a fake
 * microphone (AudioRingTest): short reads, wrapping at the end of the buffer and overwriting the oldest audio.
 */
final class AudioRing {
    /** Reads up to size samples into the buffer at offset; returns the count, or <= 0 on error/closed. */
    interface Source { int read(int offset, int size); }

    final int length;
    int head, tail;

    AudioRing(int length) { this.length = length; }

    /** One read of up to readSize samples. Returns the samples read, or <= 0 when the source failed (state kept). */
    int step(Source src, int readSize) {
        int oldTail = tail;
        int size;
        boolean jumped;
        if (tail + readSize < length) {
            size = src.read(tail, readSize);
            if (size <= 0) return size;
            tail = tail + size;
            jumped = false;
        } else {
            int toEnd = length - tail;
            size = src.read(tail, toEnd);
            if (size <= 0) return size;
            if (size < toEnd) {
                //a short read (the record is stopping): the end was not reached, so the tail does not wrap
                tail = tail + size;
                jumped = false;
            } else {
                tail = 0;
                int remaining = readSize - size;
                if (remaining > 0) {
                    int size2 = src.read(0, remaining);
                    //magi.212: the part up to the end was read and kept (tail at 0): reported as read, and the
                    //overwrite check below still runs (an error here returned before it, head left behind)
                    if (size2 > 0) {
                        tail = size2;
                        size = size + size2;
                    }
                }
                jumped = true;
            }
        }
        //we overwrote the oldest data: once full, head == oldTail + 1, so a wrapping read always passes it
        //magi.212: >=: a read ending exactly on head filled the ring, and head == tail read as empty
        if ((oldTail < head && (tail >= head || jumped)) || (oldTail > head && tail >= head && jumped)) {
            head = (tail + 1) % length;
        }
        return size;
    }

    int size() { return rangeSize(head, tail); }

    int rangeSize(int begin, int end) { return begin <= end ? end - begin : (length - begin) + end; }

    /** The samples from begin (inclusive) to end (exclusive), following the wrap. */
    float[] copy(float[] buffer, int begin, int end) {
        int n = rangeSize(begin, end);
        float[] out = new float[n];
        int c = begin;
        for (int i = 0; i < n; i++) { out[i] = buffer[c]; c = (c + 1 == length) ? 0 : c + 1; }
        return out;
    }
}
