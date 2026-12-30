package nie.translator.rtranslator.tools;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;

import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;

/** The history of the conversations (setting talkStage). The sentences are made up. */
public class TalkHistoryStoreTest {
    private static int failures = 0;

    private static void check(boolean ok, String what) {
        System.out.println((ok ? "ok   " : "FAIL ") + what);
        if (!ok) failures++;
    }

    private static ScreenOffStore.Row row(long t, boolean done, String text) {
        return new ScreenOffStore.Row(t, true, done, "ja", "ne", "お茶" + t, text);
    }

    /** as the app's: the key of the folder is read when it is there */
    private static SecretKey key(File dir) throws IOException {
        File f = new File(dir, "key");
        if (!f.exists()) {
            byte[] k = new byte[32];
            new java.security.SecureRandom().nextBytes(k);
            Files.write(f.toPath(), k);
        }
        return new SecretKeySpec(Files.readAllBytes(f.toPath()), "AES");
    }

    private static TalkHistoryStore open(File dir, long cleared) { return new TalkHistoryStore(dir, TalkHistoryStoreTest::key, cleared); }

    public static void main(String[] args) throws Exception {
        File dir = new File(Files.createTempDirectory("talk").toFile(), "talk_history");
        TalkHistoryStore s = open(dir, 0);
        check(s.read(10).entries.isEmpty() && !dir.exists(), "nothing kept yet: no folder");
        s.begin(1000);
        check(s.write(List.of(row(1001, false, "…"))) == 0 && !dir.exists(), "a sentence still being translated is not kept");
        check(s.write(List.of(row(1001, true, "चिया"), new ScreenOffStore.Row(1002, true, true, "ja", "ne", null, "n"))) == 1
                && s.read(10).entries.size() == 1, "a finished one is; a notice without a source is not");
        check(s.write(List.of(row(1001, true, "चिया"))) == 0, "the same rows are not written again");

        List<ScreenOffStore.Row> day = new ArrayList<>();
        for (int i = 0; i < 250; i++) day.add(row(2000 + i, true, "t" + i));
        s.begin(2000);
        check(s.write(day) == 3, "250 rows: three files");
        day.add(row(2250, true, "t250"));
        check(s.write(day) == 1, "one more sentence writes one file");
        day.set(5, row(2005, true, "other"));
        check(s.write(day) == 1 && s.read(1000).entries.stream().anyMatch(e -> "other".equals(e.row.text)), "so does another wording of an early one");
        TalkHistoryStore.Read few = s.read(60), all = s.read(1000);
        check(few.more && few.entries.size() == 151 && few.entries.get(150).row.time == 2250, "the newest first when not all are asked for: " + few.entries.size());
        check(!all.more && all.entries.size() == 252 && all.entries.get(0).row.time == 1001, "all of them, oldest first: " + all.entries.size());
        s.write(day.subList(0, 90));
        check(s.read(1000).entries.size() == 91, "rows taken away are gone from the files");

        s.photo(new ScreenOffStore.Row(2500, true, true, "ja", "ne", "体温", "तापक्रम"));
        TalkHistoryStore again = open(dir, 0);
        TalkHistoryStore.Read r = again.read(1000);
        check(r.entries.size() == 92 && r.entries.get(91).photo && !r.entries.get(0).photo && r.lost == 0, "read by a later start, the photo among them");

        again.begin(3000);
        again.write(List.of(row(2089, true, "newer"), row(3001, true, "a")));
        r = again.read(1000);
        check(r.entries.size() == 93 && r.entries.stream().filter(e -> e.row.time == 2089).count() == 1
                && r.entries.stream().anyMatch(e -> "newer".equals(e.row.text)), "a conversation read back after a fault is shown once");

        TalkHistoryStore.Entry first = r.entries.get(0);
        check(again.replace(first, "तातो चिया") && "तातो चिया".equals(open(dir, 0).read(1000).entries.get(0).row.text), "another wording of an old row is kept");
        check(!again.replace(first, " "), "an empty one is not");

        TalkHistoryStore.Entry live = again.read(1000).entries.stream().filter(e -> e.row.time == 3001).findFirst().get();
        check(again.replace(live, "better"), "a row the conversation still shows");
        again.write(List.of(row(2089, true, "newer"), row(3001, true, "a"), row(3002, true, "b")));
        check(again.read(1000).entries.stream().anyMatch(e -> e.row.time == 3001 && "better".equals(e.row.text)), "its new wording stays when the conversation goes on");
        again.write(List.of(row(2089, true, "newer"), row(3001, true, "own"), row(3002, true, "b")));
        check(again.read(1000).entries.stream().anyMatch(e -> e.row.time == 3001 && "own".equals(e.row.text)), "one changed in the conversation is taken");

        for (File f : dir.listFiles())
            check(!new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8).contains("お茶"), "not readable in the file " + f.getName());

        File one = new File(dir, first.file);
        byte[] b = Files.readAllBytes(one.toPath());
        b[b.length - 1] ^= 1;
        Files.write(one.toPath(), b);
        r = again.read(1000);
        check(r.lost == 1 && r.entries.size() == 93, "a damaged file loses only its own rows");

        check(again.clear(3500) && !dir.exists() && again.read(10).entries.isEmpty(), "cleared: no file is left");
        check(!again.replace(first, "x"), "a cleared row is not brought back by another wording");
        again.write(List.of(row(3001, true, "a")));
        check(!dir.exists(), "what was said before is not kept again by the conversation that goes on");
        again.write(List.of(row(3001, true, "a"), row(3501, true, "b")));
        check(again.read(10).entries.size() == 1, "what is said after is");
        check(open(dir, 3500).read(10).entries.size() == 1, "with a new key");
        if (failures > 0) { System.out.println(failures + " FAILED"); System.exit(1); }
        System.out.println("TalkHistoryStoreTest: all passed");
    }
}
