package nie.translator.rtranslator.jane;

import java.util.Collections;
import java.util.List;

/** Plain Java, run by the release workflow: a decline / consent that JaAnswer.clarify wrote out keeps its direction in the translation. */
public class AnswerDirectionTest {
    static int failures = 0;
    static void yes(boolean ok, String what) { System.out.println((ok ? "ok   " : "FAIL ") + what); if (!ok) failures++; }

    static boolean flipped(String src, String ne) {
        for (TranslationValidator.Issue i : TranslationValidator.validateJaToNe(src, ne, Collections.<String>emptyList()))
            if (i.kind == TranslationValidator.Kind.ANSWER_FLIPPED) return true;
        return false;
    }
    static boolean flip(JaAnswer.Kind k, String out, String lang) { return TranslationValidator.answerDirection(k, out, lang) != null; }

    public static void main(String[] args) {
        // clarify's decision, its text unchanged
        yes(JaAnswer.kind("手伝いましょうか？", "大丈夫です") == JaAnswer.Kind.DECLINE, "kind: offer -> DECLINE");
        yes(JaAnswer.kind("袋はいりますか？", "結構です。") == JaAnswer.Kind.DECLINE, "kind: bag -> DECLINE");
        yes(JaAnswer.kind("これ使ってもいいですか？", "いいですよ") == JaAnswer.Kind.CONSENT, "kind: permission -> CONSENT");
        yes(JaAnswer.kind("どこに行きますか？", "大丈夫です") == JaAnswer.Kind.NONE, "kind: other question -> NONE");
        yes(JaAnswer.kind(null, "大丈夫です") == JaAnswer.Kind.NONE, "kind: no question -> NONE");
        yes(JaAnswer.clarify("手伝いましょうか？", "大丈夫です").equals(JaAnswer.DECLINE_TEXT), "clarify text unchanged");
        // the later rewrites in jaToNe leave the sentences as they are (kindOf reads the model's input)
        for (String s : new String[]{JaAnswer.DECLINE_TEXT, JaAnswer.CONSENT_TEXT}) {
            String m = JaIdioms.rewrite(JaNormalizer.modernize(JaAnswer.declines(s)));
            yes(JaAnswer.kindOf(m) != JaAnswer.Kind.NONE, "survives rewrites: " + m);
        }
        String d = JaAnswer.DECLINE_TEXT, c = JaAnswer.CONSENT_TEXT;
        // decline kept
        for (String ne : new String[]{"ठीक छ, पर्दैन।", "पर्दैन, धन्यवाद।", "चाहिँदैन।", "होइन, धन्यवाद।", "ठीक छ, आवश्यक छैन।",
                "ठीक छ, धन्यवाद।", "पुग्छ, धन्यवाद", "भयो, धन्यवाद", "ठिकै छ।", "धन्यवाद।", "चिन्ता नगर्नुहोस्।"})
            yes(!flipped(d, ne), "ne decline kept: " + ne);
        for (String vi : new String[]{"Không cần đâu ạ.", "Thôi, không cần.", "Dạ, khỏi ạ.",
                "Cảm ơn, tôi ổn.", "Dạ, được rồi ạ, cảm ơn.", "Cảm ơn em.", "Vâng, không cần ạ.", "Xin cảm ơn.",
                "Được rồi, cảm ơn.", "Vâng, tôi ổn.", "Dạ, tôi tự làm được.", "Đủ rồi", "Không sao đâu ạ", "Không cần thiết"})
            yes(!flip(JaAnswer.Kind.DECLINE, vi, "vi"), "vi decline kept: " + vi);
        // decline flipped to yes
        for (String ne : new String[]{"हुन्छ।", "लिन्छु।", "हुन्छ, धन्यवाद।", "दिनुहोस्।", "गरिदिनुहोस्।", "कृपया मद्दत गर्नुहोस्।"})
            yes(flipped(d, ne), "ne decline flipped: " + ne);
        for (String vi : new String[]{"Vâng.", "Được.", "Dạ được.", "Vâng, cảm ơn em.", "Xin giúp tôi.", "Nhờ anh nhé.",
                "Dạ vâng.", "Dạ, được ạ.", "Vâng, giúp tôi được không?"})
            yes(flip(JaAnswer.Kind.DECLINE, vi, "vi"), "vi decline flipped: " + vi);
        // consent kept
        for (String ne : new String[]{"हुन्छ, कुनै समस्या छैन।", "हजुर, ठीक छ।", "हुन्छ।",
                "हुन्छ, कुनै समस्या हुँदैन।", "पर्दैन, प्रयोग गर्नुस्।", "फरक पर्दैन"})
            yes(!flipped(c, ne), "ne consent kept: " + ne);
        for (String vi : new String[]{"Vâng, không có vấn đề gì.", "Được ạ.", "Không sao đâu.", "Không có gì, cứ dùng.", "Không sao",
                "Không, không sao đâu.", "Không, không có vấn đề gì.", "Dạ được ạ."})
            yes(!flip(JaAnswer.Kind.CONSENT, vi, "vi"), "vi consent kept: " + vi);
        // consent turned into a refusal
        for (String ne : new String[]{"होइन, हुँदैन।", "मिल्दैन।", "अहँ, पर्दैन।", "नाइँ।", "प्रयोग नगर्नुहोस्।", "यो प्रयोग गर्न नहुने।"})
            yes(flipped(c, ne), "ne consent refused: " + ne);
        for (String vi : new String[]{"Không được.", "Không, cảm ơn.", "Đừng dùng.", "Không thể.",
                "Dạ không được ạ.", "Xin lỗi, không được.", "Không, không được."})
            yes(flip(JaAnswer.Kind.CONSENT, vi, "vi"), "vi consent refused: " + vi);
        // empty / whitespace: EMPTY covers it, no ANSWER_FLIPPED
        for (JaAnswer.Kind k : new JaAnswer.Kind[]{JaAnswer.Kind.DECLINE, JaAnswer.Kind.CONSENT})
            for (String l : new String[]{"ne", "vi"}) yes(!flip(k, "", l) && !flip(k, "  \n ", l), "empty: no flip " + k + " " + l);
        yes(!flipped(d, "   "), "empty ne via validateJaToNe: no ANSWER_FLIPPED");
        // NONE: never
        yes(!flip(JaAnswer.Kind.NONE, "हुन्छ।", "ne") && !flip(JaAnswer.Kind.NONE, "Không được.", "vi"), "NONE: no issue");
        yes(!flipped("大丈夫です。", "हुन्छ।"), "plain 大丈夫です: no issue");
        // severity: handled like a lost negation (rescue)
        List<TranslationValidator.Issue> iss = TranslationValidator.validateJaToNe(d, "हुन्छ।", Collections.<String>emptyList());
        yes(JaNeTranslator.worst(iss) >= 250, "worst >= RESCUE_SEVERITY: " + iss);
        // switched off
        System.setProperty("jane.answerDirectionCheck", "false");
        yes(!flipped(d, "हुन्छ।") && !flip(JaAnswer.Kind.CONSENT, "Không được.", "vi"), "switch off: no issue");
        System.clearProperty("jane.answerDirectionCheck");
        System.out.println(failures == 0 ? "AnswerDirectionTest: all passed" : "AnswerDirectionTest: " + failures + " failure(s)");
        if (failures > 0) System.exit(1);
    }
}
