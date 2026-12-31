package nie.translator.rtranslator.jane;

/** Plain Java, run by the release workflow: what is wrong with a marked translation, and where it stands. The sentences are made up. */
public class ReviewReasonTest {
    private static int failed = 0;

    private static void eq(String got, String want, String what) {
        boolean ok = want.equals(got);
        if (!ok) failed++;
        System.out.println((ok ? "ok   " : "FAIL ") + what + (ok ? "" : ": got <" + got + "> want <" + want + ">"));
    }

    private static String show(String src, String tgt, String text, String out) {
        ReviewReason r = ReviewReason.of(src, tgt, text, out);
        return r == null ? "none" : r.kind + "|" + part(text, r.source) + "|" + part(out, r.target);
    }

    private static String part(String s, int[] at) {
        return at == null ? "-" : s.substring(at[0], at[1]);
    }

    public static void main(String[] args) throws Exception {
        eq(show("ja", "ne", "食後の薬を2錠飲みました。", "खानापछिको औषधि 2 दिन खानुभयो।"), "NUMBER|2錠|2 दिन", "tablets as days, Nepali");
        eq(show("ja", "vi", "食後の薬を２錠飲みました。", "Đã uống thuốc sau ăn 2 ngày."), "NUMBER|２錠|2 ngày", "tablets as days, Vietnamese; full-width digits");
        eq(show("ja", "vi", "1日2回、2錠ずつ飲みます。", "Uống ngày 2 lần, mỗi lần 2 ngày."), "NUMBER|2錠|2 ngày", "the same number twice: the wrong one is shown");
        eq(show("ja", "ne", "食後の薬を2錠飲みました。", "खानापछिको औषधि 2 चक्की खानुभयो।"), "none", "right, Nepali");
        eq(show("ja", "vi", "右腕では血圧を測らないでください。", "Hãy đo huyết áp ở tay phải."), "NOT|測らないで|-", "a lost not, Vietnamese");
        eq(show("ja", "ne", "右腕では血圧を測らないでください。", "दाहिने हातमा रक्तचाप नाप्नुहोस्।"), "NOT|測らないで|-", "a lost not, Nepali");
        eq(show("ja", "vi", "右腕では血圧を測らないでください。", "Đừng đo huyết áp ở tay phải."), "none", "right, Vietnamese");
        eq(show("ja", "ne", "150ml飲みました。", "पानी पिउनुभयो।"), "NUMBER|150ml|-", "a number that is not there");
        eq(ReviewReason.marked("ja", "vi", "お茶を飲みました。", "Đã uống trà.").kind.toString(), "OTHER", "marked for something these checks do not see");
        eq(show("ja", "ne", "", "x"), "none", "nothing said");
        eq(show("ne", "ja", "मेरो तलब अठार मान हो।", "私の給料は18万円です。"), "none", "right, an amount said in words: read as the translator reads it");
        eq(show("ne", "ja", "प्रेसर डेढ सय बाइ एक सय दुई छ।", "血圧は150/102です。"), "none", "right, a blood pressure said in words");
        eq(show("ne", "ja", "प्रेसर डेढ सय बाइ एक सय दुई छ।", "血圧は100/52です。"), "NUMBER|-|100", "another blood pressure");
        eq(show("ne", "ja", "मेरो तलब अठार मान हो।", "私の給料は1800円です。"), "NUMBER|-|1800", "another amount");

        //訳し直す: the first drawn translation without a fault, never one with it
        final String[] drawn = {"खानापछिको औषधि 2 दिन खानुभयो।", "खानापछिको औषधि 2 दिन खानुभएको छ।", "खानापछिको औषधि 2 चक्की खानुभयो।"};
        String ja = "食後の薬を2錠飲みました。";
        Alternatives.Model model = new Alternatives.Model() {
            @Override public String complete(String prompt, int maxTokens, float temperature, long seed) { return temperature > 0 ? drawn[(int) seed - 1] : ja; }
            @Override public float score(String prompt, String text) { return Float.NaN; }
        };
        eq(Alternatives.again(model, "ja", "ne", ja, ja, new java.util.ArrayList<>(), drawn[0], null), drawn[2], "translated again: the right one");
        drawn[2] = drawn[1];
        eq(Alternatives.again(model, "ja", "ne", ja, ja, new java.util.ArrayList<>(), drawn[0], null), "", "translated again: none is right");
        System.out.println(failed == 0 ? "ReviewReasonTest: all passed" : "ReviewReasonTest: " + failed + " failed");
        if (failed > 0) System.exit(1);
    }
}
