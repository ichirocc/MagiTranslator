package nie.translator.rtranslator.voice_translation.neural_networks.voice;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * magi.173: care phrases fixed by their frame and the reading, not by a list of misheard forms. In
 * 「〜さんを ＿ に ＿ して」 a place or a verb that is no word of the slot, but reads one kana away from exactly one
 * word of it, becomes that word: 教室 / 京室 / 去室 -> 居室 (きょしつ), 遅れ / お釣れ -> お連れ (おつれ). Forms
 * seen for the first time are fixed as well, when their reading is in {@link #READ}. Words that are right where
 * they stand (浴室, 病室, お入れ, お戻し ...) are in {@link #VALID} and never changed; two words as near: unchanged.
 * And 「〜さんをベッドから車椅子に移して / 移動します」 -> 移乗 (only after a person: 荷物を...移して stays); magi.197:
 * ストレッチャー as a place, ペット / ベット -> ベッド and 車いす -> 車椅子 inside that frame, を / が / の after the person.
 * Device magi.162 (Source 22-25), desk-checked on 34 sentences (frame4.py). Plain Java, unit-tested (CareFrameFixTest).
 */
public final class CareFrameFix {
    private CareFrameFix() {}

    private static final Map<String, String> PLACE = new HashMap<>(), ACT = new HashMap<>(), READ = new HashMap<>();
    private static final Set<String> VALID = new HashSet<>();

    /** magi.288: the slot words are data (resources jane/care_frame_words.tsv: kind TAB word TAB reading), not code */
    static {
        try (java.io.InputStream in = CareFrameFix.class.getResourceAsStream("/jane/care_frame_words.tsv")) {
            if (in != null) {
                java.io.BufferedReader r = new java.io.BufferedReader(new java.io.InputStreamReader(in, java.nio.charset.StandardCharsets.UTF_8));
                for (String line; (line = r.readLine()) != null; ) {
                    if (line.isEmpty() || line.startsWith("#")) continue;
                    String[] f = line.split("\t", -1);
                    if (f.length < 2 || f[1].isEmpty()) continue;
                    String reading = f.length > 2 ? f[2] : "";
                    switch (f[0]) {
                        case "place": PLACE.put(f[1], reading); break;
                        case "act": ACT.put(f[1], reading); break;
                        case "read": READ.put(f[1], reading); break;
                        case "valid": VALID.add(f[1]); break;
                        default: break;
                    }
                }
            }
        } catch (java.io.IOException ignored) { }
    }

    private static final String PERSON = "(さん|様|さま)を";
    //〜さんを、 X に/へ Y して|します|しました|しましょう (してください starts with して)
    private static final Pattern FRAME = Pattern.compile(PERSON + "(、?)([^、。をにへ]{1,6}?)([にへ])(お[^、。しす]{1,3}|[^、。しすおにへ]{1,3})(して|します|しました|しましょう)");
    //magi.197: transfer places widened: ストレッチャー (asked 12-08), and the forms both recognizers gave for the bed and
    //the wheelchair on 12-08 07:19-07:20 (ペットから車椅子 from Gemini and Whisper, ベット, 車いす, くるまいす); the
    //person may be followed by を, が or の (Gemini: 古田さんがベッドから...); the place words are written right
    private static final String TRANSFER_PLACE = "ベッド|ベット|ペット|車椅子|車いす|くるまいす|クルマイス|ストレッチャー";
    //magi.314 (device 12-14 10:15:17, said 「古田さんをストレッチャーに移乗します」, heard 移動): the destination alone
    //(〜さんをストレッチャーに移動します) is the frame as well; トイレ etc. are not transfer places, 移動 there stays
    //magi.354 (device magi.345 12-16 15:08, 「古田さんを三人でベッドに移動します」 twice): how many help may stand before
    //or after the places (三人で, 二人介助で, 三名介助で)
    private static final String TRANSFER_HOW = "(?:[一二三四五1-5１-５](?:人|名)(?:介助)?で、?)";
    private static final Pattern TRANSFER = Pattern.compile("(さん|様|さま)([をがの]、?)(" + TRANSFER_HOW + "?(?:(?:" + TRANSFER_PLACE + ")から)?"
            + TRANSFER_HOW + "?(?:" + TRANSFER_PLACE + ")に" + TRANSFER_HOW + "?)(移し|移動し|移動|異常し|以上し|移乗し|移乗)(て|ます)");
    private static final Pattern BED = Pattern.compile("ベット|ペット"), CHAIR = Pattern.compile("車いす|くるまいす|クルマイス");

    /** @param changes when not null, gets "rule before->after" for each change (the log) */
    public static String fix(String ja, List<String> changes) {
        if (ja == null || ja.isEmpty()) return ja;
        Matcher t = TRANSFER.matcher(ja);
        StringBuffer sb = new StringBuffer();
        while (t.find()) {
            //magi.212: always 移乗し before て / ます (移動て gave 移乗て, no word)
            String verb = t.group(4), to = "移乗し";
            String places = CHAIR.matcher(BED.matcher(t.group(3)).replaceAll("ベッド")).replaceAll("車椅子");
            if (changes != null && !verb.equals(to)) changes.add("transfer " + verb + "->" + to);
            if (changes != null && !places.equals(t.group(3))) changes.add("transfer_place " + t.group(3) + "->" + places);
            t.appendReplacement(sb, Matcher.quoteReplacement(t.group(1) + t.group(2) + places + to + t.group(5)));
        }
        t.appendTail(sb);
        Matcher m = FRAME.matcher(sb.toString());
        StringBuffer out = new StringBuffer();
        while (m.find()) {
            String place = m.group(3), act = m.group(5);
            String p = near(place, PLACE), a = near(act, ACT);
            if (p != null && changes != null) changes.add("frame_place " + place + "->" + p);
            if (a != null && changes != null) changes.add("frame_act " + act + "->" + a);
            m.appendReplacement(out, Matcher.quoteReplacement(m.group(1) + "を" + m.group(2) + (p != null ? p : place)
                    + m.group(4) + (a != null ? a : act) + m.group(6)));
        }
        m.appendTail(out);
        return grooming(out.toString(), changes);
    }

    /** magi.282: context rules from the data file jane/asr_context_fix.tsv (name, context regex, wrong regex,
     *  replacement): applied only when the context is in the sentence. The words live in the data, not here */
    private static final List<Pattern[]> CONTEXT_RULES = new java.util.ArrayList<>();
    private static final List<String[]> CONTEXT_TEXT = new java.util.ArrayList<>();
    static {
        try (java.io.InputStream in = CareFrameFix.class.getResourceAsStream("/jane/asr_context_fix.tsv")) {
            if (in != null) {
                java.io.BufferedReader r = new java.io.BufferedReader(new java.io.InputStreamReader(in, java.nio.charset.StandardCharsets.UTF_8));
                for (String line; (line = r.readLine()) != null; ) {
                    if (line.isEmpty() || line.startsWith("#")) continue;
                    String[] f = line.split("\t", -1);
                    if (f.length < 4) continue;
                    try {
                        CONTEXT_RULES.add(new Pattern[]{Pattern.compile(f[1]), Pattern.compile(f[2])});
                        CONTEXT_TEXT.add(new String[]{f[0], f[3]});
                    } catch (RuntimeException ignored) { }   //a bad line is skipped, the others still apply
                }
            }
        } catch (java.io.IOException ignored) { }
    }
    static String grooming(String s, List<String> changes) {
        String r = s;
        for (int i = 0; i < CONTEXT_RULES.size(); i++) {
            Pattern[] p = CONTEXT_RULES.get(i);
            if (!p[0].matcher(r).find()) continue;
            String next = p[1].matcher(r).replaceAll(CONTEXT_TEXT.get(i)[1]);
            if (changes != null && !next.equals(r)) changes.add(CONTEXT_TEXT.get(i)[0] + " " + r.length() + " chars");
            r = next;
        }
        return r;
    }

    /** the one word of the slot one kana away from w, or null (w right, unknown, or two words as near) */
    static String near(String w, Map<String, String> slot) {
        if (slot.containsKey(w) || VALID.contains(w)) return null;
        String r = READ.get(w);
        if (r == null && w.matches("[ぁ-ん]+")) r = w;
        if (r == null) return null;
        String best = null;
        int bestD = Integer.MAX_VALUE, second = Integer.MAX_VALUE;
        for (Map.Entry<String, String> e : slot.entrySet()) {
            int d = distance(r, e.getValue());
            if (d < bestD) { second = bestD; bestD = d; best = e.getKey(); }
            else if (d < second) second = d;
        }
        return bestD <= 1 && second > bestD ? best : null;
    }

    static int distance(String a, String b) {
        int[] d = new int[b.length() + 1];
        for (int j = 0; j <= b.length(); j++) d[j] = j;
        for (int i = 1; i <= a.length(); i++) {
            int prev = d[0];
            d[0] = i;
            for (int j = 1; j <= b.length(); j++) {
                int tmp = d[j];
                d[j] = Math.min(Math.min(d[j] + 1, d[j - 1] + 1), prev + (a.charAt(i - 1) == b.charAt(j - 1) ? 0 : 1));
                prev = tmp;
            }
        }
        return d[b.length()];
    }
}
