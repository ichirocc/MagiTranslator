package nie.translator.rtranslator.tools;

import java.io.BufferedInputStream;
import java.io.DataInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.security.DigestOutputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.zip.InflaterInputStream;

/**
 * Builds the APK of a new version from the installed one and a patch (tools/apk_patch.py makes it): byte for byte the
 * released file, or an exception. Plain Java: unit-tested without Android.
 *
 * The patch: "MAGIDIF1", length and SHA-256 of the old file, length and SHA-256 of the new one, then deflated steps of
 * four numbers (long where, int copy, int add, int plain) with add + plain bytes: from {@code where} in the old file
 * {@code copy} bytes as they are, then {@code add} bytes each increased by the patch's byte, then {@code plain} bytes
 * of the patch itself.
 */
public final class ApkPatch {
    private static final byte[] MAGIC = {'M', 'A', 'G', 'I', 'D', 'I', 'F', '1'};
    private static final int HASH = 32;

    private ApkPatch() {}

    /** @throws IOException the patch is not for this file, is damaged, or gave another file than the released one */
    public static void apply(File old, File patch, File made) throws IOException {
        boolean done = false;
        try (DataInputStream head = new DataInputStream(new BufferedInputStream(new FileInputStream(patch)));
             RandomAccessFile from = new RandomAccessFile(old, "r")) {
            byte[] magic = new byte[MAGIC.length], oldHash = new byte[HASH], newHash = new byte[HASH];
            head.readFully(magic);
            if (!Arrays.equals(magic, MAGIC)) throw new IOException("no patch");
            long oldLength = head.readLong();
            head.readFully(oldHash);
            long newLength = head.readLong();
            head.readFully(newHash);
            if (oldLength != from.length() || !Arrays.equals(oldHash, hash(old))) throw new IOException("made for another file");
            MessageDigest md = sha256();
            try (DataInputStream in = new DataInputStream(new BufferedInputStream(new InflaterInputStream(head), 1 << 16));
                 OutputStream out = new DigestOutputStream(new FileOutputStream(made), md)) {
                byte[] a = new byte[1 << 16], b = new byte[1 << 16];
                long left = newLength;
                while (left > 0) {
                    long where = in.readLong();
                    int copy = in.readInt(), add = in.readInt(), plain = in.readInt();
                    long step = (long) copy + add + plain;
                    if (where < 0 || copy < 0 || add < 0 || plain < 0 || step == 0 || step > left
                            || where + copy + add > oldLength) throw new IOException("damaged patch");
                    from.seek(where);
                    for (int n; copy > 0; copy -= n) {
                        n = Math.min(copy, a.length);
                        from.readFully(a, 0, n);
                        out.write(a, 0, n);
                    }
                    for (int n; add > 0; add -= n) {
                        n = Math.min(add, a.length);
                        from.readFully(a, 0, n);
                        in.readFully(b, 0, n);
                        for (int i = 0; i < n; i++) a[i] += b[i];
                        out.write(a, 0, n);
                    }
                    for (int n; plain > 0; plain -= n) {
                        n = Math.min(plain, a.length);
                        in.readFully(a, 0, n);
                        out.write(a, 0, n);
                    }
                    left -= step;
                }
            }
            if (!Arrays.equals(newHash, md.digest())) throw new IOException("the new file is not the released one");
            done = true;
        } finally {
            if (!done) made.delete();
        }
    }

    private static byte[] hash(File f) throws IOException {
        MessageDigest md = sha256();
        try (InputStream in = new FileInputStream(f)) {
            byte[] b = new byte[1 << 16];
            for (int n; (n = in.read(b)) > 0; ) md.update(b, 0, n);
        }
        return md.digest();
    }

    private static MessageDigest sha256() throws IOException {
        try { return MessageDigest.getInstance("SHA-256"); } catch (NoSuchAlgorithmException e) { throw new IOException(e); }
    }
}
