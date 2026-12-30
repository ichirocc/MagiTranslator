package nie.translator.rtranslator.tools;

import java.util.ArrayDeque;

/**
 * The parts of language-button recordings handed to the recognizer and not answered yet, each under the number of its
 * utterance (issue 445, 1-3). An answer finds its own part by that number; until 12-30 it was taken for the oldest part,
 * so that one missing answer gave every later one to the part before its own. An answer without a number (0) is still
 * matched in order. An answer with speech in it is never given up for being late: a part waits here until it is answered.
 * Plain Java, every method synchronized (recorder, recognizer and main threads).
 */
public final class HandedParts {
    public static final class Part {
        public final int utterance, recording;
        /** the part was cut at the length cap */
        public final boolean capCut;
        /** the part begins with speech the part before it held too */
        public final boolean leadSpoken;
        /** parts handed on before it whose answer never came: the recognizer answers one button's parts in turn */
        public int lost;
        Part(int utterance, int recording, boolean capCut, boolean leadSpoken) {
            this.utterance = utterance; this.recording = recording; this.capCut = capCut; this.leadSpoken = leadSpoken;
        }
    }

    private static final int REMEMBERED = 64;
    private final ArrayDeque<Part> parts = new ArrayDeque<>();
    private final ArrayDeque<Integer> answered = new ArrayDeque<>();
    private int lost, twice, unknown;

    /** @param recording the recording's id for its last part, minus the id for a part cut off while it goes on */
    public synchronized void handed(int utterance, int recording, boolean capCut, boolean leadSpoken) {
        parts.addLast(new Part(utterance, recording, capCut, leadSpoken));
    }

    /**
     * The part an answer belongs to; null: none waits for it (answered already, or never handed on here). The parts
     * before it are given up as lost and counted in it.
     */
    public synchronized Part answered(int utterance) {
        if (utterance == 0) return note(parts.pollFirst());
        Part found = null;
        int before = 0;
        for (Part p : parts) {
            if (p.utterance == utterance) { found = p; break; }
            before++;
        }
        if (found == null) {
            if (answered.contains(utterance)) twice++; else unknown++;
            return null;
        }
        for (int i = 0; i < before; i++) parts.pollFirst();
        parts.pollFirst();
        found.lost = before;
        lost += before;
        return note(found);
    }

    private Part note(Part p) {
        if (p == null) { unknown++; return null; }
        if (p.utterance != 0) answered.addLast(p.utterance);
        while (answered.size() > REMEMBERED) answered.pollFirst();
        return p;
    }

    public synchronized boolean isEmpty() { return parts.isEmpty(); }

    /** whether a part of this recording (the id, or minus the id) waits for its answer */
    public synchronized boolean waits(int recording) {
        for (Part p : parts) if (p.recording == recording) return true;
        return false;
    }

    /** the counts so far, for the log */
    public synchronized String counts() { return "lost " + lost + ", answered twice " + twice + ", unknown " + unknown; }
}
