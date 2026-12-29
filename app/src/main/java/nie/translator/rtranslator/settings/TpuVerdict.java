package nie.translator.rtranslator.settings;

import java.util.ArrayList;
import java.util.List;

/**
 * Whether the Japanese encoder on the TPU may be used for hearing, from the numbers of one measurement (12-29): the lines
 * were set before any phone had measured it. Plain Java, so the desk tests run it. A number below 0 was not measured.
 */
final class TpuVerdict {
    static final long RUN_MS = 300, OPEN_MS = 60_000, REOPEN_MS = 5_000, HELD_MB = 1536, PEAK_MB = 3072;

    private static final String PASS = "判定: 合格。";

    private TpuVerdict() {}

    static boolean passed(String verdict) { return verdict.startsWith(PASS); }

    /** same / clips: texts equal to the CPU's; heldMb: memory taken while the model is open; peakMb: at most, on the way */
    static String hearing(int same, int clips, long runMs, long openMs, long reopenMs, long heldMb, long peakMb) {
        List<String> bad = new ArrayList<>(), unknown = new ArrayList<>();
        if (clips <= 0) unknown.add("文字");
        else if (same < clips) bad.add("文字が違う声が " + (clips - same) + " 本");
        over(bad, unknown, "10 秒の音にかかる時間", runMs, RUN_MS, "ms");
        over(bad, unknown, "開く時間", openMs, OPEN_MS, "ms");
        over(bad, unknown, "開き直す時間", reopenMs, REOPEN_MS, "ms");
        over(bad, unknown, "使い続けるメモリ", heldMb, HELD_MB, "MB");
        over(bad, unknown, "いちばん多いときのメモリ", peakMb, PEAK_MB, "MB");
        if (!bad.isEmpty()) return "判定: まだ使えません（" + String.join("、", bad) + "）。この結果を貼ってください";
        if (!unknown.isEmpty()) return "判定: 決められません（" + String.join("、", unknown) + "を測れませんでした）。この結果を貼ってください";
        return PASS + "「日本語・ネパール語の聞き取りを TPU で動かす（試）」をオンにして試せます";
    }

    private static void over(List<String> bad, List<String> unknown, String what, long got, long line, String unit) {
        if (got < 0) unknown.add(what);
        else if (got > line) bad.add(what + " " + got + " " + unit + "（上限 " + line + "）");
    }

    /**
     * Memory the model holds, MB, from {resident, highest resident, graphics, free in the phone} before and after: the
     * TPU's own share may show only in what the phone has left, so the larger of the two counts.
     */
    static long held(long[] before, long[] after) {
        if (before[0] < 0 || after[0] < 0) return -1;
        long own = after[0] - before[0] + Math.max(0, after[2]) - Math.max(0, before[2]);
        long phone = before[3] < 0 || after[3] < 0 ? 0 : before[3] - after[3];
        return Math.max(0, Math.max(own, phone));
    }

    /** the highest point above the start, MB; when an earlier peak of the app was higher, only what is held is known */
    static long peak(long[] before, long[] after) {
        long held = held(before, after);
        if (held < 0 || before[1] < 0 || after[1] < 0) return -1;
        return after[1] > before[1] ? Math.max(held, after[1] - before[0]) : held;
    }
}
