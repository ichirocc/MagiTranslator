package nie.translator.rtranslator.voice_translation.neural_networks.voice;

import java.util.regex.Pattern;

/**
 * Care words Whisper hears as everyday homophones, fixed where the context leaves one reading.
 * Device (magi.29, 2026-12-02): 「ベッドに移乗して」 came out as 「ベッドに異常して」 and 「車椅子からベッドに上をしてください」,
 * and was translated as "in an abnormal state". 移乗 (いじょう, moving a person between bed / wheelchair / toilet) is
 * the most frequent care verb and sounds like 異常 / 以上 / 移譲. A rewrite needs a place before it (ベッドに, 車椅子から)
 * or 介助 after it, a person before it (さんの) or を+する after it; 「以上です」「異常はありません」 are left alone.
 * Also 目薬 heard as 目にすり, and the same kind of care words: 介助 (解除), 清拭 (正式), 口腔 (航空), 誤嚥 (ご縁), 嚥下 (園芸),
 * 更衣 (行為), 端座位 (単座位), 摘便 (適便), 胃ろう (慰労), each only where the next word leaves the care reading.
 * Plain Java, stateless.
 */
public final class JaCareAsrFix {
    private JaCareAsrFix() {}

    /** magi.288: the rules are data (resources jane/asr_care_fix.tsv: regex TAB replacement, # comments), not code */
    //read again when the user changed the file in Settings (DictOverlay): {Pattern[] from, String[] to, Long generation}
    private static volatile Object[] rules;

    private static Object[] rules() {
        Object[] r = rules;
        long g = nie.translator.rtranslator.jane.DictOverlay.generation();
        if (r != null && (Long) r[2] == g) return r;
        synchronized (JaCareAsrFix.class) {
            if (rules == null || (Long) rules[2] != g) rules = loadRules(g);
            return rules;
        }
    }

    private static Object[] loadRules(long generation) {
        java.util.List<Pattern> from = new java.util.ArrayList<>();
        java.util.List<String> to = new java.util.ArrayList<>();
        java.util.List<Integer> lineNo = new java.util.ArrayList<>();
        try (java.io.Reader rd = nie.translator.rtranslator.jane.DictOverlay.open(nie.translator.rtranslator.jane.DictOverlay.ASR_CARE_FIX.id,
                JaCareAsrFix.class.getResourceAsStream("/jane/asr_care_fix.tsv"))) {
            if (rd != null) {
                java.io.BufferedReader r = new java.io.BufferedReader(rd);
                int n = 0;
                for (String line; (line = r.readLine()) != null; ) {
                    n++;
                    if (line.isEmpty() || line.startsWith("#")) continue;
                    int tab = line.indexOf('\t');
                    if (tab <= 0) continue;
                    try {
                        from.add(Pattern.compile(line.substring(0, tab)));
                        to.add(line.substring(tab + 1));
                        lineNo.add(n);
                    } catch (RuntimeException ignored) { }   //a bad line is skipped, the others still apply
                }
            }
        } catch (java.io.IOException ignored) { }
        int[] lines = new int[lineNo.size()];
        for (int i = 0; i < lines.length; i++) lines[i] = lineNo.get(i);
        return new Object[]{from.toArray(new Pattern[0]), to.toArray(new String[0]), generation, lines};
    }

    public static int ruleCount() { return ((Pattern[]) rules()[0]).length; }

    /** 12-29: the line numbers of asr_care_fix.tsv (the table in use) that change {@code ja}, for the asr_fix log line;
     *  numbers only, never the text. Called only when the rules changed something */
    public static String firedLines(String ja) {
        if (ja == null || ja.isEmpty()) return "";
        Object[] r = rules();
        Pattern[] from = (Pattern[]) r[0];
        String[] to = (String[]) r[1];
        int[] lines = (int[]) r[3];
        StringBuilder fired = new StringBuilder();
        String out = stripCaptionTags(ja);
        for (int i = 0; i < from.length; i++) {
            String next;
            try { next = from[i].matcher(out).replaceAll(to[i]); }
            catch (RuntimeException e) { continue; }
            if (!next.equals(out)) fired.append(fired.length() == 0 ? "" : ",").append(lines[i]);
            out = next;
        }
        return fired.toString();
    }

    /** the rules here, then the care phrase frames (magi.173, CareFrameFix) */
    /**
     * magi.203: Whisper's caption tags inside real speech: a speaker or a sound in brackets before or between the words
     * (device 12-08: 「(人)ありがとうございます」「(徳島新聞社) 11日どっちに…(知事) 先に…」「お寿司を…(バクの音)」), learnt
     * from subtitles; nobody speaks brackets. Removed only when words are left (a tag alone is judged as before).
     */
    public static String stripCaptionTags(String text) {
        if (text == null || (text.indexOf('(') < 0 && text.indexOf('（') < 0)) return text;
        String out = CAPTION_TAG.matcher(text).replaceAll(" ").replaceAll("\\s{2,}", " ").trim();
        int letters = 0;
        for (int i = 0; i < out.length(); i++) if (Character.isLetter(out.charAt(i))) letters++;
        return letters >= 2 ? out : text;
    }

