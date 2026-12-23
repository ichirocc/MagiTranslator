package nie.translator.rtranslator.jane;

import java.util.HashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The person spoken to, at the start or the end of a Nepali sentence (दिदी म घर जान्छु, के गर्ने सर). It is no part of the sentence, speech recognition
 * writes no comma after it, and the model read it as the one who acts: दिदी मैले औषधि खाएँ ("I have taken the medicine") as 姉は薬を飲みました,
 * दिदी शौचालय कहाँ छ as 姉のトイレはどこですか. The verb agrees with the one who acts and is polite for an elder, so the end of the clause
 * tells the two apart: दिदी घर जानुभयो is about her, दिदी घर जान्छु is not. -Djane.neCalls=false leaves a call without a comma as it is.
 */
final class NeCalls {
    private NeCalls() {}

    private static final String L = "[\\u0900-\\u0963\\u0966-\\u097F]", A = "(?<!" + L + ")", B = "(?!" + L + ")";
    private static final String BOSS = "सर|म्याडम|म्याम", ELDER = "दिदी|दिदि|दाइ|दाई|दाजु", YOUNG = "बाबु|नानी|छोरा|छोरी|भाइ|भाई|बहिनी|बैनी", OLD = "हजुरआमा|हजुरबुबा|आमा|बुबा|बुवा|बाबा|डाक्टर";
    private static final Pattern FIRST = Pattern.compile("^\\s*(?:(?:ए|हे|ओए|ओइ)\\s*)?(?<name>\\S+\\s+(?:\\S+\\s+)?)??(?<title>" + BOSS + "|मिस|" + ELDER + "|" + YOUNG + "|" + OLD + "|सान|जी|ज्यू)(?:(?<comma>\\s*[,،!])\\s*|\\s+)(?=[^\\s,،!।.?])");
    private static final Pattern LAST = Pattern.compile("^(.*[^\\s,،])(\\s*[,،])?\\s+(" + BOSS + "|मिस|" + ELDER + "|" + YOUNG + ")\\s*([।.?!…]*)\\s*$");

    private static final Pattern ONLY = Pattern.compile("^\\s*(?:(?:ए|हे|ओए|ओइ)\\s*)?(?:(?<name>\\S+(?:\\s+\\S+)?)\\s+)?(?<title>" + BOSS + "|मिस|" + ELDER + "|" + YOUNG + "|" + OLD + ")\\s*[,،।.!?…]*\\s*$");
    private static final Pattern YES = Pattern.compile("^\\s*(हुन्छ|हजुर|हस्|ठ[िी]क छ|हो|होइन|हैन|धन्यवाद|नमस्ते|माफ गर्नुहोस्|ल|अनि)\\s*[,،]?\\s+(?=\\S)");   // हुन्छ दिदी म गर्छु

    // how a clause ends
    private static final String PART = "(?:\\s+(?:न|है|त|ल|नि))*$";
    private static final Pattern POLITE = Pattern.compile("नु\\s?(?:हुन्छ|हुन्न|हुँदैन|हुँदै\\s?छ|हुन्थ्यो|हुनेछ|हुनेछैन|भयो|भो|भएन|(?:भएको|भाको)(?:\\s?(?:छ|छैन|थियो|हो))?)" + PART);
    private static final Pattern FIRST_PERSON = Pattern.compile("(?:छु|छौ[ँं]|" + L + "(?:[एे][ँं]|यौ[ँं]|इनँ|िनँ|[औौ][ँं])|" + A + "ह[ुू]ँ)" + PART);
    private static final Pattern REQUEST = Pattern.compile("(?:नुहोस्?|नुस्?|नुहोला|" + L + "नु|" + A + "(?:आऊ|आउ|जाऊ|जाउ|देऊ|देउ|लेऊ|खाऊ|हेर|सुन|भन|गर|बस|उठ|पर्ख|रोक|छोड|राख|बोल|लैजाऊ|ल्याऊ|नगर|नजाऊ|नरोऊ|नडराऊ))" + PART);
    private static final Pattern COPULA = Pattern.compile(A + "(?:हो|हुन्|होइन|हैन)" + PART);
    private static final Pattern FINITE = Pattern.compile("(?:नुहुन्छ|नुहुन्न|नुभयो|नुभएन|" + A + "(?:छ|छैन|छन्|छु|भयो|गयो|आयो|हो|हैन|होइन)|" + L + "(?:्यो|ियो|न्छु|[एे][ँं]|[िइ]न्))\\s+(?!(?:भन\\S*|सोध्नु\\S*|कि|न|है|त|नि|ल|होला|थियो|होइन|हैन|र|के)" + B + ")(?=\\S)");
    private static final Pattern AFTER_OR_IF = Pattern.compile("(?:पछि|अघि|बेला|बेलामा|भने|भनेर|जब|सम्म)(?:\\s|$)");

