package nie.translator.rtranslator.jane;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Plain main: the user's own word table (made-up rows). */
public class UserGlossaryTest {
    static int failures = 0;

    static void eq(Object expected, Object actual, String what) {
        boolean ok = expected == null ? actual == null : expected.equals(actual);
        if (!ok) { failures++; System.out.println("FAIL " + what + ": expected [" + expected + "] got [" + actual + "]"); }
    }

    static String hints(String src, String tgt, String text, Glossary.Term... others) {
        StringBuilder sb = new StringBuilder();
        List<Glossary.Term> t = UserGlossary.first(src, tgt, text, new ArrayList<>(Arrays.asList(others)));
        for (Glossary.Term x : t) sb.append(x.source).append('=').append(x.target).append(';');
        return sb.toString();
    }

    static final String TABLE = "#!jane my-words\n# my words\n"
            + "ひだまりの間\tひだまりのま\tहिदामारी कोठा\tphòng Hidamari\n"
            + "朝の会\tあさのかい\tबिहानको भेला\thọp sáng\n"
            + "会\t\tसभा\tcuộc họp\n"
            + "レク\t\tमनोरञ्जन कार्यक्रम\tgiờ giải trí\n"
            + "離床\tりしょう\tओछ्यानबाट उठाउने\trời giường\n"
            + "家族会\t\t\tbuổi họp gia đình\n"
            + "申し送りを始めます\t\tरिपोर्ट सुरु गर्छौं\tBắt đầu bàn giao ca\n"
            + "個浴\tこよく\n"                    // only a reading: for the recognition
            + "朝の会\t\tअर्को\tkhác\n"            // the second row of a word is not used
            + "बिहान\t\t朝\t\n" + "昼\t\tnoon\t\n" + "夜\tよる\t\tよる\n" + "だけ\n\n";   // no rows

