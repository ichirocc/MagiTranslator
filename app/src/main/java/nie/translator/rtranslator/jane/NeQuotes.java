package nie.translator.rtranslator.jane;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * What somebody says, put in quotation marks before the model reads it. Nepali passes on the person's own words (तानाका सान म घर जान्छु भन्नुहुन्छ:
 * "Mr. Tanaka says, I am going home"), and without the marks the model took "I" for the speaker or a refusal for an order: बिरामीले म औषधि खाँदिन
 * भन्नुभयो (the patient said he does not take the medicine) came out as 患者さんに薬を飲んでくださいと言われました. 34 sentences as they are: 17 right, with the marks 31.
 * Only words with "I" in them, a verb in the first person, or a doctor's "to come tomorrow" (भोलि आउनु): the model gets the others right.
 */
final class NeQuotes {
    private NeQuotes() {}

    private static final String L = "[\\u0900-\\u0963\\u0966-\\u097F]", A = "(?<!" + L + ")", B = "(?!" + L + ")";
    private static final String TIME = "(?:आज|हिजो|अहिले|फेरि|बिहान|बेलुका|राति|भर्खर|अघि)";
    private static final String WHO = "(?:(?:" + L + "+\\s+)?(?:सान|जी|ज्यू|दिदी|दाइ|दाजु|भाइ|बहिनी|सर|म्याम|म्याडम)|(?:(?:मेरो|हाम्रो)\\s+)?(?:हजुरआमा|हजुरबुबा|आमा|बुबा|बुवा|बाबा|छोरा|छोरी|श्रीमान|श्रीमती|साथी)"
            + "|उहाँ|उनी|उन|उस|कसै|बिरामी|बाजे|बज्यै|डाक्टर|नर्स|म्यानेजर|मालिक)";
    private static final String SAID = "भन्नुभयो|भन्नुहुन्छ|भन्नुभएको\\s?(?:छ|थियो)|भन्दै\\s+(?:हुनुहुन्छ|हुनुहुन्थ्यो|छ|छन्|छिन्|थियो)|भन्यो|भनिन्|भन्छ|भन्छन्|भन्छिन्", ASKED = "सोध्नुभयो|सोध्नुहुन्छ|सोध्नुभएको\\s?(?:छ|थियो)|सोध्दै\\s+हुनुहुन्छ|सोध्यो|सोधिन्|सोध्छ";
    private static final Pattern SENTENCE = Patterns.of("(?<=[।?!\\n])");
    private static final Pattern TELLS = Patterns.of("^(\\s*(?:" + TIME + "\\s+)?" + WHO + ")(ले)?\\s+(?:(मलाई|हामीलाई|तपाईंलाई)\\s+(?=(?:म|मैले|मेरो|मलाई)\\s))?([^\\s\"“”।?!,][^\"“”।?!,]*?)\\s+(?:(?:भनेर|भनी)\\s+)?(?:(" + SAID + ")|(" + ASKED + "))((?:\\s+(?:है|नि|त))?\\s*[।.!?]?\\s*)$");

    private static final String FIRST = "(?:छु|छैनँ|छौ[ँं]|" + L + "(?:[एे][ँं]|यौ[ँं]|इनँ|िनँ|[औौ][ँं])|" + A + "ह[ुू]ँ|[\\u094D\\u0901\\u0902]दिन|(?:खा|जा|दि|लि|उ)न्न)";   // not पानी खानु हुन्न (must not drink)
    private static final Pattern MINE = Patterns.of("(?:^|\\s)(?:म|मैले|मलाई|मेरो|मसँग|हामी" + L + "*|हाम्रो)\\s|" + FIRST + "$");
    private static final Pattern ORDER = Patterns.of(L + "नु$"), WHOLE = Patterns.of("(?:छ|छु|छन्|छैन|छैनन्|हो|होइन|हैन|हुन्|न्छ|ँछ|ंछ|्छ|यो|थिए|एन|ेन|दैन|हुन्न|नुहोस्?|नुस्|नु|ने|[ािीुूेैोौ]ऊ|[ाे]उ|न्|छोड|देऊ|गर|बस|हेर|राख|रोक|ए|े|ला|" + FIRST + ")$");
    // told me to come: the listener stands before the words, which need no marks
    private static final Pattern TO = Patterns.of("^" + L + "+लाई\\s.*(?:नु|नुहोस्?|नुस्|[ाेो]ऊ|[ाे]उ|" + A + "(?:गर|बस|हेर|राख|रोक|उठ|पर्ख|सुन|बोल|छोड))$"), GIVE = Patterns.of("^मलाई\\s.*(?:दिनुहोस्?|दिनुस्|देऊ|देउ|लैजा|लगिदि|लग्नुहोस्|छोड|बोलाउनुहोस्|मद्दत|सहयोग|नछु|नछो|नमार|नपिट|उठाउनुहोस्)" + L + "*$");
    private static final Pattern NO_QUOTE = Patterns.of("(?:^|\\s)(?:के|यो|त्यो|यसो|त्यसो|यस्तो|त्यस्तो|यही|त्यही|कसरी|किन|भने|भनेर|भन्ने|भनेको|कि)$|" + A + "(?:किन|भने|भनेर|भन्ने|भनेको|कि)" + B);
    private static final Pattern ASKS = Patterns.of(A + "(?:के|कहाँ|कता|कहिले|कति|को|कसको|कसले|कसलाई|कसरी|कुन|कस्तो)" + B);