    // छोरा बोलाउनुहोस्, तानाका सान उठाउनुहोस्: call my son, wake Mr. Tanaka
    private static final Pattern OBJECT = Pattern.compile("(?:(?:यहाँ|भित्र|बाहिर|छिटो|चाँडो|तुरुन्तै?|एकछिन|अहिले|फेरि|कृपया|बिस्तारै|राम्ररी|राम्रोसँग)\\s+){0,2}"
            + "(?:बोला|उठा|सुता|बसा[लउ]|खुवा|नुहा[इई]|समा[तउ]|बोक|जगा|ब्युँझा|खोज|भेट|सार|घुमा|हेरचाह|हेरविचार)");
    // आमा म घर जान्छु भन्नुहुन्छ: she says she is going home; बुबा मैले दिएको औषधि खानुभयो: he took what I gave him
    private static final Pattern SAYS = Pattern.compile("(?:भन्|सोध्)(?:नु(?:हुन्छ|भयो|भएको|भाको|हुँदै|हुन्थ्यो|भएन|हुन्न)|दै\\s+(?:हुनुहु|छ|थि)|छ" + B + "|छिन्|छन्|यो)|भनिन्|(?:भनेर|भन्दै|भनी)\\s"), BY = Pattern.compile("(?<!मै|हामी)ले\\s|^(?:उहाँ|उनी|ऊ)\\s");
    private static final Pattern GIVEN = Pattern.compile("\\S+ले\\s+(?:\\S+\\s+){0,3}\\S*[एेा]को\\s+(?!(?:छ|छैन|थियो|हो|होइन|होला|रहेछ)" + B + ")\\S");
    // who else acts
    private static final Pattern NOT_A_CALL = Pattern.compile("(?:र|पनि|चाहिँ|चाहीँ|चाहिं|त|नै|भन्दा|जस्तै|जस्तो|जस्ता|मात्र|कै|वा|अनि|सँग|संग|हरु|हरू|होइन|हो|हुन्|भनेको|भन्ने|भएको|दुवै|दुबै|को|बुबा|बुवा|आमा)" + B + "|(?:दिद[ीि]|बहिन[ीि]|दाइ|दाजु|भाइ)");
    private static final Pattern I = Pattern.compile("(?:के\\s+)?(?:कृपया|मैले|हामीले|(?:म|हामी)(?!\\s+(?:भन्दा|जस्त|सँग|संग)))\\s");
    private static final Pattern YOU = Pattern.compile("(?:तपाईं|तपाईँ|तपाई|हजुर|तिमी)(?:हरू|हरु)?(?:ले)?\\s"), YOURS = Pattern.compile("(?:तपाईं|तपाईँ|तपाई|हजुर|तिमी|तिम्रो)" + L + "*\\s");
    // बिरामी लड्नुभयो: the patient fell; बिरामी हुनुहुन्छ: is ill
    // तानाका सान लडेको देखेँ: I saw him fall
    private static final Pattern SEEN = Pattern.compile("(?:\\S+\\s+){0,3}\\S*(?:ेको|एको|ेका|ेकी|एकी)\\s+(?:मैले\\s+)?(?:देख|भेट|सुन|थाहा)");
    private static final Pattern SOMEBODY = Pattern.compile("(?:(?:\\S+\\s+)?(?:सान|जी|ज्यू)(?:ले)?(?!\\s+(?:सँग|संग|लाई|को|बाट|भन्दा|र|पनि)" + B + ")|(?:बिरामी|हजुरआमा|हजुरबुबा|बाजे|बज्यै|उहाँ|उनी|डाक्टर|नर्स|उनीहरू|उनीहरु|कसै|कस|उस|सबै)ले"
            + "|(?:सर|म्याम|म्याडम)(?:ले)?|(?:डाक्टर|नर्स)(?!\\s+(?:हु|हो|भ|ब|थि|" + "बोला))|बिरामी(?!\\s+(?:हु|छ|पर|पार|भ|थि|जस्त|र|पनि))|हजुरआमा|हजुरबुबा|बाजे|बज्यै|उहाँ)\\s");
    private static final Pattern TO_ME = Pattern.compile("(?:मलाई|हामीलाई)\\s.*(?:चाहि(?:यो|न्छ|एको)|दुख|लाग|पर्छ|पर्‍यो|पर्यो|थाहा|मन|आउँछ|आउँदैन|आयो|आएन|भयो|भएको|गाह्रो|सजिलो|ठीक|ठिक|पुग्यो|पुगेन|मिल्छ|मिल्दैन|याद)");
    private static final Pattern ASKS = Pattern.compile(A + "(?:के|कहाँ|कता|कसरी|कति|कुन|कसलाई|कसको|किन|कहिले|कस्तो|को)" + B);
    // आमा बाथरुममा लडे छिटो आउनुहोस्: the plain verb of what only a person does
    private static final Pattern HE_DID = Pattern.compile("(?:(?:आज|हिजो|भर्खर|अहिले|फेरि|बिहान|बेलुका|राति|अचानक|\\S+(?:मा|बाट|ेर|एर)|बेहोस|बेहोश|मुर्छा|बिरामी|निको)\\s+){0,3}"
            + "(?:लड|ढल|चिप्लि|भ|पर|सुत|उठ|आ|ग|आइपुग|पुग|फर्क|निस्क|रो|मर|बित|हिँड|हिंड|हरा)(?:्\u200d?यो|यो|े|ए|[िइ]न्)" + B + "(?!\\s+(?:भने|पनि))");
    // दिदी को आयो, दिदी कति बज्यो: who came, what time is it
    private static final Pattern WHO_CAME = Pattern.compile("(?:" + NePunctuation.WHEN + "\\s+)?को\\s+(?:आयो|आउनुभयो|आउँछ|(?:आएको|आउनुभएको)\\s?छ|बोल्यो|करायो|लड्यो|बस्छ)");
    private static final Pattern WHO = Pattern.compile("(?:^|\\s)कसले\\s|कति\\s+बज|^(?:यो\\s+)?के\\s+भयो");
    // दिदी अक्सिजन सकियो। छिटो ल्याउनुहोस्: something happened, and she is asked to see to it
    private static final Pattern SOMETHING = Pattern.compile("(?:\\S+\\s+){1,3}(?:(?:सकि|पोखि|फुट|बिग्रि|बज|निभ|सुक|पाक|भाँचि|च्याति|खुल|भरि|चुहि|टुट)[\\u0900-\\u097F]*(?:यो|(?:ेको|एको)\\s?छ)|(?:तयार|बन्द|जाम|कम|चिसो|तातो)\\s+भयो|(?:बन्द|खुला|तातो|चिसो|भिजेको|फोहोर|खाली)\\s+छ)$"
            + "|(?:पानी|बत्ती|लाइट|बिजुली|इन्टरनेट|बस|गाडी|ट्याक्सी|ट्रेन|फोन|खाना|औषधि|पार्सल|रगत|एम्बुलेन्स|पाहुना|अक्सिजन|साबुन|कागज|डाइपर|डायपर|पञ्जा|मास्क|तौलिया|चाबी)\\s+(?:छैन|आयो|गयो|आएको\\s?छ)$"
            + "|(?:\\S+\\s+){0,2}\\S+लाई\\s+(?:\\S+\\s+){1,3}(?:लाग्यो|आयो|भयो|दुख्यो|(?:लागेको|आएको|भएको|दुखेको)\\s?छ)$");   // तानाका सानलाई चक्कर लाग्यो
    private static final Pattern WHO_DID = Pattern.compile("(?:\\S+\\s+){0,3}\\S*नुभ(?:एको|ाको)\\s+(?!(?:छ|छैन|थियो|हो|होइन|होला)" + B + ")\\S");   // लड्नुभएको घटना: the time she fell
    private static final Pattern OLD_TOO = Pattern.compile("(?:" + OLD + ")(?:ले|लाई|को)?\\s");
    // बुबा, आमा, दिदी र म: named one after the other
    private static final Pattern LISTED = Pattern.compile("(?:" + ELDER + "|" + YOUNG + "|" + OLD + "|श्रीमान|श्रीमती)\\s*(?:,|र\\s|अनि\\s)");
    private static final Pattern SORRY = Pattern.compile("माफ\\s*(?:ग|पाऊ)|माफी|क्षमा|धन्यवाद|धन्यबाद|नमस्ते|नमस्कार");   // すみません、すみません
    private static final Pattern NO_NAME = Pattern.compile("(?:म|मै|मैले|मलाई|मेरो|हामी\\S*|हाम्रो|(?:तपाईं|तपाईँ|हजुर|बिरामी|आमा|बुबा|उहाँ|औषधि)\\S*|यो|त्यो|यहाँ|छिटो|कृपया|आज|अहिले|हिजो|भोलि|के|कहाँ|कहिले|कति|किन|कसरी|एकछिन|ज्वरो|टाउको|पेट|\\S+\\s+सान\\S*)(?:\\s|$)");
    private static final Pattern HERS = Pattern.compile("(?:छिन्|[इि]न्|छे)" + PART);   // आमा तपाईंलाई हेर्न आउँछिन्: she comes to see you
    // यो कहाँ राख्ने: where shall I put it; कहिले आउने is about somebody else
    private static final Pattern WHAT_TO_DO = Pattern.compile(ASKS.pattern() + "\\s.*(?<!आउ)(?<!जा)(?<!फर्क)(?<!बस्)(?<!सुत्)(?<!हु)ने" + PART);
    private static final String THING = "(?:टाउको|\\S+(?<!मा|बाट|लाई|सँग|देखि|सम्म|को))";
    private static final Pattern HAPPENED = Pattern.compile("(?:(?:मेरो|हाम्रो)\\s+(?!(?:साथी|श्रीमान|श्रीमती|आफ्नै|लागि|परिवार)" + B + ")" + THING + "\\s"
            + "|(?:\\S+\\s+(?=सान|जी|ज्यू))?\\S+को\\s+(?!(?:लागि|हो|छ|थियो)" + B + ")" + THING + "\\s.*(?:छ|छैन|भयो|आयो|आएन|दुख्यो|दुख्छ|सकियो|बिग्रियो|बढ्यो|घट्यो|बज्यो)$)");
    private static final Pattern WHERE_IS = Pattern.compile("(?!(?:अहिले|आज|हिजो|भोलि|अब|अझै|बिहान|बेलुका|राति|फेरि|घर|कहाँ|यहाँ|त्यहाँ)\\s)(?:(?:यो|त्यो|मेरो|हाम्रो|यसको|त्यसको)\\s+)?" + THING
            + "\\s+(?:कहाँ|कता|कुन|कति|कसको|के|कस्तो)\\s+(?:छ|हो|पर्छ|भयो|होला)" + PART);

