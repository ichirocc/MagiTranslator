package nie.translator.rtranslator.jane.ir;

import nie.translator.rtranslator.jane.Patterns;
import java.util.regex.Pattern;
import java.util.regex.Matcher;

/**
 * Everyday-conversation reversal traps (owner's general-conversation dictionary, layer 4):
 * もう少し rendered as "finished", 貸す/借りる direction swapped, medicine taken with पिउनु (drink) instead of खानु.
 * Measured on the phrasebook pairs: 0 false positives.
 */
public final class Traps {
    private Traps() {}

    private static final Pattern JA_MORE = Patterns.of("もう少し|もうちょっと|あと少し|もう一度|もういちど");
    private static final Pattern JA_DONE = Patterns.of("終わ|済|完了|しまい|ました");
    private static final Pattern NE_DONE = Patterns.of("सकियो|सकिएको|सकिसक्यो|सकिसकेको");
    private static final Pattern JA_LEND_REQ = Patterns.of("貸して(ください|下さい|もらえ|くれ|いただけ)");
    private static final Pattern JA_BORROW = Patterns.of("借り(て|ます|たい|る|ても)");
    private static final Pattern NE_TAKE_IMP = Patterns.of("सापटी\\s*लिनुहोस्");
    private static final Pattern NE_GIVE_SELF = Patterns.of("सापटी\\s*दि(न्छु|न्छौं|एँ|एको छु)");
    private static final Pattern JA_MEDICINE = Patterns.of("薬[^。]*飲");
    private static final Pattern NE_DRINK_MEDICINE = Patterns.of("औषधि[^।]{0,15}पि(उ|औं|ए|इ|यो)");

    /** もう少し / もう一度 (more, again) rendered as "finished" */
    public static boolean adverbReversed(String ja, String ne) {
        return JA_MORE.matcher(ja).find() && !JA_DONE.matcher(ja).find() && NE_DONE.matcher(ne).find();
    }

    /** 貸してください -> "please borrow", or 借ります -> "I will lend" */
    public static boolean directionReversed(String ja, String ne) {
        if (JA_LEND_REQ.matcher(ja).find()) return NE_TAKE_IMP.matcher(ne).find();
        return JA_BORROW.matcher(ja).find() && NE_GIVE_SELF.matcher(ne).find();
    }

    /** 薬を飲む rendered with पिउनु (Nepali takes tablets with खानु) */
    public static boolean medicineDrink(String ja, String ne) {
        return JA_MEDICINE.matcher(ja).find() && NE_DRINK_MEDICINE.matcher(ne).find();
    }

    // --- OJT traps (owner's OJT dictionary, layer 4)
    private static final Pattern JA_ALONE = Patterns.of("一人で|ひとりで|自分で");
    private static final Pattern JA_SELFWILL = Patterns.of("勝手|好き");
    private static final Pattern NE_SELFWILL = Patterns.of("आफूखुसी|मनपरी");
    private static final Pattern JA_USED_TO = Patterns.of("慣れ");
    private static final Pattern JA_CARELESS = Patterns.of("油断|不注意|雑");
    private static final Pattern NE_CARELESS = Patterns.of("लापरवाही|हेलचेक्र्याइँ");
    private static final Pattern JA_ADVISED = Patterns.of("注意され|注意した|注意を受け|指導され");
    private static final Pattern JA_ANGER = Patterns.of("怒|叱");
    private static final Pattern NE_ANGER = Patterns.of("रिसा|रिस उठ|गाली");
    private static final Pattern JA_WATCH_OVER = Patterns.of("見守");
    private static final Pattern NE_WATCH_OVER = Patterns.of("निगरानी|रेखदेख|छेउ|नजिक|साथ|सहयोग|ध्यान|सुरक्षा");

    /** 一人でやって (on your own) -> आफूखुसी (as you please), 慣れた (used to it) -> लापरवाही (careless),
     *  注意された (was advised) -> रिसाउनुभयो/गाली (was scolded in anger): each turns guidance into its opposite */
    public static boolean guidanceReversed(String ja, String ne) {
        if (JA_ALONE.matcher(ja).find() && !JA_SELFWILL.matcher(ja).find() && NE_SELFWILL.matcher(ne).find()) return true;
        if (JA_USED_TO.matcher(ja).find() && !JA_CARELESS.matcher(ja).find() && NE_CARELESS.matcher(ne).find()) return true;
        return JA_ADVISED.matcher(ja).find() && !JA_ANGER.matcher(ja).find() && NE_ANGER.matcher(ne).find();
    }

