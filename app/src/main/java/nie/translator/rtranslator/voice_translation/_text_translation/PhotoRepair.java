package nie.translator.rtranslator.voice_translation._text_translation;

import java.util.ArrayList;
import java.util.List;

/**
 * What {@link PhotoFix}, {@link PhotoSecond} and {@link PhotoShapes} take and give, as text for the same rules in Rust
 * (magi-text src/photo; no Android class: tested on the desk).
 */
final class PhotoRepair {
    private PhotoRepair() {}

    private static final String FIELD = "\u001f", ROW = "\u001e";

    static String candidates(List<PhotoFix.Candidate> of) {
        List<String> rows = new ArrayList<>();
        for (PhotoFix.Candidate c : of)
            rows.add(String.join(FIELD, String.valueOf(c.start), c.before, c.after, c.shownBefore, c.shownAfter, c.number ? "1" : "0", String.valueOf(c.head)));
        return String.join(ROW, rows);
    }

    static List<PhotoFix.Candidate> readCandidates(String s) {
        List<PhotoFix.Candidate> out = new ArrayList<>();
        if (s.isEmpty()) return out;
        for (String row : s.split(ROW, -1)) {
            String[] f = row.split(FIELD, -1);
            out.add(new PhotoFix.Candidate(Integer.parseInt(f[0]), f[1], f[2], f[3], f[4], f[5].equals("1"), Integer.parseInt(f[6])));
        }
        return out;
    }

    static String chars(List<PhotoFix.Char> chars) {
        StringBuilder b = new StringBuilder();
        for (PhotoFix.Char c : chars) {
            if (b.length() > 0) b.append(ROW);
            b.append(c.text).append(FIELD).append(c.line).append(FIELD).append(Float.floatToIntBits(c.sure));
        }
        return b.toString();
    }

    /** the second reading of each row, "+" before it, "-" where there is none */
    static String reads(String[] reads) {
        String[] out = new String[reads.length];
        for (int i = 0; i < out.length; i++) out[i] = reads[i] == null ? "-" : "+" + reads[i];
        return String.join(ROW, out);
    }

    /** "1" when the questions leave out the end of the text, then each question */
    static String chunks(List<PhotoFix.Chunk> chunks, boolean cutShort) {
        StringBuilder b = new StringBuilder(cutShort ? "1" : "");
        for (PhotoFix.Chunk c : chunks) b.append(ROW).append(c.from).append(FIELD).append(c.to).append(FIELD).append(c.chars).append(FIELD).append(c.prompt);
        return b.toString();
    }

    static List<PhotoFix.Chunk> readChunks(String s) {
        List<PhotoFix.Chunk> out = new ArrayList<>();
        String[] rows = s.split(ROW, -1);
        for (int i = 1; i < rows.length; i++) {
            String[] f = rows[i].split(FIELD, -1);
            out.add(new PhotoFix.Chunk(Integer.parseInt(f[0]), Integer.parseInt(f[1]), f[3], Integer.parseInt(f[2])));
        }
        return out;
    }

    static boolean cutShort(String s) {
        return s.startsWith("1");
    }
}
