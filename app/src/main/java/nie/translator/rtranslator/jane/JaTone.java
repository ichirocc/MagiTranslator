package nie.translator.rtranslator.jane;

import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.ArrayList;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The tone of a Nepali or Vietnamese sentence carried into its Japanese (the user, 2026-12-25): the model answers almost
 * everything in です / ます and often drops what "है", "nhé" add. Works on the finished translation, whichever engine wrote it.
 * <ul>
 *   <li>है, nhé, nhỉ, nha -> ね; नि, không ... đâu -> よ, only after a statement, a request or an invitation;</li>
 *   <li>plain Japanese (飲んで, 飲む？) only where the source shows it is said to a close person (तिमी, खाऊ, tớ, cậu) and nothing
 *       in it is polite. Without such a sign the です / ます stays.</li>
 * </ul>
 * A sentence whose ending is not in the tables stays as it is, and then so does the whole text: no mix of the two. What is
 * said (numbers, who, a denial, a ban, a question) is never changed. -Djane.jaTone=false turns it off. Plain Java.
 */
public final class JaTone {
    private JaTone() {}

    private static final String L = "[\\u0900-\\u0963\\u0966-\\u097F]", NS = "(?<!" + L + ")", NE = "(?!" + L + ")";
    private static final Pattern NE_POLITE = Patterns.of("तपा[इई]|हजुर|यहाँलाई|कृपया|नुहो|नुहु|नुभ|नुस्|नुपर्ला|सर|म्याडम");
    // the forms said to तिमी / तँ: खाऊ, नखाऊ, खान्छौ, खायौ, आइज
    private static final Pattern NE_CLOSE = Patterns.of(NS + "(?:तिमी(?:ले|लाई|सँग)?|तिम्रो|तिम्रा|तँ|तैंले|तेरो|यार)" + NE
            + "|" + L + "(?:न्छौ|दैनौ|यौ|थ्यौ|नौ)" + NE + "|" + NS + "न?(?:खाऊ|पिऊ|जाऊ|आऊ|देऊ|लेऊ|धोऊ|बनाऊ|लगाऊ|उठाऊ|छोडिदेऊ|गरिदेऊ|आइज|गइज)" + NE
            + "|" + NS + "न?(?:बस|गर|हेर|भन|पर्ख|सुत|उठ|राख|खोल|सुन)\\s+(?:है|न)" + NE + "|(?:छ|छैन|छु|छैनँ|[ेा]ँ|्यो)\\s+के(?=\\s*(?:[।!]|$))");
    private static final Pattern NE_HAI = Patterns.of("\\sहै(?=[\\s।!?,]*$)"), NE_NI = Patterns.of("\\sनि(?=[\\s।!]*$)");

    private static final String B = "(?<![\\p{L}\\p{M}])", E = "(?![\\p{L}\\p{M}])";
    private static final Pattern VI_POLITE = vi(B + "(?:ạ|dạ|vâng|thưa|xin|mời|vui lòng|làm ơn|kính|quý|tôi|em|anh|chị|bác|ông|bà|cụ|cô|chú|cháu|con|ngài|sếp|bạn)" + E);
    private static final Pattern VI_CLOSE = vi(B + "(?:tớ|cậu(?! (?:tôi|em|ấy|của|bé))|(?<!lông |chân |mí )mày|tao(?! (?:nhã|đàn))|ủa|trời ơi|ối|ui da|quá trời|quá đi|nè(?=\\s*[.!?]*$)|hen(?=\\s*[.!?]*$)"
            + "|thật hả|hết hồn)" + E);
    private static final Pattern VI_NHE = vi(B + "(?:nhé|nha|nhá|nghen|hen|nhỉ|ha)(?:\\s+ạ)?(?=[\\s.!?]*$)");
    private static final Pattern VI_DAU = vi(B + "(?:không|chưa|chẳng|chả)" + E + "[^.!?,]*" + B + "đâu(?:\\s+ạ)?(?=[\\s.!]*$)");
    private static Pattern vi(String r) { return Patterns.of(r, Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE); }

    private static final Pattern SRC_SENTENCE = Patterns.of("(?<=[।!?…])\\s*|(?<=[.])\\s+"), JA_SENTENCE = Patterns.of("(?<=[。！？!?])");

    public static boolean enabled() { return Boolean.parseBoolean(System.getProperty("jane.jaTone", "true")); }

    /** the Japanese with the tone of the source ({@code lang}: ne or vi); the same text when there is nothing to carry over */
    public static String fit(String source, String lang, String ja) {
        if (source == null || ja == null || ja.trim().isEmpty() || !enabled()) return ja;
        if (!"ne".equals(lang) && !"vi".equals(lang)) return ja;
        return MagiText.pick("tone", () -> fitJava(source, lang, ja), ja, source, lang);
    }