    // the words before a call at the end: the sentence is over there
    private static final Pattern OVER = Pattern.compile("(?:" + A + "(?:छ|छन्|छु|छौ[ँं]?|छैन|छैनन्|छैनँ|छिन्|छे|हो|हुन्|हुँ|हौ|हैन|होइन|भो|न|है|नि|रे|ल|होला|धन्यवाद|धन्यबाद|नमस्ते|नमस्कार|हजुर|हस|हस्|हेलो|हेल्लो|बाइ|ठिक|ठीक|खै|सरी|(?:हो|होइन|हैन)\\s+[रत])"
            + "|" + L + "(?:छु|न्छ|्छ|दैछ|छन्|छौ[ँं]?|छिन्|दैन|दैनन्|न्न|न्थ्यो|थ्यो|[एे][ँं]|यौ[ँं]?|इनँ|िनँ|[औौ][ँं]|्दिन|नुहोस्?|नुस्?|नुहोला|नुभो|ाऊ|ेऊ|ोऊ|यो|िए|ाए|गए))$");
    private static final Pattern WHERE_WENT = Pattern.compile(A + "(?:कहाँ|कता)\\s+(?:छ|छन्|छिन्|हुनुहुन्छ|गयो|गए|गइन्|जानुभयो)$");
    private static final Pattern NAMED = Pattern.compile("ले\\s|तपा|हजुर|उहाँ|तिमी");
    // औषधि खायो बाबु, घरमा छ छोरा: the plain verb is his, who he is said last. Not with सकियो भाइ, के भयो नानी, बस आयो बाबु, बिरामीले खायो भाइ
    private static final Pattern HE_ACTS = Pattern.compile("(?:" + L + "(?:यो|[िाोु]ए|[क-ह]े|एन|[क-ह]ेन|्छ|[ँं]छ|दैछ|दैन|थ्यो|[िइ]न्)|" + A + "(?:गए|आए)|मा\\s+(?:छ|छैन|थियो)|[एे]को\\s+(?:छ|छैन|थियो))$");
    private static final Pattern ELSE_ACTS = Pattern.compile("ले\\s|(?:^|\\s)(?:सकि|पोखि|फुट|बिग्रि|बज|निभ|सुक|पाक|भाँचि|च्याति|खुल|चुहि|टुट|मिल|लाग|दुख|चाहि|छुट|बल|बढ|घट|रोकि|पाइ|भनि|गरि|हु|हुँ)" + L + "*(?:\\s+(?:छ|छैन|थियो))?$"
            + "|(?:^|(?<!मा|को)\\s)थियो$|^(?:भयो|पुग्यो)$|(?:^|\\s)(?:के|कति|काम|तयार|बन्द|ढिलो|राति|बेला|समय|अबेर)\\s+भ" + L + "+$|(?:पानी|हिउँ|गाह्रो)\\s+पर" + L + "+$|(?:मोबाइल|फोन|पैसा|चाबी|साँचो|पर्स|कार्ड|चश्मा|सामान)\\s+हरा" + L + "+$"
            + "|" + A + "(?:पानी|बत्ती|लाइट|बिजुली|इन्टरनेट|बस|गाडी|ट्याक्सी|ट्रेन|फोन|पैसा|तलब|चिठी|मेसेज|म्यासेज|खबर|सामान|औषधि|खाना|पार्सल|एम्बुलेन्स|पाहुना|डाक्टर|नर्स)\\s+(?:आ|ग|निस्क|पुग)" + L + "*(?:\\s+(?:छ|छैन))?$");

