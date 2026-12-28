package nie.translator.rtranslator.tools;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ShortBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.security.GeneralSecurityException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import javax.crypto.Cipher;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/**
 * What is saved while the screen is off: the sound waiting for recognition (one file per part, deleted once it is
 * recognised) and the rows of the conversation (one file, written anew). Every file is nonce(12) + AES-256-GCM, bound to
 * its name. The key is the caller's (ScreenOffKeeper). Plain Java: unit-tested without Android.
 */
public final class ScreenOffStore {
    static final String ROWS = "rows";
    static final String PART = "part-";
    private static final int NONCE = 12, TAG_BITS = 128, VERSION = 1;

    /** one row of the conversation */
    public static final class Row {
        public final long time;
        public final boolean mine, done;
        /** language codes */
        public final String from, to;
        /** source: may be null; text: the translation, or what stands in its place while it is not done */
        public final String source, text;

        public Row(long time, boolean mine, boolean done, String from, String to, String source, String text) {
            this.time = time; this.mine = mine; this.done = done;
            this.from = from; this.to = to; this.source = source; this.text = text;
        }
    }

    private final File dir;
    private final SecretKey key;

    public ScreenOffStore(File dir, SecretKey key) {
        this.dir = dir;
        this.key = key;
    }

    public void writeRows(List<Row> rows) throws IOException, GeneralSecurityException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (DataOutputStream out = new DataOutputStream(bytes)) {
            out.writeInt(VERSION);
            out.writeInt(rows.size());
            for (Row r : rows) {
                out.writeLong(r.time);
                out.writeBoolean(r.mine);
                out.writeBoolean(r.done);
                text(out, r.from); text(out, r.to); text(out, r.source); text(out, r.text);
            }
        }
        seal(ROWS, bytes.toByteArray());
    }

    /** the saved rows; empty when there are none */
    public List<Row> readRows() throws IOException, GeneralSecurityException {
        List<Row> rows = new ArrayList<>();
        if (!new File(dir, ROWS).exists()) return rows;
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(open(ROWS)))) {
            if (in.readInt() != VERSION) return rows;
            for (int n = in.readInt(); n > 0; n--)
                rows.add(new Row(in.readLong(), in.readBoolean(), in.readBoolean(), text(in), text(in), text(in), text(in)));
        }
        return rows;
    }

    /** @param number the parts are read back in this order */
    public void writePart(long number, HeardPart part) throws IOException, GeneralSecurityException {
        short[] sound = part.shorts();
        ByteArrayOutputStream bytes = new ByteArrayOutputStream(sound.length * 2 + 64);
        try (DataOutputStream out = new DataOutputStream(bytes)) {
            out.writeInt(VERSION);
            out.writeLong(part.time);
            out.writeInt(part.contextKey);
            text(out, part.language1); text(out, part.language2);
            out.writeFloat(part.scale());
            out.writeInt(sound.length);
            ByteBuffer b = ByteBuffer.allocate(sound.length * 2);
            b.asShortBuffer().put(sound);
            out.write(b.array());
        }
        seal(name(number), bytes.toByteArray());
    }

    public void deletePart(long number) { new File(dir, name(number)).delete(); }

    /** the saved parts, oldest first; one that cannot be read is left out */
    public List<HeardPart> readParts() {
        List<HeardPart> parts = new ArrayList<>();
        String[] names = dir.list((d, n) -> n.startsWith(PART) && !n.endsWith(".tmp"));
        if (names == null) return parts;
        Arrays.sort(names);
        for (String n : names) {
            try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(open(n)))) {
                if (in.readInt() != VERSION) continue;
                long time = in.readLong();
                int contextKey = in.readInt();
                String a = text(in), b = text(in);
                float scale = in.readFloat();
                byte[] raw = new byte[in.readInt() * 2];
                in.readFully(raw);
                ShortBuffer s = ByteBuffer.wrap(raw).asShortBuffer();
                short[] sound = new short[s.remaining()];
                s.get(sound);
                parts.add(new HeardPart(sound, scale, a, b, contextKey, time));
            } catch (IOException | GeneralSecurityException | RuntimeException cut) {
                //the app ended while it was written, or the file is damaged
            }
        }
        return parts;
    }

    /** the last time anything was written, 0 when the folder is empty or missing */
    public static long lastWritten(File dir) {
        long last = 0;
        File[] files = dir.listFiles();
        if (files != null) for (File f : files) last = Math.max(last, f.lastModified());
        return last;
    }

    /** @return false when a file is left */
    public static boolean clear(File dir) {
        File[] files = dir.listFiles();
        boolean all = true;
        if (files != null) for (File f : files) all &= f.delete();
        dir.delete();
        return all;
    }

    private static String name(long number) { return PART + String.format(java.util.Locale.ROOT, "%012d", number); }

    private void seal(String name, byte[] plain) throws IOException, GeneralSecurityException {
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        c.init(Cipher.ENCRYPT_MODE, key);
        c.updateAAD(name.getBytes(StandardCharsets.UTF_8));
        byte[] body = c.doFinal(plain);
        byte[] nonce = c.getIV();
        byte[] all = Arrays.copyOf(nonce, NONCE + body.length);
        System.arraycopy(body, 0, all, NONCE, body.length);
        File tmp = new File(dir, name + ".tmp");
        Files.write(tmp.toPath(), all);
        Files.move(tmp.toPath(), new File(dir, name).toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
    }

    private byte[] open(String name) throws IOException, GeneralSecurityException {
        byte[] all = Files.readAllBytes(new File(dir, name).toPath());
        if (all.length < NONCE) throw new IOException("cut short");
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        c.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, all, 0, NONCE));
        c.updateAAD(name.getBytes(StandardCharsets.UTF_8));
        return c.doFinal(all, NONCE, all.length - NONCE);
    }

    private static void text(DataOutputStream out, String s) throws IOException {
        byte[] b = s == null ? null : s.getBytes(StandardCharsets.UTF_8);
        out.writeInt(b == null ? -1 : b.length);
        if (b != null) out.write(b);
    }

    private static String text(DataInputStream in) throws IOException {
        int n = in.readInt();
        if (n < 0) return null;
        byte[] b = new byte[n];
        in.readFully(b);
        return new String(b, StandardCharsets.UTF_8);
    }
}
