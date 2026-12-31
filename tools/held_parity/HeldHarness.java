package nie.translator.rtranslator.voice_translation.neural_networks.voice;

import java.util.Random;

/**
 * Made-up conversations through HeldPart.java with Rust (flow::held) beside it: every answer and the held part after it
 * must be the same, and what the caller gets (Rust's) the same as from an object with Java alone. No U+3000 in the texts: a regex space takes it for a space on Android, as Rust does, but not here. java HeldHarness LIBRARY EVENTS [EVENT AT WHICH RUST FAILS] (tools/held_parity/run.sh)
 */
public class HeldHarness {
    static final Random r = new Random(11);
    static final String[] PIECES = {"窓", "を", "に", "三人で", "開けます", "です", "ます", "でした", "。", "。", "、", "？", "！", "が", "ので", "から", "って", "ように", "必要な", "よね",
            "ございます", "ありがとう", "はい", "うん", "の", "と思います", "し、", "か", "う", "ね", "雨", "明日の朝ご飯", "お茶を飲んでください", "(笑)", "[(und)]", "（注", "）", " ",
            "ー", "さん", "さんめん", "中村", "abc", "便が", "出てい", "ません", "せん", "ない", "ました", "食べ", "飲み", "飲んでい", "飲む", "飲ま", "では", "あり", "熱が", "痛い", "くない", "アレルギー", "なかった", "𠮷", ",", ".", "．", "」"};
    static final Object[] LANGUAGES = {"ja", "ne", "vi"};

    static String text(String last) {
        int n = r.nextInt(100) < 85 ? 1 + r.nextInt(6) : r.nextInt(40);
        StringBuilder b = new StringBuilder();
        if (last != null && r.nextInt(3) == 0) {   //begins with words of the part before
            int from = Math.max(0, last.length() - 1 - r.nextInt(14)), to = Math.min(last.length(), from + 1 + r.nextInt(11));
            if (from < to && Character.isLowSurrogate(last.charAt(from))) from++;   //no half of a character
            if (from < to && Character.isHighSurrogate(last.charAt(to - 1))) to--;
            b.append(last, from, to);
        }
        for (int i = 0; i < n; i++) b.append(PIECES[r.nextInt(PIECES.length)]);
        return b.toString();
    }

    static int turned;
    static void same(HeldPart.Out a, HeldPart.Out b) {
        if (b.wrong != null) turned++;
        if (a.alone != b.alone || a.end != b.end || a.held != b.held || a.dropped != b.dropped || a.look != b.look || !java.util.Objects.equals(a.text, b.text) || !java.util.Objects.equals(a.wrong, b.wrong)
                || !java.util.Objects.equals(a.aloneText, b.aloneText) || !java.util.Objects.equals(a.aloneLanguage, b.aloneLanguage)) throw new AssertionError("answers differ");
    }

    public static void main(String[] a) throws Exception {
        System.load(a[0]);
        long failAt = a.length > 2 ? Long.parseLong(a[2]) : -1;
        long now = 100000;
        int recording = 1;
        String last = null;
        HeldPart held = new HeldPart(true), alone = new HeldPart(false);
        for (long i = 0; i < Long.parseLong(a[1]); i++) {
            if (r.nextInt(500) == 0) { held.close(); held = new HeldPart(true); alone = new HeldPart(false); }
            if (i == failAt) {   //Rust is gone in the middle of a conversation: Java answers on
                java.lang.reflect.Field f = HeldPart.class.getDeclaredField("rust");
                f.setAccessible(true);
                HeldPart.nativeFree(f.getLong(held));
            }
            now += r.nextInt(4) == 0 ? r.nextInt(9000) : r.nextInt(400);
            Object first = LANGUAGES[r.nextInt(20) == 0 ? 1 : 0], second = LANGUAGES[r.nextInt(20) == 0 ? 2 : 1];
            switch (r.nextInt(8)) {
                case 0: boolean on = r.nextBoolean(); held.voice(on, now); alone.voice(on, now); break;
                case 1: boolean coming = r.nextBoolean(), missing = r.nextBoolean(); same(held.due(coming, missing, first, second, now), alone.due(coming, missing, first, second, now)); break;
                case 2: if (r.nextInt(4) == 0) same(held.flush(first, second, now), alone.flush(first, second, now)); break;
                default:
                    Object l = LANGUAGES[r.nextInt(8) == 0 ? 1 + r.nextInt(2) : 0];
                    boolean part = r.nextInt(4) != 0;
                    int id = part ? -recording : recording;
                    boolean cut = r.nextInt(3) == 0, lead = r.nextInt(3) != 0, goesOn = r.nextInt(10) != 0, join = r.nextInt(4) != 0, whole = r.nextBoolean();
                    last = text(last);
                    same(held.heard(last, l, "ja".equals(l), first, second, id, cut, lead, goesOn, join, whole, now),
                            alone.heard(last, l, "ja".equals(l), first, second, id, cut, lead, goesOn, join, whole, now));
                    if (!part) recording++;
            }
            long later = now + r.nextInt(3000);
            if (!java.util.Objects.equals(held.text(), alone.text()) || !java.util.Objects.equals(held.language(), alone.language())
                    || held.recording() != alone.recording() || held.at(later) != alone.at(later)) throw new AssertionError("held now, event " + i);
        }
        held.close();
        System.out.println(HeldPart.line() + ", denials put right " + turned);
        if (!HeldPart.line().contains("different=0") || HeldPart.line().endsWith("off") == (failAt < 0)) System.exit(1);
    }
}
