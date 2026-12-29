package nie.translator.rtranslator.jane;

import java.util.HashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * ne->ja: 「〜してもらわないと」「〜してもらえると」の形の頼み方を、…दिनुहोस् に直す（モデルが読む文だけ。画面と履歴は話したまま）。
 * いまの本番の翻訳モデルは、これを済んだ話に読む（自作の文、2026-12-23）:
 * झ्याल खोलिदिनु पर्‍यो（窓を開けて）→「窓を開けなければなりませんでした」（12 文で正解 1 文）、
 * झ्याल खोलिदिनुभए हुन्थ्यो（開けてもらえると）→「開けてほしかったです」（12 文で正解 4 文）、
 * झ्याल खोलिदिन मिल्छ?（開けてもらえますか）→「開けてもいいですか」（12 文で正解 5 文）。
 * ほかの人がする文（…ले）と、過ぎた時の言葉がある文は、そのままにする。
 * たずね方と、いま要る物の言い方も同じ: यहाँ बसे हुन्छ?（座ってもいいですか）→「ここに座っていますか」、मलाई पानी चाहियो（水がほしい）→「水が必要でした」。
 * बस्न मिल्छ?・चाहिन्छ に直すと、正しく訳せる。
 */
final class NeRequests {
    private NeRequests() {}

    private static final String LETTER = "[\\u0900-\\u0963\\u0966-\\u097F\\u200D]", END = "(?!" + LETTER + ")", START = "(?<!" + LETTER + ")";
    // पानी परिदिए हुन्थ्यो (if only it rained), निको भइदिए हुन्थ्यो: nobody can be asked for that. औषधि खाइदिए हुन्थ्यो (if only he took his medicine):
    // without -नु- such verbs speak of somebody else. ढोका खोलिदिनु पर्‍यो कि?: shall I open it?
    private static final Pattern ASKS = Patterns.of("(?<=[\\u093F\\u0907])(?<!परि|भइ|लागि|आइ)(?:दिनु\\s*पर(?:\\u094D\\u200D?|\\u200D\\u094D)यो(?!\\s*\\?|\\s+(?:कि|होला)" + END + ")"
            + "|(?:दिनुभए|(?<!खाइ|पिइ|सुति|निदाइ|उठि|बसि|गइ|जाइ|बोलि|मानि|बुझि|हाँसि|नुहाइ|हिँडि|हिडि)दिए)(?:\\s+(?:राम्रो|असल|बेस|सजिलो))?\\s+(?:हुन्थ्यो|हुने\\s+थियो))" + END);
    private static final Pattern CAN = Patterns.of("(?<=[\\u093F\\u0907])दिनु?\\s*मिल्(?:छ|ला)(?:\\s+(?:कि|होला))?(?=\\s*\\?)|(?<=[\\u093F\\u0907])दिनु?\\s*मिल्छ\\s+(?:कि|होला)" + END);
    // ...दिए हुन्थ्यो, तर गरेनन्; ... भनेर सोचेको थिएँ: told afterwards, nothing is asked
    private static final Pattern REGRET = Patterns.of(START + "(?:तर|भनेर|भनी|भन्ने|भनेको|थिएँ|थिएं|थिए|थियो|थियौँ|थियौं|थिइन्?|थिएन|थिएनन्)" + END);
    // मैले ..., उसले ...: somebody else did it (not तपाईंले, हजुरले: the listener)
    private static final Pattern AGENT = Patterns.of(START + "(?!(?:तपाईँ|तपाईं|तपाईँहरू|तपाईंहरू|तपाई|हजुर|हजुरहरू|तिमी)ले)" + LETTER + "{1,20}ले" + END);
    private static final Pattern PAST = Patterns.of(START + "(?:हिजो|हिजै|अस्ति|पोहोर|परार|अघि|अगि|पहिले|त्यति ?बेला|त्यो\\s+(?:दिन|बेला|रात)|भर्खर)" + LETTER + "*|" + START + "गत" + END);
    // आमालाई लुगा लगाइदिनु पर्‍यो: she needs it, whoever does it; नर्सलाई बोलाइदिनु पर्‍यो asks the listener
    private static final Pattern FOR_SOMEBODY = Patterns.of(START + "(?!(?:मलाई|हामीलाई|हामीहरूलाई|हामीहरुलाई)" + END + ")" + LETTER + "{1,20}लाई" + END + "(?!.*(?:बोलाइ|हेरि|भनि|पर्खि|कुरि|सोधि|देखाइ|पठाइ|बताइ|गरि)दि)");
    private static final Pattern NEEDS = Patterns.of("(?<=[\\u093F\\u0907])दिनु\\s*पर(?:\\u094D\\u200D?|\\u200D\\u094D)यो" + END);
    private static final Pattern SENTENCE = Patterns.of("(?<=[।?!\\n])");

