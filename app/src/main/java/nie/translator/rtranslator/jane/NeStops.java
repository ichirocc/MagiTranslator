package nie.translator.rtranslator.jane;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The stop between two Nepali sentences said in one breath, which speech recognition leaves out. Without it the model read the first one as a
 * condition or lost it: अक्सिजन सकियो छिटो ल्याउनुहोस् as 酸素が切れたら早く持ってきてください, आमा लडिन् छिटो आउनुहोस् as お母さんが早く来てください.
 * A finite verb ends a Nepali clause; the stop is only set when a request, a first person or another short clause of its own follows.
 * Counted on texts with human translations: 10,157 single sentences (1 cut), 381 of two or more (148 cut at the right place, none at a wrong one).
 * An order ends its sentence as well, counted later: 63,906 written sentences without their marks get 98 cuts more, all of them between two clauses;
 * of 114 orders with the next sentence behind them 97 are cut there (60 before).
 */
final class NeStops {
    private NeStops() {}

    private static final String D = "[\\u0900-\\u0963\\u0966-\\u097F]", A = "(?<!" + D + ")", B = "(?!" + D + ")";
    private static final String PARTICLE = "(?:\\s+(?:है|न|नि|ल|त))?";
    // nouns and adjectives that end like a verb: रेडियो, हरियो (green), दियो बाल्नुहोस् (the lamp), तोक्यो, एकछिन्
    private static final String NOUN = "(?!(?:\\S*(?:डियो|डिओ|इक्यो)|हरियो|बलियो|खरायो|दियो(?=\\s+(?:बाल|निभ|जल))|टोकियो|[टत]ोक्यो|पोलियो|यो|त्यो|एकै?छिन्|तुच्छ|स्वच्छ|गुच्छ|कच्छ|खर्छ|सियो)" + B + ")";
    private static final String VERB = NOUN + "(?:\\S*नु(?:होस्?|स्|हुन्छ|हुन्न|भयो|भएन)"
            + "|(?:\\S*" + D + ")?(?:ेँ|ें|एँ|इनँ|िनँ|्छु|न्छु|ँछु|ंछु|दैछु|्छ|न्छ|ँछ|ंछ|दैछ|्दिन|ँदिन|ंदिन|दैन|्\\u200d?यो|ियो|इयो|ायो|ोयो|इन्|िन्|नेछु?)"
            + "|(?:लड्|चिप्लि|ढल्|खस्)नुहोला|भयो|गयो|आयो|रोयो|भएन|छ|छु|छैन|छैनँ|छन्|छैनन्|हो|होइन|हैन|हुँ|हुन्|थियो|थिए|थिएँ|थिइन्|थिएन"
            // ज्वरो आए औषधि दिनुहोस्: "if he gets a fever"; बुबा लडे छिटो आउनुहोस्: he has fallen
            + "|(?:लडे|ढले|खसे|चिप्लिए)(?=\\s+(?:(?:छिटो|चाँडो|तुरुन्तै?|झट्टै?|यहाँ|एकछिन|कृपया)\\s+){0,3}आउ(?:नुहोस्)?(?!\\S)))";
    // after "है" and "होला" a new sentence begins, whatever it is
    private static final String AGREED = "(?:" + VERB + "|\\S*" + D + "(?:ौँ|ौं|औँ|औं))\\s+(?:है|होला)";

