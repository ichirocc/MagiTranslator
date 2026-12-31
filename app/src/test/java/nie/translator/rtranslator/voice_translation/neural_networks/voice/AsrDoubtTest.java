package nie.translator.rtranslator.voice_translation.neural_networks.voice;

/** Plain Java: the rule and the marks of AsrDoubt. The sentences are made up. */
public class AsrDoubtTest {
    static int fail = 0;

    static void check(boolean ok, String what) {
        System.out.println((ok ? "ok   " : "FAIL ") + what);
        if (!ok) fail++;
    }

    static void nepali() {
        String one = "किताब", more = "भोलि बिहान सबै जना भान्सामा आउनुहोस्";
        check(AsrDoubt.words(" ठूलो  किताब। ") == 2 && AsrDoubt.words("") == 0 && AsrDoubt.words(null) == 0, "ne: words counted");
        check(AsrDoubt.marksNepali(one, -0.6, -0.5) && !AsrDoubt.marksNepali(one, -0.5, -0.5), "ne: one word, both together under -0.8");
        check(AsrDoubt.marksNepali(more, -0.45, -0.4) && !AsrDoubt.marksNepali(more, -0.4, -0.4), "ne: longer, under -0.6");
        check(!AsrDoubt.marksNepali(one, -3, Double.NaN) && !AsrDoubt.skipsNepali(one, -3, Double.NaN) && !AsrDoubt.marksNepali("", -3, -3), "ne: CTC head not known, or nothing written: left alone");
        check(AsrDoubt.skipsNepali(one, -0.8, -1) && !AsrDoubt.skipsNepali(one, -0.7, -1) && !AsrDoubt.skipsNepali(more, -3, -3), "ne: one or two words under -1.2 are not translated");
        for (String t : new String[]{"पाँच", "औषधि", "छैन", "मद्दत", "नखानुहोस्", "सास"})
            check(!AsrDoubt.skipsNepali(t, -3, -3) && AsrDoubt.marksNepali(t, -3, -3), "ne: marked, translated all the same: " + t);
        AsrDoubt.recordNepali(one, -0.8, -1);
        check(AsrDoubt.isMarked("किताब।") && !AsrDoubt.isMarked("यो मेरो किताब हो"), "ne: a short mark is known only as a whole");
        check(AsrDoubt.takeSkip("किताब।") && !AsrDoubt.takeSkip(one) && !AsrDoubt.takeSkip(null) && AsrDoubt.isMarked(one), "ne: left out once, the mark stays");
        AsrDoubt.recordNepali(one, -0.8, -1);
        AsrDoubt.recordNepali(one, -0.1, -0.1);
        check(!AsrDoubt.isMarked(one) && !AsrDoubt.takeSkip(one), "ne: heard well afterwards: both go");
        AsrDoubt.recordNepali(more, -0.6, -0.5);
        check(AsrDoubt.isMarked(more) && !AsrDoubt.takeSkip(more), "ne: a longer one is marked only");
    }

    static void vietnamese() {
        String one = "Đây", more = "Mẹ tính cho các con rõ ràng để con biết";
        check(AsrDoubt.marksVietnamese(one, -0.51) && !AsrDoubt.marksVietnamese(one, -0.5) && !AsrDoubt.marksVietnamese("", -3), "vi: under -0.5");
        AsrDoubt.recordVietnamese(one, -1.2);
        check(AsrDoubt.isMarked("Đây.") && !AsrDoubt.isMarked("Thuốc của bà đây") && !AsrDoubt.takeSkip(one), "vi: a short mark is known only as a whole, and translated");
        AsrDoubt.recordVietnamese(one, -0.1);
        check(!AsrDoubt.isMarked(one), "vi: heard well afterwards: the mark goes");
        AsrDoubt.recordVietnamese(more, -0.15);
        check(!AsrDoubt.isMarked(more), "vi: a sure sentence is not marked");
        AsrDoubt.recordVietnamese(more, -0.75);
        check(AsrDoubt.isMarked(more), "vi: an unsure one is");
    }