    // बसे हुन्छ?, बस्न हुन्छ? (is it all right to ...): बसे, बस्न and the form after "when" (बस्दा)
    private static final Map<String, String[]> VERBS = new HashMap<>();
    static {
        // not भर् (भरे: later today), भन् (भने: if), पा, पुग्, मिल् (पाए हुन्छ: it would be good to get)
        for (String v : ("बस|खोल|राख|गर|खिच|सुत|बाल|फाल|हेर|सोध|हिँड|उठ|छोड|छाड|किन|पस|फेर|काट|फुकाल|सार|जोड|पुछ|रोक|निकाल|कोर|माझ|पढ|लेख|खेल|नाच|सुन|चढ|झर|झिक|थप|हाल|तान|थिच|समात|टाँस|टाँग"
                + "|डुल|कुर|बोल|भेट|बदल|थुक|टेक|बाँध|बाँड|मोड|चाख|निल|कस|दल|पखाल|तिर|बेच|रुँग|हाँस|मेट|सुँघ|नाप|जाँच").split("\\|"))
            verb(v + "े", v + "्न", v + "्दा");
        for (String v : ("आ|नुहा|निभा|लगा|बोला|पठा|चला|पका|ल्या|सुना|सिका|समा|उठा|तन्का|हटा|बना|मिला|देखा|सुका|पट्या|घुमा|डुला|सुता|बसा|उभ्या|खुवा|पिया|हिँडा|चपा|फुका|फर्का|कन्या|गा|घटा|बढा|अड्या|झुण्ड्या"
                + "|तता|सेला|भिजा|सम्झा|बुझा|जगा|ब्युँझा").split("\\|"))
            verb(v + "ए", v + "उन", v + "उँदा");
        for (String v : ("गए जान जाँदा|खाए खान खाँदा|लिए लिन लिँदा|दिए दिन दिँदा|पिए पिउन पिउँदा|धोए धुन धुँदा|छोए छुन छुँदा|रोए रुन रुँदा|लगे लैजान लैजाँदा|फर्के फर्कन फर्कँदा|निस्के निस्कन निस्कँदा|पर्खे पर्खन पर्खँदा"
                + "|ओर्ले ओर्लन ओर्लँदा|बिर्से बिर्सन बिर्सँदा").split("\\|")) {
            String[] f = v.split(" ");
            verb(f[0], f[1], f[2]);
        }
    }
    private static void verb(String may, String to, String when) {
        String[] f = {may, to, when};
        VERBS.put(may, f);
        VERBS.put(to, f);
    }
    // दुई दिन हुन्छ: दिन is also "day"
    private static final String VERB = "(?!(?<!लाई\\s)(?<!औषधि\\s|खाना\\s|पानी\\s)दिन\\s)(" + String.join("|", VERBS.keySet()) + ")\\s+हुन्छ";
    private static final Pattern MAY = Patterns.of(START + VERB + "(?=\\s*(?:\\?|कि" + END + "|होला))");
    // झ्याल खोल्न हुन्छ, अब घर गए हुन्छ (you may ...): read as "must" and as what will happen; with पनि it is read right.
    // दुई चक्की खाए हुन्छ (two tablets are enough) is read as an instruction, which is right
    private static final Pattern MAY_DO = Patterns.of(START + "(न?)" + VERB + "(?=\\s*(?:[।!,]|है" + END + "(?!\\s*\\?)|$))");
    private static final Pattern DOSE = Patterns.of("चक्की|गोली|ट्याब्लेट|क्याप्सुल|थोपा|चम्चा|पटक");
    private static final Pattern WHEN = Patterns.of(START + "(?:कहिले|कति\\s+बजे)" + END), WHAT = Patterns.of(START + "(?:के|किन)" + END);
    private static final Pattern WHERE = Patterns.of(START + "(?:कहाँ|कता|कसरी|कसलाई|कसको|कससँग|कुन|कति|केमा|केले|मैले\\s+के|हामीले\\s+के)" + END);
    // दुखे भन्नुहोस् (tell me if it hurts) was read as "say that it hurts" (16 of 22 sentences); दुखेमा भन्नुहोस् is not
    private static final Pattern TELL_IF = Patterns.of("(" + START + "न?(?:(?:दुख|पोल|लाग|बढ|घट|पर|उठ|सुत|बस|लड|ढल|खस|मिल|बुझ|सुन|देख|खुल|निभ|बल|बज|छुट|टुट|फुट|थाक|काँप|सुक|भिज|मर|चल|झर|खोल|फर्क|पुग|गर|राख|सक)े"
            + "|(?:भ|आ|ग|खा|पा|दि|रो|सकि|हरा|बिग्रि|चाहि|भेटि|देखि|सुनि|सुन्नि|चिला|डरा|रिसा|भाँचि|अड्कि|सर्कि|चिप्लि|पोखि|च्याति|चुहि|ब्युँझि|आत्ति|रोकि|निदा|नुहा|कराउ|बिर्सि)ए))"
            + "(?=\\s+(?:(?:" + LETTER + "{1,20}लाई|तुरुन्तै?|छिटो|कृपया)\\s+){0,2}भन्नु(?:होस्?|स्|होला)" + END + ")");
    private static final Pattern WANTED = Patterns.of(START + "चाहियो(?=\\s*(?:[।?!]|$))");

