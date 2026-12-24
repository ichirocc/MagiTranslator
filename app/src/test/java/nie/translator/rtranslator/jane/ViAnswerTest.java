package nie.translator.rtranslator.jane;

import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;

/** Plain Java, run by the release workflow: a short Japanese answer to a question asked in Vietnamese (ja -> vi). Argument: phrases_ja_vi.tsv */
public class ViAnswerTest {
    static int failures = 0;
    static void yes(boolean ok, String what) { System.out.println((ok ? "ok   " : "FAIL ") + what); if (!ok) failures++; }

    static ViAnswer.Reading after(String question, String answer) {
        ViAnswer a = new ViAnswer();
        a.asked(question, 1000, a.conversation());
        return a.read(answer, 1, 2000);
    }

    public static void main(String[] args) throws Exception {
        JaAnswer.Kind none = JaAnswer.Kind.NONE, decline = JaAnswer.Kind.DECLINE, consent = JaAnswer.Kind.CONSENT;
        // the question decides
        ViAnswer.Reading r = after("手伝いましょうか？", "いいです。");
        yes(r.kind == decline && r.text.equals(JaAnswer.DECLINE_TEXT), "offer, いいです -> decline written out");
        r = after("これを使ってもいいですか？", "いいです");
        yes(r.kind == consent && r.text.equals(JaAnswer.CONSENT_TEXT), "permission, いいです -> consent written out");
        // everything else reaches the models as it was said
        for (String[] c : new String[][]{{"どこに行きますか？", "いいです。"}, {"手伝いましょうか？", "お願いします。"}, {"手伝います。", "いいです。"},
                {"まだ終わっていませんか？", "はい。"}, {"明日できますか？", "ちょっと…"}}) {
            r = after(c[0], c[1]);
            yes(r.kind == none && r.text.equals(c[1]), "unchanged: " + c[0] + " / " + c[1]);
        }
        // the rewrites for Vietnamese leave the written-out sentences as they are
        for (String s : new String[]{JaAnswer.DECLINE_TEXT, JaAnswer.CONSENT_TEXT}) yes(JaNumberPhrases.forVietnamese(s).equals(s), "forVietnamese keeps " + s);

        // the question is used up, but a correction of the same utterance (the same result ID) reads it again
        ViAnswer a = new ViAnswer();
        a.asked("手伝いましょうか？", 1000, a.conversation());
        yes(a.read("いいです", 7, 2000).kind == decline && a.read("いいです", 7, 2100).kind == decline, "same result ID: read again");
        yes(a.read("いいです", 8, 2200).kind == none && a.read("いいです", 7, 2300).kind == none, "next utterance: used up");
        a.asked("手伝いましょうか？", 1000, a.conversation());
        a.read("少し待って。", 9, 1100);
        yes(a.read("いいです", 10, 1200).kind == none, "used up by another utterance");
        a.asked("手伝いましょうか？", 1000, a.conversation());
        a.asked("ありがとうございます。", 1100, a.conversation());
        yes(a.read("いいです", 11, 1200).kind == none, "a later statement replaces the question");
        a.asked("手伝いましょうか？", 1000, a.conversation());
        yes(a.read("いいです", 12, 1001 + PlamoTranslator.HISTORY_IDLE_MS).kind == none, "an old question is forgotten");
        a.asked("手伝いましょうか？", 1000, a.conversation());
        a.clear();
        yes(a.read("いいです", 13, 1100).kind == none, "new conversation");
        long before = a.conversation();
        a.clear();
        a.asked("手伝いましょうか？", 1000, before);
        yes(a.read("いいです", 14, 1100).kind == none, "cleared while the question was translated");

        // a reversed translation is replaced by the phrase table's sentence, a right one is never touched
        ViPhrases p;
        try (InputStreamReader in = new InputStreamReader(Files.newInputStream(Paths.get(args[0])), StandardCharsets.UTF_8)) { p = ViPhrases.load(in); }
        for (String vi : new String[]{"Vâng.", "Được ạ.", "Dạ vâng.", "Vâng, nhờ anh."})
            yes(ViAnswer.checked(decline, vi, p::lookupJaVi).equals("Không cần thiết"), "decline as a yes replaced: " + vi);
        for (String vi : new String[]{"Không được.", "Không, cảm ơn.", "Đừng dùng."})
            yes(ViAnswer.checked(consent, vi, p::lookupJaVi).equals("Không có vấn đề gì"), "consent as a refusal replaced: " + vi);
        for (String vi : new String[]{"Không sao, không cần đâu.", "Tôi ổn, không cần thiết.", "Được rồi, cảm ơn."})
            yes(ViAnswer.checked(decline, vi, p::lookupJaVi).equals(vi), "decline kept: " + vi);
        for (String vi : new String[]{"Vâng, không có vấn đề gì.", "Vâng, không sao đâu ạ.", "Được ạ."})
            yes(ViAnswer.checked(consent, vi, p::lookupJaVi).equals(vi), "consent kept: " + vi);
        yes(ViAnswer.checked(none, "Vâng.", p::lookupJaVi).equals("Vâng."), "no question: any answer kept");
        yes(ViAnswer.checked(decline, null, p::lookupJaVi) == null && ViAnswer.checked(decline, "", p::lookupJaVi).isEmpty(), "no translation stays a failure");
        // the table's row missing or itself the wrong way round
        yes(ViAnswer.checked(decline, "Vâng.", null).equals("Không cần thiết") && ViAnswer.checked(decline, "Vâng.", s -> "Được").equals("Không cần thiết"), "phrase row unusable");

        System.setProperty("jane.viAnswer", "false");
        yes(after("手伝いましょうか？", "いいです。").kind == none, "switched off");
        System.clearProperty("jane.viAnswer");
        System.out.println(failures == 0 ? "ViAnswerTest: all passed" : "ViAnswerTest: " + failures + " failure(s)");
        if (failures > 0) System.exit(1);
    }
}