    public static void main(String[] a) {
        String s = "明日の朝は八時に食堂へ集まってください。";
        check(!AsrDoubt.doubtful(s, -0.05, -0.2), "both sure: not marked");
        check(AsrDoubt.doubtful(s, -0.2, -0.6), "a sure score, the CTC head unsure: marked");
        check(!AsrDoubt.doubtful(s, -0.2, -0.3), "a sure score, the CTC head fairly sure: not marked");
        check(AsrDoubt.doubtful(s, -0.31, -0.01), "an unsure score alone: marked");
        check(!AsrDoubt.doubtful(s, -0.2, Double.NaN) && AsrDoubt.doubtful(s, -0.5, Double.NaN), "CTC head not known: the score decides");
        check(AsrDoubt.marks("青い机。", -0.64, -1.19) && !AsrDoubt.marks("はい。", -0.1, -0.3) && !AsrDoubt.marks("あ", -2, -3), "short: only far under");
        check(AsrDoubt.marks("トントントントントン。", -0.05, -0.1) && !AsrDoubt.marks("はいはいはい。", -0.05, -0.1) && !AsrDoubt.oneOverAndOver(null), "one word four times or more");
        check(AsrDoubt.marks(s, -0.2, -0.6) && !AsrDoubt.marks(s, -0.05, -0.2), "longer ones as before");
        check(AsrDoubt.wellHeard("今日はいい天気", -0.05, -0.38) && !AsrDoubt.wellHeard("今日はいい天気", -0.05, Double.NaN) && !AsrDoubt.wellHeard("今日はいい天気", -0.05, -0.41)
                && !AsrDoubt.wellHeard("こんこん。", -0.13, -0.13) && !AsrDoubt.wellHeard("トントントントン", -0.05, -0.1), "surely spoken");
        check(AsrDoubt.wellHeard(s, -0.2, -0.59) && !AsrDoubt.wellHeard(s, -0.2, -0.61) && !AsrDoubt.wellHeard(s, -0.31, -0.5)
                && AsrDoubt.marks(s, -0.01, -0.41) && !AsrDoubt.marks(s, -0.01, -0.39), "a long one needs less, and is marked");
        check(!AsrDoubt.doubtful("そうですね。", -0.9, -3) && !AsrDoubt.doubtful("", -0.9, -3) && !AsrDoubt.doubtful(null, -0.9, -3), "short, empty, null: left alone");

        AsrDoubt.clear();
        check(!AsrDoubt.isMarked(s) && !AsrDoubt.isMarked(null), "nothing marked");
        AsrDoubt.record(s, true);
        check(AsrDoubt.isMarked(s), "marked");
        check(AsrDoubt.isMarked("明日の朝は8時に食堂へ集まってください"), "still marked with a word put right");
        check(AsrDoubt.isMarked("おはようございます。" + s + "お願いします。"), "marked inside a longer row");
        check(!AsrDoubt.isMarked("夕方の五時に玄関で待っていてください。"), "another sentence is not");
        check(!AsrDoubt.isMarked("食堂へ"), "a piece of it is not");
        AsrDoubt.record(s, false);
        check(!AsrDoubt.isMarked(s), "heard well afterwards: the mark goes");
        AsrDoubt.record(s, true);
        for (int i = 0; i < 40; i++) AsrDoubt.record("" + (char) (0x4E00 + 3 * i) + (char) (0x5E00 + 3 * i) + (char) (0x6E00 + 3 * i), true);
        check(!AsrDoubt.isMarked(s), "only the latest are kept");
        AsrDoubt.clear();
        nepali();
        AsrDoubt.clear();
        vietnamese();
        AsrDoubt.clear();
        if (fail > 0) { System.out.println(fail + " FAILED"); System.exit(1); }
        System.out.println("AsrDoubtTest: all passed");
    }
}