    // what cannot begin a sentence, or belongs to the one before: भनेर, कि, र; साढे छ बजे, छ किलो (six)
    private static final String JOINS = "भन\\S*|नभन\\S*|कि|र|तर|अनि|वा|या|अथवा|तथा|मा|बाट|देखि|लाई|ले|को|का|की|सँग|न|है|त|ल|नि|नै|पनि|होला|रे|अरे|जस्त\\S*|झै\\S*|सम्म|पछि(?!\\s+(?:\\S+\\s+){0,2}\\S*(?:छु|छौं|छौँ|औं|औँ|नुहोस्)$)|अघि|बेला|जति|किन\\S*|त्यसैले|त्यसकारण|थियो|थिए|जो|जुन|जस\\S*"
            + "|जहाँ|जब|यदि|ताकि|मात्र|क्यार\\S*|होस्|हुनेछ|रहेछ|(?:बजे|वटा|जना|महिना|दिन|घण्टा|घन्टा|वर्ष|हप्ता|मिनेट|पटक)\\S*|सय|हजार|गोटा|ओटा|किलो\\S*|लिटर|ग्राम|मिलि\\S*|एमएल|एमजी|सीसी|सिसी|चम्चा|गिलास|कप|डिग्री|चक्की|गोली|ट्याब्लेट|क्याप्सुल|थोपा|युनिट|नम्बर|तला|गते|तारिख"
            + "|कक्षा|चोटि|पल्ट|खेप|प्याकेट|पाकेट|बोतल|बट्टा|बाकस|पोका|थान|जोडी|जोर|पाना|पेज|पिस|टुक्रा|प्लेट|कचौरा|बाल्टी|इन्च|मिटर|फिट|सेकेन्ड|सेकेण्ड|रुपैयाँ|रुपियाँ|येन";
    private static final String CALLED = "हजुर|सर|म्याम|म्याडम|दिदी|दाइ|साथी|यार|बाबु|आमा|बुबा", JOINED = "(?:" + JOINS + "|" + CALLED + ")" + B;
    // an order ends its sentence, whatever clause follows: पानी दिनुस् उहाँको मुख सुक्यो was read as "when I gave him water", दाइ छिटो आउनुस् आगो लाग्यो lost the order.
    private static final String ORDERED = "\\S*" + D + "नु(?:होस्?|स्)" + PARTICLE, WITH_ORDER = "(?:(?:" + JOINS + ")" + B + "|(?:" + CALLED + "|दाई|भाइ|बहिनी|हुन्छ|कृपया)\\s*$|(?:\\S+\\s+)+भने\\s*$)";
    private static final String REQUEST = "(?:\\S+\\s+){0,6}(?:\\S*" + D + "नु(?:होस्?|स्|होला)|आऊ|आउ|जाऊ|जाउ|देऊ|देउ|हेर|सुन|गर|बस|उठ|पर्ख|रोक|छोड|राख|बोल|\\S*" + D + "(?:ौँ|ौं|औँ|औं))" + PARTICLE + "$";
    private static final String I_DO = "(?:म|मैले|मलाई|मेरो|हामी\\S*|हाम्रो|अब|अहिले|एकछिन|भोलि|आज|पछि|फेरि)\\s(?:\\S+\\s+){0,6}\\S*(?:छु|ेँ|ें|एँ|छैन|्दिन|ँदिन|छ|नेछु|ियो|्यो)" + PARTICLE + "$";
    private static final String SHORT = "(?<=(?:होस गर्|ध्यान दि|ख्याल गर्|सावधान हु|होसियार हु)नुहोस्\\s)(?:\\S+\\s+){1,3}छ$|(?:\\S+\\s+){0,3}(?:ठीक|ठिक|राम्रो|सजिलो|निको)\\s+(?:छ|हुन्छ|भयो)$|(?:\\S+\\s+){0,2}\\S+न\\s+सक्(?:नुहुन्छ|छ)$|(?<!(?:हेर्|जाँच्|जाँच गर्|सोध्|बताउ|पत्ता लगाउ)नुहोस्\\s)(?:के|कति|कहाँ|कसरी|किन|कस्तो)\\s(?:\\S+\\s+){0,4}\\S*(?:ने|छ|हो|यो|[ऊउूुौ][ँं])$";
    private static final String WARNING = "(?<=(?:नुहोस्|है|न|छ)\\s)(?:(?:हात|मुख|जिब्रो|खुट्टा)\\s+)?(?:लड्नुहुन्छ|लडिन्छ|चिप्लिनुहुन्छ|चिप्लिन्छ|ढल्नुहुन्छ|खस्नुहुन्छ|सर्किन्छ|पोल्छ|पोल्ला|दुख्छ)$";   // नउठ्नुहोस् लड्नुहुन्छ: you will fall
    private static final Pattern BREAK = Patterns.of("(?<!\\S)(?:(" + VERB + PARTICLE + ")\\s+(?!" + JOINED + ")(?=(?:" + REQUEST + "|" + I_DO + "|" + SHORT + "|" + WARNING + "))|(" + AGREED + "(?=\\s+(?!" + JOINED + ")\\S+\\s+\\S)|" + ORDERED + "(?=\\s+(?!" + WITH_ORDER + ")(?:\\S+\\s+){0,12}?(?:" + VERB + "|होला)(?!\\S)))\\s+)");

