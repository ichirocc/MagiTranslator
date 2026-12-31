package nie.translator.rtranslator.voice_translation._text_translation;

import java.util.List;

/** A sentence of a photo that a few letters keep from being a phrase of the books. */
public class PhotoPhrasesTest {
    private static int failed = 0;
    private static final List<String> BOOKS = List.of("家族へすぐに連絡してください", "決めずに、管理者へ相談してください。", "窓を閉めないでください", "窓を開けてください", "右の棚を片付けてください", "二人で介助してください",
            "看護師に報告してください", "日誌に名前を書かないでください", "お風呂に入れますか？", "明日は晴れますか", "スプーンを正面から入れてください", "十分に休んでください", "お茶です");

    private static void eq(String text, String want, String what) {
        StringBuilder b = new StringBuilder();
        String fixed = text;
        List<PhotoFix.Candidate> found = PhotoPhrases.find(text, BOOKS);
        for (int i = found.size() - 1; i >= 0; i--) {
            PhotoFix.Candidate c = found.get(i);
            if (!text.startsWith(c.before, c.start) || !c.shownBefore.startsWith(c.before, c.head) || !c.shownAfter.startsWith(c.after, c.head)) b.append("[place]");
            fixed = fixed.substring(0, c.start) + c.after + fixed.substring(c.start + c.before.length());
        }
        String got = found.isEmpty() ? "-" : b + fixed;
        boolean ok = want.equals(got);
        if (!ok) failed++;
        System.out.println((ok ? "ok   " : "FAIL ") + what + (ok ? "" : ": got <" + got + "> want <" + want + ">"));
    }

    public static void main(String[] args) {
        eq("家族へすくに連絡してくたさい", "家族へすぐに連絡してください", "voiced marks");
        eq("・決めすに管理者～相談してください。\n□ 家族へすぐ連絡しください", "・決めずに、管理者へ相談してください。\n□ 家族へすぐに連絡してください", "a lost not, letters lost, marks of items");
        eq("お茶です。看護師に報してください", "お茶です。看護師に報告してください", "the second sentence of a line");
        eq("右の柵を片付けてください", "右の棚を片付けてください", "a kanji of its shape");
        eq("看護師に報告してください\nお荼です", "-", "a phrase as it is, a sentence too short to tell");
        eq("左の棚を片付けてください\n一人で介助してください\n施設長に報告してください", "-", "another side, number, person");
        eq("日誌に名前を書いてください\n窓を閉めてください\nお風呂に入れます", "-", "a not or a question is never put in");
        eq("明日は晴れますが\n看護師に報告してください、必ず", "-", "が is not made a question, other words");
        eq("", "-", "nothing");
        if (failed > 0) throw new AssertionError(failed + " failed");
    }
}