    // सातो सान पानी दिनुहोस् भन्नुहुन्छ: he asks for it himself. A doctor or a nurse who says "give him medicine" does not
    private static final Pattern ASKS_FOR = Patterns.of("(?:दिनुहोस्?|दिनुस्|देऊ|देउ|दे|ल्याइदिनुहोस्|ल्याउनुहोस्|खोल्नुहोस्|खोलिदिनुहोस्|निभाउनुहोस्|निभाइदिनुहोस्|बाल्नुहोस्|बालिदिनुहोस्|बन्द\\s+गर्नुहोस्|बन्द\\s+गरिदिनुहोस्)$"),
            STAFF = Patterns.of("(?:डाक्टर|नर्स|म्यानेजर|मालिक|सर|म्याम|म्याडम)$");
    // डाक्टरले मेरो रक्तचाप ठीक छ भन्नुभयो: my own blood pressure, not the doctor's. The same with उसले मलाई प्रेम गर्थ्यो भन्यो (he loved me)
    private static final Pattern OF_ME = Patterns.of("(?:डाक्टर|नर्स|म्यानेजर|मालिक|सर|म्याम|म्याडम)$|(?:^|\\s)(?:उनी|उन|उस|कसै)$");
    private static final Pattern PRONOUN = Patterns.of("(?:^|\\s)(?:उहाँ|उनी|उन|उस)$"), TWO = Patterns.of("(?:यो|एन|्छ|छन्|थिए)\\sर\\s"), AGAIN = Patterns.of("(?:^|\\s)(?:उहाँ|उनी|उन|उस)ले\\s");
    private static final Pattern I_DO = Patterns.of(FIRST + "$"), I = Patterns.of("(?:^|\\s)(?:म|मैले|मलाई|मेरो|मसँग|हामी" + L + "*|हाम्रो)(?=\\s)");

    static String mark(String ne) { return MagiText.pick("quote", () -> markJava(ne), ne); }

    private static String markJava(String ne) {
        if (ne == null || !ne.contains("भन") && !ne.contains("सोध") || !Boolean.parseBoolean(System.getProperty("jane.neQuotes", "true"))) return ne;
        StringBuilder out = new StringBuilder(ne.length() + 8);
        for (String s : SENTENCE.split(ne)) out.append(one(s));
        return out.toString();
    }

    private static String one(String s) {
        Matcher m = TELLS.matcher(s);
        if (!m.find()) return s;
        String who = m.group(1), said = m.group(5), asked = m.group(6), words = m.group(4), to = m.group(3) == null ? "" : " " + m.group(3), end = m.group(7);
        boolean by = m.group(2) != null, asks = ASKS.matcher(words).find();
        if (NO_QUOTE.matcher(words).find() || !WHOLE.matcher(words).find() || TO.matcher(words).find() && !GIVE.matcher(words).find()) return s;
        if (asked != null ? !asks : !MINE.matcher(words).find() && !(by && ORDER.matcher(words).find()) && !(ASKS_FOR.matcher(words).find() && !STAFF.matcher(who).find())) return s;
        if (said != null && OF_ME.matcher(who).find() && !I_DO.matcher(words).find() && !ORDER.matcher(words).find()) return s;
        if (TWO.matcher(words).find() || PRONOUN.matcher(who).find() && AGAIN.matcher(words).find()) return s;   // two things told, only the last one said
        if (I_DO.matcher(words).find() && !I.matcher(words).find()) words = "म " + words;   // आज नुहाउँदिन alone was read as 今日はお風呂に入らないで
        if (said != null && said.equals("भन्नुहुन्छ")) said = "भन्दै हुनुहुन्छ";   // と言っています
        return who + (by || said != null && said.startsWith("भन्दै") ? by ? "ले" : "" : "ले") + to + " \"" + words + (asks ? "?" : "") + "\" " + (asked != null ? "भनेर " + asked : said) + end.replace('?', '।');
    }
}