    // the first clause asks (कहाँ जानुभयो हेर्नुहोस्: see where he went), is a condition, or takes the second as its object (मलाई लाग्छ: I think, थाहा छ;
    // but उहाँ दुख्यो भन्नुहुन्छ। डाक्टर बोलाउनुहोस्: what he says stands before)
    private static final Pattern OPEN = Patterns.of(A + "(?:के|केले|केको|कति\\S*|कहाँ\\S*|कता|किन|कसरी|कुन|कस्त[ोीा]|कस(?:को|ले|लाई|सँग)|कहिले|को|कि|वा|या|अथवा|जो|जे|जुन|जुनसुकै|जोसुकै|जत्ति|जस(?:ले|लाई|को|री)|जब|जहाँ|जति|यदि|भने|भनेर|भन्ने|ताकि|मानौं)" + B
            + "|(?:" + A + "(?:(?:साढे|साँढे|सवा|पौने|\\S+(?:लाई|बाट|देखि))\\s+छ|(?:थाहा|आशा|विश्वास|बिश्वास|पक्का|याद|शंका|निश्चित|सम्भव|इच्छा|मतलब)\\s+\\S+|(?:सोच|(?<!आवाज\\s)सुन|सम्झ|बुझ|(?<!(?:यो|छ|छु|छैन|नुहोस्|[एे][ँं]|दिन|न्न|मन\\sपर्दैन)\\s)भन|देख|चाह)\\S*(?:\\s+(?:छ|छु|छन्|छैन|थियो|थिए|थिएँ))?|हुन\\s+सक्छ|एकै?\\s+छिन्)"
            + "|(?:^|" + A + "(?:\\S*लाई|यस्तो|त्यस्तो|जस्तो)\\s+)लाग\\S*(?:\\s+(?:छ|थियो))?|यो\\s+त)(?:\\s+(?:है|न|नि|ल|त|होला))?$");
    // खुला छ छैन हेर्नुहोस्, खायो खाएन सोध्नुहोस्: whether or not
    private static final Pattern WHETHER = Patterns.of("(?<!\\S)(?=(\\S))" + VERB + "\\s+(?:\\1\\S*(?:[एे]न|न्न|दैन)|छैन|भएन|हुन्न)(?:न्)?(?!\\S)");
    private static final Pattern POLITE_REQUEST = Patterns.of("नु(?:होस्?|स्)");

