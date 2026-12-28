package nie.translator.rtranslator.tools;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.zip.DeflaterOutputStream;

/** With arguments OLD PATCH NEW: builds NEW from real files and compares it with the released one. */
public class ApkPatchTest {
    private static int bad = 0;

    private static void check(boolean ok, String what) {
        System.out.println((ok ? "ok   " : "FAIL ") + what);
        if (!ok) bad++;
    }

    private static byte[] patch(byte[] old, byte[] made, long where, int copy, int add, int plain, byte[] bytes) throws Exception {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        DataOutputStream d = new DataOutputStream(b);
        d.writeBytes("MAGIDIF1");
        for (byte[] x : new byte[][]{old, made}) {
            d.writeLong(x.length);
            d.write(MessageDigest.getInstance("SHA-256").digest(x));
        }
        DataOutputStream z = new DataOutputStream(new DeflaterOutputStream(b));
        z.writeLong(where); z.writeInt(copy); z.writeInt(add); z.writeInt(plain);
        z.write(bytes);
        z.close();
        return b.toByteArray();
    }

    private static boolean refused(File old, byte[] patch, File dir) throws Exception {
        File p = new File(dir, "p"), out = new File(dir, "out");
        Files.write(p.toPath(), patch);
        try { ApkPatch.apply(old, p, out); } catch (IOException e) { return !out.exists(); }
        return false;
    }

    public static void main(String[] args) throws Exception {
        File dir = Files.createTempDirectory("patch").toFile();
        File out = new File(dir, "out");
        if (args.length == 3) {
            long t = System.nanoTime();
            ApkPatch.apply(new File(args[0]), new File(args[1]), out);
            System.out.println((System.nanoTime() - t) / 1_000_000 + " ms, patch " + new File(args[1]).length() + " bytes");
            check(Files.mismatch(out.toPath(), new File(args[2]).toPath()) == -1, "the released file, byte for byte");
        } else {
            byte[] old = "0123456789".getBytes(), made = "34568new".getBytes();
            File o = new File(dir, "old"), p = new File(dir, "p");
            Files.write(o.toPath(), old);
            byte[] good = patch(old, made, 3, 3, 2, 3, new byte[]{0, 1, 'n', 'e', 'w'});
            Files.write(p.toPath(), good);
            ApkPatch.apply(o, p, out);
            check(Arrays.equals(Files.readAllBytes(out.toPath()), made), "copied, changed and new bytes");
            out.delete();
            check(refused(o, patch("012345678X".getBytes(), made, 3, 3, 2, 3, new byte[]{0, 1, 'n', 'e', 'w'}), dir), "made for another file");
            check(refused(o, patch(old, made, 3, 3, 2, 3, new byte[]{0, 2, 'n', 'e', 'w'}), dir), "another result than the released file");
            check(refused(o, patch(old, made, 8, 3, 2, 3, new byte[]{0, 1, 'n', 'e', 'w'}), dir), "reads past the old file");
            check(refused(o, patch(old, made, 3, 3, 2, 9, new byte[]{0, 1, 'n', 'e', 'w'}), dir), "longer than the new file");
            check(refused(o, patch(old, made, 3, 0, 0, 0, new byte[0]), dir), "a step without bytes");
            check(refused(o, Arrays.copyOf(good, good.length - 6), dir), "cut short");
            check(refused(o, "not found".getBytes(), dir), "no patch at all");
        }
        if (bad > 0) { System.out.println(bad + " FAILED"); System.exit(1); }
        System.out.println("ALL PASSED");
    }
}