    private static final Map<String, String> FAMILY = new HashMap<>();
    static {
        for (String m : new String[]{"आमा=お母さん、", "बुबा=お父さん、", "बुवा=お父さん、", "बाबा=お父さん、", "हजुरआमा=おばあさん、", "हजुरबुबा=おじいさん、", "डाक्टर=先生、"}) FAMILY.put(m.substring(0, m.indexOf('=')), m.substring(m.indexOf('=') + 1));
    }

    private static boolean off() { return !Boolean.parseBoolean(System.getProperty("jane.neCalls", "true")); }

    /** the Japanese for the person {@code ne} is said to, to be put in front of the translation (or ""), and the rest of {@code ne} (or "") */
    static String[] split(String ne) {
        Matcher only = ONLY.matcher(ne);
        if (!off() && only.matches()) {   // दिदी!: excuse me
            String who = only.group("name") == null ? null : PersonNames.kana(only.group("name"));
            if (only.group("name") == null || who != null) return new String[]{who == null ? to(only.group("title")) : who + "さん、", ""};
        }
        Matcher y = YES.matcher(ne);
        if (y.find()) {
            String after = ne.substring(y.end()), s[] = split(after);
            return s[1].equals(after) ? new String[]{"", ne} : new String[]{s[0].matches("すみません、|ねえ、") ? "" : s[0], y.group(1) + (s[1].isEmpty() ? "।" : ", " + s[1])};
        }
        Matcher m = FIRST.matcher(ne);
        if (!m.find()) return new String[]{"", ne};
        String name = m.group("name"), title = m.group("title"), rest = ne.substring(m.end());
        boolean comma = m.group("comma") != null, san = title.matches("सान|जी|ज्यू");
        String kana = name == null ? null : PersonNames.kana(name.trim());
        if (name == null ? san : !san && kana == null) return new String[]{"", ne};
        if (comma && LISTED.matcher(rest).lookingAt()) return new String[]{"", ne};
        if (!comma && (off() || title.equals("मिस") || !said(title, rest))) return new String[]{"", ne};
        if (kana != null) return new String[]{kana + "さん、", rest};
        if (san) return new String[]{"", comma ? ne : ne.substring(0, m.end("title")) + ", " + rest};   // तानाका सान: the model writes the name
        String to = to(title);
        return new String[]{to.equals("すみません、") && SORRY.matcher(rest).find() ? "" : to, rest};
    }