    /** 見守る (watch over for safety) rendered as a plain "look" with no supervision / staying-near word */
    public static boolean watchOverLost(String ja, String ne) {
        return JA_WATCH_OVER.matcher(ja).find() && !NE_WATCH_OVER.matcher(ne).find();
    }

    // --- care-floor traps (owner's 4-layer dictionary, layer 4)
    private static final Pattern JA_ITCH = Patterns.of("かゆ|痒");
    private static final Pattern JA_PAIN = Patterns.of("痛");
    private static final Pattern NE_PAIN = Patterns.of("दुख");
    private static final Pattern NE_ITCH = Patterns.of("चिला");
    private static final Pattern JA_CAUSATIVE = Patterns.of("飲ませ|食べさせ");
    private static final Pattern NE_SELF_EAT = Patterns.of("खानुहोस्|पिउनुहोस्");
    private static final Pattern NE_CAUSATIVE = Patterns.of("खुवा|पिला|लगाउ");
    private static final Pattern JA_BREAK = Patterns.of("休憩");
    private static final Pattern JA_DAY_OFF = Patterns.of("休み|休暇|有給");
    private static final Pattern NE_DAY_OFF = Patterns.of("बिदा");

    /** かゆい -> दुख्छ (pain), 飲ませて -> खानुहोस् (you eat it yourself), 休憩 -> बिदा (a day off), insulin -> खुराउनुहोस् (by mouth) */
    public static boolean careWordSwapped(String ja, String ne) {
        if (JA_ITCH.matcher(ja).find() && !JA_PAIN.matcher(ja).find() && NE_PAIN.matcher(ne).find() && !NE_ITCH.matcher(ne).find()) return true;
        if (JA_CAUSATIVE.matcher(ja).find() && NE_SELF_EAT.matcher(ne).find() && !NE_CAUSATIVE.matcher(ne).find()) return true;
        if (JA_EYE_DROPS.matcher(ja).find() && (!NE_EYE.matcher(ne).find() || NE_ORAL.matcher(ne).find())) return true;
        if (JA_INSULIN.matcher(ja).find() && (NE_BY_MOUTH.matcher(ne).find() || NE_INSULIN_EATEN.matcher(ne).find() || !JA_MEAL.matcher(ja).find() && NE_EATEN.matcher(ne).find())) return true;
        return JA_BREAK.matcher(ja).find() && !JA_DAY_OFF.matcher(ja).find() && NE_DAY_OFF.matcher(ne).find();
    }

    // insulin is injected: never खुराउनु (to give by mouth; खुराक is the dose), and "eat" or "drink" only when the Japanese speaks of a meal or a medicine too
    private static final Pattern JA_INSULIN = Patterns.of("インスリン|インシュリン");
    private static final Pattern NE_BY_MOUTH = Patterns.of("खुरा(?!क)");
    private static final Pattern JA_MEAL = Patterns.of("食|飲|ご飯|ごはん|おやつ|薬");
    private static final Pattern NE_EATEN = Patterns.of("खुवा|पिला|(?<![\\u0900-\\u0963])(?:खान|खाए|खाने|पिउ|पिए|निल|सेवन)");
    /** the verb right after the insulin and its dose: wrong whatever else is said (खाना खानुअघि ६ एकाइ इन्सुलिन सेवन गर्नुहोस्) */
    private static final Pattern NE_INSULIN_EATEN = Patterns.of("इन्सुलिन(?:\\s+(?:[0-9०-९]{1,3}|एकाइ|युनिट|पनि|अझै|त)){0,3}\\s+(?:सेवन|खुवा|पिला|खान(?!ा)|खाए|पिउ|पिए|निल)");

