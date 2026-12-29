package nie.translator.rtranslator.jane;

/**
 * Where Japanese that goes on without a sentence end may be cut so that its first part can be translated already
 * (issue 445, "translation clause by clause"; not wired to the recorder yet). Japanese says "not", "please do not" and
 * "may I?" at the end, so a cut inside a predicate says the opposite: 飲ませて / ないでください, 起きても / いけません. Only
 * after a clause that says its own thing to the end and is joined by ので, から, が, けど or し is a cut allowed, and
 * only when what follows does not reach back (痛いので / はありません). て, たら, ば, と, ても, まで, a noun and all else:
 * no cut, the part waits for its end as now. Plain Java, no state.
 */
public final class ClauseEnd {
    private ClauseEnd() {}

    /** a part is cut at a clause from this length on, once this many characters of the next clause are heard */
    public static final int MIN_MILLIS = 3500;
    static final int MIN_BEFORE = 6, MIN_AFTER = 3;

    /** the predicates said to the end that may stand before が, から and し (after a noun those are "subject", "from" and part of a word) */
    private static final String POLITE = "(?:ます|です|ました|でした|ません|ませんでした|ましょう|でしょう|ください|たい|ない|なかった)";
    private static final java.util.regex.Pattern END = java.util.regex.Pattern.compile(
            "(?:" + POLITE + "(?:から|が|し)|(?<!も)ので|(?:けれども|けれど|けども|けど))[、,]?$");
    /** joined words that begin a sentence and say nothing yet: 「ですから」「なので」 */
    private static final java.util.regex.Pattern BARE = java.util.regex.Pattern.compile("^(?:(?:です|ます)(?:から|が|し|けど|けれど|けれども|けども)|なので|だけど|けど|けれど|けれども)[、,]?$");
    /** what reaches back over the cut: のではない, のでしょう, のです, からといって, からではなく, けども, 「…」と言わないで */
    private static final java.util.regex.Pattern BACK = java.util.regex.Pattern.compile(
            "^[、, 　]*(?:は|も(?!う)|と(?!て|き|な)|って|ね|よ(?!る|う|く|こ)|さ(?!っき|ん)|な(?!か|に|お|る)|しょ|し(?=た|て)|す(?!ぐ|こ|わ|み|べ|い)|こそ|だけ|まで|でも(?!う)|で(?=は|す|し|あ|な)|あ(?=る|れ|り|っ|ろ)|ある|ない|いけ|だめ|ダメ|駄目|の(?!ど|み|ち|こ))");

    /** whether {@code before} | {@code after} may be cut and the first part translated alone */
    public static boolean mayCut(String before, String after) {
        if (before == null || after == null) return false;
        String b = before.replaceAll("[\\s　]", ""), a = after.replaceAll("^[\\s　、,]+", "");
        int s = Math.max(b.lastIndexOf('。'), Math.max(b.lastIndexOf('？'), b.lastIndexOf('！')));   //the sentence being said
        String last = b.substring(s + 1);
        return last.length() >= MIN_BEFORE && a.length() >= MIN_AFTER && !openQuote(b) && END.matcher(last).find() && !BARE.matcher(last).matches()
                && !BACK.matcher(a).find();
    }

    /** the last place in {@code text} (its length in characters) where it may be cut; -1: nowhere */
    public static int lastCut(String text) {
        if (text == null) return -1;
        for (int i = text.length() - MIN_AFTER; i >= MIN_BEFORE; i--) {
            if ("、,".indexOf(text.charAt(i)) >= 0) continue;   //the comma stays with the first part
            if (mayCut(text.substring(0, i), text.substring(i))) return i;
        }
        return -1;
    }

    /** 「…ますので、…」: words quoted are cut nowhere, what is said about them comes after the quote */
    private static boolean openQuote(String t) {
        int open = 0;
        for (int i = 0; i < t.length(); i++) {
            if ("「『（(".indexOf(t.charAt(i)) >= 0) open++;
            else if ("」』）)".indexOf(t.charAt(i)) >= 0) open = Math.max(0, open - 1);
        }
        return open > 0;
    }
}
