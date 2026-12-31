package nie.translator.rtranslator.voice_translation.neural_networks.translation;

import java.util.List;

/** plain-Java checks for NanoViNames (no JUnit: run by CI with javac/java) */
public class NanoViNamesTest {
    static int fail = 0;
    static void eq(String what, Object want, Object got) {
        if (want == null ? got != null : !want.equals(got)) { fail++; System.out.println("FAIL " + what + ": want " + want + " got " + got); }
    }
    public static void main(String[] a) {
        eq("furuta", "Furuta", NanoViNames.romaji("フルタ"));
        eq("ito", "Ito", NanoViNames.romaji("いとう"));
        eq("oshima", "Oshima", NanoViNames.romaji("おおしま"));
        eq("inoue", "Inoue", NanoViNames.romaji("いのうえ"));
        eq("yuko", "Yuko", NanoViNames.romaji("ゆうこ"));
        eq("hattori", "Hattori", NanoViNames.romaji("はっとり"));
        eq("shoji", "Shoji", NanoViNames.romaji("しょうじ"));
        eq("misaki", "Misaki", NanoViNames.romaji("ミサキ"));
        eq("kanji", null, NanoViNames.romaji("古田"));
        String set = "古田=フルタ/フルッタ、伊藤美咲=いとうみさき、伊藤=いとう、鈴木";
        List<NanoViNames.Name> n = NanoViNames.names(set);
        eq("names (鈴木 without reading skipped)", 3, n.size());
        List<NanoViNames.Name> f = NanoViNames.found("古田さんを車椅子に移乗します。", set, true);
        eq("found ja", 1, f.size());
        eq("prompt ja->vi", "名前: 古田=Furuta\n", NanoViNames.promptLine(f, true));
        eq("kept", null, NanoViNames.missing(f, "Hãy chuyển ông Furuta sang xe lăn.", true));
        eq("missing (Furuya)", "name_missing", NanoViNames.missing(f, "Hãy chuyển ông Furuya sang xe lăn.", true));
        List<NanoViNames.Name> v = NanoViNames.found("Đưa bà FURUTA đi vệ sinh.", set, false);
        eq("found vi", 1, v.size());
        eq("prompt vi->ja", "名前: Furuta=古田\n", NanoViNames.promptLine(v, false));
        eq("vi->ja kept", null, NanoViNames.missing(v, "古田さんをトイレに連れて行って。", false));
        eq("vi->ja missing", "name_missing", NanoViNames.missing(v, "フルタさんをトイレに。", false));
        eq("whole word only", 0, NanoViNames.found("Itoshima", set, false).size());
        eq("both 伊藤 names", 2, NanoViNames.found("伊藤美咲さんを誘導します", set, true).size());
        eq("empty setting", 0, NanoViNames.found("古田さん", "", true).size());
        java.util.List<NanoViNames.Name> none = new java.util.ArrayList<>();
        eq("magi.207 built-in ja->vi", "Nguyễn,Hà Nội", join(NanoViNames.builtIn("グエンさんはハノイ出身です", true, none)));
        eq("magi.207 longest first", "Bún bò Huế", cap(join(NanoViNames.builtIn("ブンボーフエを食べた", true, none))));
        eq("magi.207 whole katakana word only", 0, NanoViNames.builtIn("リンゴを食べた", true, none).size());
        eq("magi.207 vi->ja by spelling, accents folded", "グエン", NanoViNames.builtIn("chị Nguyen đến từ", false, none).get(0).ja);
        eq("magi.207 kanji dish", "gỏi cuốn", join(NanoViNames.builtIn("生春巻きを作ります", true, none)));
        if (fail > 0) { System.out.println(fail + " FAILED"); System.exit(1); }
        System.out.println("ALL PASSED");
    }

    static String join(java.util.List<NanoViNames.Name> l) {
        StringBuilder b = new StringBuilder();
        for (NanoViNames.Name n : l) { if (b.length() > 0) b.append(','); b.append(n.romaji); }
        return b.toString();
    }

    static String cap(String s) { return s.isEmpty() ? s : Character.toUpperCase(s.charAt(0)) + s.substring(1); }
}
