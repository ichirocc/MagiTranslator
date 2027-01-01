package nie.translator.rtranslator.jane;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Subjectless Japanese set phrases the model translates with the wrong person or word for word, rewritten
 * into plain Japanese with the subject stated before the text goes to PLaMo (measured 2026-11-28):
 * 手が離せない -> "I cannot move my hand", お待たせしました -> "sorry that YOU made me wait",
 * 隣で見守っていますね -> "YOU are watching". The rewrite keeps negation and request: 手が離せない
 * has no negation of meaning in Nepali (व्यस्त/अरू काम गरिरहेको), so the validator checks the rewritten text.
 */
public final class JaIdioms {
    private JaIdioms() {}

    private static final Pattern[] FROM = {
            Patterns.of("手が離せない(ので|から)"),
            Patterns.of("手が離せません(ので|から)"),
            Patterns.of("手が離せ(ない|ません)"),
            Patterns.of("お待たせ(しました|いたしました|致しました|しております|しちゃった|して)(すみません|ごめんなさい|申し訳ありません)?"),
            // 一時 = "for a while" (いっとき) is decided in KanjiNumber.ichijiPeriod, before numerals are converted
    };
    private static final String[] TO = {
            "私は他の仕事をしている$1",
            "私は他の仕事をしています$1",
            "私は他の仕事中",
            "待たせてごめんなさい",
    };
    // a watching/waiting statement with no subject in the sentence is the speaker's own
    // 見ています is mostly not the speaker: 外ばかり見ています, よく時計を見ています; ここで見ています and 見ていますね are (2027-01-01)
    private static final Pattern SELF_WATCH = Patterns.of("(?:(?:見守って|そばにいて|ここにいて)(?:います|いる|ます)[ねよ]?|(?<=ここで|そばで|側で|傍で|隣で|となりで|横で|近くで|後ろで|うしろで|交代で|代わりに|かわりに|るまで|ここで、|そばで、|隣で、|るまで、)見て(?:います|いる|ます)[ねよ]?|(?<=^|[。、！!？?\\s]|ちゃんと|ずっと|しっかり)見て(?:います|いる|ます)[ねよ])(?=[。！!]?\\s*$)");
    private static final Pattern SENTENCE_END = Patterns.of("(?<=[。！!？?])");
    private static final Pattern HAS_SUBJECT = Patterns.of("[はが]|(?:私|わたし|あたし|僕|ぼく|俺|おれ|たち|さん|みんな|皆|先生|職員|スタッフ|家族|誰|だれ|[親母父子夫妻])も");
    private static final Pattern NOT_SELF = Patterns.of("ください|下さい|ましょう|ませんか|[か？?][。]?$|て[ねよ]?[。！!]?$");
    // magi.333: an object before 見て is something watched (テレビを見ています), not a person watched over
    private static final Pattern WATCHED_OBJECT = Patterns.of("を(?:[^、。はが]{0,8})見て");

    public static String rewrite(String ja) {
        if (ja == null || ja.isEmpty()) return ja;
        return MagiText.pick("idioms", () -> rewriteJava(ja), ja);
    }

    private static String rewriteJava(String ja) {
        String t = ja;
        for (int i = 0; i < FROM.length; i++) t = FROM[i].matcher(t).replaceAll(TO[i]);
        StringBuilder out = new StringBuilder();
        for (String s : SENTENCE_END.split(t)) out.append(selfSubject(s));
        return out.toString();
    }

    private static String selfSubject(String s) {
        Matcher m = SELF_WATCH.matcher(s);
        if (!m.find() || HAS_SUBJECT.matcher(s).find() || NOT_SELF.matcher(s.substring(m.start())).find()
                || WATCHED_OBJECT.matcher(s).find()) return s;
        return s.substring(0, m.start()) + "私が" + s.substring(m.start());
    }

    // ---- sentence-final ね -> है (the model drops it; measured 2026-11-28: A +0.9 chrF++, B neutral)
    private static final Pattern JA_SENT = Patterns.of("(?<=[。！!？?])");
    private static final Pattern NE_SENT = Patterns.of("(?<=[।!?])\\s*");
    private static final Pattern JA_NE_PARTICLE = Patterns.of("(ね|よね|ねー)[。！!]?\\s*$");
    private static final Pattern NE_HAS_PARTICLE = Patterns.of("(है|नि|न)\\s*[।!]?\\s*$");
    private static final Pattern NE_QUESTION = Patterns.of("[?？]\\s*$");
    private static final Pattern NE_END = Patterns.of("\\s*([।!])?\\s*$");