    private static String fitJava(String source, String lang, String ja) {
        boolean ne = "ne".equals(lang);
        String src = java.text.Normalizer.normalize(source, java.text.Normalizer.Form.NFC).replace('|', '।');
        List<String> from = parts(SRC_SENTENCE, src), to = parts(JA_SENTENCE, ja);
        if (to.isEmpty()) return ja;
        boolean paired = from.size() == to.size();
        if (!(ne ? NE_POLITE : VI_POLITE).matcher(src).find() && (ne ? NE_CLOSE : VI_CLOSE).matcher(src).find()) {
            List<String> plain = new ArrayList<>();
            for (String s : to) {
                String p = plain(s);
                if (p == null) { plain = null; break; }
                plain.add(p);
            }
            if (plain != null) to = plain;
        }
        // the closing word belongs to its own sentence; when the model cut the text otherwise, only the last one is sure
        for (int i = 0; i < to.size(); i++) {
            String s = paired ? from.get(i) : i == to.size() - 1 && !from.isEmpty() ? from.get(from.size() - 1) : "";
            if ((ne ? NE_HAI : VI_NHE).matcher(s).find()) to.set(i, closed(to.get(i), "ね"));
            else if ((ne ? NE_NI : VI_DAU).matcher(s).find()) to.set(i, closed(to.get(i), "よ"));
        }
        return String.join("", to);
    }

    private static List<String> parts(Pattern p, String text) {
        List<String> out = new ArrayList<>();
        for (String s : p.split(text)) if (!s.trim().isEmpty()) out.add(s);
        return out;
    }

    // ---- ね / よ ----

    private static final Pattern MARK = Patterns.of("[。！!\\s]*$");
    private static final Pattern TAKES_NE = Patterns.of("(?:です|ます|でした|ました|ください|ましょう|[うくぐすつぬぶむる]|[てで]|ないで|[えけせてねべめれ]よう|[おこごそとのぼもろ]う|[しいた]い|だ|った|んだ)$");
    private static final Pattern NO_NE = Patterns.of("(?:ない|ません)$|^(?:どうも|本当に)?ありがとうございま|(?:です|ます|た)(?:が|けど)$");
    private static final Pattern TAKES_YO = Patterns.of("(?:です|ます|でした|ました|ません|ませんでした|[うくぐすつぬぶむる]|い|だ|た)$");
    private static final Pattern NO_YO = Patterns.of("(?:ましょう|でしょう|だろう|さい|よう)$");

    private static String closed(String s, String word) {
        Matcher m = MARK.matcher(s);
        if (!m.find()) return s;
        String body = s.substring(0, m.start()), mark = s.substring(m.start());
        boolean fits = word.equals("ね") ? TAKES_NE.matcher(body).find() && !NO_NE.matcher(body).find()
                : TAKES_YO.matcher(body).find() && !NO_YO.matcher(body).find();
        return fits ? body + word + mark : s;
    }

    // ---- です / ます -> plain ----