    private static final java.util.regex.Pattern CAPTION_TAG = java.util.regex.Pattern.compile("[(（][^()（）\\n]{1,10}[)）]");

    public static String fix(String ja) { return CareFrameFix.fix(fixRules(ja), null); }

    /** the rules here only (Recognizer logs the frame changes apart) */
    public static String fixRules(String ja) {
        if (ja == null || ja.isEmpty()) return ja;
        return nie.translator.rtranslator.jane.MagiText.pick("care", () -> fixRulesJava(ja), ja);
    }

    private static String fixRulesJava(String ja) {
        //desk check magi.203: here, so the recent texts kept for Whisper's next prompt (fix(), rememberJa) lose the tags
        //too: a 「(知事)」 left in the prompt invites more tags
        String out = stripCaptionTags(ja);
        Object[] r = rules();
        Pattern[] from = (Pattern[]) r[0];
        String[] to = (String[]) r[1];
        for (int i = 0; i < from.length; i++) {
            try { out = from[i].matcher(out).replaceAll(to[i]); }
            catch (RuntimeException e) { /* a replacement the user wrote with a bad $ group: that rule skipped */ }
        }   // an unmatched group is empty
        return out;
    }

    // magi.344: rules that need the conversation (jane/asr_care_context.tsv): {context, pattern} and the replacement
    private static final Pattern[][] CTX;
    private static final String[] CTX_TO;
    private static final int[] CTX_LINES;
    static {
        java.util.List<Pattern[]> from = new java.util.ArrayList<>();
        java.util.List<String> to = new java.util.ArrayList<>();
        java.util.List<Integer> lineNo = new java.util.ArrayList<>();
        try (java.io.InputStream in = JaCareAsrFix.class.getResourceAsStream("/jane/asr_care_context.tsv")) {
            if (in != null) {
                java.io.BufferedReader r = new java.io.BufferedReader(new java.io.InputStreamReader(in, java.nio.charset.StandardCharsets.UTF_8));
                int n = 0;
                for (String line; (line = r.readLine()) != null; ) {
                    n++;
                    if (line.isEmpty() || line.startsWith("#")) continue;
                    String[] f = line.split("\t", -1);
                    if (f.length != 3) continue;
                    try {
                        from.add(new Pattern[]{Pattern.compile(f[0]), Pattern.compile(f[1])});
                        to.add(f[2]);
                        lineNo.add(n);
                    } catch (RuntimeException ignored) { }
                }
            }
        } catch (java.io.IOException ignored) { }
        CTX = from.toArray(new Pattern[0][]);
        CTX_TO = to.toArray(new String[0]);
        int[] lines = new int[lineNo.size()];
        for (int i = 0; i < lines.length; i++) lines[i] = lineNo.get(i);
        CTX_LINES = lines;
    }

    /** 12-29: the line numbers of asr_care_context.tsv that change {@code text}, like {@link #firedLines} */
    public static String firedContextLines(String text, String recent) {
        if (text == null || text.isEmpty()) return "";
        StringBuilder fired = new StringBuilder();
        String out = text;
        for (int i = 0; i < CTX.length; i++) {
            String seen = recent == null || recent.isEmpty() ? out : recent + "\n" + out;
            if (!CTX[i][0].matcher(seen).find()) continue;
            String next = CTX[i][1].matcher(out).replaceAll(CTX_TO[i]);
            if (!next.equals(out)) fired.append(fired.length() == 0 ? "" : ",").append(CTX_LINES[i]);
            out = next;
        }
        return fired.toString();
    }

    /** magi.344: setting (on by default since 12-24, the owner) */
    public static final String CONTEXT_KEY = "jaTransferContext";

    public static int contextRuleCount() { return CTX.length; }

    /** magi.344: the rules that apply only when {@code text} or {@code recent} (the last Japanese texts) holds their context word */
    public static String fixWithContext(String text, String recent) {
        if (text == null || text.isEmpty()) return text;
        return nie.translator.rtranslator.jane.MagiText.pick("context", () -> fixWithContextJava(text, recent), text, recent == null ? "" : recent);
    }

    private static String fixWithContextJava(String text, String recent) {
        String out = text;
        for (int i = 0; i < CTX.length; i++) {
            //12-29: one string, so a row's "not when" part sees the earlier texts and this one together
            //(施設で介護しています / うちの犬は老犬です stays 老犬)
            String seen = recent == null || recent.isEmpty() ? out : recent + "\n" + out;
            if (!CTX[i][0].matcher(seen).find()) continue;
            out = CTX[i][1].matcher(out).replaceAll(CTX_TO[i]);
        }
        return out;
    }
}