    /** यहाँ बसे हुन्छ? -> यहाँ बस्न मिल्छ?; यहाँ बस्न हुन्छ। -> यहाँ बसे पनि हुन्छ।; कहाँ राखे हुन्छ? -> कहाँ राख्नु पर्छ?; कति बजे आए हुन्छ? -> कति बजे आउँदा हुन्छ? */
    private static String may(String s) {
        Matcher m = MAY.matcher(s);
        if (!m.find()) {
            Matcher d = MAY_DO.matcher(s);
            return !d.find() || DOSE.matcher(s).find() || WHEN.matcher(s).find() || WHERE.matcher(s).find() || WHAT.matcher(s).find() ? s
                    : s.substring(0, d.start()) + d.group(1) + VERBS.get(d.group(2))[0] + " पनि हुन्छ" + s.substring(d.end());
        }
        String[] v = VERBS.get(m.group(1));
        String by = WHEN.matcher(s).find() ? v[2] + " हुन्छ" : WHERE.matcher(s).find() ? v[1] + "ु पर्छ" : WHAT.matcher(s).find() ? m.group() : v[1] + " मिल्छ";
        return s.substring(0, m.start()) + by + s.substring(m.end());
    }

    // रेलिङ नसमाती नहिँड्नुहोस् (do not walk without holding the handrail) came out as "do not step on the handrail", ब्रेक नलगाई नउठ्नुहोस् as
    // "do not get up without a break". Only these verbs: ask, wash, take and tell are read right as they are (21 pairs, public model, 2026-12-27)
    private static final Pattern NOT_WITHOUT = Patterns.of(START + "न(?:(समात)(?:[िी]कन|ी)|(?<=(?:ब्रेक|जुत्ता)\\sन)(लगा)(?:[इई]कन|ई))((?:\\s+(?!न)" + LETTER + "{1,20}){0,2}\\s+)न(?!घा)(?=[अ-ह])(" + LETTER
            + "{0,12}नु(?:होस्|होला))(?=(?:\\s+(?:है|ल|नि))?\\s*(?:[।!,]|$))");

    /** रेलिङ नसमाती नहिँड्नुहोस् -> रेलिङ समातेर मात्र हिँड्नुहोस् */
    static String notWithout(String ne) { return MagiText.pick("not_without", () -> notWithoutJava(ne), ne); }

    private static String notWithoutJava(String ne) {
        if (!ne.contains("नसमात") && !ne.contains("नलगा")) return ne;
        Matcher m = NOT_WITHOUT.matcher(ne);
        StringBuffer out = new StringBuffer();
        while (m.find()) m.appendReplacement(out, Matcher.quoteReplacement((m.group(1) != null ? "समातेर" : m.group(3).contains("लाई") ? "लगाएपछि" : "लगाएर") + " मात्र" + m.group(3) + m.group(4)));
        return m.appendTail(out).toString();
    }

    static String rewrite(String ne) {
        if (ne != null && Boolean.parseBoolean(System.getProperty("jane.neRequests", "true"))) ne = notWithoutJava(ne);
        if (ne == null || !ne.contains("दिन") && !ne.contains("दिए") && !ne.contains("हुन्छ") && !ne.contains("चाहियो") && !ne.contains("भन्नु") || !Boolean.parseBoolean(System.getProperty("jane.neRequests", "true"))) return ne;
        StringBuilder out = new StringBuilder(ne.length());
        for (String s : SENTENCE.split(ne)) {
            Matcher a = ASKS.matcher(s);
            boolean asks = (a.find() && !REGRET.matcher(s.substring(a.end())).find() || CAN.matcher(s).find()) && !AGENT.matcher(s).find() && !PAST.matcher(s).find();
            if (asks && FOR_SOMEBODY.matcher(s).find()) s = NEEDS.matcher(s).replaceAll("दिनुपर्छ");
            s = asks ? CAN.matcher(ASKS.matcher(s).replaceAll("दिनुहोस्")).replaceAll("दिनुहुन्छ") : may(s);
            s = TELL_IF.matcher(s).replaceAll("$1मा");
            out.append(PAST.matcher(s).find() ? s : WANTED.matcher(s).replaceAll("चाहिन्छ"));
        }
        return out.toString();
    }
}