    // 目薬 / 点眼 (eye drops): the Nepali must say "eye" (आँखा) and not an oral-medicine verb. Device, 2026-12-02:
    // 目薬を一つずつしてください -> आईडिप ... लिनुहोस् (a made-up "eye drop" and "take it", read as swallowing)
    private static final Pattern JA_EYE_DROPS = Patterns.of("目薬|点眼");
    private static final Pattern NE_EYE = Patterns.of("आँखा|आंखा");
    private static final Pattern NE_ORAL = Patterns.of("खानुहोस्|पिउनुहोस्|निल्नुहोस्|लिनुहोस्");

    // --- ne -> ja: "can I or not" (सक्छु कि सक्दिनँ) rendered as a flat "I cannot"
    private static final Pattern NE_CAN_OR_NOT = Patterns.of("सक्छु कि सक्दिनँ|सक्छु कि सक्दिन");
    private static final Pattern JA_WHETHER = Patterns.of("かどうか|か不安|か心配|か分から|自信|務まるか|できるか");

    public static boolean alternativeLost(String ne, String ja) {
        return NE_CAN_OR_NOT.matcher(ne).find() && !JA_WHETHER.matcher(ja).find();
    }

    // --- seasonal traps (owner's 365-day dictionary, layer 4)
    private static final Pattern JA_HEATSTROKE = Patterns.of("熱中症");
    private static final Pattern NE_FEVER = Patterns.of("ज्वरो");
    private static final Pattern NE_HEAT = Patterns.of("हिट|गर्मी|लु ");
    private static final Pattern JA_SWITCH_OFF = Patterns.of("(スイッチ|電源|暖房|ヒーター)[^。]*(切|消)");
    private static final Pattern NE_TURN_ON = Patterns.of("चलाउनुहोस्|अन गर्नुहोस्");
    private static final Pattern NE_TURN_OFF = Patterns.of("बन्द|अफ");
    private static final Pattern JA_GETS_COLD = Patterns.of("冷える|冷えない|冷え込");
    private static final Pattern NE_MAKE_COLD = Patterns.of("चिसो बनाउनुहोस्|चिसो पार्नुहोस्");

    /** 熱中症 -> ज्वरो (fever), turn the heater OFF -> turn it ON, (the body) gets cold -> make it cold */
    public static boolean seasonalReversed(String ja, String ne) {
        if (JA_HEATSTROKE.matcher(ja).find() && NE_FEVER.matcher(ne).find() && !NE_HEAT.matcher(ne).find()) return true;
        if (JA_SWITCH_OFF.matcher(ja).find() && NE_TURN_ON.matcher(ne).find() && !NE_TURN_OFF.matcher(ne).find()) return true;
        return JA_GETS_COLD.matcher(ja).find() && NE_MAKE_COLD.matcher(ne).find();
    }

    // --- polysemous care words: the Nepali shows only the wrong sense (熱を下げる as "take away", 布団をかける as "phone")
    private static final String[][] SENSES = {
            {"下げる(熱・血圧)", "(熱|血圧|体温|熱さまし)[^。]{0,6}下げ", "लैजा|हटाउ", "घट|कम"},
            {"下げる(食器)", "(食器|お皿|皿|お膳|トレー|下膳)[^。]{0,6}下げ|下膳", "घटाउ|कम गर", "लैजा|हटाउ|उठाउ|सफा"},
            {"かける(声)", "声を?かけ|声かけ", "फोन", "बोला|कुरा|भन"},
            {"かける(布団)", "(布団|毛布|タオルケット|ひざ掛け|膝掛け)[^。]{0,4}かけ", "फोन|बोला", "ओढा|ढाक|राख"},
            {"上がる(熱)", "熱が上が", "माथि", "बढ|आयो|आउ"},
            {"出る(便)", "(便|うんち|おしっこ|尿)が出", "बाहिर", "दिसा|पिसाब|मल|मूत्र"}
    };
    private static final Pattern[][] SENSE_P = new Pattern[SENSES.length][];
    static {
        for (int i = 0; i < SENSES.length; i++)
            SENSE_P[i] = new Pattern[]{Patterns.of(SENSES[i][1]), Patterns.of(SENSES[i][2]), Patterns.of(SENSES[i][3])};
    }

    /** @return the sense label when the Nepali carries only the wrong sense, else null */
    public static String wordSense(String ja, String ne) {
        for (int i = 0; i < SENSES.length; i++)
            if (SENSE_P[i][0].matcher(ja).find() && SENSE_P[i][1].matcher(ne).find() && !SENSE_P[i][2].matcher(ne).find()) return SENSES[i][0];
        return null;
    }

