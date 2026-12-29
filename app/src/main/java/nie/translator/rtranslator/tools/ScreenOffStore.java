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
 *
 * Nothing is written, no folder and no key made, before there is something to keep; and rows that would be the same as
 * the ones in the file are not written again (a listening row that came and went, a draft of a translation, the
 * number of the person who spoke). What can be read back is the same as when every change was written.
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
        /** source: may be null; text: the translation; not kept (null when read back) while it is not done */
        public final String source, text;

        public Row(long time, boolean mine, boolean done, String from, String to, String source, String text) {
            this.time = time; this.mine = mine; this.done = done;
            this.from = from; this.to = to; this.source = source; this.text = text;
        }
    }

    /** makes the key of these files; called once the folder is there, before the first file is written */
    public interface NewKey { SecretKey make(File dir) throws IOException, GeneralSecurityException; }

    private final File dir;
    private final NewKey newKey;
    private SecretKey key;   //null: nothing written yet
    private byte[] rowsInFile;   //what the rows file holds, null while there is none
    private int written = 0, same = 0;

    /** files that are there already */
    public ScreenOffStore(File dir, SecretKey key) {
        this.dir = dir;
        this.key = key;
        this.newKey = null;
    }

    /** new files: the folder and the key are made with the first one */
    public ScreenOffStore(File dir, NewKey newKey) {
        this.dir = dir;
        this.newKey = newKey;
    }

    /** the files written so far */
    public int written() { return written; }
    /** how many times the rows were not written because the file held the same */
    public int same() { return same; }

    /** @return whether they were written: false when the file holds the same, or there are none and no file */
    public boolean writeRows(List<Row> rows) throws IOException, GeneralSecurityException {
        if (rows.isEmpty() && rowsInFile == null) return false;
        byte[] now = bytes(rows);
        if (Arrays.equals(now, rowsInFile)) { same++; return false; }
        seal(ROWS, now);
        rowsInFile = now;   //only once the file is in place: after a failure the next change writes it
        return true;
    }

    /** the saved rows; empty when there are none */
    public List<Row> readRows() throws IOException, GeneralSecurityException {
        return new File(dir, ROWS).exists() ? rows(open(ROWS)) : new ArrayList<>();
    }

    /** rows as they are written (also by TalkHistoryStore) */
    static byte[] bytes(List<Row> rows) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (DataOutputStream out = new DataOutputStream(bytes)) {
            out.writeInt(VERSION);
            out.writeInt(rows.size());
            for (Row r : rows) {
                out.writeLong(r.time);
                out.writeBoolean(r.mine);
                out.writeBoolean(r.done);
                text(out, r.from); text(out, r.to); text(out, r.source);
                text(out, r.done ? r.text : null);   //a draft is never read back: its source is translated again
            }
        }
        return bytes.toByteArray();
    }

    static List<Row> rows(byte[] bytes) throws IOException {
        List<Row> rows = new ArrayList<>();
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(bytes))) {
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

    void seal(String name, byte[] plain) throws IOException, GeneralSecurityException {
        if (key == null) {
            if (!dir.isDirectory() && !dir.mkdirs()) throw new IOException("no folder");
            key = newKey.make(dir);
        }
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
        written++;
    }

    byte[] open(String name) throws IOException, GeneralSecurityException {
        if (key == null) key = newKey.make(dir);   //files that are there already, with a key that is read when it is needed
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