    /** a colleague is no sister (お姉さん) */
    private static String to(String title) { return title.matches(YOUNG) ? "ねえ、" : FAMILY.getOrDefault(title, "すみません、"); }

    /** Is {@code rest} said to that person, not about them? */
    private static boolean said(String title, String rest) {
        String all = rest.replaceFirst("[\\s।.?!…]+$", ""), t = all.replaceFirst("\\s*[।?!].*$", "");   // दिदी लड्नुभयो! छिटो आउनुहोस्: she fell
        if (title.equals("डाक्टर") && !NO_NAME.matcher(t).lookingAt()) return false;   // डाक्टर ह्यानको सर्जरी: Dr. Han
        Matcher f = FINITE.matcher(t);   // the first clause: मुर्छा पर्नुभयो छिटो आउनुहोस्
        if (f.find()) t = t.substring(0, f.end()).trim();
        boolean first = FIRST_PERSON.matcher(t).find(), request = REQUEST.matcher(t).find(), copula = COPULA.matcher(t).find();
        if (title.matches(OLD) && OLD_TOO.matcher(t).lookingAt()) return false;   // हजुरबुबा हजुरआमा गाउँमा बस्नुहुन्छ: the two of them
        if (WHO_CAME.matcher(t).matches()) return true;
        if (NOT_A_CALL.matcher(t).lookingAt() || HE_DID.matcher(t).lookingAt() || t.indexOf(' ') < 0 && !first && !request) return false;
        if (SEEN.matcher(t).lookingAt() || OBJECT.matcher(t).lookingAt() || title.matches("सान|जी|ज्यू") && t.matches("(?:ल्याउ|लैजा|पठा|हेर्).*")) return false;
        boolean polite = POLITE.matcher(t).find();
        if (!request && !first && (title.matches(OLD) || !SOMEBODY.matcher(t).lookingAt()) && (SAYS.matcher(t).find() && !BY.matcher(t).find() || polite && GIVEN.matcher(t).lookingAt())) return false;
        if (I.matcher(t).lookingAt() && !polite || YOU.matcher(t).lookingAt() && !copula || SOMEBODY.matcher(t).lookingAt()) return true;
        if (AFTER_OR_IF.matcher(t).find() || WHO_DID.matcher(t).lookingAt()) return false;
        if (first || request) return true;
        if (polite) return false;
        if (SOMETHING.matcher(t).lookingAt() && (REQUEST.matcher(all).find() || FIRST_PERSON.matcher(all).find())) return true;
        if (WHO.matcher(t).find()) return true;
        if (title.matches(BOSS)) return ASKS.matcher(t).find() || !copula && OVER.matcher(t).find();   // not सर जेम्स
        if (TO_ME.matcher(t).lookingAt() || WHAT_TO_DO.matcher(t).find()) return true;
        if (title.matches(YOUNG)) return false;   // भाइ स्कुल गयो: the plain verb is his
        return !copula && (YOURS.matcher(t).lookingAt() && !HERS.matcher(t).find() || HAPPENED.matcher(t).lookingAt()) || WHERE_IS.matcher(t).lookingAt();
    }