    /** Adds है where a Japanese sentence ends in ね and its Nepali sentence has no particle; only when both
     *  sides have the same number of sentences, otherwise the text is returned unchanged. */
    // Nepali speech recognition sometimes writes Hindi (अपने ... हैं): map the unambiguous Hindi forms to Nepali
    private static final Pattern[] HI = {
            Patterns.of("(?<![\\u0900-\\u0963\\u0966-\\u097F])नहीं(?![\\u0900-\\u0963\\u0966-\\u097F])"),
            Patterns.of("(?<![\\u0900-\\u0963\\u0966-\\u097F])हैं(?![\\u0900-\\u0963\\u0966-\\u097F])"),
            Patterns.of("(?<![\\u0900-\\u0963\\u0966-\\u097F])है(?![\\u0900-\\u0963\\u0966-\\u097F])"),
            Patterns.of("(?<![\\u0900-\\u0963\\u0966-\\u097F])अपने(?![\\u0900-\\u0963\\u0966-\\u097F])"),
            Patterns.of("(?<![\\u0900-\\u0963\\u0966-\\u097F])क्या(?![\\u0900-\\u0963\\u0966-\\u097F])"),
            //magi.214: the two HI_STRONG detected and nothing replaced
            Patterns.of("(?<![\\u0900-\\u0963\\u0966-\\u097F])मैं(?![\\u0900-\\u0963\\u0966-\\u097F])"),
            Patterns.of("(?<![\\u0900-\\u0963\\u0966-\\u097F])हूँ(?![\\u0900-\\u0963\\u0966-\\u097F])"),
    };
    private static final String[] NE = {"छैन", "छन्", "छ", "आफ्नो", "के", "म", "छु"};
    // ...unless the है is the Nepali sentence particle after a verb (गर्छु है): only when no Nepali copula is present
    private static final Pattern NE_COPULA = Patterns.of("(छ|छन्|छु|छौं|छौ|हो|होइन|थियो)(?![\\u0900-\\u0963\\u0966-\\u097F])");

    private static final Pattern HI_STRONG = Patterns.of("(?<![\\u0900-\\u0963\\u0966-\\u097F])(हैं|नहीं|अपने|क्या|मैं|हूँ)(?![\\u0900-\\u0963\\u0966-\\u097F])");

    public static String hindiToNe(String ne) { return ne == null ? null : MagiText.pick("hindi", () -> hindiToNeJava(ne), ne); }

    private static String hindiToNeJava(String ne) {
        if (NE_COPULA.matcher(ne).find() || !HI_STRONG.matcher(ne).find()) return ne;
        String t = ne;
        for (int i = 0; i < HI.length; i++) t = HI[i].matcher(t).replaceAll(NE[i]);
        return t;
    }

    // Japanese honorifics copied as sounds (मिकावा-सानले): Nepali uses जी. Only a whole word ending -सान/-सामा/-सेन्सेई,
    // bare or with a case ending (-सानले, -सानलाई ...); पेड्रो-सान्चेज (Sánchez) is a name, not an honorific
    private static final Pattern NE_HONORIFIC = Patterns.of("-(सान|सामा|सेन्सेई)(?=(?:ले|लाई|को|का|की|सँग|बाट|मा|हरू|हरु)?(?![\\u0900-\\u0963\\u0966-\\u097F]))");
    private static final Pattern JA_HONORIFIC = Patterns.of("さん|さま|様|先生|せんせい");

    /** Rewrites copied Japanese honorifics, only when the Japanese text has one. */
    public static String neHonorific(String ja, String ne) {
        if (ne == null || ja == null || !JA_HONORIFIC.matcher(ja).find()) return ne;
        return NE_HONORIFIC.matcher(ne).replaceAll("जी");
    }

    public static String neParticles(String ja, String ne) {
        return ja == null || ne == null ? ne : MagiText.pick("particles", () -> neParticlesJava(ja, ne), ja, ne);
    }

    private static String neParticlesJava(String ja, String text) {
        String ne = neHonorific(ja, text);
        if (ne.isEmpty()) return ne;
        List<String> js = nonEmpty(JA_SENT.split(ja.trim())), ns = nonEmpty(NE_SENT.split(ne.trim()));
        if (js.size() != ns.size() || js.isEmpty()) return ne;
        StringBuilder out = new StringBuilder();
        boolean changed = false;
        for (int i = 0; i < js.size(); i++) {
            String n = ns.get(i);
            if (JA_NE_PARTICLE.matcher(js.get(i)).find() && !NE_HAS_PARTICLE.matcher(n).find() && !NE_QUESTION.matcher(n).find()) {
                Matcher m = NE_END.matcher(n);
                if (m.find()) { n = n.substring(0, m.start()) + " है" + (m.group(1) == null ? "।" : m.group(1)); changed = true; }
            }
            if (out.length() > 0) out.append(' ');
            out.append(n);
        }
        return changed ? out.toString() : ne;
    }

    private static List<String> nonEmpty(String[] parts) {
        List<String> out = new ArrayList<>();
        for (String p : parts) if (!p.trim().isEmpty()) out.add(p.trim());
        return out;
    }
}
