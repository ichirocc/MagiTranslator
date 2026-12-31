package nie.translator.rtranslator.jane;

import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * What to look at in a translation that {@link ReviewMarks} marks to be checked: a number or its unit, a "not" that was
 * lost, or something else; and where it stands in the source and in the translation. For the screen only: worked out from
 * the two texts when they are shown, nothing is kept or logged. Pure Java.
 */
public final class ReviewReason {
    /** the mark as a red box with what is wrong and two buttons, in the conversation (setting, off until seen on a device) */
    public static final String KEY = "reviewBox";

    public enum Kind { NUMBER, NOT, OTHER }

    public final Kind kind;
    /** {start, end} in the source and in the translation, null where it cannot be told */
    public final int[] source, target;

    private ReviewReason(Kind kind, int[] source, int[] target) {
        this.kind = kind;
        this.source = source;
        this.target = target;
    }

    // 測らないで, 入れてはいけません, 飲ませない: with the word before it
    private static final Pattern JA_NOT = Patterns.of("[\\u4E00-\\u9FFF\u3005]{0,3}[\\u3041-\\u3096]{0,4}?(?:ないで|ないように|ない|ません|(?:て|で)は(?:いけ|だめ|なりま)|(?:ちゃ|じゃ)(?:だめ|いけ)|禁止|禁食|絶食)");

    /** What the checks find in this pair; null: nothing. */
    public static ReviewReason of(String src, String tgt, String text, String out) {
        if (src == null || tgt == null || text == null || out == null || text.trim().isEmpty() || out.trim().isEmpty()) return null;
        String unit = UnitCheck.wrong(text, out);
        if (unit != null) {
            int[][] at = UnitCheck.where(text, out, unit);
            return new ReviewReason(Kind.NUMBER, at[0], at[1]);
        }
        boolean toNe = "ja".equals(src) && "ne".equals(tgt), fromNe = "ne".equals(src) && "ja".equals(tgt);
        if (!toNe && !fromNe) return SafetyCheck.wrong(src, tgt, text, out) == null ? null : new ReviewReason(Kind.NOT, not(src, text), null);
        // the Nepali as the translator reads it: with the words as said, 18万円 for अठार मान and 150/102 for डेढ सय बाइ एक सय दुई were marked (44 of 161 sentences, 2026-12-31)
        List<TranslationValidator.Issue> issues = toNe ? TranslationValidator.validateJaToNe(text, out, null) : TranslationValidator.validateNeToJa(NeNumberNormalizer.forNeJa(text), out);
        boolean other = false, not = false;
        for (TranslationValidator.Issue i : issues) {
            if (!i.hard) continue;
            switch (i.kind) {
                case NUMBER_LOST: case NUMBER_ADDED: case NUMBER_ORDER_CHANGED: case COUNTER_MISMATCH:
                    return new ReviewReason(Kind.NUMBER, UnitCheck.lost(text, out), UnitCheck.lost(out, text));
                case NEGATION_LOST:
                    not = true;
                    break;
                default:
                    other = true;
            }
        }
        return not ? new ReviewReason(Kind.NOT, not(src, text), null) : other ? new ReviewReason(Kind.OTHER, null, null) : null;
    }

    /** As {@link #of}, for a translation that is marked: OTHER when these checks see nothing (a word of the user's table). */
    public static ReviewReason marked(String src, String tgt, String text, String out) {
        ReviewReason r = of(src, tgt, text, out);
        return r == null ? new ReviewReason(Kind.OTHER, null, null) : r;
    }

    private static int[] not(String src, String text) {
        if (!"ja".equals(src)) return null;
        Matcher m = JA_NOT.matcher(text);
        return m.find() ? new int[]{m.start(), m.end()} : null;
    }
}
