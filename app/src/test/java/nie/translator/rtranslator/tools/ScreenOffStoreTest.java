package nie.translator.rtranslator.tools;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;

import javax.crypto.spec.SecretKeySpec;

/** What is kept while the screen is off: the waiting speech (HeardPart, WaitingParts) and the files (ScreenOffStore) */
public class ScreenOffStoreTest {
    private static int failures = 0;

    private static void check(boolean ok, String what) {
        System.out.println((ok ? "ok   " : "FAIL ") + what);
        if (!ok) failures++;
    }

    private static float[] tone(int n, float loud) {
        float[] x = new float[n];
        for (int i = 0; i < n; i++) x[i] = (float) (loud * Math.sin(i * 0.07));
        return x;
    }

    private static float worst(float[] a, float[] b) {
        float w = a.length == b.length ? 0 : 1;
        for (int i = 0; i < Math.min(a.length, b.length); i++) w = Math.max(w, Math.abs(a[i] - b[i]));
        return w;
    }

    private static ScreenOffStore.Row row(int n, boolean done, String text) {
        return new ScreenOffStore.Row(n, true, done, "ja", "vi", "文" + n, text);
    }

    /** the key in a file of its own, so that another process can read it (the app wraps it with the Keystore's) */
    private static javax.crypto.SecretKey plainKey(File dir) throws java.io.IOException {
        byte[] k = new byte[32];
        new java.security.SecureRandom().nextBytes(k);
        Files.write(new File(dir, "key").toPath(), k);
        return new SecretKeySpec(k, "AES");
    }

    /** no writing without something new to keep */
    private static void onlyWhatChanged() throws Exception {
        File dir = new File(Files.createTempDirectory("keep").toFile(), "screen_off");
        int[] keys = {0};
        ScreenOffStore s = new ScreenOffStore(dir, d -> { keys[0]++; return plainKey(d); });
        check(!s.writeRows(List.of()) && !dir.exists() && keys[0] == 0 && s.written() == 0, "nothing to keep: no folder, no key, no file");
        check(s.writeRows(List.of(row(1, false, "…"))) && s.written() == 1 && keys[0] == 1, "the first row is written, with one key");
        check(!s.writeRows(List.of(row(1, false, "Tôi"))) && !s.writeRows(List.of(row(1, false, "Tôi thay"))) && s.written() == 1 && s.same() == 2, "drafts of its translation are not");
        check(s.writeRows(List.of(row(1, true, "Tôi thay tã."))) && s.readRows().get(0).done && "Tôi thay tã.".equals(s.readRows().get(0).text), "the finished translation is");
        check(!s.writeRows(List.of(row(1, true, "Tôi thay tã."))), "the same rows are not");
        check(s.writeRows(List.of(row(1, true, "Tôi thay tả."))) && "Tôi thay tả.".equals(s.readRows().get(0).text), "one letter changed is");
        check(s.writeRows(List.of(row(1, true, "Tôi thay tả."), row(2, false, "…"))) && s.readRows().size() == 2 && s.readRows().get(1).source.equals("文2"), "a new sentence without a translation is, with its source");
        check(s.writeRows(List.of()) && s.readRows().isEmpty(), "rows taken away are not read back");
        s.writePart(1, new HeardPart(new float[100], "ja", null, 0, 1));
        check(keys[0] == 1 && s.readParts().size() == 1, "the same key for the sound");
        ScreenOffStore.clear(dir);

        ScreenOffStore sound = new ScreenOffStore(dir, d -> { keys[0]++; return plainKey(d); });
        sound.writePart(1, new HeardPart(new float[100], "ja", null, 0, 1));
        check(keys[0] == 2 && sound.readParts().size() == 1, "sound first: the folder and a new key are made for it");
        ScreenOffStore.clear(dir);

        boolean[] full = {true};
        ScreenOffStore t = new ScreenOffStore(dir, d -> { if (full[0]) throw new java.io.IOException("full"); return plainKey(d); });
        boolean failed = false;
        try { t.writeRows(List.of(row(1, true, "a"))); } catch (java.io.IOException e) { failed = true; }
        full[0] = false;
        check(failed && t.writeRows(List.of(row(1, true, "a"))) && t.readRows().size() == 1, "a write that failed is done again, though the rows are the same");
        ScreenOffStore.clear(dir);
    }

