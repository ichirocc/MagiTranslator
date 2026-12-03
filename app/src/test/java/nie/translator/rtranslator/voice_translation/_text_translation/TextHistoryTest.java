package nie.translator.rtranslator.voice_translation._text_translation;

/** Newest first, same source moves to the top, at most MAX, survives serialize/parse. */
public class TextHistoryTest {
    static int failures = 0;
    static void yes(boolean c, String what) { System.out.println((c ? "ok   " : "FAIL ") + what); if (!c) failures++; }

    public static void main(String[] a) {
        TextHistory h = new TextHistory();
        h.add("おはよう", "शुभ प्रभात");
        h.add("薬を飲みます", "औषधि खान्छु");
        yes(h.entries().get(0).source.equals("薬を飲みます"), "newest first");
        h.add("おはよう", "शुभ बिहानी");
        yes(h.entries().size() == 2 && h.entries().get(0).translation.equals("शुभ बिहानी"), "same source moves to the top, updated");
        h.add("", "x"); h.add("x", " ");
        yes(h.entries().size() == 2, "empty source or translation ignored");
        for (int i = 0; i < 40; i++) h.add("文" + i, "वाक्य " + i);
        yes(h.entries().size() == TextHistory.MAX, "at most MAX entries");
        TextHistory back = TextHistory.parse(h.serialize());
        yes(back.entries().size() == TextHistory.MAX && back.entries().get(0).source.equals("文39"), "serialize / parse round trip");
        TextHistory multi = new TextHistory();
        multi.add("一行目\n二行目", "पहिलो\nदोस्रो");
        yes(TextHistory.parse(multi.serialize()).entries().get(0).translation.equals("पहिलो\nदोस्रो"), "line breaks kept");
        yes(TextHistory.parse(null).entries().isEmpty() && TextHistory.parse("garbage").entries().isEmpty(), "missing or bad data: empty");
        TextHistory r = new TextHistory();
        r.add("一", "एक"); r.add("二", "दुई"); r.add("三", "तीन");
        yes(r.remove("二") && r.entries().size() == 2 && r.entries().get(0).source.equals("三") && r.entries().get(1).source.equals("一"), "remove one entry, order kept");
        yes(!r.remove("四") && !r.remove(null) && r.entries().size() == 2, "removing a missing entry changes nothing");
        yes(TextHistory.parse(r.serialize()).entries().size() == 2, "removal survives serialize");
        if (failures > 0) { System.out.println(failures + " FAILED"); System.exit(1); }
        System.out.println("ALL PASSED");
    }
}