    // --- opposite pairs: the source says one side and the output only the other (昨日 -> भोलि, 右 -> बायाँ)
    private static final String[][] ANTONYMS = {
            {"昨日/明日", "昨日|きのう", "हिजो", "明日|あした", "भोलि"},
            {"右/左", "右", "दायाँ|दाहिने", "左", "बायाँ|देब्रे"},
            {"朝/夜", "朝", "बिहान", "夜|晩|夕方", "बेलुका|राति|साँझ"},
            {"熱/冷", "熱い|暑い|あつい", "तातो|गर्मी", "冷たい|寒い|つめたい|さむい", "चिसो|जाडो"}
    };
    private static final Pattern[][] ANTONYM_P = new Pattern[ANTONYMS.length][];
    static {
        for (int i = 0; i < ANTONYMS.length; i++)
            ANTONYM_P[i] = new Pattern[]{Patterns.of(ANTONYMS[i][1]), Patterns.of(ANTONYMS[i][2]), Patterns.of(ANTONYMS[i][3]), Patterns.of(ANTONYMS[i][4])};
    }

    /** @param srcIsJa true for ja -> ne; @return the pair label when swapped, else null */
    public static String antonymSwapped(String src, String hyp, boolean srcIsJa) {
        for (int i = 0; i < ANTONYMS.length; i++) {
            Pattern ja1 = ANTONYM_P[i][0], ne1 = ANTONYM_P[i][1], ja2 = ANTONYM_P[i][2], ne2 = ANTONYM_P[i][3];
            Pattern[][] sides = srcIsJa ? new Pattern[][]{{ja1, ne1, ja2, ne2}, {ja2, ne2, ja1, ne1}}
                                        : new Pattern[][]{{ne1, ja1, ne2, ja2}, {ne2, ja2, ne1, ja1}};
            for (Pattern[] sd : sides)
                if (sd[0].matcher(src).find() && !sd[2].matcher(src).find() && sd[3].matcher(hyp).find() && !sd[1].matcher(hyp).find())
                    return ANTONYMS[i][0];
        }
        return null;
    }

    // --- counter (助数詞) swapped: the same number with another unit (3人 -> ३ पटक). Mirrors metrics._counter_mismatch.
    private static final String[][] COUNTERS = {
        {"PERSON", "人|名", "जना"}, {"TIMES", "回|度", "पटक|चोटि|पल्ट"}, {"DAY", "日|日間", "दिन|गते"},
        {"HOUR", "時間", "घण्टा"}, {"MINUTE", "分", "मिनेट"}, {"YEN", "円", "येन"}, {"KG", "キロ|kg", "किलो|केजी"},
        {"TIME_OCLOCK", "時", "बजे|बज्यो"}, {"AGE", "歳|才", "वर्ष|बर्ष|उमेर"},
        {"MONTH", "月|ヶ月|か月", "महिना|महिने|मार्च|अप्रिल|जनवरी"}};
    private static final Pattern JA_COUNTER = Patterns.of("([0-9０-９]+)\\s*(人|名|回|度|日間|日|時間|時|分|円|キロ|kg|歳|才|ヶ月|か月|月)");
    private static final Pattern NE_COUNTER = Patterns.of("([0-9]+)\\s*(\\S+)");

    private static java.util.Map<String, java.util.Set<String>> units(String t, boolean ja) {
        java.util.Map<String, java.util.Set<String>> out = new java.util.HashMap<>();
        Matcher m = (ja ? JA_COUNTER : NE_COUNTER).matcher(t);
        while (m.find()) {
            String d = m.group(1);
            StringBuilder sb = new StringBuilder();
            for (char c : d.toCharArray()) sb.append(c >= '０' && c <= '９' ? (char) ('0' + c - '０') : c);
            String n = sb.toString().replaceFirst("^0+(?=.)", "");
            for (String[] c : COUNTERS) {
                boolean hit = ja ? m.group(2).matches(c[1]) : Patterns.of("^(?:" + c[2] + ")").matcher(m.group(2)).find();
                if (hit) out.computeIfAbsent(n, k -> new java.util.HashSet<>()).add(c[0]);
            }
        }
        return out;
    }

