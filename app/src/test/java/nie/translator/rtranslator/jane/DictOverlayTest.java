package nie.translator.rtranslator.jane;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.Reader;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Plain Java, run by the release workflow: the user's changes to the built-in dictionaries (DictOverlay) */
public class DictOverlayTest {
    static int failures = 0;

    static void eq(Object got, Object want, String what) {
        boolean ok = java.util.Objects.equals(want, got);
        System.out.println((ok ? "ok   " : "FAIL ") + what + (ok ? "" : " -> " + got + " (want " + want + ")"));
        if (!ok) failures++;
    }

    static void yes(boolean b, String what) { eq(b, true, what); }

    /** the built-in file of a dictionary, read from the project (assets) or the class path (resources) */
    static InputStream builtin(DictOverlay.Dict d) throws Exception {
        if (!d.asset) return DictOverlay.class.getResourceAsStream("/" + d.path);
        File f = new File("app/src/main/assets/" + d.path);
        if (!f.exists()) f = new File("src/main/assets/" + d.path);
        return f.exists() ? new FileInputStream(f) : null;
    }

    static String text(Reader r) throws Exception {
        StringBuilder b = new StringBuilder();
        char[] c = new char[8192];
        for (int n; (n = r.read(c)) > 0; ) b.append(c, 0, n);
        r.close();
        return b.toString();
    }

    static String rawText(DictOverlay.Dict d) throws Exception {
        try (InputStream in = builtin(d)) { return in == null ? null : DictOverlay.readAll(in); }
    }

    static Map<String, String> ov(DictOverlay.Dict d, String overlay) {
        Map<String, String> m = new LinkedHashMap<>();
        DictOverlay.parseOverlay(d, overlay, m);
        return m;
    }

