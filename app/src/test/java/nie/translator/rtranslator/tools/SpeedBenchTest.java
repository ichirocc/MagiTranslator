package nie.translator.rtranslator.tools;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** The Android-free part of the speed measurement (magi.488). */
public class SpeedBenchTest {
    static int failures = 0;
    static void check(boolean ok, String what) { if (!ok) { failures++; System.out.println("FAIL " + what); } else System.out.println("ok   " + what); }

    static SpeedBench.Run run(int threads, int item, double first, double rest) { return new SpeedBench.Run(threads, item, first, rest, 20); }

    public static void main(String[] a) {
        String d = "threads=5 cores=[2, 3, 4, 5, 6, 7] (preset 0) smallMThreads=0 adaptiveShare=false cpus=8 split=off";
        check(SpeedBench.cores(d) == 6 && SpeedBench.threads(d) == 5, "cores and threads read from the CPU line");
        check(SpeedBench.cores("n/a") == 0 && SpeedBench.threads("n/a") == 0 && SpeedBench.cores(null) == 0
                && SpeedBench.cores("threads=3 cores=[] (preset 0)") == 0, "no CPU line: 0");

        check(Arrays.equals(SpeedBench.counts(6, 5), new int[]{2, 3, 4, 5, 6}), "2 to the number of cores");
        check(Arrays.equals(SpeedBench.counts(4, 8), new int[]{2, 3, 4, 8}), "the count in use is measured too");
        check(Arrays.equals(SpeedBench.counts(1), new int[]{1}) && Arrays.equals(SpeedBench.counts(1, 1), new int[]{1}), "one core");
        int[] c = {2, 3, 4};
        check(Arrays.equals(SpeedBench.order(c, 0), c) && Arrays.equals(SpeedBench.order(c, 1), new int[]{4, 3, 2})
                && Arrays.equals(SpeedBench.order(c, 2), c) && c[0] == 2, "up, down, up");

        List<SpeedBench.Run> runs = new ArrayList<>();
        for (double[] r : new double[][]{{2, 300}, {2, 900}, {2, 310}, {4, 200}, {4, 190}, {4, 210}, {5, 198}, {5, 196}, {5, 250}})
            for (int item = 0; item < 2; item++) runs.add(run((int) r[0], item, 10, r[1]));
        runs.add(run(6, 0, 1, 1));   //stopped before its second sentence
        List<SpeedBench.Row> rows = SpeedBench.rows(runs);
        check(rows.size() == 3 && rows.get(0).threads == 2 && rows.get(0).ms() == 640 && rows.get(0).units == 40,
                "the middle run of each sentence, added up; one slow run does not count, a count without every sentence is left out");
        check(SpeedBench.best(rows).threads == 4, "4 threads are within 3% of 5: the fewer are named");
        String t = SpeedBench.table("翻訳", rows, 5, true, 0);
        System.out.println(t);
        check(t.contains("5 スレッド：416 ms（読む 20、書く 396、1語 9.9） ← 今") && t.contains("目安：4 スレッド（今とほぼ同じ速さで、スレッドが少ない）"), "translation table");
        t = SpeedBench.table("聞き取り", rows, 2, false, 5000);
        System.out.println(t);
        check(t.contains("2 スレッド：640 ms（音 1 秒に 128） ← 今") && t.contains("（今より 34% 短い）"), "recognition table");
        check(SpeedBench.table("聞き取り", rows, 4, false, 5000).contains("目安：4 スレッド（今のまま）"), "the count in use is the one named");
        check(SpeedBench.best(new ArrayList<>()) == null && SpeedBench.table("聞き取り", new ArrayList<>(), 0, false, 5000).contains("測れませんでした"), "nothing measured");

        float[] v = SpeedBench.voice(5000);
        double peak = 0, sum = 0;
        for (float x : v) { peak = Math.max(peak, Math.abs(x)); sum += x * x; }
        double rms = Math.sqrt(sum / v.length);
        check(v.length == 80000 && peak < 1 && rms > 0.02, "5 s of sound at 16 kHz, not clipped, not silent: peak " + peak + " rms " + rms);
        check(Arrays.equals(v, SpeedBench.voice(5000)), "the same every time");

        String kept = "";
        for (int i = 1; i <= 7; i++) kept = SpeedBench.kept(kept, "result " + i + "\n\nline", 5);
        check(SpeedBench.newest(kept).equals("result 7\n\nline") && kept.contains("result 3") && !kept.contains("result 2"), "the newest 5 results are kept");
        check(SpeedBench.newest("").isEmpty() && SpeedBench.newest(null).isEmpty(), "none kept");
        check(!SpeedBench.SENTENCES[0].equals(SpeedBench.SENTENCES[1]), "two sentences");

        System.out.println(failures == 0 ? "ALL PASSED" : failures + " FAILED");
        if (failures > 0) System.exit(1);
    }
}