    // A long speech in one breath. PlamoTranslator cuts a text of more than 150 letters at a space, in the middle of a phrase, and in one piece the model
    // repeats itself. So from this many words on every finite verb is a stop, unless the next word belongs to it or a piece gets too short to be read alone
    private static final int LONG = 22, SHORTEST = 3;
    private static final Pattern FINITE = Patterns.of("छ|छन्|छिन्|छैन|छैनन्|छु|छौ|छौँ|छौं|हो|होइन|हैन|हुन्|होइनन्|हुँ|हौं|हौँ|थियो|थिए|थिइन्|थिएन|थिएनन्|थिएँ|भयो|भएन|भएँ|गएन|गएँ|गयो|आयो|आएँ|रह्यो|गरिन्"
            + "|" + D + "+(?:्छ|न्छ|ँछ|ंछ|्दछ|्छन्|न्छन्|ँछन्|ंछन्|्दछन्|दैछ|दैछन्|्छु|न्छु|ँछु|ंछु|दैछु|्छौ|न्छौ|दैन|दैनन्|्दिन|ँदिन|ंदिन|्यो|्\\u200d?यो|ियो|इयो|थ्यो|्थे|थिइन्"
            + "|नेछ|नेछन्|नेछु|[एे]छ|[एे]नन्|रेन|गेन|(?:ा|ि)एन|इनँ|िनँ|(?:र|ल|िद|इद|ख|स|ठ|ढ)ें|(?:र|ल|ख|स|ठ|ढ)ेँ|ाएँ|िएँ|्थे[ँं]|(?:छ|्\\u200d?य|न्थ|नेछ|नेछैन)ौ[ँं]|[ािो]औ[ँं]|(?:ौ[ँं]|ुँ)ला"
            + "|नु(?:होस्?|भयो|हुन्छ|हुन्न|भएन|पर्छ|पर्दछ|पर्यो|पर्\\u200dयो))|" + D + "*(?:गर|हेर|बस|राख|उठ|सोध|भन|बोल|खेल|मिल)ौ[ँं]");
    private static final Pattern NO_VERB = Patterns.of("यो|त्यो|रेडियो|भिडियो|अडियो|स्टुडियो|हरियो|बलियो|पोलियो|सजिलो|टोकियो|\\S*क्यो");
    // गर्नुहोस् है, आउनुहुन्छ रे, गर्नुहोस् न: the stop comes after it. But खाना खानुहुन्छ न पानी पिउनुहुन्छ: neither ... nor
    private static final Pattern TAG = Patterns.of("है|नि|ल|रे|होला|त");
    private static final Pattern GOES_ON = Patterns.of("(?:भन|देखि|सँग|जस|पछि|किनभ|किनक).*|जब|जबसम्म|र|कि|वा|या|अथवा|तथा|मा|बाट|लाई|ले|को|का|की|न|है|त|ल|नि|नै|पनि|होला|होलान्|रे|जहाँ|जुन|जो|ताकि|तापनि|बरु|छ|छन्|छैन|थियो|थिए|हो|हुन्|भयो|गयो|त्यति|उति");
    private static final Pattern UNIT = Patterns.of("(?:बजे|वटा|जना|वर्ष|महिना|दिन|सय|हजार|लाख|प्रतिशत|किलो|मिटर|माइल|फिट|डलर|घण्टा|घन्टा|मिनेट|पटक|गते).*");   // छ बजे: six
    // कति बजे आउनुहुन्छ सोध्नुहोस्: the question is what the next verb is about; जे मन लाग्छ त्यही खानुहोस्: what ..., that ...
    private static final Pattern ASKS = Patterns.of(A + "(?:के|केले|केको|कति\\S*|कहाँ\\S*|कता|किन|कसरी|कुन|कस्त[ोीा]|कस(?:को|ले|लाई|सँग)|कहिले|जे|जुन|जुनसुकै|जोसुकै|जत्ति|जब|जहाँ|जति|यदि)" + B);
    private static final Pattern ASKED = Patterns.of("^(?:\\S+\\s+){0,3}(?:थाहा|याद|हेर|सोध|भन(?!े(?!र))|बुझ|सम्झ|जाँच|पत्ता|निश्चित|विचार|बता|देखा|लेख|सुना)");
    private static final Pattern WHICH = Patterns.of(A + "(?:जे|जुन|जो|जस(?:ले|लाई|को)|जहाँ|जति|जब|जसरी)" + B), THAT_ONE = Patterns.of("^(?:त्यो|त्यही|त्यहि|त्यहाँ|त्यहीँ|त्यति|त्यत्ति|त्यस|तब|त्यसरी|उ)");
    // मलाई थाहा छ, मलाई लाग्छ, डाक्टरले भन्नुभयो: what is known or said comes after it
    private static final Pattern OBJECT_FOLLOWS = Patterns.of(A + "(?:(?:साढे|साँढे|सवा|पौने|\\S+(?:लाई|बाट|देखि))\\s+छ|(?:मलाई|हामीलाई|तपाईंलाई)\\s+(?:\\S+\\s+)?(?:थाहा|आशा|विश्वास|बिश्वास|पक्का|याद|शंका|लाग्)\\S*(?:\\s+\\S+)?"
            + "|(?:म|हामी|मैले|उहाँले|डाक्टरले|उसले|उनले)\\s+(?:सोच|सम्झ|भन)\\S*(?:\\s+(?:छ|छु|छन्|छैन|थियो|थिए|थिएँ))?|एकै?\\s+छिन्)$");