    private static final Pattern SENTENCE = Patterns.of("^(.*?)(よね|かね|[ねよか])?([。！？!?\\s]*)$", Pattern.DOTALL);
    private static final Pattern POLITE_LEFT = Patterns.of("です|ます|ました|ません|ございま|くださ");
    /** set phrases, whole sentence or after a comma */
    private static final String[][] SET = {
            {"ありがとうございます", "ありがとう"}, {"ありがとうございました", "ありがとう"}, {"おはようございます", "おはよう"},
            {"すみません", "ごめん"}, {"申し訳ありません", "ごめん"}, {"大丈夫です", "大丈夫"}, {"お願いします", "お願い"}, {"そうです", "そう"},
    };
    // nouns and な-words that end in い: きれいです -> きれいだ; not 飲みたい, 行ってみたい, 冷たい, which take no だ
    private static final Pattern NOUN_I = Patterns.of("(?:きれい|綺麗|嫌い|きらい|お願い|ぐらい|くらい|(?<![飲読休頼住噛組摘踏盗悩進楽囲畳挟てで])(?<![楽親悲惜苦]し)みたい|違い|手伝い|匂い|におい|いっぱい|せい|笑い|思い|使い|買い|払い|会い)$");
    /** the stem before ます ends in one of these sounds but the verb is ichidan (起きる, not 起く) */
    private static final Pattern ICHIDAN_I = Patterns.of("(?:[見居着似煮]|起き|生き|でき|出来|飽き|尽き|過ぎ|すぎ|落ち|満ち|降り|下り|おり|借り|足り|懲り|浴び|伸び|延び|信じ|感じ|閉じ|通じ|生じ|禁じ|(?<!\\p{IsHan})しみ|染み|[てで][いみ]|んい|[人名匹頭羽]い|"
            + "(?<=[がはもにで])い)$");
    private static final Pattern ICHIDAN_E = Patterns.of("(?:[えけげせぜてでねへべめれ]|[出寝経得])$");
    /** 〜し + ます: a verb in す, not する: 話します -> 話す */
    private static final Pattern GODAN_S = Patterns.of("(?:(?<!\\p{IsHan})[話出押消直治返貸探渡外倒回放指刺差示移写離通流残隠汚冷燃動起増減落戻壊試許乾沸癒]|見[直渡出逃回]|取消|引出|追越|仕返|(?:[起落]こ|落と|動か|乾か|沸か|冷や|増や|減ら|濡ら|鳴ら|散ら|済ま|飲ま|食べさ|暮ら|驚か|"
            + "なく|無く|亡く|くら|ころが|転が|転ば|伸ば|飛ば|寝か|覚ま|冷ま|励ま|見つけ出|思い出|見下ろ|下ろ|降ろ|おろ|起こ|はな|かえ|わた|さが))し$");
    private static final Pattern SURU = Patterns.of("(?:[\\p{IsHan}]{2}|[をにくもはがと]|[\\p{IsKatakana}ー]|(?:お)?(?:世話|掃除|電話|食事|風呂|料理|話|びっくり|ゆっくり|ゆっくりと|はっきり|しっかり|ほっと|どきどき|ドキドキ|"
            + "イライラ|そう|こう|どう|うんざり|がっかり))し$");
    private static final Set<String> HONORED = new HashSet<>(Arrays.asList("いただき", "頂き", "ござい", "いらっしゃい", "おっしゃい", "くださり", "ください", "召し上がり", "なさい", "まいり", "参り", "伺い", "いたし", "致し", "おり"));
    private static final String I = "いきぎしちにびみり", U = "うくぐすつぬぶむる", A = "わかがさたなばまら", O = "おこごそとのぼもろ";

    /** one Japanese sentence in plain form; the sentence itself when it is plain already; null when its ending is not known */
    static String plain(String s) {
        Matcher m = SENTENCE.matcher(s);
        if (!m.find()) return null;
        String body = m.group(1), end = m.group(2) == null ? "" : m.group(2), mark = m.group(3);
        boolean asks = end.startsWith("か") || mark.contains("？") || mark.contains("?");
        String known = set(body);
        if (known != null) return known + (asks ? "" : end) + (asks ? "？" : mark);
        String p = core(body, asks);
        if (p == null || POLITE_LEFT.matcher(p).find()) return null;
        if (p.equals(body)) return end.startsWith("か") ? s : p + end + mark;   // nothing polite in it
        if (body.endsWith("ましょう") && end.equals("か")) return p + end + mark;
        if (asks) return end.equals("かね") ? null : p + "？";
        return p + end + mark;
    }

    private static String set(String body) {
        for (String[] w : SET) {
            if (!body.endsWith(w[0])) continue;
            String head = body.substring(0, body.length() - w[0].length());
            if (head.isEmpty() || head.endsWith("、") || head.equals("どうも") || head.equals("本当に")) return POLITE_LEFT.matcher(head).find() ? null : (head.equals("どうも") ? "" : head) + w[1];
        }
        return null;
    }

    private static String cut(String s, String tail) { return s.endsWith(tail) ? s.substring(0, s.length() - tail.length()) : null; }

    private static String core(String s, boolean asks) {
        String h;
        if ((h = cut(s, "でください")) != null || (h = cut(s, "てください")) != null) return h + s.charAt(h.length());
        if ((h = cut(s, "をください")) != null) return h + "をちょうだい";
        if ((h = cut(s, "なければなりません")) != null || (h = cut(s, "なければいけません")) != null) return h + "ないといけない";
        if ((h = cut(s, "てはいけません")) != null) return h + "ちゃだめ";
        if ((h = cut(s, "ませんでした")) != null) return with(h, "なかった", A);
        if ((h = cut(s, "ませんか")) != null || (h = cut(s, "ません")) != null) {
            if (h.endsWith("ではあり") || h.endsWith("じゃあり")) return h.substring(0, h.length() - 4) + "じゃない";
            return with(h, "ない", A);
        }
        if ((h = cut(s, "ましょう")) != null) return volitional(h);
        if ((h = cut(s, "ました")) != null) return past(h);
        if ((h = cut(s, "ます")) != null) return with(h, "る", U);
        if ((h = cut(s, "でしょう")) != null) return asks ? null : h + "だろう";
        if ((h = cut(s, "でした")) != null) return h.isEmpty() || h.endsWith("ん") ? null : h + "だった";
        if ((h = cut(s, "んです")) != null || (h = cut(s, "のです")) != null && !h.endsWith("も")) return h + (asks ? "の" : "んだ");
        if ((h = cut(s, "です")) != null) {
            if (h.isEmpty() || h.endsWith("結構") || h.endsWith("から") || h.endsWith("ない") && asks && h.endsWith("じゃない")) return null;
            if (h.endsWith("い") && !NOUN_I.matcher(h).find() || h.endsWith("かった")) return h;
            return asks ? h : h + "だ";
        }
        return s;
    }