    public static void main(String[] args) throws Exception {
        List<UserGlossary.Row> rows = UserGlossary.parse(new StringReader(TABLE));
        eq(8, rows.size(), "rows");
        UserGlossary.set(rows);

        // every direction, the longest first, nothing twice
        eq("朝の会=बिहानको भेला;", hints("ja", "ne", "朝の会は10時からです。"), "ja>ne");
        eq("朝の会=họp sáng;", hints("ja", "vi", "朝の会は10時からです。"), "ja>vi");
        eq("बिहानको भेला=朝の会;", hints("ne", "ja", "बिहानको भेला कति बजे छ?"), "ne>ja");
        eq("बिहानको भेला=朝の会;", hints("ne", "ja", "बिहानको भेलामा आउनुहोस्।"), "ne>ja with a case ending");
        eq("Họp sáng=朝の会;", hints("vi", "ja", "Họp sáng bắt đầu lúc mấy giờ ạ?"), "vi>ja, a capital");
        eq("ひだまりの間=हिदामारी कोठा;レク=मनोरञ्जन कार्यक्रम;", hints("ja", "ne", "レクはひだまりの間でします。"), "two rows");
        eq("", hints("ja", "ne", "家族会は日曜です。"), "no Nepali in the row");
        eq("", hints("ja", "ne", "個浴の日です。"), "a reading only");
        eq(true, UserGlossary.readings().contains("個浴\tこよく\n"), "word and reading for the recognition");
        eq("बिहानको भेला=họp sáng;", hints("ne", "vi", "बिहानको भेला"), "ne>vi has both words");

        // other words
        eq("", hints("ja", "ne", "レクサスで来ました。"), "katakana inside a longer word");
        eq("", hints("ja", "ne", "会社に電話します。"), "one kanji inside a compound");
        eq("会=सभा;", hints("ja", "ne", "会は中止です。"), "one kanji as a word");
        eq("", hints("vi", "ja", "Tôi thấy rời giường1."), "vi: part of a longer word");

        // short words in hiragana are not found inside other words
        List<UserGlossary.Row> hadRows = UserGlossary.rows();
        UserGlossary.set(java.util.List.of(new UserGlossary.Row("はな", "", "नाक", ""), new UserGlossary.Row("かゆ", "", "जाउलो", ""), new UserGlossary.Row("たん", "", "खकार", ""), new UserGlossary.Row("はし", "", "चपस्टिक", "")));
        for (String[] c : new String[][]{{"手をはなしてください。", ""}, {"はなをかんでください。", "はな=नाक;"}, {"背中がかゆいです。", ""}, {"お昼は、かゆです。", "かゆ=जाउलो;"}, {"たんすの上です。", ""}, {"たんが出ます。", "たん=खकार;"}, {"おはなし、いいですか。", ""}, {"廊下をはしらないで。", ""}})
            eq(c[1], hints("ja", "ne", c[0]), c[0]);
        UserGlossary.set(hadRows);

        // over the built-in hints for the same words
        eq("離床=ओछ्यानबाट उठाउने;車椅子=ह्वीलचेयर;",
                hints("ja", "ne", "離床して車椅子に移ります。", Glossary.Term.hint("離床", "अर्को"), Glossary.Term.hint("離床し", "अर्को"), Glossary.Term.hint("車椅子", "ह्वीलचेयर")), "the user's row wins");

        // a text that is one row
        eq("रिपोर्ट सुरु गर्छौं", UserGlossary.whole("ja", "ne", "申し送りを始めます。"), "set phrase ja>ne");
        eq("Bắt đầu bàn giao ca", UserGlossary.whole("ja", "vi", "申し送りを始めます"), "set phrase ja>vi");
        eq("申し送りを始めます", UserGlossary.whole("vi", "ja", "bắt đầu bàn giao ca."), "set phrase vi>ja");
        eq(null, UserGlossary.whole("ja", "ne", "申し送りを始めますか？"), "a question is another sentence");
        eq(null, UserGlossary.whole("ja", "ne", "申し送りを始めます？"), "a question by its mark");
        eq(null, UserGlossary.whole("ja", "ne", "申し送りを始めません。"), "a denial is another sentence");
        eq(null, UserGlossary.whole("ja", "ne", "家族会"), "no Nepali in the row");

        // whether the chosen word is in the result
        eq(0, UserGlossary.missing("ja", "ne", "朝の会は10時です。", "बिहानको भेला १० बजे छ।"), "there");
        eq(0, UserGlossary.missing("ja", "ne", "離床は必要ありません。", "ओछ्यानबाट उठाउनु पर्दैन।"), "another form of the verb");
        eq(0, UserGlossary.missing("ja", "vi", "家族会は必要ありません。", "Không cần họp gia đình."), "without the counter word");
        eq(1, UserGlossary.missing("ja", "vi", "家族会は必要ありません。", "Không cần đâu."), "missing vi");
        eq(1, UserGlossary.missing("ja", "ne", "レクと朝の会があります。", "मनोरञ्जन कार्यक्रम र बैठक छ।"), "one of two missing");
        eq(1, UserGlossary.missing("vi", "ja", "Họp sáng bắt đầu.", "朝礼が始まります。"), "missing ja");
        eq(0, UserGlossary.missing("ja", "ne", "お茶をください。", "चिया दिनुहोस्।"), "no row in the text");

        // recognition, the switch
        eq("ひだまりの間", UserGlossary.japanese().get(0), "for the recognizer");
        eq(8, UserGlossary.japanese().size(), "for the recognizer, all rows");
        System.setProperty("jane.userGlossary", "false");
        eq("", hints("ja", "ne", "朝の会は10時からです。"), "off");
        eq(null, UserGlossary.whole("ja", "ne", "申し送りを始めます。"), "off, set phrase");
        eq(0, UserGlossary.japanese().size(), "off, recognizer");
        System.setProperty("jane.userGlossary", "true");

        // files: import, save, read again, delete
        File dir = Files.createTempDirectory("words").toFile();
        UserDictionary.Parsed p = UserDictionary.importStream(new ByteArrayInputStream(TABLE.getBytes(StandardCharsets.UTF_8)), dir);
        eq(UserDictionary.Kind.MY_WORDS, p.kind, "kind");
        eq("8 4 1", p.accepted() + " " + p.rejected + " " + p.duplicates, "counts");
        eq(true, UserGlossary.refresh(dir), "read");
        eq(false, UserGlossary.refresh(dir), "not read twice");
        List<UserGlossary.Row> table = UserGlossary.stored(dir);
        table.add(new UserGlossary.Row("巡視", "じゅんし", "घुम्ती जाँच", "đi kiểm tra"));
        UserGlossary.save(dir, table);
        eq(true, UserGlossary.refresh(dir), "read after a change");
        eq("巡視=घुम्ती जाँच;", hints("ja", "ne", "巡視に行きます。"), "the new row");
        boolean refused = false;
        try { UserGlossary.save(dir, Arrays.asList(new UserGlossary.Row("a\tb", "", "", ""))); } catch (IllegalArgumentException e) { refused = true; }
        eq(true, refused, "a broken row is refused");
        eq(9, UserGlossary.stored(dir).size(), "the table is kept");

        // one row at a time, as the screen does
        UserGlossary.put(dir, null, " 菊地 ", "きくち", "किकुची", "");
        eq("菊地", UserGlossary.stored(dir).get(9).ja, "a new row goes to the end, without its spaces");
        eq(true, UserGlossary.refresh(dir), "read after a new row");
        eq("菊地=किकुची;", hints("ja", "ne", "菊地さんが来ます。"), "the new row is used");
        UserGlossary.put(dir, "朝の会", "朝礼", "ちょうれい", "बिहानको भेला", "họp sáng");
        eq("朝礼", UserGlossary.stored(dir).get(1).ja, "a changed row keeps its place");
        eq(10, UserGlossary.stored(dir).size(), "changed, not added");
        UserGlossary.put(dir, "朝礼", "朝礼", "", "सभा", "");
        eq("|सभा|", UserGlossary.stored(dir).get(1).reading + "|" + UserGlossary.stored(dir).get(1).ne + "|" + UserGlossary.stored(dir).get(1).vi, "fields can be emptied");
        String said = "";
        try { UserGlossary.put(dir, "朝礼", "菊地", "", "सभा", ""); } catch (IllegalArgumentException e) { said = e.getMessage(); }
        eq(true, said.contains("もう用語集にあります"), "a word of another row");
        said = "";
        try { UserGlossary.put(dir, null, "菊地", "きくち", "", ""); } catch (IllegalArgumentException e) { said = e.getMessage(); }
        eq(true, said.contains("もう用語集にあります"), "a new row for a word that is there");
        eq(10, UserGlossary.stored(dir).size(), "refused rows change nothing");
        eq(true, UserGlossary.remove(dir, "菊地"), "removed");
        eq(false, UserGlossary.remove(dir, "菊地"), "not there any more");
        eq(9, UserGlossary.stored(dir).size(), "one row less");
        for (String[] c : new String[][]{{"", "", "सभा", "", "日本語の欄"}, {"会", "", "", "", "どれか"}, {"会", "kai", "", "", "読みは"}, {"会", "会", "", "", "読みは"},
                {"会", "", "kai", "", "ネパール語の欄"}, {"会", "", "", "かい", "ベトナム語の欄"}, {"सभा", "", "सभा", "", "日本語の欄"}, {"#会", "", "सभा", "", "保存できません"}, {"会\t", "", "स\tभा", "", "保存できません"}})
            eq(true, String.valueOf(UserGlossary.problem(c[0], c[1], c[2], c[3])).contains(c[4]), "problem of " + Arrays.toString(c));
        eq(null, UserGlossary.problem("カロナール", "かろなーる", "", ""), "a reading alone is a row");
        eq(null, UserGlossary.problem("山田 花子", "やまだ　はなこ", "यामादा हानाको", "Yamada Hanako"), "spaces inside");
        // adding a table file keeps every stored row; only new words are added, at the end
        List<UserGlossary.Row> before = UserGlossary.stored(dir);
        String other = before.get(0).ja;
        UserGlossary.Merge m = UserGlossary.add(dir, new StringReader("#!jane my-words\n"
                + other + "\tちがうよみ\t\t\n"                  // there with another reading: kept as stored
                + before.get(1).ja + "\t" + before.get(1).reading + "\t" + before.get(1).ne + "\t" + before.get(1).vi + "\n"   // the same row
                + "寿光園\tじゅこうえん\t\t\n" + "南台\tみなみだい\t\t\n" + "寿光園\tべつ\t\t\n"))   // two new words, the second row of one is not used
        ;
        eq(2, m.added, "new words added");
        eq(1, m.same, "the same row");
        eq(Arrays.asList(other), m.differing, "a word there with another reading");
        List<UserGlossary.Row> after = UserGlossary.stored(dir);
        eq(before.size() + 2, after.size(), "nothing replaced");
        eq(before.get(0).reading, after.get(0).reading, "a stored row keeps its reading");
        eq("寿光園|じゅこうえん", after.get(before.size()).ja + "|" + after.get(before.size()).reading, "new rows at the end");
        eq(0, UserGlossary.add(dir, new StringReader("#!jane my-words\n寿光園\tじゅこうえん\t\t\n")).added, "adding the same file again adds nothing");
        eq(before.size() + 2, UserGlossary.stored(dir).size(), "still the same rows");
        eq(2, UserGlossary.merge(new ArrayList<UserGlossary.Row>(), UserGlossary.parse(new StringReader("#!jane my-words\nA棟\tえーとう\t\t\nB棟\tびーとう\t\t\n"))).added, "into an empty table");
        UserGlossary.save(dir, before);

        Glossary g = Glossary.withDefaults();
        eq(1, UserDictionary.loadDirectory(dir, g, new PhraseBook()).size(), "beside the other dictionaries");
        UserDictionary.deleteAll(dir);
        eq(true, UserGlossary.refresh(dir), "deleted");
        eq(0, UserGlossary.rows().size(), "no rows left");
        dir.delete();

        if (failures > 0) { System.out.println(failures + " FAILED"); System.exit(1); }
        System.out.println("ALL PASSED");
    }
}
