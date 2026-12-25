package nie.translator.rtranslator.tools;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/**
 * Settings, "speed measurement" (docs/CONSULT.md 15): how fast translation and recognition run on this phone with each
 * number of CPU threads. This class is the part without Android: which counts are measured in which order, what a count's
 * runs come to, the text shown and kept. The runs themselves: Translator.measureSpeed, Recognizer.measureSpeed.
 */
public final class SpeedBench {
    /** log tag */
    public static final String TAG = "speed_bench";
    /** each count is measured this many times, the counts up, down and up again: a phone that slows down as it warms
     *  does not make the counts measured last look slow */
    public static final int PASSES = 3;
    /** a count this close to the fastest is as good: the fewest threads among those is named */
    static final double AS_GOOD = 1.03;

    /** made-up care sentences (no one's words); two, so that no prompt is the one just before and read from the cache */
    public static final String[] SENTENCES = {
            "今日は天気がいいので、お昼ごはんのあとに、みんなで庭を散歩しましょう。",
            "夜中に二回トイレに起きましたが、朝まで落ち着いて休んでいました。",
    };

    private SpeedBench() {}

    /** one run: {@code item} is the sentence (0 for the audio), units the tokens written (0 for the audio) */
    public static final class Run {
        public final int threads, item;
        public final double firstMs, restMs;   //translation: reading the prompt, writing; recognition: encoder, the rest
        public final long units;

        public Run(int threads, int item, double firstMs, double restMs, long units) {
            this.threads = threads; this.item = item; this.firstMs = firstMs; this.restMs = restMs; this.units = units;
        }

        double ms() { return firstMs + restMs; }
    }

    /** what the runs with one count come to: for each item the middle run, added up */
    public static final class Row {
        public final int threads;
        public final double firstMs, restMs;
        public final long units;

        Row(int threads, double firstMs, double restMs, long units) {
            this.threads = threads; this.firstMs = firstMs; this.restMs = restMs; this.units = units;
        }

        public double ms() { return firstMs + restMs; }
    }

    /** the cores the native workers may run on, from CpuSplit.describe() ("... cores=[2, 3, 4] ..."); 0 when not there */
    public static int cores(String describe) {
        String list = between(describe, "cores=[", "]");
        return list.isEmpty() ? 0 : list.split(",").length;
    }

