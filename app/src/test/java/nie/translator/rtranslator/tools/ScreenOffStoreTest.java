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

    public static void main(String[] args) throws Exception {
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
        if (failures > 0) { System.out.println(failures + " failure(s)"); System.exit(1); }
        System.out.println("ALL PASSED");
    }
}
