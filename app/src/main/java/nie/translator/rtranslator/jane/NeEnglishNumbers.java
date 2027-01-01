package nie.translator.rtranslator.jane;

import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * English number words written in Nepali letters -> digits, before {@link NeNumberNormalizer}. The model reads them as other
 * numbers (टु मिनेट "25分", सिक्स एमजी "600mg", फिफ्टिन मिनेट "52分", वान ट्वेन्टी बाइ एटी; 114 made-up sentences, 2026-12-31).
 * - फाइभ हन्ड्रेड -> 500, थर्टी सेभेन पोइन्ट फाइभ -> 37.5, वान ट्वेन्टी बाइ एटी -> 120/80, नाइन्टिन नाइन्टी सिक्स -> 1996
 * - सेभेन थर्टीमा -> 7:30 बजे (a time only with an ending or a word of time after it), फाइभ सिक्स दिन -> 5-6 दिन
 * - वान, टु, फोर, एट ... are other words too (फेस टु फेस, फर्मुला वान, एट): alone they are numbers only before a unit or after
 *   नम्बर, रुम, लेभल ...
 * - decimals of both languages, also mixed or digit by digit: दुई पोइन्ट फाइभ -> 2.5, शून्य दशमलव एक दुई पाँच -> 0.125 (was 0.12 and a 5)
 * - parts with a unit: डेढ एमजी -> 1.5, सवा दुई एमजी -> 2.25 ("March 15"), साढे सात एमजी -> 7.5
 * - units, after the numbers are digits ({@link #units}): 300 सिसी -> 300 एमएल ("300 times"), 50 एमसीजी, दुई 10 एमजी -> 10 एमजी दुई वटा ("200 mg, twice")
 * -Djane.neEnglishNumbers=false turns it off. Never throws.
 */
public final class NeEnglishNumbers {
    private NeEnglishNumbers() {}

    private static final Map<String, Integer> VALUE = new HashMap<>();
    static {
        put(0, "जिरो जेरो"); put(1, "वान"); put(2, "टु टू"); put(3, "थ्री थ्रि"); put(4, "फोर"); put(5, "फाइभ फाइव फाईभ फाइब");
        put(6, "सिक्स"); put(7, "सेभेन सेभन सेवेन"); put(8, "एट एइट"); put(9, "नाइन"); put(10, "टेन");
        put(11, "इलेभेन एलेभेन इलेवेन इलेभन"); put(12, "टुवेल्भ ट्वेल्भ ट्वेल्व टुवेल्व"); put(13, "थर्टिन थर्टीन"); put(14, "फोर्टिन फोर्टीन");
        put(15, "फिफ्टिन फिफ्टीन"); put(16, "सिक्सटिन सिक्सटीन सिक्स्टिन सिक्स्टीन"); put(17, "सेभेन्टिन सेभेन्टीन सेभेनटिन सेभेनटीन");
        put(18, "एटिन एटीन एइटिन एइटीन"); put(19, "नाइन्टिन नाइन्टीन नाइनटिन नाइनटीन");
        put(20, "ट्वेन्टी ट्वेन्टि ट्वान्टी ट्वान्टि टुवेन्टी टुवेन्टि ट्वेण्टी"); put(30, "थर्टी थर्टि"); put(40, "फोर्टी फोर्टि फर्टी फर्टि"); put(50, "फिफ्टी फिफ्टि");
        put(60, "सिक्स्टी सिक्स्टि सिक्सटी सिक्सटि"); put(70, "सेभेन्टी सेभेन्टि सेभेनटी सेभन्टी"); put(80, "एटी एइटी एट्टी एइटि"); put(90, "नाइन्टी नाइन्टि नाइनटी नाइनटि");
        put(100, "हन्ड्रेड हन्ड्रेट हण्ड्रेड हन्डरेड हन्डेड"); put(1000, "थाउजेन्ड थाउजेन्ट थाउसेन्ड थाउजन्ड थाउजन थाउजेन");
    }
    private static void put(int v, String words) { for (String w : words.split(" ")) VALUE.put(w, v); }
    /** ट्वेन्टीफाइभ: tens and ones written as one word */
    private static Integer glued(String s) {
        for (int k = 5; k < s.length() - 2; k++) {
            Integer tens = VALUE.get(s.substring(0, k)), one = tens == null || tens < 20 || tens > 90 ? null : VALUE.get(s.substring(k));
            if (one != null && one >= 1 && one <= 9) return tens + one;
        }
        return null;
    }
    private static Set<String> set(String words) { return new HashSet<>(Arrays.asList(words.split(" "))); }

    private static final Set<String> POINT = set("पोइन्ट प्वाइन्ट पोइण्ट प्वाइण्ट पोईन्ट प्वाईन्ट दशमलव दसमलव दशमलब दसमलब"), BY = set("बाइ बाय ओभर"), HALF = set("हाफ"), AND = set("एन्ड एण्ड एंड"), TO = set("टु टू"), OH = set("ओ ओह"), QUARTER = set("क्वाटर क्वार्टर"), ZERO = set("शून्य शुन्य सुन्य सून्य सुन्ना शुन्ना"), SCALE = set("सय हजार लाख");
    /** between two numbers of the same thing: टु देखि थ्री ट्याब्लेट, टेन कि फिफ्टिन, टु होइन थ्री */
    private static final Set<String> OR = set("देखि कि या वा अथवा होइन हैन र");
    private static final Map<String, Integer> TIMES = new HashMap<>();
    static { TIMES.put("डबल", 2); TIMES.put("ट्रिपल", 3); }
    private static final Map<String, Integer> NTH = new HashMap<>();
    static { int n = 0; for (String w : "फर्स्ट सेकेन्ड थर्ड फोर्थ फिफ्थ सिक्स्थ सेभेन्थ एट्थ नाइन्थ".split(" ")) NTH.put(w, ++n); }
    /** what is written on a number word: फाइभको, थर्टीमा */
    private static final String[] ENDINGS = {"सम्ममा", "सम्मको", "देखिको", "भन्दा", "सम्म", "देखि", "वटा", "ओटा", "जना", "बाट", "पछि", "अघि", "तिर", "लाई", "को", "का", "की", "के", "मा", "ले", "नै"};
    /** a word that counts or measures, by its beginning */
    private static final String[] UNITS = ("मिनेट मिनट सेकेन्ड घण्टा घन्टा आवर दिन डेज हप्ता विक महिना मन्थ साल वर्ष बर्ष इयर बजे पटक टाइम्स चोटि जना वटा ओटा पिस कप गिलास ग्लास "
            + "लिटर एमएल मिलि सीसी सिसी सिसि एमजी मिग्रा माइक्रो ग्राम किलो केजी पर्सेन्ट परसेन्ट प्रतिशत डिग्री डिग्रिज ट्याब्लेट ट्याबलेट चक्की गोली क्याप्सुल ड्रप थोपा युनिट यूनिट "
            + "मिटर सेन्टिमिटर सेन्टी माइल एमएम सिएम सीएम रुपैयाँ रुपियाँ येन डलर सय हजार लाख करोड तला फ्लोर चम्चा स्पुन बोतल प्याकेट पोका पर्सन पेसेन्ट मान्छे मानिस स्टेप फिट इन्च एम्पुल भायल पफ एएम पीएम पिएम").split(" ");
    /** of the units, what is counted, not measured: थर्टी सेभेन पोइन्ट फाइभ | टु घण्टा अघि */
    private static final String[] COUNTED = "मिनेट मिनट सेकेन्ड घण्टा घन्टा आवर दिन डेज हप्ता विक महिना मन्थ साल वर्ष बर्ष इयर बजे पटक टाइम्स चोटि जना वटा ओटा पिस कप गिलास ग्लास ट्याब्लेट ट्याबलेट चक्की गोली क्याप्सुल चम्चा स्पुन बोतल प्याकेट".split(" ");
    /** of the units, what a medicine or a drink is measured in, and what a body is */
    private static final String[] AMOUNT = "एमजी मिग्रा मिलिग्राम मिलि एमएल सीसी सिसी सिसि माइक्रो एमसिजी एमसीजी ग्राम किलो केजी लिटर युनिट यूनिट पर्सेन्ट परसेन्ट प्रतिशत डिग्री मिटर सेन्टि सेन्टी एमएम सिएम सीएम".split(" ");
    /** in quarters: डेढ 1.5, अढाई 2.5, and what साढे, सवा, पौने add to the number after them */
    private static final Map<String, Integer> PART = new HashMap<>();
    static { PART.put("आधा", 2); PART.put("डेढ", 6); PART.put("अढाई", 10); PART.put("अढाइ", 10); PART.put("साढे", 2); PART.put("साडे", 2); PART.put("साढ़े", 2); PART.put("सवा", 1); PART.put("पौने", -1); }
    private static final String[] TIME = "अहिले बज्यो बज्छ टाइम समय आउनु आउँछ जानु जाने भेट सुरु शुरु मिटिङ".split(" ");
    /** a word that a number comes after: नम्बर थ्री, लेभल टु */
    private static final Set<String> LABEL = set("नम्बर नंबर रुम रूम कोठा बेड फ्लोर लेभल लेभेल ग्रेड स्टेज पेज युनिट यूनिट वार्ड बीपी बिपी प्रेसर पल्स टेम्परेचर फिभर ज्वरो अक्सिजन स्याचुरेसन तौल वेट सुगर ग्लुकोज रेट उमेर एज कोड पिनकोड ओटिपी एसपिओटु एसपीओटु हार्टबिट हार्टरेट हिमोग्लोबिन एचबी पोटासियम सोडियम क्रिएटिनिन स्कोर स्केल नाडी तापक्रम रक्तचाप डोज साढे साडे साढ़े सवा पौने");
    private static final Set<String> TAKEN = set("ट्याब्लेट ट्याबलेट चक्की गोली औषधि");
    private static final Set<String> CLOCK = set("बजे मा तिर सम्म देखि बाट पछि अघि एएम पीएम पिएम");

    static String toDigits(String text) {
        if (text == null || text.isEmpty() || !Boolean.parseBoolean(System.getProperty("jane.neEnglishNumbers", "true"))) return text;
        try { return convert(text); } catch (RuntimeException e) { return text; }
    }

    private static boolean letter(char c) { return c >= '\u0900' && c <= '\u0963' || c >= '\u0970' && c <= '\u097F' || c == '\u200C' || c == '\u200D'; }

    /** One word: where it stands, the number word in it (null: none) and the ending written on it. */
    private static final class W {
        final int from, to; final String all; String word, ending = "";
        W(int from, int to, String s) {
            this.from = from; this.to = to; all = s.replace("\u200C", "").replace("\u200D", ""); word = all;
            if (known(all)) return;
            for (String e : ENDINGS) if (all.endsWith(e) && all.length() > e.length() && known(all.substring(0, all.length() - e.length()))) {
                word = all.substring(0, all.length() - e.length()); ending = e; return;
            }
        }
        static boolean known(String s) { return VALUE.containsKey(s) || glued(s) != null || POINT.contains(s) || BY.contains(s) || HALF.contains(s) || TIMES.containsKey(s) || NTH.containsKey(s); }
        int value() { Integer v = VALUE.get(word); if (v == null) v = glued(word); return v == null ? -1 : v; }
        boolean digit() { return value() >= 0 && value() <= 9; }
        /** a number word of Nepali itself (0-99), -1 for any other word */
        int nepali() { if (ZERO.contains(word)) return 0; Integer v = NeNumberNormalizer.word(word); return v == null ? -1 : v; }
        /** पाँचको: the ending comes off a number word of Nepali too */
        W split() {
            if (value() < 0 && ending.isEmpty() && nepali() < 0) for (String e : ENDINGS) if (all.endsWith(e) && all.length() > e.length()) {
                word = all.substring(0, all.length() - e.length());
                if (nepali() >= 0) { ending = e; return this; }
                word = all;
            }
            return this;
        }
        boolean ten() { return value() >= 10 && value() <= 19; }
        boolean tens() { return value() >= 20 && value() <= 90 && value() % 10 == 0; }
    }

    private static String convert(String text) {
        List<W> w = new ArrayList<>();
        boolean any = false;
        for (int i = 0, n = text.length(); i < n; ) {
            if (!letter(text.charAt(i))) { i++; continue; }
            int j = i; while (j < n && letter(text.charAt(j))) j++;
            W x = new W(i, j, text.substring(i, j)); w.add(x); any |= x.value() >= 0 || HALF.contains(x.word) || POINT.contains(x.word) || QUARTER.contains(x.word) || PART.containsKey(x.all); i = j;
        }
        if (!any) return text;
        StringBuilder out = new StringBuilder(); int done = 0; String number = "";
        for (int i = 0; i < w.size(); ) {
            if (w.get(i).all.equals("एन") && joined(text, w, i + 1) && w.get(i + 1).digit() && w.get(i + 1).value() >= 1 && w.get(i + 1).value() <= 5 && !(joined(text, w, i + 2) && w.get(i + 2).value() >= 0)) {
                W level = w.get(i + 1);   // the Japanese test N3
                out.append(text, done, w.get(i).from).append('N').append(level.value()).append(level.ending);
                done = level.to; i += 2; continue;
            }
            Read r = read(text, w, i);
            if (r == null) { i++; continue; }
            W last = w.get(r.end - 1);
            int from = w.get(i).from;
            if (r.glued) while (from > done && text.charAt(from - 1) == ' ') from--;
            // 37.5, 2 घण्टा अघि: two numbers side by side were read as one
            boolean two = done > 0 && done < from && text.substring(done, from).trim().isEmpty() && Character.isDigit(r.digits.charAt(0)) && Character.isDigit(out.charAt(out.length() - 1));
            if (two && (number.contains(".") || r.digits.contains("/") || unit(text, w, r.end))) out.append(',');
            number = r.digits;
            out.append(text, done, from).append(r.digits);
            if (!last.ending.isEmpty() && !r.whole) out.append(last.ending);
            done = last.to; i = r.end;
        }
        return out.append(text, done, text.length()).toString();
    }

    /** digits: what is written for the words up to end. whole: the ending of the last word is in it or left out. glued: written on the digits in front (2 पोइन्ट फाइभ) */
    private static final class Read {
        final String digits; final int end; boolean whole, glued;
        Read(String d, int e) { digits = d; end = e; }
        Read whole() { whole = true; return this; }
        Read glued() { glued = true; return this; }
    }
    /** the words as they were said: what could be two things */
    private static Read same(String t, List<W> w, int from, int end) { return new Read(t.substring(w.get(from).from, w.get(end - 1).to), end).whole(); }

    /** the words i-1 and i stand side by side: only one space or a hyphen between them, nothing written on the first */
    private static boolean joined(String t, List<W> w, int i) {
        if (i <= 0 || i >= w.size() || !w.get(i - 1).ending.isEmpty()) return false;
        String between = t.substring(w.get(i - 1).to, w.get(i).from);
        return between.equals(" ") || between.equals("-") || between.equals("  ");
    }

    private static boolean unit(String t, List<W> w, int i) {
        if (i < 1 || i >= w.size() || !t.substring(w.get(i - 1).to, w.get(i).from).trim().isEmpty()) return false;
        String x = w.get(i).all;
        if (x.startsWith("दिनु") || x.startsWith("दिन्")) return false;   // दिन्छु: gives, not days
        for (String u : UNITS) if (x.startsWith(u)) return true;
        return false;
    }

    private static boolean counted(String t, List<W> w, int i) {
        if (!unit(t, w, i)) return false;
        for (String u : COUNTED) if (w.get(i).all.startsWith(u)) return true;
        return false;
    }

    private static boolean amount(String t, List<W> w, int i) {
        if (!unit(t, w, i)) return false;
        if (w.get(i).all.startsWith("मिलिय")) return false;   // million
        for (String u : AMOUNT) if (w.get(i).all.startsWith(u)) return true;
        return false;
    }

    /** "point" at word i, with a word on both sides */
    private static boolean point(String t, List<W> w, int i) { return joined(t, w, i) && POINT.contains(w.get(i).word) && joined(t, w, i + 1); }

    /** the number in digits right in front of a place in the text, -1 when there is none */
    private static int inFront(String t, int at) {
        int e = at; while (e > 0 && t.charAt(e - 1) == ' ') e--;
        int b = e; while (b > 0 && Character.isDigit(t.charAt(b - 1))) b--;
        return b == e || at == e || at - e > 2 || e - b > 3 || b > 0 && ".,:/-".indexOf(t.charAt(b - 1)) >= 0 ? -1 : Integer.parseInt(t.substring(b, e));
    }

    private static Read read(String t, List<W> w, int i) {
        W a = w.get(i);
        W before = i > 0 && t.substring(w.get(i - 1).to, a.from).trim().isEmpty() ? w.get(i - 1) : null;
        boolean label = before != null && LABEL.contains(before.all);
        if (HALF.contains(a.word)) return a.ending.isEmpty() && (unit(t, w, i + 1) || before != null && TAKEN.contains(before.all)) ? new Read("आधा", i + 1) : null;
        if (QUARTER.contains(a.word)) return a.ending.isEmpty() && (counted(t, w, i + 1) || before != null && TAKEN.contains(before.all)) ? new Read("1/4", i + 1) : null;
        if (PART.containsKey(a.all)) return part(t, w, i);
        // दुई पोइन्ट फाइभ, शून्य दशमलव एक दुई पाँच. What NeNumberNormalizer reads itself is left to it: सैंतीस दशमलव पाँच
        int[] own = a.value() < 0 ? nepali(t, w, i) : null;
        if (own != null && !scale(t, w, i + 1)) {
            Read f = point(t, w, own[1]) ? fraction(t, w, own[1] + 1, own[0]) : null;
            boolean left = f == null || own[0] > 0 && f.end - own[1] == 2 && w.get(own[1] + 1).value() < 0 && !f.digits.startsWith("0") && !f.digits.endsWith(",") && !w.get(own[1]).word.startsWith("दस");
            return left ? null : new Read(own[0] + "." + f.digits, f.end);
        }
        if (own == null && a.value() < 0 && !TIMES.containsKey(a.word) && !POINT.contains(a.word)) return null;
        // a string of single digits: a telephone number, a code, a year read digit by digit; one oh two
        StringBuilder s = new StringBuilder(); int k = i, count = 0; boolean twice = false;
        while (k < w.size() && (k == i || joined(t, w, k))) {
            W x = w.get(k); Integer times = TIMES.get(x.word);
            if (times != null && x.ending.isEmpty() && joined(t, w, k + 1) && w.get(k + 1).digit()) { for (int q = 0; q < times; q++) s.append(w.get(k + 1).value()); count += times; k += 2; twice = true; continue; }
            boolean oh = k > i && OH.contains(x.all) && joined(t, w, k + 1) && w.get(k + 1).digit();
            if (!oh && !x.digit() || followedByScale(t, w, k)) break;
            s.append(oh ? 0 : x.value()); count++; k++;
        }
        int run = count >= 2 && count <= 3 && !twice ? Integer.parseInt(s.toString()) : -1;
        boolean range = run >= 0 && count == 3 && TO.contains(w.get(i + 1).word) && a.value() < w.get(i + 2).value();   // one to three
        if (run >= 0 && point(t, w, k)) {   // nine eight point six, one oh one point four
            Read f = fraction(t, w, k + 1, range ? w.get(i + 2).value() : run);
            if (f != null && range) return new Read(a.value() + "-" + w.get(i + 2).value() + "." + f.digits, f.end);
            if (f != null && run >= 30 && run <= 250) return new Read(run + "." + f.digits, f.end);
            if (count == 2) return null;   // टु | थ्री पोइन्ट फाइभ
        }
        if (run >= 50 && joined(t, w, k) && BY.contains(w.get(k).word)) {   // one two zero by eight zero
            int[] m = lower(t, w, k + 1);
            if (m != null) return new Read(run + "/" + m[0], m[1]);
        }
        if (count >= 3 || twice) {
            if (range && unit(t, w, i + 3)) return new Read(a.value() + "-" + w.get(i + 2).value(), i + 3);
            if (run >= 0 && count == 3 && TO.contains(w.get(i + 1).word) && a.value() == w.get(i + 2).value()) return new Read(a.value() + "対" + a.value(), i + 3);
            return new Read(s.toString(), k);
        }
        if (TIMES.containsKey(a.word)) return null;
        if (POINT.contains(a.word)) {   // point five; 2 पोइन्ट फाइभ. After a number that was not read it is no "0."
            if (!joined(t, w, i + 1)) return null;
            int digits = inFront(t, a.from);
            Read f = fraction(t, w, i + 1, Math.max(digits, 0));
            if (f == null) return null;
            if (digits >= 0) return f.end - i > 2 || w.get(i + 1).value() >= 0 ? new Read("." + f.digits, f.end).glued() : null;
            return unit(t, w, f.end) && inFront(t, before == null ? a.from : before.from) < 0 && (before == null || before.value() < 0 && before.nepali() < 0 && !SCALE.contains(before.all)) ? new Read("0." + f.digits, f.end) : null;
        }
        int[] n = number(t, w, i);
        if (n == null) return null;
        int v = n[0], e = n[1];
        boolean sure = e - i >= 2 || v >= 11 && v != 80 && v != 100 && v != 1000;
        // thirty seven point five
        if (point(t, w, e)) {
            Read f = fraction(t, w, e + 1, v);
            if (f != null) return new Read(v + "." + f.digits, f.end);
        }
        // one and a half tablets: never "half a tablet"
        if (joined(t, w, e) && AND.contains(w.get(e).all)) {
            int q = joined(t, w, e + 1) && (w.get(e + 1).all.equals("अ") || w.get(e + 1).all.equals("ए")) ? e + 2 : e + 1;
            if (joined(t, w, q) && HALF.contains(w.get(q).word)) return new Read(v + ".5", q + 1);
        }
        if (e - i == 1 && joined(t, w, e)) {
            Integer nth = NTH.get(w.get(e).word);   // one fourth, three fourths, one third
            if (nth != null && (nth == 4 && (v == 1 || v == 3) || nth == 3 && (v == 1 || v == 2))) return new Read(v + "/" + nth, e + 1);
            if (v >= 1 && v <= 12) {   // eight o'clock, nine p.m.
                int q = OH.contains(w.get(e).all) && joined(t, w, e + 1) && w.get(e + 1).all.startsWith("क्लक") ? e + 1 : e;
                String x = q > e ? "ओ" + w.get(q).all : w.get(e).all, rest = x.startsWith("ओक्लक") ? tail(x.substring("ओक्लक".length())) : null;
                if (rest != null) return new Read(v + " बजे" + rest, rest.isEmpty() && joined(t, w, q + 1) && w.get(q + 1).all.equals("मा") ? q + 2 : q + 1).whole();
                Read r = halfDay(t, w, e, v, "");
                if (r != null) return r;
            }
        }
        // one twenty by eighty
        int upper = v, by = e;
        if (v >= 1 && v <= 2 && joined(t, w, e)) { int[] m = number(t, w, e); if (m != null && m[0] >= 10 && m[0] <= 99) { upper = v * 100 + m[0]; by = m[1]; } }
        if (upper >= 50 && joined(t, w, by) && BY.contains(w.get(by).word)) {
            int[] m = lower(t, w, by + 1);
            if (m != null) return new Read(upper + "/" + m[0], m[1]);
        }
        // twenty to thirty minutes
        if (joined(t, w, e) && TO.contains(w.get(e).word) && w.get(e).ending.isEmpty() && joined(t, w, e + 1)) {
            int[] m = said(t, w, e + 1);
            if (m != null && m[0] > v && (v >= 10 || m[0] >= 10) && (unit(t, w, m[1]) || v >= 11)) return new Read(v + "-" + m[0], m[1]);
        }
        // five, six days / nineteen ninety six / seven thirty
        if (joined(t, w, e) && !followedByScale(t, w, e)) {
            int[] m = number(t, w, e);
            if (m != null) {
                W last = w.get(m[1] - 1);
                boolean units = unit(t, w, m[1]), quarter = v <= 12 && v > 0 && (m[0] == 15 || m[0] == 30 || m[0] == 45);
                if (quarter && !label) {
                    Read r = halfDay(t, w, m[1], v, ":" + m[0]);
                    if (r != null) return r;
                    if (CLOCK.contains(last.ending) || m[1] < w.size() && CLOCK.contains(w.get(m[1]).all) && last.ending.isEmpty()) {
                        boolean said = last.ending.isEmpty() && w.get(m[1]).all.startsWith("बजे");
                        return new Read(v + ":" + m[0] + (said ? "" : " बजे") + (last.ending.equals("मा") ? "" : last.ending), m[1]).whole();
                    }
                    if (!units && !labelled(w, i) && (v > 2 || ofTime(w))) return new Read(v + ":" + m[0] + " बजे", m[1]);   // एट थर्टी हो: left as it was said, it came out as 5:30
                }
                if (v <= 9 && m[0] == v && counted(t, w, m[1])) return new Read(OWN[v] + " " + OWN[v], m[1]);   // two tablets each
                if (v <= 9 && m[0] <= 10 && m[0] == v + 1 || v == 5 && m[0] == 10 || v == 10 && (m[0] == 12 || m[0] == 15 || m[0] == 20)) return new Read(v + "-" + m[0], m[1]);
                if ((v == 19 || v == 20) && m[0] >= 10 && m[0] <= 99) return new Read("" + (v * 100 + m[0]), m[1]);
                int[] then = joined(t, w, m[1]) ? number(t, w, m[1]) : null;
                boolean year = (m[0] == 19 || m[0] == 20) && then != null && then[0] >= 10;   // six, nineteen eighty three
                if (v >= 1 && v <= 9 && m[0] >= 10 && m[0] <= 99 && !year) {
                    // two ten mg tablets: 10 mg, twice; 210 mg is no dose people say
                    if (v >= 2 && !label && (m[0] == 10 || m[0] == 15 || m[0] == 20) && m[1] < w.size() && w.get(m[1]).all.matches("(?:एमजी|मिग्रा|मिलिग्राम).*") && joined(t, w, m[1])) return new Read(OWN[v] + " " + m[0], m[1]);
                    int one = v * 100 + m[0];   // one ten to one forty
                    int[] to = joined(t, w, m[1]) && TO.contains(w.get(m[1]).word) && joined(t, w, m[1] + 1) ? said(t, w, m[1] + 1) : null;
                    return to != null && to[0] > one ? new Read(one + "-" + to[0], to[1]) : new Read("" + one, m[1]);
                }
                if (units && !label && v < m[0] && m[0] <= 9) return new Read(v + "-" + m[0], m[1]);   // five seven days
                if (v <= 9 && m[0] <= 9 && v != m[0] && (label || units)) return new Read("" + v + m[0], m[1]);
            }
        }
        if (e - i == 2 && NTH.containsKey(w.get(e - 1).word) && w.get(e - 1).ending.equals("मा")) return new Read(v + " तारिख", e);   // on the thirty first
        return sure || label || unit(t, w, e) || a.ending.equals("वटा") || a.ending.equals("जना") || a.ending.equals("ओटा") || or(t, w, e) ? new Read("" + v, e) : null;
    }

    private static final String[] OWN = {"शून्य", "एक", "दुई", "तीन", "चार", "पाँच", "छ", "सात", "आठ", "नौ"};

    /** the sentence speaks of a time: वान थर्टी is 130 (blood pressure, sugar) in any other */
    private static boolean ofTime(List<W> w) {
        for (W x : w) for (String c : TIME) if (x.all.startsWith(c)) return true;
        return false;
    }

    /** one and a half, two and a half, a half, a quarter more, a quarter less, with a unit of a medicine or a drink: डेढ एमजी, सवा दुई एमजी, पौने दुई एमजी, साढे सात एमजी */
    private static Read part(String t, List<W> w, int i) {
        W a = w.get(i); int more = PART.get(a.all);   // in quarters
        if (more >= 5 || a.all.equals("आधा")) return amount(t, w, i + 1) && !(more == 2 && w.get(i + 1).all.matches("(?:लिटर|किलो|केजी|ग्राम|मिटर).*")) ? new Read(more == 2 ? "0.5" : more == 6 ? "1.5" : "2.5", i + 1) : null;
        int[] n = joined(t, w, i + 1) ? number(t, w, i + 1) : null;
        if (n == null && joined(t, w, i + 1) && w.get(i + 1).nepali() > 0) n = new int[]{w.get(i + 1).nepali(), i + 2};
        if (n == null) return more != 2 && amount(t, w, i + 1) ? new Read(more > 0 ? "1.25" : "0.75", i + 1) : null;
        if (n[0] < 1 || n[0] > 99 || !amount(t, w, n[1])) return null;
        return new Read(more == 2 ? n[0] + ".5" : more > 0 ? n[0] + ".25" : n[0] - 1 + ".75", n[1]);
    }

    private static boolean labelled(List<W> w, int i) {
        for (int k = i - 1; k >= 0 && k >= i - 4; k--) if (LABEL.contains(w.get(k).all)) return true;
        return false;
    }

    /** The word e joins the number before it to another number of the same thing (टु देखि थ्री ट्याब्लेट, टुदेखि थ्री ट्याब्लेट). */
    private static boolean or(String t, List<W> w, int e) {
        boolean on = w.get(e - 1).ending.equals("देखि") && e < w.size() && t.substring(w.get(e - 1).to, w.get(e).from).equals(" ");
        int q = on ? e : e + 1;
        if (!on && !(joined(t, w, e) && OR.contains(w.get(e).all) && joined(t, w, q))) return false;
        int[] m = number(t, w, q);
        return m != null && (m[0] >= 11 || unit(t, w, m[1]));
    }

    /** what may be written on a word of time: null when it is no ending; मा is left out (बजे मा) */
    private static String tail(String x) { return x.isEmpty() || x.equals("मा") ? "" : Arrays.asList(ENDINGS).contains(x) ? x : null; }

    /** a.m. or p.m. at word i, written with the word for the part of the day: नाइन पिएम -> राति 9 बजे */
    private static Read halfDay(String t, List<W> w, int i, int hour, String minutes) {
        if (!joined(t, w, i)) return null;
        String x = w.get(i).all; int e = i + 1;
        if ((x.equals("ए") || x.equals("पी") || x.equals("पि")) && joined(t, w, e)) x += w.get(e++).all;
        boolean am = x.startsWith("एएम");
        String rest = am || x.startsWith("पीएम") || x.startsWith("पिएम") ? tail(x.substring(am ? "एएम".length() : "पीएम".length())) : null;
        if (rest == null) return null;
        String part = am ? hour == 12 || hour <= 3 ? "राति" : "बिहान" : hour == 12 || hour <= 4 ? "दिउँसो" : hour <= 7 ? "बेलुका" : "राति";
        if (rest.isEmpty() && joined(t, w, e) && w.get(e).all.equals("मा")) e++;
        return new Read(part + " " + hour + minutes + " बजे" + rest, e).whole();
    }

    /** the second number of a blood pressure: eighty, eight zero */
    private static int[] lower(String t, List<W> w, int i) {
        if (!joined(t, w, i)) return null;
        int[] m = number(t, w, i);
        if (m != null && m[0] < 20 && w.get(i).digit() && joined(t, w, i + 1) && w.get(i + 1).digit()) {
            m = new int[]{w.get(i).value() * 10 + w.get(i + 1).value(), i + 2};
            if (m[0] < 20 && joined(t, w, i + 2) && w.get(i + 2).digit()) m = new int[]{m[0] * 10 + w.get(i + 2).value(), i + 3};
        }
        return m != null && m[0] >= 20 && m[0] <= 200 ? m : null;
    }

    /** a number of Nepali itself up to 999, {value, the word after it}: दुई, सैंतीस, एक सय एक; null when there is none */
    private static int[] nepali(String t, List<W> w, int i) {
        int v = w.get(i).nepali(), e = i + 1;
        if (w.get(i).all.equals("सय")) v = 100;
        else if (v >= 1 && v <= 9 && joined(t, w, e) && w.get(e).all.equals("सय")) { v *= 100; e++; }
        else return v < 0 ? null : new int[]{v, e};
        int r = joined(t, w, e) ? w.get(e).nepali() : -1;
        return r > 0 ? new int[]{v + r, e + 1} : new int[]{v, e};
    }

    /**
     * What is said after "point", in either language: digit by digit (one two five), or one number (twenty five). whole: the number before the point.
     * A last digit that counts what follows, or begins the next number, is no part of it: 37.5 | टु घण्टा अघि, 37.5 | वान ट्वेन्टी बाइ एटी.
     */
    private static Read fraction(String t, List<W> w, int i, int whole) {
        boolean body = whole >= 34 && whole <= 43 || whole >= 94 && whole <= 108;
        StringBuilder f = new StringBuilder(); int q = i;
        while (q < w.size() && (q == i || joined(t, w, q)) && f.length() < 4) {
            W x = w.get(q).split(); int d = x.digit() ? x.value() : x.nepali();
            if (d < 0 || d > 9 || followedByScale(t, w, q) || q > i && (x.word.equals("छ") || whole > 0 && (body || d == 1 || d == 2) && joined(t, w, q + 1) && two(t, w, q + 1) != null)) break;
            f.append(d); q++;
        }
        if (f.length() > 1 && (counted(t, w, q) && (body || f.charAt(f.length() - 1) != '5') || point(t, w, q))) { f.setLength(f.length() - 1); return new Read(f + ",", q - 1); }
        if (f.length() == 1 && whole == 0 && joined(t, w, q)) {   // point one twenty five
            int[] m = two(t, w, q);
            if (m != null && unit(t, w, m[1]) && !counted(t, w, m[1])) { f.append(m[0]); q = m[1]; }
        }
        if (f.length() > 0) return new Read(f.toString(), q);
        int[] m = i < w.size() ? two(t, w, i) : null;
        if (m == null && whole == 0 && i < w.size()) { m = nepali(t, w, i); if (m != null && m[0] < 100) m = null; }   // दशमलव एक सय पच्चीस
        return m == null ? null : new Read("" + m[0], m[1]);
    }

    /** a number of two digits in either language, {value, the word after it} */
    private static int[] two(String t, List<W> w, int i) {
        int[] m = small(t, w, i);
        if (m == null && w.get(i).split().nepali() >= 0) m = new int[]{w.get(i).nepali(), i + 1};
        return m != null && m[0] >= 10 && m[0] <= 99 ? m : null;
    }

    private static boolean followedByScale(String t, List<W> w, int i) { return joined(t, w, i + 1) && (w.get(i + 1).value() == 100 || w.get(i + 1).value() == 1000 || SCALE.contains(w.get(i + 1).all)); }
    private static boolean scale(String t, List<W> w, int i) { return joined(t, w, i) && (w.get(i).value() == 100 || w.get(i).value() == 1000); }

    /** One number from word i on: {value, the word after it}; null when there is none. Sums only: 5 100 -> 500, 2 1000 11 -> 2011, 20 5 -> 25. */
    private static int[] number(String t, List<W> w, int i) {
        int[] h = hundreds(t, w, i);
        if (h == null) return null;
        if (h[0] < 1000 && joined(t, w, h[1]) && w.get(h[1]).value() == 1000) {
            int e = h[1] + 1; int[] rest = joined(t, w, e) ? hundreds(t, w, e) : null;
            return rest != null && rest[0] < 1000 ? new int[]{h[0] * 1000 + rest[0], rest[1]} : new int[]{h[0] * 1000, e};
        }
        return h;
    }

    private static int[] hundreds(String t, List<W> w, int i) {
        int[] s = small(t, w, i);
        if (s == null) { int v = i < w.size() ? w.get(i).value() : -1; return v == 1000 ? new int[]{v, i + 1} : v == 100 ? rest(t, w, v, i + 1) : null; }
        return s[0] > 0 && s[0] < 100 && joined(t, w, s[1]) && w.get(s[1]).value() == 100 ? rest(t, w, s[0] * 100, s[1] + 1) : s;
    }

    /** a hundred twenty five, a hundred and two; but 500 | two tablets, 100 | to two hundred */
    private static int[] rest(String t, List<W> w, int v, int e) {
        int q = joined(t, w, e) && AND.contains(w.get(e).all) ? e + 1 : e;
        if (!joined(t, w, q)) return new int[]{v, e};
        int[] to = TO.contains(w.get(q).word) && joined(t, w, q + 1) ? number(t, w, q + 1) : null;
        int[] r = to != null && to[0] >= 10 || upTo(t, w, q) ? null : small(t, w, q);
        int own = r == null && to == null && !w.get(q).all.equals("छ") ? w.get(q).nepali() : -1;
        if (own > 0) r = new int[]{own, q + 1};
        return r == null || r[0] <= 9 && counted(t, w, r[1]) ? new int[]{v, e} : new int[]{v + r[0], r[1]};
    }

    private static int[] small(String t, List<W> w, int i) {
        if (i >= w.size()) return null;
        W x = w.get(i);
        if (x.digit() || x.ten() || x.value() > 20 && x.value() < 100 && !x.tens()) return new int[]{x.value(), i + 1};
        if (x.value() < 0 && x.nepali() >= 1 && x.nepali() <= 9 && !x.all.equals("छ") && scale(t, w, i + 1)) return new int[]{x.nepali(), i + 1};   // दुई हन्ड्रेड
        if (!x.tens()) return null;
        if (joined(t, w, i + 1)) {
            W y = w.get(i + 1); Integer nth = NTH.get(y.word);
            if (y.digit() && y.value() > 0 && !(joined(t, w, i + 2) && w.get(i + 2).value() == 100) && !upTo(t, w, i + 1)) return new int[]{x.value() + y.value(), i + 2};
            if (nth != null) return new int[]{x.value() + nth, i + 2};
            // ट्वेन्टी पाँच एमजी is 25; but फिफ्टी | एक पटक
            if (y.nepali() >= 1 && y.nepali() <= 9 && !y.all.equals("छ") && (amount(t, w, i + 2) || point(t, w, i + 2))) return new int[]{x.value() + y.nepali(), i + 2};
        }
        return new int[]{x.value(), i + 1};
    }

    /** a number the way it is said: one twenty is 120 */
    private static int[] said(String t, List<W> w, int i) {
        int[] n = number(t, w, i), m = n != null && n[0] >= 1 && n[0] <= 9 && n[1] == i + 1 && joined(t, w, i + 1) ? number(t, w, i + 1) : null;
        return m != null && m[0] >= 10 && m[0] <= 99 ? new int[]{n[0] * 100 + m[0], m[1]} : n;
    }

    /** The word i is "to", not a two: फिफ्टी टु हन्ड्रेड, सेभेन्टी टु वान टेन; but सेभेन्टी टु | वान ट्वेन्टी बाइ एटी. */
    private static boolean upTo(String t, List<W> w, int i) {
        if (!TO.contains(w.get(i).word) || !joined(t, w, i + 1)) return false;
        int next = w.get(i + 1).value();
        if (next >= 10) return next != 1000;
        int[] m = next == 1 ? said(t, w, i + 1) : null;
        return m != null && m[0] >= 100 && !(joined(t, w, m[1]) && BY.contains(w.get(m[1]).word));
    }

    private static final String COUNT = "(?<![\\p{L}\\p{M}0-9.,/])([0-9]+(?:\\.[0-9]+)?|एक|दुई|तीन|चार|पाँच|छ|सात|आठ|नौ|दस)", WORD_END = "(?=[^\\p{L}\\p{M}]|$|को|का|मा|ले|भन्दा|सम्म|देखि|बाट|जति|नै)", CC_WORD = "(?:सिसी|सीसी|सिसि|सि\\.? ?सि\\.?|सी\\.? ?सी\\.?)";
    /** 50 सिसी पानी came out as 50 decilitres, पिसाब 300 सिसी as 300 times, 500 सिसी as 500 pieces; right as millilitres. A small number of oil or syrup is a bottle (सिसी) */
    private static final Pattern CC = Patterns.of(COUNT + " ?" + CC_WORD + "(?! ?(?:टिभी|टीभी|टिभि|क्याम))" + WORD_END), BOTTLES = Patterns.of("(?<![\\p{L}\\p{M}0-9.,/])([1-3]|एक|दुई|तीन) " + CC_WORD + "(?= (?:तेल|अचार|मह|सिरप|सिरफ|रक्सी|बियर|बीयर|वाइन|साके|जुस))");
    /** 50 एमसीजी came out as 50 cc, दस आइयु as 100 days, तीन पुरिया as puddings, 2 ड्रप in the eye as two drips, दुई थोपा as "two points" (right in digits) */
    private static final Pattern MICRO = Patterns.of(COUNT + " ?(?:एमसीजी|एमसिजी|एम ?सी ?जी|एम ?सि ?जी)" + WORD_END), IU = Patterns.of(COUNT + " ?(?:आइ ?यु|आई ?यु|आइ ?यू|आई ?यू)" + WORD_END),
            POWDER = Patterns.of(COUNT + " ?पुरिया" + WORD_END), DROP = Patterns.of("(?<!(?:एक|दुई|तीन|चार|पाँच) )" + COUNT + " ?(?:ड्रप(?:्?स)?|थोपा)" + WORD_END), BODY = Patterns.of("(?<![\\p{L}\\p{M}])(?:आँखा|आखाँ|आँखाँ|आखा|कान|नाक|आई ड्रप)");
    /** दुई 10 एमजी (two of ten milligrams) came out as "200 mg, twice", चार 10 एमजी as "400 mg, ten times"; 10 एमजी दुई वटा is read right. दुई थ्री, पाँच दस are "two to three", "five to ten" */
    private static final Pattern EACH = Patterns.of("(?<![\\p{L}\\p{M}0-9.,/])(?<!(?:सय|हजार|लाख|दशमलव|नम्बर|रुम|कोठा|बेड) )(दुई|तीन|चार|पाँच|छ) ([0-9]+(?:\\.[0-9]+)?|दस) ?(एमजी|एम\\.? ?जी\\.?|मिलिग्राम|मिग्रा|माइक्रोग्राम)( ?(?:को|का))?( (?:ट्याब्लेट|ट्याबलेट|चक्की|गोली|क्याप्सुल))?(?=[^\\p{L}\\p{M}]|$)");

    /** The units the model reads as something else, after the numbers are digits. Never throws. */
    static String units(String text) {
        if (text == null || text.isEmpty() || !Boolean.parseBoolean(System.getProperty("jane.neEnglishNumbers", "true"))) return text;
        try {
            String t = CC.matcher(BOTTLES.matcher(text).replaceAll("$1 बोतल")).replaceAll("$1 एमएल");
            t = POWDER.matcher(IU.matcher(MICRO.matcher(t).replaceAll("$1 माइक्रोग्राम")).replaceAll("$1 युनिट")).replaceAll("$1 प्याकेट");
            if (BODY.matcher(t).find()) t = DROP.matcher(t).replaceAll(m -> { int n = Arrays.asList(OWN).indexOf(m.group(1)); return (n < 0 ? m.group(1) : "" + n) + " थोपा"; });
            Matcher m = EACH.matcher(t); StringBuilder b = new StringBuilder(); int from = 0;
            while (m.find()) {
                String amount = m.group(2).equals("दस") ? "10" : m.group(2); double v = Double.parseDouble(amount); int n = Arrays.asList(OWN).indexOf(m.group(1));
                boolean range = v == n + 1 || n == 5 && v == 10;
                if (!range && v <= n + 2) continue;
                if (range) { b.append(t, from, m.start()).append(n).append('-').append(amount); from = m.end(2); continue; }
                b.append(t, from, m.start()).append(amount).append(' ').append(m.group(3)).append(m.group(4) == null ? "" : m.group(4)).append(m.group(5) == null ? "" : m.group(5)).append(' ').append(m.group(1)).append(" वटा");
                from = m.end();
            }
            return from == 0 ? t : b.append(t, from, t.length()).toString();
        } catch (RuntimeException e) {
            return text;
        }
    }
}
