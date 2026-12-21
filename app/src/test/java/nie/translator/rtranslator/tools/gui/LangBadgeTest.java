package nie.translator.rtranslator.tools.gui;

/** magi.415: the badge glyph of a language and the look of a row per state (LangBadge, RowLook) */
public class LangBadgeTest {
    static int failures = 0;
    static void yes(boolean c, String what) { System.out.println((c ? "ok   " : "FAIL ") + what); if (!c) failures++; }

    public static void main(String[] a) {
        yes("\u65E5".equals(LangBadge.glyph("ja")), "ja");
        yes("\u0928\u0947".equals(LangBadge.glyph("ne")) && "\u0928\u0947".equals(LangBadge.glyph("ne-NP")), "ne, with a region");
        yes("Vi".equals(LangBadge.glyph("vi")) && "Vi".equals(LangBadge.glyph("vi_VN")) && "Vi".equals(LangBadge.glyph("VI")), "vi, region, upper case");
        yes("En".equals(LangBadge.glyph("en")) && "Fi".equals(LangBadge.glyph("fil")), "other languages: two letters");
        yes("\u2026".equals(LangBadge.glyph(null)) && "\u2026".equals(LangBadge.glyph("")) && "\u2026".equals(LangBadge.glyph(" ")) && "\u2026".equals(LangBadge.glyph("-NP")), "unknown");
        yes("X".equals(LangBadge.glyph("x")), "one letter");
        boolean shortEnough = true;
        for (String c : new String[]{"ja", "ne", "vi", "en", "zh", "ko", "hi", "th", "id", "my"}) shortEnough &= LangBadge.glyph(c).length() <= 2;
        yes(shortEnough, "never longer than two chars (the badge is 28dp at its smallest)");

        RowLook fin = RowLook.of(RowLook.STATE_NORMAL, true, true, "text", false);
        yes(fin.sourceBadge == RowLook.BADGE_SOLID && !fin.readerDashed && fin.showReader && fin.showName, "final: solid badges");
        yes(fin.textInk == RowLook.INK && fin.sourceInk == RowLook.INK2, "final: the translation is the stronger line");
        yes(fin.marks && fin.extras && !fin.translatingLabel, "final: marks and extras");

        RowLook wait = RowLook.of(RowLook.STATE_NORMAL, false, true, "\u2026", false);
        yes(wait.sourceBadge == RowLook.BADGE_SOLID && wait.readerDashed && wait.translatingLabel && wait.textInk == RowLook.INK3 && !wait.extras, "waiting for the translation");
        yes(RowLook.of(RowLook.STATE_NORMAL, false, true, null, false).translatingLabel && RowLook.of(RowLook.STATE_NORMAL, false, true, "", false).translatingLabel, "waiting: no text");

        RowLook draft = RowLook.of(RowLook.STATE_NORMAL, false, true, "Xin ch", true);
        yes(draft.readerDashed && !draft.translatingLabel && draft.textInk == RowLook.INK2 && draft.extras && draft.sourceBadge == RowLook.BADGE_SOLID, "draft: dashed reader badge, ink2");

        RowLook heard = RowLook.of(RowLook.STATE_HEARD, false, true, "\u2026", true);
        yes(heard.sourceBadge == RowLook.BADGE_DASHED && heard.showName && heard.showReader && heard.readerDashed, "heard ahead: dashed badges");
        yes(heard.sourceInk == RowLook.INK3 && heard.textInk == RowLook.INK3 && !heard.marks && !heard.translatingLabel, "heard ahead: grey, no marks");

        RowLook known = RowLook.of(RowLook.STATE_LISTENING, false, false, "listening", false);
        yes(known.sourceBadge == RowLook.BADGE_DASHED && known.showName && !known.showReader && known.textInk == RowLook.INK3, "listening, a language button");
        RowLook unknown = RowLook.of(RowLook.STATE_LISTENING, false, false, "listening", true);
        yes(unknown.sourceBadge == RowLook.BADGE_NEUTRAL && !unknown.showName && !unknown.showReader && !unknown.extras, "listening, automatic");

        yes(!RowLook.of(RowLook.STATE_NORMAL, true, false, "text", false).showReader, "no source line: no thread, no reader badge");
        //only a final row is fully confirmed
        boolean onlyFinal = true;
        for (int st = 0; st <= 2; st++) for (int f = 0; f <= 1; f++) {
            RowLook r = RowLook.of(st, f == 1, true, "t", false);
            boolean confirmed = r.sourceBadge == RowLook.BADGE_SOLID && !r.readerDashed && r.textInk == RowLook.INK;
            onlyFinal &= confirmed == (st == RowLook.STATE_NORMAL && f == 1);
        }
        yes(onlyFinal, "only a final normal row looks confirmed");
        if (failures > 0) { System.out.println(failures + " FAILED"); System.exit(1); }
        System.out.println("ALL PASSED");
    }
}