    /** "3" when 3人 became ३ पटक etc., else null. ja is the kanji-to-digits form of the source. */
    public static String counterMismatch(String jaDigits, String ne) {
        StringBuilder t = new StringBuilder();
        for (char c : ne.toCharArray()) t.append(c >= '\u0966' && c <= '\u096F' ? (char) ('0' + c - 0x966) : c);
        java.util.Map<String, java.util.Set<String>> a = units(jaDigits, true), b = units(t.toString(), false);
        for (java.util.Map.Entry<String, java.util.Set<String>> e : a.entrySet()) {
            java.util.Set<String> nb = b.get(e.getKey());
            if (nb != null && java.util.Collections.disjoint(e.getValue(), nb)) return e.getKey();
        }
        return null;
    }

    // --- a Nepali output stuck in a loop (पहिलो पहिलो पहिलो ..., सिकाइसँगै ×3): the same 1-4 word group three
    // times in a row, at least 4 letters long (हे हे हे for えへへ is laughter). Mirrors metrics._ne_loop.
    private static final Pattern NE_SPLIT = Patterns.of("[\\s\u0964\u0965,.!?;:\"\u201c\u201d()\u2026\\-]+");

    /** {@link #neLoop} unless the Japanese says the phrase as often: 洗いづらい、洗いづらい、洗いづらい -> the same
     *  Nepali three times is the translation, not a loop (device magi.91: flagged, retried, 17 s lost); more times
     *  in the Nepali than in the Japanese stays a loop */
    public static String neLoopBeyond(String ja, String ne) {
        String loop = neLoop(ne);
        if (loop == null) return null;
        return neRuns(ne, loop) > jaRepeats(ja) ? loop : null;
    }

    /** how many times in a row the words of {@code group} (from {@link #neLoop}) stand in the Nepali, at most */
    static int neRuns(String ne, String group) {
        java.util.List<String> w = new java.util.ArrayList<>();
        for (String x : NE_SPLIT.split(ne)) if (!x.isEmpty()) w.add(x);
        java.util.List<String> g = java.util.Arrays.asList(group.split(" "));
        int n = g.size(), best = 0;
        for (int i = 0; i + n <= w.size(); i++) {
            int k = 0;
            while (i + (k + 1) * n <= w.size() && w.subList(i + k * n, i + (k + 1) * n).equals(g)) k++;
            best = Math.max(best, k);
        }
        return best;
    }

    private static final Pattern JA_GAP = Patterns.of("[\\s、。,.!?！？・…ー〜~「」『』]*");

    /** the most times one phrase (2+ chars) is said in a row in the Japanese, punctuation between them allowed; 1 = none */
    public static int jaRepeats(String ja) {   //magi.337: also PLaMo's loop guard (PlamoTranslator)
        if (ja == null) return 1;
        String t = JA_GAP.matcher(ja).replaceAll("");
        int best = 1;
        for (int len = 2; len * 2 <= t.length(); len++) {
            for (int i = 0; i + 2 * len <= t.length(); i++) {
                String g = t.substring(i, i + len);
                int k = 1;
                while (t.startsWith(g, i + k * len)) k++;
                //magi.421 (BUG-09): the last copy cut short by one char (触らないよ x2 then 触らない) still counts
                if (k >= 2 && len - 1 >= 2 && t.startsWith(g.substring(0, len - 1), i + k * len)) k++;
                best = Math.max(best, k);
            }
        }
        return best;
    }

    public static String neLoop(String ne) {
        if (ne == null) return null;
        java.util.List<String> w = new java.util.ArrayList<>();
        for (String x : NE_SPLIT.split(ne)) if (!x.isEmpty()) w.add(x);
        for (int n = 1; n <= 4; n++) {
            for (int i = 0; i + 3 * n <= w.size(); i++) {
                java.util.List<String> g = w.subList(i, i + n);
                if (String.join("", g).length() < 4) continue;
                if (w.subList(i + n, i + 2 * n).equals(g) && w.subList(i + 2 * n, i + 3 * n).equals(g)) return String.join(" ", g);
            }
        }
        return null;
    }
}
