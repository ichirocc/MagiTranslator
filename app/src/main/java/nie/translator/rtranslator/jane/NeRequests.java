package nie.translator.rtranslator.jane;

import java.util.regex.Pattern;

/**
 * ne->ja: 「〜してもらわないと」「〜してもらえると」の形の頼み方を、…दिनुहोस् に直す（モデルが読む文だけ。画面と履歴は話したまま）。
 * いまの本番の翻訳モデルは、これを済んだ話に読む（自作の文、2026-12-23）:
 * झ्याल खोलिदिनु पर्‍यो（窓を開けて）→「窓を開けなければなりませんでした」（12 文で正解 1 文）、
 * झ्याल खोलिदिनुभए हुन्थ्यो（開けてもらえると）→「開けてほしかったです」（12 文で正解 4 文）、
 * झ्याल खोलिदिन मिल्छ?（開けてもらえますか）→「開けてもいいですか」（12 文で正解 5 文）。
 * ほかの人がする文（…ले）と、過ぎた時の言葉がある文は、そのままにする。
 */
final class NeRequests {
    private NeRequests() {}

    private static final String LETTER = "[\\u0900-\\u0963\\u0966-\\u097F\\u200D]", END = "(?!" + LETTER + ")", START = "(?<!" + LETTER + ")";
    // पानी परिदिए हुन्थ्यो (if only it rained), निको भइदिए हुन्थ्यो: nobody can be asked for that
    private static final Pattern ASKS = Pattern.compile("(?<=[\\u093F\\u0907])(?<!परि|भइ|लागि|आइ)(?:दिनु\\s*पर(?:\\u094D\\u200D?|\\u200D\\u094D)यो|(?:दिनुभए|दिए)(?:\\s+(?:राम्रो|असल|बेस|सजिलो))?\\s+(?:हुन्थ्यो|हुने\\s+थियो))" + END);
    private static final Pattern CAN = Pattern.compile("(?<=[\\u093F\\u0907])दिनु?\\s*मिल्(?:छ|ला)(?:\\s+(?:कि|होला))?(?=\\s*\\?)|(?<=[\\u093F\\u0907])दिनु?\\s*मिल्छ\\s+(?:कि|होला)" + END);
    // मैले ..., उसले ...: somebody else did it (not तपाईंले, हजुरले: the listener)
    private static final Pattern AGENT = Pattern.compile(START + "(?!(?:तपाईँ|तपाईं|तपाईँहरू|तपाईंहरू|तपाई|हजुर|हजुरहरू|तिमी)ले)" + LETTER + "{1,20}ले" + END);
    private static final Pattern PAST = Pattern.compile(START + "(?:हिजो|हिजै|अस्ति|पोहोर|परार|अघि|अगि|पहिले|त्यति ?बेला|त्यो\\s+(?:दिन|बेला|रात)|भर्खर)" + LETTER + "*|" + START + "गत" + END);
    // आमालाई लुगा लगाइदिनु पर्‍यो: she needs it, whoever does it; नर्सलाई बोलाइदिनु पर्‍यो asks the listener
    private static final Pattern FOR_SOMEBODY = Pattern.compile(START + "(?!(?:मलाई|हामीलाई|हामीहरूलाई|हामीहरुलाई)" + END + ")" + LETTER + "{1,20}लाई" + END + "(?!.*(?:बोलाइ|हेरि|भनि|पर्खि|कुरि|सोधि|देखाइ|पठाइ|बताइ|गरि)दि)");
    private static final Pattern NEEDS = Pattern.compile("(?<=[\\u093F\\u0907])दिनु\\s*पर(?:\\u094D\\u200D?|\\u200D\\u094D)यो" + END);
    private static final Pattern SENTENCE = Pattern.compile("(?<=[।?!\\n])");

    static String rewrite(String ne) {
        if (ne == null || !ne.contains("दिन") && !ne.contains("दिए") || !Boolean.parseBoolean(System.getProperty("jane.neRequests", "true"))) return ne;
        StringBuilder out = new StringBuilder(ne.length());
        for (String s : SENTENCE.split(ne)) {
            boolean asks = (ASKS.matcher(s).find() || CAN.matcher(s).find()) && !AGENT.matcher(s).find() && !PAST.matcher(s).find();
            if (asks && FOR_SOMEBODY.matcher(s).find()) s = NEEDS.matcher(s).replaceAll("दिनुपर्छ");
            out.append(asks ? CAN.matcher(ASKS.matcher(s).replaceAll("दिनुहोस्")).replaceAll("दिनुहुन्छ") : s);
        }
        return out.toString();
    }
}
