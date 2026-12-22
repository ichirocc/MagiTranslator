package nie.translator.rtranslator.jane;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 決まった言い方の用語のヒント。PLaMo が別の意味に訳す日・量の言葉に、正しい訳を用語として添える（読ませる文は変えない）。
 * スマホと同じ形で測った結果（自作の文、2026-12-23）:
 * - 明後日・一昨日など -> ネパール語・ベトナム語: 14/24 -> 24/24（「明後日」を「明日」、「おととい」を「昨日」と訳していた）
 * - अस्ति・पर्सि・निकोर्सि -> 日本語、आधा चक्की（半錠）-> 「50錠」、एक दिन बिराएर（1日おき）
 * 数字に直す（2日後）より、訳した先でふつうに使う言葉（पर्सि, あさって）が出て、数字の検査にもかからない。
 */
public final class FixedTerms {
    private FixedTerms() {}

    private static final class Rule {
        final String src, tgt, out;
        final Pattern p;
        Rule(String src, String tgt, String regex, String out) { this.src = src; this.tgt = tgt; this.p = Pattern.compile(regex); this.out = out; }
    }

    // a Nepali word on its own: no Devanagari letter before it, only a case ending after it
    private static final String NB = "(?<![\\u0900-\\u0963\\u0966-\\u097F])", NE = "(?=(?:को|का|की|सम्म|देखि|नै|मात्र)?(?![\\u0900-\\u0963\\u0966-\\u097F]))";
    private static final String TABLET = "(?:चक्की|ट्याब्लेट|ट्याबलेट|गोली)";
    private static final String AFTER_2 = "(?<!し)あさって(?!の方)|明後日(?!の方)", BEFORE_2 = "(?<!さき)(?:おととい|おとつい)(?!来い|きやがれ)|一昨日(?!来い)",
            AFTER_3 = "しあさって|明々後日|明明後日", BEFORE_3 = "さきおととい|さきおとつい|一昨々日|一昨昨日";

    private static final Rule[] RULES = {
            new Rule("ja", "ne", AFTER_2, "पर्सि"), new Rule("ja", "vi", AFTER_2, "ngày kia"),
            new Rule("ja", "ne", BEFORE_2, "अस्ति"), new Rule("ja", "vi", BEFORE_2, "hôm kia"),
            new Rule("ja", "ne", AFTER_3, "3 दिनपछि"), new Rule("ja", "vi", AFTER_3, "3 ngày nữa"),
            new Rule("ja", "ne", BEFORE_3, "3 दिनअघि"), new Rule("ja", "vi", BEFORE_3, "3 ngày trước"),
            new Rule("ja", "ne", "半錠", "आधा चक्की"),
            // हिजो अस्ति (lately), भोलि पर्सि (some day soon), अस्ति भर्खर (just the other day), अस्तिको हप्ता (the week before last) are other expressions
            new Rule("ne", "ja", NB + "(?<!हिजो )अस्ति" + NE + "(?!\\s*भर्खर|\\s+अस्ति|को\\s+(?:हप्ता|महिना|साल|वर्ष))", "おととい"),
            new Rule("ne", "ja", NB + "(?<!भोलि )पर्सि" + NE + "(?!\\s+पर्सि|को\\s+(?:हप्ता|महिना|साल|वर्ष))", "あさって"),
            new Rule("ne", "ja", NB + "निकोर्सि" + NE, "しあさって"),
            new Rule("ne", "ja", NB + "(?<!र )आधा\\s*" + TABLET, "半錠"), new Rule("ne", "ja", NB + "डेढ\\s*" + TABLET, "1錠半"),
            new Rule("ne", "ja", NB + "(?<!र )आधा\\s*कप", "半カップ"), new Rule("ne", "ja", NB + "(?<!र )आधा\\s*गिलास", "コップ半分"),
            new Rule("ne", "ja", NB + "(?<!र )आधा\\s*चम्चा", "スプーン半分"),
            new Rule("ne", "ja", NB + "(?<![0-9])(?:एक|1)\\s*दिन\\s*(?:बिराएर|बिराई|छोडेर|छाडेर)", "1日おき"),
            new Rule("vi", "ja", "(?<!\\p{L})[Hh]ôm kia(?!\\p{L})", "おととい"), new Rule("vi", "ja", "(?<!\\p{L})[Nn]gày mốt(?!\\p{L})", "あさって"),
            new Rule("vi", "ja", "(?<!\\p{L})[Hh]ôm kìa(?!\\p{L})", "さきおととい"), new Rule("vi", "ja", "(?<!\\p{L})[Nn]gày kìa(?!\\p{L})", "しあさって"),
    };

    /** {@code terms} and the hints for the fixed expressions and the everyday words ({@link HintWords}) of {@code text};
     *  {@code terms} itself when there is none. */
    public static List<Glossary.Term> add(String src, String tgt, String text, List<Glossary.Term> terms) {
        return HintWords.add(src, tgt, text, addFixed(src, tgt, text, terms));
    }

    private static List<Glossary.Term> addFixed(String src, String tgt, String text, List<Glossary.Term> terms) {
        if (text == null || text.isEmpty() || !Boolean.parseBoolean(System.getProperty("jane.fixedTerms", "true"))) return terms;
        List<Glossary.Term> out = null;
        for (Rule r : RULES) {
            if (!r.src.equals(src) || !r.tgt.equals(tgt)) continue;
            Matcher m = r.p.matcher(text);
            if (!m.find()) continue;
            boolean known = false;   // a glossary entry for the same words is kept instead
            if (terms != null) for (Glossary.Term t : terms) if (t.source.contains(m.group())) known = true;
            if (known) continue;
            if (out == null) out = terms == null ? new ArrayList<>() : new ArrayList<>(terms);
            out.add(Glossary.Term.hint(m.group(), r.out));
        }
        return out == null ? terms : out;
    }
}