    /** the threads recognition uses now, from CpuSplit.describe() ("threads=5 ..."); 0 when not there */
    public static int threads(String describe) {
        try {
            return Integer.parseInt(between(describe, "threads=", " "));
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    private static String between(String s, String from, String to) {
        int a = s == null ? -1 : s.indexOf(from);
        if (a < 0) return "";
        int b = s.indexOf(to, a + from.length());
        return b < 0 ? "" : s.substring(a + from.length(), b).trim();
    }

    /** the counts measured: 2 to the number of cores (more threads than cores only wait for each other), and the ones in
     *  use now; 1 only on a phone where nothing else is left */
    public static int[] counts(int cores, int... now) {
        java.util.TreeSet<Integer> c = new java.util.TreeSet<>();
        for (int n = 2; n <= Math.min(cores, 16); n++) c.add(n);
        for (int n : now) if (n > 0) c.add(n);
        if (c.isEmpty()) c.add(1);
        int[] out = new int[c.size()];
        int i = 0;
        for (int n : c) out[i++] = n;
        return out;
    }

    /** the counts in the order of one pass: up, down, up */
    public static int[] order(int[] counts, int pass) {
        int[] o = counts.clone();
        if (pass % 2 == 1) for (int i = 0; i < o.length; i++) o[i] = counts[counts.length - 1 - i];
        return o;
    }

    /** one row for each count, fewest threads first; a count without a run of every item is left out */
    public static List<Row> rows(List<Run> runs) {
        java.util.TreeSet<Integer> threads = new java.util.TreeSet<>(), items = new java.util.TreeSet<>();
        for (Run r : runs) { threads.add(r.threads); items.add(r.item); }
        List<Row> out = new ArrayList<>();
        for (int t : threads) {
            double first = 0, rest = 0;
            long units = 0;
            boolean whole = true;
            for (int item : items) {
                List<Run> of = new ArrayList<>();
                for (Run r : runs) if (r.threads == t && r.item == item) of.add(r);
                if (of.isEmpty()) { whole = false; break; }
                of.sort((a, b) -> Double.compare(a.ms(), b.ms()));
                Run middle = of.get((of.size() - 1) / 2);
                first += middle.firstMs;
                rest += middle.restMs;
                units += middle.units;
            }
            if (whole) out.add(new Row(t, first, rest, units));
        }
        return out;
    }

    /** the fewest threads that are as good as the fastest (within 3%); null without rows */
    public static Row best(List<Row> rows) {
        double fastest = Double.MAX_VALUE;
        for (Row r : rows) fastest = Math.min(fastest, r.ms());
        for (Row r : rows) if (r.ms() <= fastest * AS_GOOD) return r;
        return null;
    }

    /**
     * One table, in Japanese as the log screen is.
     * @param translation milliseconds per token written, else the times real time ({@code audioMs} of sound)
     */
    public static String table(String title, List<Row> rows, int now, boolean translation, int audioMs) {
        StringBuilder sb = new StringBuilder("■ ").append(title).append('\n');
        if (rows.isEmpty()) return sb.append("測れませんでした\n").toString();
        Row current = null;
        for (Row r : rows) {
            if (r.threads == now) current = r;
            sb.append(r.threads).append(" スレッド：").append(Math.round(r.ms())).append(" ms（");
            if (translation) {
                sb.append("読む ").append(Math.round(r.firstMs)).append("、書く ").append(Math.round(r.restMs));
                if (r.units > 0) sb.append("、1語 ").append(one(r.restMs / r.units));
            } else {
                sb.append("音 1 秒に ").append(Math.round(r.ms() * 1000 / Math.max(1, audioMs)));
            }
            sb.append("）").append(r.threads == now ? " ← 今" : "").append('\n');
        }
        Row best = best(rows);
        sb.append("目安：").append(best.threads).append(" スレッド");
        if (current != null) {
            long pct = Math.round(100 * (current.ms() - best.ms()) / current.ms());
            if (best.threads == current.threads) sb.append("（今のまま）");
            else if (pct > 0) sb.append("（今より ").append(pct).append("% 短い）");
            else sb.append("（今とほぼ同じ速さで、スレッドが").append(best.threads < current.threads ? "少ない" : "多い").append("）");
        }
        return sb.append('\n').toString();
    }

    private static String one(double v) { return String.format(Locale.ROOT, "%.1f", v); }

    /**
     * Five seconds that sound like a voice (16 kHz): a pitch that moves, two moving resonances, syllables and short
     * pauses. The same on every phone and no one's recording. The recognisers' encoder takes as long for it as for
     * speech; few or no words are written, so the small part of the time spent on writing them is not measured.
     */
    public static float[] voice(int millis) {
        int rate = 16000, n = rate / 1000 * millis;
        float[] out = new float[n];
        double phase = 0;
        for (int i = 0; i < n; i++) {
            double t = i / (double) rate;
            double syllable = Math.max(0, Math.sin(2 * Math.PI * 2.5 * t));   //5 half waves in 2 s: sound, pause, sound
            double pitch = 140 + 25 * Math.sin(2 * Math.PI * 0.7 * t);
            phase += 2 * Math.PI * pitch / rate;
            double f1 = 500 + 250 * Math.sin(2 * Math.PI * 1.3 * t), f2 = 1500 + 500 * Math.sin(2 * Math.PI * 0.9 * t);
            double s = 0;
            for (int h = 1; h <= 20; h++) {
                double f = h * pitch;
                s += Math.sin(h * phase) * (1 / (1 + sq((f - f1) / 120)) + 0.5 / (1 + sq((f - f2) / 160)));
            }
            out[i] = (float) (0.08 * Math.sqrt(syllable) * s);
        }
        return out;
    }

    private static double sq(double v) { return v * v; }

    /** the kept results with a new one in front, the newest {@code keep} */
    public static String kept(String before, String result, int keep) {
        List<String> all = new ArrayList<>();
        all.add(result.trim());
        if (before != null && !before.trim().isEmpty()) all.addAll(Arrays.asList(before.trim().split("\n\n=====\n\n")));
        return String.join("\n\n=====\n\n", all.subList(0, Math.min(keep, all.size()))) + "\n";
    }

    /** the newest of the kept results; "" without any */
    public static String newest(String kept) {
        return kept == null ? "" : kept.split("\n\n=====\n\n")[0].trim();
    }
}
