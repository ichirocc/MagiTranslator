package nie.translator.rtranslator.voice_translation.neural_networks.voice;

import java.util.ArrayList;
import java.util.List;

/**
 * Two people speak at once: the Japanese model writes one of them and leaves the other out. The loudest two seconds of the
 * part, heard alone, often hold that other voice. What such a window says and the whole part did not is a second row, always
 * with the mark "please check".
 *
 * Desk, fixed before the count (180 overlaps of public voices): 22 right, 1 wrong; 368 parts of one voice, in quiet, noise and
 * music: none added; a Nepali or Vietnamese voice over a Japanese one (144): none added. About 15% of the lost voices come
 * back. All windows instead of two, or both packed into one hearing, were worse. Plain Java, tested without the device.
 */
final class SecondVoice {
    static final int RATE = 16000, WINDOW = 2 * RATE, STEP = RATE, FRAME = RATE / 50;
    static final int MOST_WINDOWS = 2, MIN_LETTERS = 4;
    /** the share of its letters the whole text may hold, and another window's text; how sure the CTC head must be */
    static final double IN_WHOLE = 0.4, IN_OTHER = 0.5, SURE = -0.15;

    /** where the windows begin, in the order of time; none for a part that is one window itself */
    static int[] windows(float[] audio) {
        if (audio == null || audio.length <= WINDOW) return new int[0];
        List<Integer> starts = new ArrayList<>();
        for (int at = 0; at < audio.length - STEP; at += STEP) starts.add(at);
        double[] loud = new double[starts.size()];
        for (int i = 0; i < loud.length; i++) loud[i] = loudness(audio, starts.get(i), Math.min(audio.length, starts.get(i) + WINDOW));
        List<Integer> order = new ArrayList<>();
        for (int i = 0; i < loud.length; i++) order.add(i);
        order.sort((a, b) -> Double.compare(loud[b], loud[a]));
        return order.stream().limit(MOST_WINDOWS).mapToInt(starts::get).sorted().toArray();
    }

    static float[] cut(float[] audio, int start) {
        return java.util.Arrays.copyOfRange(audio, start, Math.min(audio.length, start + WINDOW));
    }

    /** of the louder half of its frames: a pause in it does not count */
    static double loudness(float[] audio, int from, int to) {
        int n = Math.max(1, (to - from) / FRAME);
        double[] power = new double[n];
        for (int i = 0; i < n; i++) {
            int a = from + i * FRAME, b = Math.min(to, a + FRAME);
            for (int j = a; j < b; j++) power[i] += (double) audio[j] * audio[j] / (b - a);
        }
        java.util.Arrays.sort(power);
        double sum = 0;
        for (int i = n / 2; i < n; i++) sum += power[i];
        return Math.sqrt(sum / (n - n / 2));
    }

    /** whether the window's text is another voice's: said for sure, and neither in the whole text nor in a row added already */
    static boolean adds(String text, double ctcSure, String whole, List<String> added) {
        String t = bare(text);
        if (t.length() < MIN_LETTERS || !(ctcSure >= SURE) || covered(t, bare(whole)) >= IN_WHOLE) return false;
        for (String a : added) if (covered(t, bare(a)) >= IN_OTHER) return false;
        return true;
    }

    static String bare(String text) { return text == null ? "" : text.replaceAll("[\\p{P}\\p{S}\\p{Z}\\s]", "").toLowerCase(java.util.Locale.ROOT); }

    /** the share of a's letters found in b in the same order, in runs of two or more */
    static double covered(String a, String b) {
        return a.isEmpty() ? 0 : (double) runs(a, 0, a.length(), b, 0, b.length()) / a.length();
    }

    private static int runs(String a, int a0, int a1, String b, int b0, int b1) {
        int best = 0, at = 0, in = 0;
        int[] before = new int[b1 - b0 + 1];
        for (int i = a0; i < a1; i++) {
            int[] now = new int[b1 - b0 + 1];
            for (int j = b0; j < b1; j++) {
                if (a.charAt(i) != b.charAt(j)) continue;
                int run = now[j - b0 + 1] = before[j - b0] + 1;
                if (run > best) { best = run; at = i - run + 1; in = j - run + 1; }
            }
            before = now;
        }
        if (best < 2) return 0;
        return best + runs(a, a0, at, b, b0, in) + runs(a, at + best, a1, b, in + best, b1);
    }

    private SecondVoice() { }
}
