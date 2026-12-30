package nie.translator.rtranslator.voice_translation.neural_networks.voice;

import java.util.Arrays;
import java.util.List;

/** magi.332: the context words of the last minutes. Plain Java. */
public class AsrContextTermsTest {
    static int failures = 0;

    static void yes(boolean c, String what) {
        if (c) System.out.println("ok   " + what);
        else { failures++; System.out.println("FAIL " + what); }
    }

    /** terms(now, dictionary) as written before magi.644 (no memo), over texts {at, text} kept by the caller */
    static List<String> before(java.util.ArrayDeque<Object[]> texts, long now, List<String> dictionary) {
        java.util.regex.Pattern numeral = java.util.regex.Pattern.compile("[〇一二三四五六七八九十百千万億]");
        texts.removeIf(e -> now - (Long) e[0] > AsrContextTerms.TTL_MILLIS);
        java.util.LinkedHashSet<String> out = new java.util.LinkedHashSet<>();
        if (dictionary != null) {
            for (java.util.Iterator<Object[]> it = texts.descendingIterator(); it.hasNext() && out.size() < AsrContextTerms.MAX_TERMS; ) {
                String t = (String) it.next()[1];
                for (String d : dictionary) {
                    if (out.size() >= AsrContextTerms.MAX_TERMS) break;
                    if (d != null && d.length() >= 2 && !numeral.matcher(d).find() && t.contains(d)) out.add(d);
                }
            }
        }
        java.util.Map<String, Integer> seen = new java.util.HashMap<>();
        for (Object[] e : texts) for (String s : AsrContextTerms.words((String) e[1])) seen.merge(s, 1, Integer::sum);
        for (java.util.Iterator<Object[]> it = texts.descendingIterator(); it.hasNext(); ) {
            for (String s : AsrContextTerms.words((String) it.next()[1])) { if (out.size() >= AsrContextTerms.MAX_TERMS) break; if (seen.get(s) >= 2) out.add(s); }
        }
        return new java.util.ArrayList<>(out);
    }

    /** magi.644: the remembered answer is the one computed afresh, through new texts, expiry, other dictionaries and orders */
    static void sameAsBefore() {
        String[] words = {"嚥下", "移乗", "服薬", "一回", "車椅子", "様子", "記録", "ベッド", "介助", "食事", "トイレ", "見守り", "x", null};
        java.util.Random r = new java.util.Random(644);
        List<String> base = new java.util.ArrayList<>(Arrays.asList(words));
        AsrContextTerms c = new AsrContextTerms();
        java.util.ArrayDeque<Object[]> ref = new java.util.ArrayDeque<>();
        long now = 0;
        int calls = 0, differ = 0;
        for (int step = 0; step < 20000; step++) {
            now += r.nextInt(4) == 0 ? r.nextInt(90_000) : r.nextInt(3_000);
            int op = r.nextInt(10);
            if (op < 3) {
                StringBuilder t = new StringBuilder();
                for (int k = r.nextInt(4); k >= 0; k--) t.append(words[r.nextInt(words.length - 2)]).append(r.nextBoolean() ? "の" : "を");
                t.append("します。");
                c.add(t.toString(), -0.3, now);
                ref.addLast(new Object[]{now, t.toString()});
                while (ref.size() > AsrContextTerms.MAX_TEXTS) ref.pollFirst();
            } else if (op == 3) {
                java.util.Collections.shuffle(base, r);
            } else if (op == 4 && r.nextInt(50) == 0) {
                c.clear();
                ref.clear();
            }
            List<String> dict = r.nextInt(8) == 0 ? null : r.nextBoolean() ? base : new java.util.ArrayList<>(base);
            calls++;
            if (!c.terms(now, dict).equals(before(ref, now, dict))) differ++;
        }
        yes(differ == 0, "magi.644: remembered answers equal the ones computed afresh (" + calls + " calls, " + differ + " differ)");
    }

    public static void main(String[] args) {
        yes(AsrContextTerms.words("田中さんはベッドから車椅子に移乗します。").equals(Arrays.asList("田中", "ベッド", "車椅子", "移乗")), "magi.332: kanji and katakana words");
        yes(AsrContextTerms.words("薬を飲んでないです。").isEmpty(), "magi.332: one character and kana (negation) not taken");
        yes(AsrContextTerms.words("三錠と二回、37度").isEmpty(), "magi.332: numerals not taken");
        AsrContextTerms c = new AsrContextTerms();
        List<String> dict = Arrays.asList("嚥下", "移乗", "服薬", "一回");
        c.add("嚥下の様子を見ます。", -0.4, 1000);
        c.add("お金、お金。", -0.2, 2000);
        c.add("服薬の時間です。", -1.5, 3000);
        yes(c.terms(4000, dict).equals(Arrays.asList("嚥下")), "magi.338: a dictionary term said once is favoured; unsure texts not kept: " + c.terms(4000, dict));
        yes(c.terms(4000).isEmpty(), "magi.338: a word outside the dictionary said once is not");
        c.add("参謀員の様子です。", -0.3, 4500);
        yes(c.terms(5000, dict).equals(Arrays.asList("嚥下", "様子")), "magi.338: said in two texts: favoured; misheard once (参謀員): not: " + c.terms(5000, dict));
        c.add("移乗介助します。", -0.3, 5000);
        yes(c.terms(6000, dict).get(0).equals("移乗"), "magi.338: a dictionary term inside a longer word, newest first: " + c.terms(6000, dict));
        yes(c.hits("移乗の様子", 6000, dict) == 2, "magi.338: hits counted");
        yes(c.terms(4500 + AsrContextTerms.TTL_MILLIS + 1, dict).equals(Arrays.asList("移乗")), "magi.332: older than 3 minutes dropped");
        for (int i = 0; i < 20; i++) c.add("記録" + (char) ('ア' + i) + "です。", -0.1, 10000 + i);
        yes(c.terms(20000, dict).size() <= AsrContextTerms.MAX_TERMS, "at most " + AsrContextTerms.MAX_TERMS + " terms");
        c.clear();
        yes(c.terms(20000, dict).isEmpty(), "magi.332: cleared");
        sameAsBefore();
        System.out.println(failures == 0 ? "AsrContextTermsTest: all passed" : "AsrContextTermsTest: " + failures + " failed");
        if (failures > 0) System.exit(1);
    }
}
