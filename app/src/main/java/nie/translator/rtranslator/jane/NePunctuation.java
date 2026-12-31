package nie.translator.rtranslator.jane;

import java.util.regex.Pattern;

/**
 * Restores the sentence-final mark that Nepali speech recognition drops, before translation.
 * Lost punctuation is a measured cause of worse speech translation for Nepali (arXiv 2602.21647: +4.90 BLEU
 * after restoring it). Only adds a mark when the text has none; never changes the words. Shown text is not touched.
 */
public final class NePunctuation {
    private NePunctuation() {}

    private static final String L = "(?<![\\u0900-\\u0963\\u0966-\\u097F])", R = "(?![\\u0900-\\u0963\\u0966-\\u097F])";
    // आज को आउनुभएको छ, भोलि ड्युटीमा को छ: who. आज को खाना is of today, आशा दिदी को hers: only before a verb
    static final String WHEN = "(?:आज|भोलि|पर्सि|हिजो|अहिले|राति|बिहान|बेलुका|दिउँसो|यहाँ|त्यहाँ|बाहिर|भित्र|[\\u0900-\\u097F]{2,}मा)",
            COMES = "(?:आउ|आ|जा|ग|बस|सुत|लड|हुनु|गर|मर|भाग|रो|रु|उठ|भन|पुग|फर्क|नुहा|बोल|कराउ|बेहोस हु)[\\u0900-\\u097F]*(?:यो|ए|छ|छन्|न्न|एको|ेको|ने)(?:\\s?(?:छ|छन्|थियो|थिए|हो))?";
    private static final String NOT_MINE = "^(?!(?:मलाई|मसँग|मेरो|हामीलाई|हामीसँग|हाम्रो)\\s).*";   // मलाई दुखेको त छैन: I am not in pain
    private static final String WHO = "(?:^|" + L + WHEN + "\\s+)को\\s+(?:" + WHEN + "\\s+|बिरामी\\s+(?=छ|हु|भ)){0,2}(?:" + COMES + "|छ|छन्|थियो|थिए)$";
    // a word that is no finite verb (मलाई लाग्छ कि ..., उनले भने कि ...: that) and does not begin a clause
    private static final String THING = "(?!(?:म|मैले|मलाई|तपाईं|तपाईंले|तपाईंलाई|उनी|उहाँ|हामी|यो|त्यो|भने|किन|के|कसरी|थाहा|कुरा|होस्)(?!\\S))\\S+(?<!छ|छु|छन्|छौ|छैन|हो|होस्|हुन्|यो|यौ|ेँ|एँ|इन्|िन्|ला|भो|भने|थिए|नुस्|्न|उन|ऊ|उ)";
    // counted on 70,043 subtitle lines without their marks (17,135 of them questions): 90% of the lines marked "?" were questions, 53% of the questions got one
    private static final Pattern QUESTION = Patterns.of(
            // not के भन्छु भने, कस्तो छ भने ("what I say is"), किन भने (because)
            L + "(?:के|कहाँ|कता|किन|कति|कत्तिको|कसरी|कुन|कस्तो|कस्ती|कस्ता|कसको|कसलाई|कसले|कोस[ँं]ग|कतिवटा|कतिजना|केको|केले|कहाँबाट|कहिलेदेखि)" + R + "(?!\\s+(?:(?:भन्छु|भनेको|छ|हो)\\s+)?भने" + R + "|\\s+पनि" + R + ")"
                    + "|ले(?:\\s+\\S+){0,3}\\s+के\\s+भने$"   // डाक्टरले के भने: what did he say
                    + "|" + L + "कहिले(?!\\s+(?:पनि|काहीँ|काहीं|काँही|काहि|काही|कहिले))" + R + ".*(?:छ|छन्|छु|छौ[ँं]?|यौ|हुन्|लान्|हो|यो|ला|एको|ने)$"
                    + "|\\sको\\s+(?:हो|हुन्|हुनुहुन्छ|थियो)$|\\sकि$|चाहनुहुन्छ$"
                    + "|" + WHO + "|" + L + "को\\s+को\\s+(?:\\S+\\s+){0,3}\\S*(?:छ|छन्|यो|ए|हुन्)$|^को\\s+" + COMES + "\\s+" + WHEN + "$"
                    // shall I turn it off (निभाइदिऊँ)? read as "I will"; उहाँलाई आराम गर्न दिऊँ: let us let him rest
                    + "|[\\u093F\\u0907]दि[ऊउ][ँं]$|(?<!न\\s)" + L + "(?:दि|सघा|लैजा|ल्या|बोला)ऊ[ँं]$|" + L + "कुरा\\s+सोध(?:[ौूु][ँं])$"
                    // चिया कि कफी: which one. पानी पिउनुहुन्छ, शौचालय जानुहुन्छ with nobody named: asked of the person cared for
                    + "|^" + THING + "(?:\\s+" + THING + ")?\\s+कि\\s+" + THING + "(?:\\s+" + THING + ")?$"
                    + "|^(?:(?:अहिले|अब|फेरि|थोरै|अलिकति|आज)\\s+)?(?:पानी|चिया|कफी|दूध|जुस|खाजा|शौचालय|ट्वाइलेट|बाथरुम)\\s+(?:पिउ|खा|जा|लि)नुहुन्छ$"
                    // खोलिदिन सक्नुहुन्छ, खोलिदिनुहुन्छ (nobody named who does it), खोलिदिनु मिल्छ: a request
                    + "|दिनु?\\s+(?:सक्नुहुन्छ|मिल्छ)$|^(?!.*ले\\s).*[\\u093F\\u0907\\u094D]दिनुहुन्छ$"
                    // ... right? (होइन र, हैन त, हो होइन); तपाईंलाई चिसो लाग्यो: are you cold?
                    // जाडो त छैन नि: you are not cold, are you; मेरो आवाज सुन्नुभएको छ, ठीक हुनुहुन्छ: said to the patient
                    + "|" + NOT_MINE + "(?:\\sत\\s+छैन\\s+(?:नि|होला)$|(?:दुखेको|दुख्ने|नुभएको|" + L + "(?:तातो|चिसो|जाडो|गर्मी|गाह्रो|साह्रो|असजिलो|अप्ठ्यारो|कडा|भोक|तिर्खा|डर|चक्कर))\\s+त\\s+छैन$)|छैन\\s+त$|होला\\s+त$"
                    + "|^(?!(?:म|मैले|मलाई)\\s|.*मलाई\\s+याद).*" + L + "याद\\s+छ$|^(?!(?:उहाँ|उनी|उनीहर|बिरामी|हजुरआमा|हजुरबुबा|बाजे|बज्यै|आमा|बुबा|(?:\\S+\\s+)?\\S+ले)(?:ले)?\\s).*आवाज\\s+सुन्नु(?:हुन्छ|भएको\\s?छ)$|^(?:(?:तपाईं|तपाईँ|हजुर|सबैजना)\\s+)?(?:ठीक|ठिक|सन्चै|सञ्चै)\\s+हुनुहुन्छ$"
                    // तपाईंले औषधि खानुभयो: what the person cared for has done is asked, not told. Not praise, thanks, blame or what was said to me
                    + "|^(?!.*(?:मलाई|हामीलाई|मेरो|हाम्रो|मद्दत|सहयोग|धेरै|राम्र|गलत|बिर्स|थाहा|झुक्कि|सबै|पहिले|भने|भनेर|जस्तो))(?:तपा[इई][ँं]?|हजुर)ले\\s(?:\\S+\\s+){0,6}(?:(?:खा|पि|पिउ|नुहाउ|सुत्|धु|माझ्|नाप्|लगाउ|फेर्|कोर्)नु|(?:पिसाब|दिसा|ब्रस|कुल्ला|व्यायाम|आराम|नास्ता|खाजा)\\s+(?:खा|गर्)नु)\\s?भयो$"
                    + "|\\sर$|(?:हैन|होइन)\\s*त$|हो\\s+(?:हैन|होइन)$|^(?:तपाईं|तपाईँ|हजुर)लाई\\s.*(?:लाग्यो|लाग्छ|दुख्छ|दुख्यो)$");
    // an embedded question ("I do not know where to go", "tell me what he said") or an exclamation (कस्तो राम्रो फूल, कति मीठो): a statement
    private static final String NO_VERB = "$(?<!छ|हो|न्|यो|ला|भो)";
    private static final Pattern EMBEDDED = Patterns.of("(?:छु|छ|हो|ने|यो)\\s+सोध्(?:नु(?:हुन्छ|भयो|भएको)|यो|छ|दै)|"   // कहिले घर जान्छु सोध्नुहुन्छ: he asks when he can go home
            +             L + "(?:थाहा\\s+(?!छ(?:\\s+कि)?$)|भन्ने|भनेर|पत्ता|बुझ|बता[उइ](?!नुहुन्छ$)|निश्चित)|" + L + "कस्तो\\s+\\S+" + NO_VERB
                    + "|" + L + "(?:कति|कस्तो)\\s+(?:न?राम्रो|ठूलो|सुन्दर|मिठो|मीठो|अनौठो|अचम्म|डरलाग्दो|लाजमर्दो|झ्याउ|वाहियात|प्यारो|रमाइलो|दुखदायी|मजा|सस्तो|चिसो|भोक|असल|खुशी)(?:\\s+\\S+)?" + NO_VERB);
    // an instruction, whatever it asks about (कति खाने हो डाक्टरलाई सोध्नुहोस्), and के said for emphasis after it (खानुहोस् के): a statement (1,223 of 1,254 subtitle lines); कति बजे आउनुहोला asks
    private static final Pattern ORDER = Patterns.of("(?:नुहोस्|नुस्|(?:सोध्|भन्|हेर्|बुझ्|बताउ|बताइदि|सोधिदि|भनिदि)नुहोला)(?:\\s+(?:है|न|त|ल|नि|के))?$|(?:छु|[\\u0900-\\u097F](?<!त्)यो|एँ|थें|थिएँ)\\s+के$");
    // के तपाईं ...: a yes/no question, also about knowing and understanding
    private static final Pattern YES_NO = Patterns.of("^के\\s+(?:तपाईं|तपाईँ|हजुर|तिमी|म|मैले|हामी|हामीले|यहाँ|यो|त्यो|यसमा|त्यहाँ|कोही)(?:ले|लाई|को|सँग)?\\s(?!.*(?:थाहा\\s+(?!छ(?:\\s|$))|भनेर))");
    private static final Pattern HAS_END = Patterns.of("[।॥?？!！.:;,…][\\s\"'”’)]*$");

    private static final Pattern MARK = Patterns.of("[।॥?？!！.:;,،…\"“”‘’'()]");   // whoever writes marks has set the stops

    public static String restore(String ne) { return MagiText.pick("punct", () -> restoreJava(ne), ne); }

    private static String restoreJava(String ne) {
        if (ne == null) return null;
        String t = ne.trim();
        if (t.isEmpty() || HAS_END.matcher(t).find()) return ne;
        if (!t.matches(".*[\\u0900-\\u097F].*")) return ne;   // not Devanagari: leave it
        if (MARK.matcher(t).find()) return end(t);
        StringBuilder b = new StringBuilder();
        for (String sentence : NeStops.split(t)) b.append(b.length() == 0 ? "" : " ").append(end(sentence));
        return b.toString();
    }

    private static String end(String s) {
        boolean question = !ORDER.matcher(s).find() && (YES_NO.matcher(s).find() || QUESTION.matcher(s).find() && !EMBEDDED.matcher(s).find());
        return s + (question ? "?" : "।");
    }
}
