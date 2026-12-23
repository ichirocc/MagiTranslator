package nie.translator.rtranslator.jane;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The stop between two Nepali sentences said in one breath, which speech recognition leaves out. Without it the model read the first one as a
 * condition or lost it: अक्सिजन सकियो छिटो ल्याउनुहोस् as 酸素が切れたら早く持ってきてください, आमा लडिन् छिटो आउनुहोस् as お母さんが早く来てください.
 * A finite verb ends a Nepali clause; the stop is only set when a request, a first person or another short clause of its own follows.
 * Counted on texts with human translations: 10,157 single sentences (1 cut), 381 of two or more (148 cut at the right place, none at a wrong one).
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
    private static final String JOINED = "(?:भन\\S*|नभन\\S*|कि|र|तर|अनि|वा|या|अथवा|तथा|मा|बाट|देखि|लाई|ले|को|का|की|सँग|न|है|त|ल|नि|नै|पनि|होला|रे|अरे|जस्त\\S*|झै\\S*|सम्म|पछि(?!\\s+(?:\\S+\\s+){0,2}\\S*(?:छु|छौं|छौँ|औं|औँ|नुहोस्)$)|अघि|बेला|जति|किन\\S*|त्यसैले|त्यसकारण|थियो|थिए|जो|जुन|जस\\S*"
            + "|जहाँ|जब|यदि|ताकि|मात्र|क्यार\\S*|होस्|हुनेछ|रहेछ|(?:बजे|वटा|जना|महिना|दिन|घण्टा|घन्टा|वर्ष|हप्ता|मिनेट|पटक)\\S*|सय|हजार|गोटा|ओटा|किलो\\S*|लिटर|ग्राम|मिलि\\S*|एमएल|एमजी|सीसी|सिसी|चम्चा|गिलास|कप|डिग्री|चक्की|गोली|ट्याब्लेट|क्याप्सुल|थोपा|युनिट|नम्बर|तला|गते|तारिख"
            + "|कक्षा|चोटि|पल्ट|खेप|प्याकेट|पाकेट|बोतल|बट्टा|बाकस|पोका|थान|जोडी|जोर|पाना|पेज|पिस|टुक्रा|प्लेट|कचौरा|बाल्टी|इन्च|मिटर|फिट|सेकेन्ड|सेकेण्ड|रुपैयाँ|रुपियाँ|येन"
            + "|हजुर|सर|म्याम|म्याडम|दिदी|दाइ|साथी|यार|बाबु|आमा|बुबा)" + B;
    private static final String REQUEST = "(?:\\S+\\s+){0,6}(?:\\S*" + D + "नु(?:होस्?|स्|होला)|आऊ|आउ|जाऊ|जाउ|देऊ|देउ|हेर|सुन|गर|बस|उठ|पर्ख|रोक|छोड|राख|बोल|\\S*" + D + "(?:ौँ|ौं|औँ|औं))" + PARTICLE + "$";
    private static final String I_DO = "(?:म|मैले|मलाई|मेरो|हामी\\S*|हाम्रो|अब|अहिले|एकछिन|भोलि|आज|पछि|फेरि)\\s(?:\\S+\\s+){0,6}\\S*(?:छु|ेँ|ें|एँ|छैन|्दिन|ँदिन|छ|नेछु|ियो|्यो)" + PARTICLE + "$";
    private static final String SHORT = "(?<=(?:होस गर्|ध्यान दि|ख्याल गर्|सावधान हु|होसियार हु)नुहोस्\\s)(?:\\S+\\s+){1,3}छ$|(?:\\S+\\s+){0,3}(?:ठीक|ठिक|राम्रो|सजिलो|निको)\\s+(?:छ|हुन्छ|भयो)$|(?:\\S+\\s+){0,2}\\S+न\\s+सक्(?:नुहुन्छ|छ)$|(?<!(?:हेर्|जाँच्|जाँच गर्|सोध्|बताउ|पत्ता लगाउ)नुहोस्\\s)(?:के|कति|कहाँ|कसरी|किन|कस्तो)\\s(?:\\S+\\s+){0,4}\\S*(?:ने|छ|हो|यो|[ऊउूुौ][ँं])$";
    private static final String WARNING = "(?<=(?:नुहोस्|है|न|छ)\\s)(?:(?:हात|मुख|जिब्रो|खुट्टा)\\s+)?(?:लड्नुहुन्छ|लडिन्छ|चिप्लिनुहुन्छ|चिप्लिन्छ|ढल्नुहुन्छ|खस्नुहुन्छ|सर्किन्छ|पोल्छ|पोल्ला|दुख्छ)$";   // नउठ्नुहोस् लड्नुहुन्छ: you will fall
    private static final Pattern BREAK = Pattern.compile("(?<!\\S)(?:(" + VERB + PARTICLE + ")\\s+(?!" + JOINED + ")(?=(?:" + REQUEST + "|" + I_DO + "|" + SHORT + "|" + WARNING + "))|(" + AGREED + ")\\s+(?!" + JOINED + ")(?=\\S+\\s+\\S))");

    // the first clause asks (कहाँ जानुभयो हेर्नुहोस्: see where he went), is a condition, or takes the second as its object (मलाई लाग्छ: I think, थाहा छ;
    // but उहाँ दुख्यो भन्नुहुन्छ। डाक्टर बोलाउनुहोस्: what he says stands before)
    private static final Pattern OPEN = Pattern.compile(A + "(?:के|केले|केको|कति\\S*|कहाँ\\S*|कता|किन|कसरी|कुन|कस्त[ोीा]|कस(?:को|ले|लाई|सँग)|कहिले|को|कि|वा|या|अथवा|जो|जे|जुन|जुनसुकै|जोसुकै|जत्ति|जस(?:ले|लाई|को|री)|जब|जहाँ|जति|यदि|भने|भनेर|भन्ने|ताकि|मानौं)" + B
            + "|(?:" + A + "(?:(?:साढे|साँढे|सवा|पौने|\\S+(?:लाई|बाट|देखि))\\s+छ|(?:थाहा|आशा|विश्वास|बिश्वास|पक्का|याद|शंका|निश्चित|सम्भव|इच्छा|मतलब)\\s+\\S+|(?:सोच|(?<!आवाज\\s)सुन|सम्झ|बुझ|(?<!(?:यो|छ|छु|छैन|नुहोस्|[एे][ँं]|दिन|न्न|मन\\sपर्दैन)\\s)भन|देख|चाह)\\S*(?:\\s+(?:छ|छु|छन्|छैन|थियो|थिए|थिएँ))?|हुन\\s+सक्छ|एकै?\\s+छिन्)"
            + "|(?:^|" + A + "(?:\\S*लाई|यस्तो|त्यस्तो|जस्तो)\\s+)लाग\\S*(?:\\s+(?:छ|थियो))?|यो\\s+त)(?:\\s+(?:है|न|नि|ल|त|होला))?$");
    // खुला छ छैन हेर्नुहोस्, खायो खाएन सोध्नुहोस्: whether or not
    private static final Pattern WHETHER = Pattern.compile("(?<!\\S)(?=(\\S))" + VERB + "\\s+(?:\\1\\S*(?:[एे]न|न्न|दैन)|छैन|भएन|हुन्न)(?:न्)?(?!\\S)");
    private static final Pattern POLITE_REQUEST = Pattern.compile("नु(?:होस्?|स्)");

    /** the sentences of {@code ne}, a text without any mark */
    static List<String> split(String ne) {
        Matcher m = BREAK.matcher(ne);
        while (m.find()) {
            String first = ne.substring(0, m.group(1) != null ? m.end(1) : m.end(2));
            if (first.indexOf(' ') < 0 && !POLITE_REQUEST.matcher(first).find() || OPEN.matcher(first).find()) continue;
            if (whether(ne, first.lastIndexOf(' ') + 1, first.length())) continue;
            List<String> all = new ArrayList<>(split(first));
            all.addAll(split(ne.substring(m.end())));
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