    public static void main(String[] args) throws Exception {
        // ---- before init: every dictionary is exactly its built-in file
        for (DictOverlay.Dict d : DictOverlay.ALL) {
            String raw = rawText(d);
            if (raw == null) { System.out.println("skip " + d.id + " (not run from the project root)"); continue; }
            eq(text(DictOverlay.open(d.id, builtin(d))), raw, "no init: " + d.id + " unchanged");
            // an empty overlay merged keeps every line as it is (the merge path itself, not only the shortcut)
            eq(DictOverlay.merge(d, raw, new HashMap<>()), String.join("\n", DictOverlay.lines(raw)) + "\n", "empty overlay merge: " + d.id + " unchanged");
            yes(DictOverlay.builtinRows(d, raw).size() > (d == DictOverlay.NAME_FIX ? 2 : 20), d.id + ": rows found (" + DictOverlay.builtinRows(d, raw).size() + ")");
        }
        // the tables of the second stage: every built-in row can be opened and saved in the editor without changing it
        for (DictOverlay.Dict x : new DictOverlay.Dict[]{DictOverlay.HINT_WORDS, DictOverlay.GIVEN_NAMES, DictOverlay.NAME_KANJI, DictOverlay.PLACE_KANJI, DictOverlay.NAME_FIX, DictOverlay.ASR_HINT_WORDS}) {
            StringBuilder bad = new StringBuilder();
            int data = 0;
            for (String line : DictOverlay.lines(rawText(x))) {
                if (line.isEmpty() || line.startsWith("#")) continue;
                data++;
                String[] f = x.fields(line);
                if (x.key(line) == null || x.check(f) != null || !x.row(f).equals(line)) bad.append(line).append(" (").append(x.check(f)).append(")\n");
            }
            eq(bad.toString(), "", x.id + ": every row passes the editor's check and comes back the same");
            eq(DictOverlay.builtinRows(x, rawText(x)).size(), data, x.id + ": no two rows with one key");
        }
        eq(DictOverlay.open("terms_builtin_ja_ne", null), null, "no built-in, no overlay: null as before");

        // ---- merge
        DictOverlay.Dict d = DictOverlay.TERMS_JA_NE;
        String base = "#!jane ja-ne-terms\n# comment\n水\tपानी\n火\tआगो\n水\tजल\n\n木\tरूख\n";
        eq(DictOverlay.merge(d, base, ov(d, "-火\n")), "#!jane ja-ne-terms\n# comment\n水\tपानी\n水\tजल\n\n木\tरूख\n", "tombstone drops the row");
        eq(DictOverlay.merge(d, base, ov(d, "+水\tपानि\n")), "#!jane ja-ne-terms\n# comment\n水\tपानि\n火\tआगो\n\n木\tरूख\n", "replace in place, a later duplicate dropped");
        eq(DictOverlay.merge(d, base, ov(d, "+土\tमाटो\n")), base + "土\tमाटो\n", "add appended");
        {   // REGEX / TAB readers use every row: only the first of a key is changed, a later duplicate kept
            DictOverlay.Dict t = DictOverlay.TERMS_JA_VI;
            String b2 = "点眼薬\ta\n湿布\tb\n点眼薬\tc\n";
            eq(DictOverlay.merge(t, b2, ov(t, "+点眼薬\tz\n")), "点眼薬\tz\n湿布\tb\n点眼薬\tc\n", "TAB: first replaced, duplicate kept");
            eq(DictOverlay.merge(t, b2, ov(t, "-点眼薬\n")), "湿布\tb\n点眼薬\tc\n", "TAB: tombstone removes the first only");
        }
        eq(DictOverlay.merge(d, base, ov(d, "-火\n+火\tअग्नि\n")), "#!jane ja-ne-terms\n# comment\n水\tपानी\n火\tअग्नि\n水\tजल\n\n木\tरूख\n", "re-add after tombstone: in place");
        eq(DictOverlay.merge(d, base, ov(d, "+火\tअग्नि\n-火\n")), "#!jane ja-ne-terms\n# comment\n水\tपानी\n水\tजल\n\n木\tरूख\n", "tombstone after a change: removed");
        eq(ov(d, "junk\n+\n+# c\n+\tपानी\n-\n#x\n+土\tमाटो\n").size(), 1, "corrupt lines skipped, the good one kept");
        {
            StringBuilder many = new StringBuilder();
            for (int i = 0; i < DictOverlay.MAX_ENTRIES + 5; i++) many.append("+k").append(i).append("\tक\n");
            eq(ov(d, many.toString()).size(), DictOverlay.MAX_ENTRIES, "cap: entries");
            StringBuilder lng = new StringBuilder("+x\t");
            for (int i = 0; i < DictOverlay.MAX_ROW_CHARS + 10; i++) lng.append('क');
            eq(ov(d, lng + "\n").size(), 0, "cap: a too long row skipped");
        }
        // keys as the readers key them
        eq(DictOverlay.PHRASES_JA_NE.key("はい\tहो\tne>ja"), "ne>ja\tहो", "phrase ne>ja keyed by its Nepali");
        eq(DictOverlay.PHRASES_JA_NE.key("はい\tहो\t"), "はい", "phrase keyed by its Japanese");
        eq(DictOverlay.SURNAMES.key("  佐藤=サトウ "), "佐藤", "surname key");
        eq(DictOverlay.PERSON_NAMES.key("ne\tराम\tラム"), "ne\tराम", "person key: kind and spellings");
        eq(DictOverlay.PERSON_NAMES.key("ne\tराम"), null, "person: too few columns is no row");
        eq(DictOverlay.ASR_CARE_FIX.key("a(b)\t$1"), "a(b)", "regex key");
        eq(DictOverlay.TERMS_JA_NE.key("#!jane ja-ne-terms"), null, "header is no row");
        eq(DictOverlay.NAME_KANJI.key("ソヤ\t征矢"), "ソヤ", "name by its reading");
        eq(DictOverlay.ASR_HINT_WORDS.key("care\t移乗"), "care\t移乗", "hint word: kind and word");
        DictOverlay.Dict h = DictOverlay.HINT_WORDS;
        eq(h.key("歯ぐき|歯茎\tगिजा\tnướu\t-\t-\t-"), "0\t歯ぐき", "hint: the first Japanese spelling");
        eq(h.key("-\t-\t-\t杖\t-\tcái gậy|gậy chống"), "5\tcái gậy", "hint: the first Vietnamese spelling");
        eq(h.key("歯ぐき\tगिजा"), null, "hint: too few columns is no row");
        eq(h.row(new String[]{" 歯ぐき ｜ 歯茎| ", "गिजा", "", "", "", ""}), "歯ぐき|歯茎\tगिजा\t-\t-\t-\t-", "hint row: spellings trimmed, - where empty");
        eq(String.join("/", h.fields("-\t-\t-\t杖\t-\tcái gậy")), "///杖//cái gậy", "hint fields: - shown as empty");
        // checks
        eq(h.check(new String[]{"歯ぐき", "गिजा", "", "", "", ""}), null, "hint check: one direction is enough");
        yes(h.check(new String[]{"", "", "", "", "", ""}) != null, "hint check: empty");
        yes(h.check(new String[]{"歯ぐき", "", "", "", "", ""}) != null, "hint check: spelling without a translation");
        yes(h.check(new String[]{"", "", "", "杖", "", ""}) != null, "hint check: translation without a spelling");
        yes(h.check(new String[]{"歯ぐき", "gija", "", "", "", ""}) != null, "hint check: Nepali script");
        yes(h.check(new String[]{"もも", "", "đùi", "", "", ""}) != null, "hint check: two hiragana");
        yes(DictOverlay.NAME_KANJI.check(new String[]{"そや", "征矢", ""}) != null, "reading check: katakana");
        yes(DictOverlay.NAME_KANJI.check(new String[]{"ソヤ", "征矢", "x"}) != null, "reading check: flag");
        yes(DictOverlay.ASR_HINT_WORDS.check(new String[]{"name", "山田 花子"}) != null, "hint word check: no space");
        yes(DictOverlay.NAME_FIX.check(new String[]{"(糸)さん", "$2"}) != null, "regex check: a group the pattern lacks");
        eq(DictOverlay.NAME_FIX.check(new String[]{"(糸)さん", "$1藤さん"}), null, "regex check: a group it has");
        eq(d.check(new String[]{"水", "water"}), "ネパール語の列はネパール文字で書いてください", "check: Nepali side");
        eq(d.check(new String[]{"", "पानी"}), "「日本語」を入れてください", "check: required");
        eq(d.check(new String[]{"水\t", "पानी"}), "「日本語」にタブや改行は使えません", "check: tab");
        eq(DictOverlay.ASR_CARE_FIX.check(new String[]{"(", "x"}) != null, true, "check: bad regex");
        eq(DictOverlay.SURNAMES.check(new String[]{"佐 藤", "サトウ"}) != null, true, "check: space in a surname");
        eq(DictOverlay.PHRASES_JA_NE.row(new String[]{" はい ", "हो", ""}), "はい\tहो", "row: trimmed, empty optional column left out");
        eq(DictOverlay.SURNAMES.row(DictOverlay.SURNAMES.fields("佐藤=サトウ")), "佐藤=サトウ", "surname row round trip");

        // ---- on a device: files, saving, the loaders reading again
        File tmp = java.nio.file.Files.createTempDirectory("dictoverlay").toFile();
        try {
            DictOverlay.init(tmp);
            for (DictOverlay.Dict x : DictOverlay.ALL) {
                String raw = rawText(x);
                if (raw != null) eq(text(DictOverlay.open(x.id, builtin(x))), raw, "init, no overlay: " + x.id + " unchanged");
            }
            // every loader through an empty overlay gives today's data
            int surnames = JapaneseSurnames.size();
            eq(JapaneseSurnames.reading("佐藤"), "サトウ", "surnames loaded");
            int vietnamese = PersonNames.vietnamese().size();
            yes(vietnamese > 10, "person names loaded");
            for (DictOverlay.Dict x : new DictOverlay.Dict[]{DictOverlay.TERMS_JA_NE, DictOverlay.TERMS_NE_JA, DictOverlay.TERMS_EXTRA_NE_JA, DictOverlay.PHRASES_JA_NE}) {
                String raw = rawText(x);
                if (raw == null) continue;
                UserDictionary.Parsed a = UserDictionary.parse(new StringReader(raw)), b = UserDictionary.parse(DictOverlay.open(x.id, builtin(x)));
                eq(b.accepted() + "/" + b.rejected + "/" + b.duplicates, a.accepted() + "/" + a.rejected + "/" + a.duplicates, "loader " + x.id + ": same entries");
            }
            {
                String raw = rawText(DictOverlay.PHRASES_JA_VI);
                if (raw != null) eq(ViPhrases.load(DictOverlay.open(DictOverlay.PHRASES_JA_VI.id, builtin(DictOverlay.PHRASES_JA_VI))).toString(),
                        ViPhrases.load(new StringReader(raw)).toString(), "loader phrases_ja_vi: same");
            }

            // save / delete / revert / reset
            DictOverlay.Dict s = DictOverlay.SURNAMES;
            Map<String, String> bs = DictOverlay.builtinRows(s, rawText(s));
            long g0 = DictOverlay.generation();
            DictOverlay.save(s, bs, null, new String[]{"魑魅", "チミ"});
            yes(DictOverlay.generation() != g0, "save bumps the generation");
            eq(JapaneseSurnames.reading("魑魅"), "チミ", "added surname read at once");
            eq(JapaneseSurnames.size(), surnames + 1, "one surname more");
            eq(JapaneseSurnames.toKatakana("魑魅さん", null), "チミさん", "added surname rewritten");
            DictOverlay.save(s, bs, "佐藤", new String[]{"佐藤", "サトー"});
            eq(JapaneseSurnames.reading("佐藤"), "サトー", "changed surname read at once");
            List<DictOverlay.Row> rows = DictOverlay.rows(s, bs, DictOverlay.read(s));
            int changed = 0, added = 0;
            for (DictOverlay.Row r : rows) { if (r.status == DictOverlay.Status.CHANGED) changed++; if (r.status == DictOverlay.Status.ADDED) added++; }
            eq(changed + "/" + added, "1/1", "rows: one changed, one added");
            DictOverlay.delete(s, bs, "鈴木");
            eq(JapaneseSurnames.reading("鈴木"), null, "deleted surname gone");
            DictOverlay.save(s, bs, null, new String[]{"鈴木", "スズキ"});
            eq(JapaneseSurnames.reading("鈴木"), "スズキ", "re-added after delete");
            eq(DictOverlay.read(s).containsKey("鈴木"), false, "same as built-in: no difference kept");
            DictOverlay.save(s, bs, "高橋", new String[]{"高槗", "タカハシ"});
            eq(DictOverlay.read(s).get("高橋"), null, "key changed: the old row removed");
            yes(DictOverlay.read(s).containsKey("高橋"), "key changed: the old row's tombstone kept");
            DictOverlay.revert(s, "佐藤");
            eq(JapaneseSurnames.reading("佐藤"), "サトウ", "revert: built-in back");
            DictOverlay.delete(s, bs, "魑魅");
            eq(DictOverlay.read(s).containsKey("魑魅"), false, "deleting an added row forgets it");
            try { DictOverlay.save(s, bs, null, new String[]{"", "x"}); eq("saved", "refused", "bad row refused"); }
            catch (IllegalArgumentException e) { eq(e.getMessage(), "「名字（漢字）」を入れてください", "bad row refused"); }
            DictOverlay.reset(s);
            eq(DictOverlay.changes(s), 0, "reset: no changes");
            eq(JapaneseSurnames.size(), surnames, "reset: built-in surnames again");
            eq(JapaneseSurnames.reading("高橋"), "タカハシ", "reset: tombstone gone");

            // given names
            DictOverlay.Dict gn = DictOverlay.GIVEN_NAMES;
            Map<String, String> bg = DictOverlay.builtinRows(gn, rawText(gn));
            eq(JapaneseSurnames.toKatakana("優子さん", null), "ユウコさん", "given names loaded");
            DictOverlay.save(gn, bg, null, new String[]{"魑魅子", "チミコ"});
            eq(JapaneseSurnames.toKatakana("魑魅子さん", null), "チミコさん", "added given name read at once");
            DictOverlay.save(gn, bg, "優子", new String[]{"優子", "マサコ"});
            eq(JapaneseSurnames.reading("優子"), "マサコ", "changed given name");
            DictOverlay.delete(gn, bg, "優子");
            eq(JapaneseSurnames.toKatakana("優子さん", null), "優子さん", "deleted given name");
            DictOverlay.revert(gn, "優子");
            eq(JapaneseSurnames.reading("優子"), "ユウコ", "given name reverted");
            for (String k : bg.keySet()) DictOverlay.delete(gn, bg, k);
            DictOverlay.delete(gn, bg, "魑魅子");
            eq(JapaneseSurnames.toKatakana("えらいさん、佐藤さん", null), "えらいさん、サトウさん", "every given name removed: surnames still work");
            DictOverlay.reset(gn);

            // everyday word hints
            DictOverlay.Dict hw = DictOverlay.HINT_WORDS;
            Map<String, String> bh = DictOverlay.builtinRows(hw, rawText(hw));
            String gum = "歯ぐきが腫れました。";
            eq(HintWordsTest.hints("ja", "ne", gum), "歯ぐき=गिजा", "hints loaded");
            DictOverlay.save(hw, bh, "0\t歯ぐき", new String[]{"歯ぐき|歯茎|歯肉", "दाँतको गिजा", "nướu", "", "", ""});
            eq(HintWordsTest.hints("ja", "ne", gum), "歯ぐき=दाँतको गिजा", "changed hint read at once");
            eq(HintWordsTest.hints("ja", "ne", "歯肉が腫れました。"), "歯肉=दाँतको गिजा", "a spelling added to the row");
            eq(DictOverlay.read(hw).size(), 1, "a spelling added: one change, no removed row");
            DictOverlay.save(hw, bh, "0\t歯ぐき", hw.fields(bh.get("0\t歯ぐき")));
            eq(DictOverlay.changes(hw), 0, "saved as it was: no difference kept");
            DictOverlay.save(hw, bh, null, new String[]{"歯茎", "परीक्षण", "", "", "", ""});
            eq(HintWordsTest.hints("ja", "ne", "歯茎が腫れました。"), "歯茎=परीक्षण", "an added row wins over a built-in spelling");
            DictOverlay.delete(hw, bh, "0\t歯茎");
            DictOverlay.delete(hw, bh, "0\t歯ぐき");
            eq(HintWordsTest.hints("ja", "ne", gum), "", "deleted hint gone");
            DictOverlay.revert(hw, "0\t歯ぐき");
            eq(HintWordsTest.hints("ja", "ne", gum), "歯ぐき=गिजा", "hint reverted");
            eq(DictOverlay.changes(hw), 0, "hints as before");

            // a corrupt overlay file is read around its bad lines; a too large one is ignored
            File f = new File(new File(new File(tmp, "user_dict"), "overlay"), "surnames.tsv");
            try (FileOutputStream fo = new FileOutputStream(f)) { fo.write("garbage\n+魍魎=モウリョウ\n+=x\n".getBytes(StandardCharsets.UTF_8)); }
            DictOverlay.init(tmp);   // the generation changes (as at a start)
            eq(JapaneseSurnames.reading("魍魎"), "モウリョウ", "corrupt file: good line used");
            try (FileOutputStream fo = new FileOutputStream(f)) { fo.write(new byte[DictOverlay.MAX_BYTES + 1]); }
            DictOverlay.init(tmp);
            eq(DictOverlay.read(s).size(), 0, "too large overlay ignored");
            eq(JapaneseSurnames.size(), surnames, "too large overlay: built-in only");
            f.delete();

            // a person name and a phrase through their readers
            DictOverlay.Dict pn = DictOverlay.PERSON_NAMES;
            Map<String, String> bpn = DictOverlay.builtinRows(pn, rawText(pn));
            eq(PersonNames.kana("परीक्षण"), null, "unknown name");
            DictOverlay.save(pn, bpn, null, new String[]{"ne", "परीक्षण", "パリクシャン", ""});
            eq(PersonNames.kana("परीक्षण"), "パリクシャン", "added person name read at once");
            DictOverlay.reset(pn);
            eq(PersonNames.kana("परीक्षण"), null, "person name reset");
            eq(PersonNames.vietnamese().size(), vietnamese, "person names as before");
            DictOverlay.Dict p = DictOverlay.PHRASES_JA_NE;
            Map<String, String> bp = DictOverlay.builtinRows(p, rawText(p));
            DictOverlay.save(p, bp, null, new String[]{"テストの文です", "यो परीक्षणको वाक्य हो", ""});
            PhraseBook book = new PhraseBook();
            UserDictionary.apply(UserDictionary.parse(DictOverlay.open(p.id, builtin(p))), null, book);
            eq(book.lookupJaNe("テストの文です"), "यो परीक्षणको वाक्य हो", "added phrase used by the phrase book");
            DictOverlay.reset(p);
        } finally {
            DictOverlay.init(null);
            for (File x : new File(new File(tmp, "user_dict"), "overlay").listFiles() == null ? new File[0] : new File(new File(tmp, "user_dict"), "overlay").listFiles()) x.delete();
            new File(new File(tmp, "user_dict"), "overlay").delete();
            new File(tmp, "user_dict").delete();
            tmp.delete();
        }
        System.out.println(failures == 0 ? "ALL OK" : failures + " FAILED");
        if (failures > 0) System.exit(1);
    }
}