    /** the other process: speech comes, is recognised, translated; each step is told once it is in the files */
    private static void talk(File dir) throws Exception {
        ScreenOffStore s = new ScreenOffStore(dir, ScreenOffStoreTest::plainKey);
        java.util.ArrayList<ScreenOffStore.Row> rows = new java.util.ArrayList<>();
        s.writeRows(rows);
        for (int n = 1; ; n++) {
            s.writePart(n, new HeardPart(new float[1600], "ja", "vi", 0, n));
            System.out.println("heard " + n);
            if (n % 5 == 0) continue;   //still waits for the recognizer
            rows.add(row(n, false, "…"));
            s.writeRows(rows);
            s.deletePart(n);
            for (int d = 0; d < 3; d++) { rows.set(rows.size() - 1, row(n, false, "draft " + d)); s.writeRows(rows); }
            if (n % 3 == 0) continue;   //still waits for the translator
            rows.set(rows.size() - 1, row(n, true, "訳" + n));
            s.writeRows(rows);
            System.out.println("done " + n);
        }
    }

    /** the app ended by force at any moment: every sentence told of is there, as sound, as text, or translated */
    private static void endedByForce() throws Exception {
        java.util.Random random = new java.util.Random(7);
        int rounds = 12, sentences = 0, lost = 0, untranslated = 0;
        for (int i = 0; i < rounds; i++) {
            File dir = new File(Files.createTempDirectory("kill").toFile(), "screen_off");
            Process p = new ProcessBuilder(System.getProperty("java.home") + "/bin/java", "-cp", System.getProperty("java.class.path"),
                    ScreenOffStoreTest.class.getName(), "talk", dir.getPath()).redirectError(ProcessBuilder.Redirect.DISCARD).start();
            java.util.Set<Integer> heard = new java.util.HashSet<>(), done = new java.util.HashSet<>();
            int until = 1 + random.nextInt(150);
            try (java.io.BufferedReader in = new java.io.BufferedReader(new java.io.InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8))) {
                for (String line; (line = in.readLine()) != null; ) {
                    String[] w = line.split(" ");
                    if (w.length == 2) (w[0].equals("heard") ? heard : done).add(Integer.parseInt(w[1]));
                    if (heard.size() == until) p.toHandle().destroyForcibly();   //signal 9; what it had still told is read on (Process would close the pipe)
                }
            }
            p.waitFor();
            ScreenOffStore s = new ScreenOffStore(dir, new SecretKeySpec(Files.readAllBytes(new File(dir, "key").toPath()), "AES"));
            java.util.Set<Integer> kept = new java.util.HashSet<>(), translated = new java.util.HashSet<>();
            for (ScreenOffStore.Row r : s.readRows()) {
                if (!r.source.equals("文" + r.time)) continue;
                kept.add((int) r.time);
                if (r.done && r.text.equals("訳" + r.time)) translated.add((int) r.time);
            }
            for (HeardPart h : s.readParts()) kept.add((int) h.time);
            sentences += heard.size();
            for (int n : heard) if (!kept.contains(n)) lost++;
            for (int n : done) if (!translated.contains(n)) untranslated++;
            ScreenOffStore.clear(dir);
        }
        check(sentences > rounds && lost == 0 && untranslated == 0, "ended by force " + rounds + " times: " + sentences + " sentences, "
                + lost + " lost, " + untranslated + " translations lost");
    }

    public static void main(String[] args) throws Exception {
        if (args.length == 2) { talk(new File(args[1])); return; }
        for (float loud : new float[]{1.4f, 0.5f, 0.001f, 0.00001f}) {
            float[] x = tone(16000, loud);
            HeardPart p = new HeardPart(x, "ja", "ne", 0, 1);
            check(p.sound() == x, "not packed: the same array, loudness " + loud);
            p.pack();
            check(p.isPacked() && p.raw() == null && worst(x, p.sound()) <= loud / 32767f, "16 bit: at most one step of its own loudest sample off, loudness " + loud);
        }
        HeardPart silent = new HeardPart(new float[100], "ja", null, 0, 1);
        silent.pack();
        check(worst(new float[100], silent.sound()) == 0, "all zeros");

        WaitingParts w = new WaitingParts(1000);
        HeardPart a = new HeardPart(new float[400], "ja", null, 0, 1), b = new HeardPart(new float[400], "ja", null, 0, 2),
                c = new HeardPart(new float[400], "ja", null, 0, 3), big = new HeardPart(new float[5000], "ja", null, 0, 4);
        check(w.add(a).isEmpty() && w.add(b).isEmpty() && !w.crowded(), "two wait: room, not packed");
        List<HeardPart> lost = w.add(c);
        check(lost.size() == 1 && lost.get(0) == a, "past the limit the oldest is given up");
        check(!w.take(a) && w.take(b) && !w.take(b), "a part given up is not taken, another one once");
        check(w.add(big).size() == 1 && w.all().size() == 1 && w.take(big), "the newest always stays");
        w.add(a); w.add(b); w.take(a); w.take(b);
        check(w.add(c).isEmpty(), "what was taken makes room");

        File dir = Files.createTempDirectory("keep").toFile();
        byte[] k = new byte[32];
        k[3] = 7;
        ScreenOffStore s = new ScreenOffStore(dir, new SecretKeySpec(k, "AES"));
        check(s.readRows().isEmpty() && s.readParts().isEmpty(), "nothing saved yet");
        String said = "おむつを替えますね。", nepali = "म डाइपर फेर्छु।";
        s.writeRows(List.of(new ScreenOffStore.Row(5, true, true, "ja", "ne-NP", said, nepali), new ScreenOffStore.Row(6, false, false, "vi", "ja", null, "…")));
        List<ScreenOffStore.Row> rows = s.readRows();
        check(rows.size() == 2 && rows.get(0).source.equals(said) && rows.get(0).text.equals(nepali) && rows.get(0).to.equals("ne-NP")
                && rows.get(0).mine && rows.get(0).done && rows.get(0).time == 5, "a row comes back whole");
        check(rows.get(1).source == null && !rows.get(1).done && !rows.get(1).mine, "a row without its source");
        float[] x = tone(20000, 0.02f);
        s.writePart(12, new HeardPart(tone(300, 0.3f), "vi", null, 9, 8));
        s.writePart(3, new HeardPart(x, "ja", "vi", 0, 7));
        s.writePart(4, new HeardPart(x, "ja", "vi", 0, 7));
        s.deletePart(4);
        List<HeardPart> parts = s.readParts();
        check(parts.size() == 2 && parts.get(0).time == 7 && worst(x, parts.get(0).sound()) <= 0.02f / 32767f && "vi".equals(parts.get(0).language2), "the parts come back in order, a deleted one does not");
        check(parts.get(1).contextKey == 9 && parts.get(1).language2 == null && parts.get(1).samples == 300, "a part of one language");
        boolean plain = false;
        for (File f : dir.listFiles()) plain |= new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8).contains(said);
        check(!plain, "the text is not readable in the files");
        k[3] = 8;
        ScreenOffStore other = new ScreenOffStore(dir, new SecretKeySpec(k, "AES"));
        boolean refused = false;
        try { other.readRows(); } catch (java.security.GeneralSecurityException e) { refused = true; }
        check(refused && other.readParts().isEmpty(), "another key reads nothing");
        File part = new File(dir, "part-000000000003");
        Files.write(part.toPath(), java.util.Arrays.copyOf(Files.readAllBytes(part.toPath()), 500));
        check(s.readParts().size() == 1, "a file cut short is left out, the others stay");
        check(ScreenOffStore.lastWritten(dir) > 0, "the last time written");
        check(ScreenOffStore.clear(dir) && !dir.exists() && ScreenOffStore.lastWritten(dir) == 0, "cleared: no file, no folder");
        onlyWhatChanged();
        endedByForce();
        if (failures > 0) { System.out.println(failures + " failure(s)"); System.exit(1); }
        System.out.println("ALL PASSED");
    }
}