    /** the stem before ます + る / ない / なかった: ichidan as it is, godan with its last sound moved to {@code row} */
    private static String with(String stem, String tail, String row) {
        if (stem.isEmpty() || honored(stem) || stem.endsWith("すみ") && !tail.equals("る")) return null;   // すみません inside a sentence
        boolean dict = tail.equals("る");
        if (ends(stem, "来") || ends(stem, "き") && stem.matches("(?:.*(?:[てにへ、]|んで))?き")) return dict ? stem.replaceFirst("き$", "く") + "る" : stem.replaceFirst("き$", "こ") + tail;
        if (stem.endsWith("し")) {
            if (GODAN_S.matcher(stem).find()) return moved(stem, row) + (dict ? "" : tail);
            if (stem.equals("し") || SURU.matcher(stem).find()) return dict ? stem.substring(0, stem.length() - 1) + "する" : stem + tail;
            return null;
        }
        if (stem.endsWith("あり") && !stem.endsWith("であり") && !dict) return stem.substring(0, stem.length() - 2) + tail;   // ありません -> ない
        if (ICHIDAN_E.matcher(stem).find() || ICHIDAN_I.matcher(stem).find()) return stem + tail;
        String g = moved(stem, row);
        return g == null ? null : g + (dict ? "" : tail);
    }

    private static boolean ends(String s, String w) { return s.endsWith(w); }

    private static boolean honored(String stem) {
        for (String h : HONORED) if (stem.endsWith(h)) return true;
        return stem.matches(".*[らまかさたなばわがり]れ") && !stem.matches(".*(?:[忘離流慣晴別暴現汚隠壊倒触折遅疲晒濡枯切][らまかさたなばわがり]?れ|べられ|けられ|てられ|こられ|来られ|見られ|起きられ|いられ|寝られ)")
                || stem.matches(".*お[^、。]{1,6}(?:に)?(?:なり|し)");   // 飲まれます, お持ちします
    }

    private static String moved(String stem, String row) {
        int k = I.indexOf(stem.charAt(stem.length() - 1));
        return k < 0 || stem.length() < 2 ? null : stem.substring(0, stem.length() - 1) + row.charAt(k);
    }

    private static String volitional(String stem) {
        if (stem.isEmpty() || honored(stem)) return null;
        if (stem.endsWith("し") && !GODAN_S.matcher(stem).find()) return stem.equals("し") || SURU.matcher(stem).find() ? stem + "よう" : null;
        if (stem.endsWith("来")) return stem + "よう";
        if (!stem.endsWith("し") && (ICHIDAN_E.matcher(stem).find() || ICHIDAN_I.matcher(stem).find())) return stem + "よう";
        String g = moved(stem, O);
        return g == null ? null : g + "う";
    }

    private static String past(String stem) {
        if (stem.isEmpty() || honored(stem)) return null;
        if (stem.endsWith("来") || stem.endsWith("し")) return stem.endsWith("し") && !GODAN_S.matcher(stem).find() && !stem.equals("し") && !SURU.matcher(stem).find() ? null : stem + "た";
        if (stem.matches("(?:.*(?:[てにへ、]|んで))?き")) return stem + "た";   // 来ました written in kana
        if (ICHIDAN_E.matcher(stem).find() || ICHIDAN_I.matcher(stem).find()) return stem + "た";
        if (stem.length() < 2) return null;
        String h = stem.substring(0, stem.length() - 1);
        switch (stem.charAt(stem.length() - 1)) {
            case 'き': return h + (h.endsWith("行") || h.matches("(?:.*[てでにへ、])?い") ? "った" : "いた");
            case 'ぎ': return h + "いだ";
            case 'に': case 'び': case 'み': return h + "んだ";
            case 'い': case 'ち': case 'り': return h + "った";
            default: return null;
        }
    }
}