    /** {@code ne} without the person it is said to at its end: Japanese leaves it out (धन्यवाद दिदी: ありがとうございます、お姉さん) */
    static String withoutLast(String ne) {
        if (ne == null || off()) return ne;
        Matcher m = LAST.matcher(ne);
        if (!m.find()) return ne;
        String before = m.group(1), last = before.substring(Math.max(before.lastIndexOf('।'), Math.max(before.lastIndexOf('?'), before.lastIndexOf('!'))) + 1).trim();
        boolean asks = ASKS.matcher(last).find() || NePunctuation.restore(last).endsWith("?");
        boolean over = m.group(2) != null || last.isEmpty() || (last.endsWith("ने") ? asks : OVER.matcher(last).find() && !last.matches("(?:.*\\s)?त?्?यो"));
        // आउनुभयो दिदी, कहाँ छ दिदी: she came, where is she
        if (!over || m.group(2) == null && (WHERE_WENT.matcher(last).find() || POLITE.matcher(last).find() && !asks && !NAMED.matcher(last).find())) return ne;
        if (m.group(2) == null && m.group(3).matches(YOUNG) && HE_ACTS.matcher(last).find() && !ELSE_ACTS.matcher(last).find()) return ne;
        return last.isEmpty() ? before : before + m.group(4);
    }
}