    // कति वर्ष भयो जापानमा बस्नुभएको: what has lasted so long comes after it; not काम थालेको दुई वर्ष भयो, a sentence of its own
    private static final Pattern SO_LONG = Patterns.of("(?:वर्ष|बर्ष|साल|महिना|हप्ता|दिन|घण्टा|घन्टा|मिनेट|बेर|समय)(?:\\s+(?:जति|पनि|नै|मात्र))?\\s+(?:भयो|भइसक्यो)$");
    private static final Pattern LASTED = Patterns.of("^(?:\\S+\\s+){0,4}\\S*(?:एको|ेको|एकी|ेकी|एका|ेका)(?!\\S)(?!\\s+(?:छ|छु|छौ|छन्|छैन|थिय|थिए|हो|हुँ|हुन्|रहेछ|(?:\\S+\\s+){0,3}(?:वर्ष|बर्ष|साल|महिना|हप्ता|दिन|घण्टा|घन्टा|मिनेट)\\s+(?:\\S+\\s+)?भ))");

    /** the sentences of {@code ne}, a text without any mark */
    static List<String> split(String ne) {
        List<String> clear = clear(ne);
        if (ne.trim().split("\\s+").length < LONG) return clear;
        List<String> all = new ArrayList<>();
        for (String s : clear) {
            String[] w = s.trim().split("\\s+");
            int from = 0;
            for (int i = SHORTEST - 1; i + SHORTEST <= w.length; i++) {
                if (i + 1 - from < SHORTEST || !ends(w, from, i)) continue;
                all.add(words(w, from, i + 1));
                from = i + 1;
            }
            all.add(words(w, from, w.length));
        }
        return all;
    }

    /** does a sentence that began at {@code from} end with word {@code i}? */
    private static boolean ends(String[] w, int from, int i) {
        int verb = i;
        while (verb > from && (TAG.matcher(w[verb]).matches() || w[verb].equals("न") && POLITE_REQUEST.matcher(w[verb - 1]).find())) verb--;
        if (!FINITE.matcher(w[verb]).matches() || NO_VERB.matcher(w[verb]).matches() || GOES_ON.matcher(w[i + 1]).matches()
                || w[i].equals("छ") && UNIT.matcher(w[i + 1]).matches()) return false;
        if (verb > 0 && w[verb - 1].equals("कि")) return false;   // लागेको छ कि छैन जाँच गर्नुहोस्: whether or not
        for (int k = verb - 1; k >= from && !FINITE.matcher(w[k]).matches(); k--) if (w[k].equals("जब") || w[k].equals("यदि")) return false;   // जब मास्क भिज्छ: when it gets wet
        String said = words(w, from, i + 1), next = words(w, i + 1, Math.min(w.length, i + 5));
        if (SO_LONG.matcher(said).find() && LASTED.matcher(words(w, i + 1, Math.min(w.length, i + 12))).find()) return false;
        return !OBJECT_FOLLOWS.matcher(said).find() && !(ASKS.matcher(said).find() && ASKED.matcher(next).find()) && !(WHICH.matcher(said).find() && THAT_ONE.matcher(next).find());
    }

    private static String words(String[] w, int from, int to) { return String.join(" ", Arrays.copyOfRange(w, from, to)); }

    private static List<String> clear(String ne) {
        Matcher m = BREAK.matcher(ne);
        while (m.find()) {
            String first = ne.substring(0, m.group(1) != null ? m.end(1) : m.end(2));
            if (first.indexOf(' ') < 0 && !POLITE_REQUEST.matcher(first).find() || OPEN.matcher(first).find()) continue;
            if (whether(ne, first.lastIndexOf(' ') + 1, first.length())) continue;
            List<String> all = new ArrayList<>(clear(first));
            all.addAll(clear(ne.substring(m.end())));
            return all;
        }
        return Collections.singletonList(ne);
    }

    /** is the word from {@code start} to {@code end} one of the two verbs of a "whether or not"? */
    private static boolean whether(String ne, int start, int end) {
        for (Matcher m = WHETHER.matcher(ne); m.find(); ) if (m.start() <= start && m.end() >= end) return true;
        return false;
    }
}
