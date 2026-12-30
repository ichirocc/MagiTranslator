package nie.translator.rtranslator.voice_translation.neural_networks.voice;

import java.util.Random;

/**
 * Made-up conversations through HeldPart.java with Rust (flow::held) beside it: every answer and the held part after it
 * must be the same. No U+3000 in the texts: a regex space takes it for a space on Android, as Rust does, but not here. java HeldHarness LIBRARY EVENTS (tools/held_parity/run.sh)
 */
public class HeldHarness {
    static final Random r = new Random(11);
    static final String[] PIECES = {"窓", "を", "に", "三人で", "開けます", "です", "ます", "でした", "。", "。", "、", "？", "！", "が", "ので", "から", "って", "ように", "必要な", "よね",
            "ございます", "ありがとう", "はい", "うん", "の", "と思います", "し、", "か", "う", "ね", "雨", "明日の朝ご飯", "お茶を飲んでください", "(笑)", "[(und)]", "（注", "）", " ",
            "ー", "さん", "さんめん", "中村", "abc", "𠮷", ",", ".", "．", "」"};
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

    public static void main(String[] a) {
        System.load(a[0]);
        long now = 100000;
        int recording = 1;
        String last = null;
        HeldPart held = new HeldPart(true);
        for (long i = 0; i < Long.parseLong(a[1]); i++) {
            if (r.nextInt(500) == 0) { held.close(); held = new HeldPart(true); }
            now += r.nextInt(4) == 0 ? r.nextInt(9000) : r.nextInt(400);
            Object first = LANGUAGES[r.nextInt(20) == 0 ? 1 : 0], second = LANGUAGES[r.nextInt(20) == 0 ? 2 : 1];
            switch (r.nextInt(8)) {
                case 0: held.voice(r.nextBoolean(), now); break;
                case 1: held.due(r.nextBoolean(), first, second, now); break;
                case 2: if (r.nextInt(4) == 0) held.flush(first, second, now); break;
                default:
                    Object l = LANGUAGES[r.nextInt(8) == 0 ? 1 + r.nextInt(2) : 0];
                    boolean part = r.nextInt(4) != 0;
                    held.heard(last = text(last), l, "ja".equals(l), first, second, part ? -recording : recording, r.nextInt(3) == 0, r.nextInt(3) != 0,
                            r.nextInt(10) != 0, r.nextInt(4) != 0, r.nextBoolean(), now);
                    if (!part) recording++;
            }
        }
        held.close();
        System.out.println(HeldPart.line());
        if (!HeldPart.line().contains("different=0") || HeldPart.line().endsWith("off")) System.exit(1);
    }
}
