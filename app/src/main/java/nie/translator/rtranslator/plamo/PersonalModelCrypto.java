package nie.translator.rtranslator.plamo;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.Base64;
import java.util.Locale;

import javax.crypto.AEADBadTagException;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * The encrypted personal PLaMo model (a LoRA adapter, installed as personal_lora.gguf). The encrypted file may
 * come with the app (models/personal-enc) or be imported by the user; the key is never in the repository, a release or
 * the app: the user loads the key file on the phone (Settings, the dictionary import row), and the app decrypts it here.
 *
 * File: plamo-3-translate-0.8b-personal-&lt;VERSION&gt;.gguf.enc = nonce(12) + ciphertext + GCM tag(16),
 * AES-256-GCM, 128-bit tag, AAD = VERSION in UTF-8. Key file: one line "personal-model-key&lt;TAB&gt;&lt;base64 of 32 bytes&gt;".
 *
 * Memory: the JCA GCM decryptor (Java and Android's Conscrypt) holds the whole ciphertext until the tag is checked,
 * and returns the plaintext in one array: about twice the file (~60 MB for 20261224-1) at the peak, for a moment.
 * {@link #ensureMemory} refuses before starting when the heap has no room. Nothing is written in place of the working
 * adapter until the tag and (for a known version) the SHA-256 check out.
 *
 * The key is never logged or shown. It is deleted from the phone before decryption starts, so no outcome (installed,
 * no memory, a failed write, the app killed half way) leaves it behind; it waits in private files only while the
 * encrypted file is missing or was damaged, {@link #KEY_WAIT_MS} at most. After a failure the encrypted file stays: loading the key again is enough.
 */
public final class PersonalModelCrypto {
    private PersonalModelCrypto() {}

    public static final String KEY_TAG = "personal-model-key";
    public static final String NAME_PREFIX = "plamo-3-translate-0.8b-personal-";
    public static final String NAME_SUFFIX = ".gguf.enc";
    static final int NONCE = 12, TAG = 16;
    public static final long ENC_MAX_BYTES = 128L << 20;

    // stored in files/Translation/PLaMo (pending pieces) and files/ (the key); the app's backup excludes all files
    static final String PENDING_ENC = "personal_model.gguf.enc";
    static final String PENDING_VERSION = "personal_model.version";
    static final String INSTALLED_VERSION = "personal_model.installed";
    static final String KEY_FILE = "personal_model.key";
    static final String PREV_SUFFIX = ".prev";
    /** how long a key waits for its encrypted file: a day, then it is deleted (the user loads it again) */
    static final long KEY_WAIT_MS = 24L * 60 * 60 * 1000;

    /** Known releases: VERSION, size of the .enc, SHA-256 of the .enc, size of the plaintext, SHA-256 of the plaintext. */
    static final String[][] KNOWN = {
            {"20261224-1", "29631356", "8263b978d93996fdaa9e86246868ff742fede307855fe3d57d1818a975b62fb9",
                    "29631328", "0d169aaf274052cca1e9a04c8d4c0732cdf05cdec3f214056ea50aaf7c5b78ab"},
            {"20261226-1", "29631356", "c2924d15d66db359a2bfaaf030568beac05af52094d6c34c641face3b8d705a1",
                    "29631328", "54f860317277059b4638d83dd1392eb632c5f6e7499108c18975f684dea8a857"},
            {"20261226-2", "29631356", "9107a5740eb8262767dd6ab35c2e3195a2a97cdea7bbc5d762bb4678166b6ccc",
                    "29631328", "54f860317277059b4638d83dd1392eb632c5f6e7499108c18975f684dea8a857"},
    };

    static String[] known(String version) {
        for (String[] k : KNOWN) if (k[0].equals(version)) return k;
        return null;
    }

    public enum Status { NEED_KEY, NEED_FILE, INSTALLED, WRONG_KEY, CORRUPT, NO_MEMORY, FAILED }

    public static final class Result {
        public final Status status;
        public final String version;
        public final boolean knownVersion;
        Result(Status s, String v, boolean k) { status = s; version = v; knownVersion = k; }
        @Override public String toString() { return status + (version == null ? "" : " " + version) + (knownVersion ? "" : " (unknown version)"); }
    }

    /** The 32-byte key from a key-file line, or IllegalArgumentException (the message never holds the key). */
    public static byte[] parseKeyLine(String text) {
        if (text == null) throw new IllegalArgumentException("no key");
        String line = text;
        if (line.startsWith("\ufeff")) line = line.substring(1);
        int nl = line.indexOf('\n');
        if (nl >= 0) line = line.substring(0, nl);
        line = line.trim();
        int tab = line.indexOf('\t');
        if (tab < 0 || !line.substring(0, tab).equals(KEY_TAG)) throw new IllegalArgumentException("not a key file");
        byte[] key;
        try {
            key = Base64.getDecoder().decode(line.substring(tab + 1).trim());
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("bad key encoding");
        }
        if (key.length != 32) throw new IllegalArgumentException("key is not 32 bytes");
        return key;
    }

    /** True when the stream starts with the key-file tag (the stream must support mark/reset; it is reset). */
    public static boolean looksLikeKey(InputStream in) throws IOException {
        byte[] tag = KEY_TAG.getBytes(StandardCharsets.US_ASCII);
        in.mark(tag.length + 3);
        byte[] b = new byte[tag.length + 3];
        int n = 0, r;
        while (n < b.length && (r = in.read(b, n, b.length - n)) > 0) n += r;
        in.reset();
        int off = n >= 3 && (b[0] & 0xff) == 0xEF && (b[1] & 0xff) == 0xBB && (b[2] & 0xff) == 0xBF ? 3 : 0;
        if (n - off < tag.length) return false;
        for (int i = 0; i < tag.length; i++) if (b[off + i] != tag[i]) return false;
        return true;
    }

    /** True for a file name of the encrypted model ("*.gguf.enc"). */
    public static boolean isEncryptedName(String name) {
        return name != null && name.toLowerCase(Locale.ROOT).endsWith(NAME_SUFFIX);
    }

    /** VERSION from "plamo-3-translate-0.8b-personal-VERSION.gguf.enc" (a "(1)" the phone may add is dropped), or null. */
    public static String versionFromName(String name) {
        if (name == null) return null;
        int slash = Math.max(name.lastIndexOf('/'), name.lastIndexOf('\\'));
        String n = name.substring(slash + 1);
        if (!n.startsWith(NAME_PREFIX) || !n.toLowerCase(Locale.ROOT).endsWith(NAME_SUFFIX)) return null;
        String v = n.substring(NAME_PREFIX.length(), n.length() - NAME_SUFFIX.length()).trim();
        v = v.replaceAll("\\s*\\(\\d+\\)$", "");
        return v.matches("[0-9A-Za-z][0-9A-Za-z._-]{0,63}") ? v : null;
    }

    /** Refuses (IOException "memory") when the heap cannot hold about three times the encrypted size (the GCM decryptor's growable buffer) plus a margin. */
    public static void ensureMemory(long encBytes) throws IOException {
        Runtime rt = Runtime.getRuntime();
        long free = rt.maxMemory() - (rt.totalMemory() - rt.freeMemory());
        if (free < 3 * encBytes + (16L << 20)) throw new IOException("memory");
    }

    /**
     * Decrypts nonce + ciphertext + tag from {@code enc} into {@code out}. Nothing reaches {@code out} until the tag
     * checks out (the GCM decryptor holds the data until then). AEADBadTagException for a wrong key, a wrong
     * version or a damaged / truncated file.
     * @return the plaintext size
     */
    public static long decrypt(InputStream enc, OutputStream out, byte[] key, String version) throws IOException, GeneralSecurityException {
        if (key == null || key.length != 32) throw new GeneralSecurityException("key is not 32 bytes");
        byte[] nonce = new byte[NONCE];
        int n = 0, r;
        while (n < NONCE && (r = enc.read(nonce, n, NONCE - n)) > 0) n += r;
        if (n < NONCE) throw new AEADBadTagException("too short");
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        c.init(Cipher.DECRYPT_MODE, new SecretKeySpec(key, "AES"), new GCMParameterSpec(TAG * 8, nonce));
        c.updateAAD(version.getBytes(StandardCharsets.UTF_8));
        byte[] buf = new byte[1 << 16];
        long total = 0, in = 0;
        while ((r = enc.read(buf)) > 0) {
            in += r;
            if (in > ENC_MAX_BYTES) throw new IOException("too large");
            byte[] o = c.update(buf, 0, r);
            if (o != null && o.length > 0) { out.write(o); total += o.length; }
        }
        byte[] o = c.doFinal();   // throws AEADBadTagException before any byte of an unauthenticated file is given out
        out.write(o);
        total += o.length;
        return total;
    }

    /** Encrypts in the same format (tests and the tool side); not used by the app. */
    static byte[] encrypt(byte[] plain, byte[] key, byte[] nonce, String version) throws GeneralSecurityException {
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        c.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key, "AES"), new GCMParameterSpec(TAG * 8, nonce));
        c.updateAAD(version.getBytes(StandardCharsets.UTF_8));
        byte[] ct = c.doFinal(plain);
        byte[] all = new byte[NONCE + ct.length];
        System.arraycopy(nonce, 0, all, 0, NONCE);
        System.arraycopy(ct, 0, all, NONCE, ct.length);
        return all;
    }

    public static String sha256(File f) throws IOException {
        try (InputStream in = new FileInputStream(f)) {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] buf = new byte[1 << 16];
            int r;
            while ((r = in.read(buf)) > 0) md.update(buf, 0, r);
            StringBuilder sb = new StringBuilder();
            for (byte b : md.digest()) sb.append(String.format(Locale.ROOT, "%02x", b));
            return sb.toString();
        } catch (GeneralSecurityException e) {
            throw new IOException(e);
        }
    }

    // ---- the import flow (files only; the caller runs it off the main thread) ----

    static File keyFile(File filesDir) { return new File(filesDir, KEY_FILE); }
    static File pendingEnc(File filesDir) { return new File(PlamoModels.dir(filesDir), PENDING_ENC); }
    static File pendingVersion(File filesDir) { return new File(PlamoModels.dir(filesDir), PENDING_VERSION); }

    /**
     * Stores the picked encrypted file (not decrypted yet). IllegalArgumentException when the name has no version.
     * When it cannot be stored, a key that was waiting for it is deleted.
     */
    public static synchronized String storeEncrypted(InputStream in, String name, File filesDir) throws IOException {
        String version = versionFromName(name);
        if (version == null) throw new IllegalArgumentException("no version in the file name");
        File d = PlamoModels.dir(filesDir);
        File tmp = new File(d, PENDING_ENC + ".part");
        boolean stored = false;
        dropStaleKey(filesDir);
        try {
            if (!d.isDirectory() && !d.mkdirs()) throw new IOException("cannot create " + d);
            copy(in, tmp, ENC_MAX_BYTES);
            discardPending(filesDir);   // never the new file beside the old version
            move(tmp, pendingEnc(filesDir));
            writeText(pendingVersion(filesDir), version);
            stored = true;
            return version;
        } finally {
            if (!stored) {
                tmp.delete();
                deleteKey(filesDir);
            }
        }
    }

    /** Stores the key (checked first; files/ is private and excluded from backup). */
    public static synchronized void storeKey(InputStream in, File filesDir) throws IOException {
        byte[] b = readAll(in, 4096);
        parseKeyLine(new String(b, StandardCharsets.UTF_8));   // IllegalArgumentException for a bad key file
        File tmp = new File(filesDir, KEY_FILE + ".part");
        boolean stored = false;
        try {
            try (FileOutputStream o = new FileOutputStream(tmp)) { o.write(b); }
            move(tmp, keyFile(filesDir));
            stored = true;
        } finally {
            java.util.Arrays.fill(b, (byte) 0);
            if (!stored) deleteKey(filesDir);
        }
    }

    /** Deletes a key that has waited too long (only the key: the dictionaries and the models stay). Off the main thread: it waits for a running import. */
    public static boolean dropStaleKey(File filesDir) {
        return dropStaleKey(filesDir, System.currentTimeMillis());
    }

    static synchronized boolean dropStaleKey(File filesDir, long now) {
        File k = keyFile(filesDir);
        if (!k.isFile()) return false;
        long age = now - k.lastModified();
        if (age >= 0 && age < KEY_WAIT_MS) return false;   //negative: the clock was set back, the age is not known
        deleteKey(filesDir);
        return true;
    }

    /** Deletes the stored key and a half-written one. */
    static void deleteKey(File filesDir) {
        keyFile(filesDir).delete();
        new File(filesDir, KEY_FILE + ".part").delete();
    }

    /** The version installed from an encrypted file, or null. */
    public static String installedVersion(File filesDir) {
        File f = new File(PlamoModels.dir(filesDir), INSTALLED_VERSION);
        if (!f.isFile()) return null;
        try { return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8).trim(); } catch (IOException e) { return null; }
    }

    /** The decryption step (the tests put failures here). */
    interface Decryptor {
        long decrypt(InputStream enc, OutputStream out, byte[] key, String version) throws IOException, GeneralSecurityException;
    }

    /**
     * When both the encrypted file and the key are stored: decrypt, check, keep the working adapter as
     * personal_lora.gguf.prev and move the new one in; then delete the encrypted file.
     * The stored key is deleted before decrypting, whatever comes next. A wrong key, no memory or a failed read / write
     * keeps the encrypted file (it waits for the key) and the working adapter; a damaged file is deleted (the key waits).
     */
    public static Result tryInstall(File filesDir) {
        return tryInstall(filesDir, PersonalModelCrypto::decrypt);
    }

    static synchronized Result tryInstall(File filesDir, Decryptor decryptor) {
        File enc = pendingEnc(filesDir), keyF = keyFile(filesDir);
        File d = PlamoModels.dir(filesDir);
        File tmp = new File(d, PlamoModels.ADAPTER_FILE + ".dec");
        String version = null;
        String[] k = null;
        byte[] key = null;
        boolean keepKey = false;
        try {
            if (pendingVersion(filesDir).isFile())
                version = new String(Files.readAllBytes(pendingVersion(filesDir).toPath()), StandardCharsets.UTF_8).trim();
            if (!enc.isFile() || version == null || version.isEmpty()) {
                keepKey = true;
                return new Result(Status.NEED_FILE, null, false);
            }
            k = known(version);
            if (!keyF.isFile()) return new Result(Status.NEED_KEY, version, k != null);
            // the encrypted file is checked first, so a damaged download is not blamed on the key
            if (enc.length() < NONCE + TAG
                    || k != null && (enc.length() != Long.parseLong(k[1]) || !sha256(enc).equals(k[2]))) {
                discardPending(filesDir);
                keepKey = true;
                return new Result(Status.CORRUPT, version, k != null);
            }
            try {
                key = parseKeyLine(new String(Files.readAllBytes(keyF.toPath()), StandardCharsets.UTF_8));
            } catch (IllegalArgumentException e) {
                return new Result(Status.WRONG_KEY, version, k != null);
            }
            deleteKey(filesDir);   // from here the key is only in memory: a killed app leaves none
            try {
                ensureMemory(enc.length());
            } catch (IOException e) {
                return new Result(Status.NO_MEMORY, version, k != null);
            }
            try (InputStream in = new java.io.BufferedInputStream(new FileInputStream(enc), 1 << 16);
                 OutputStream out = new FileOutputStream(tmp)) {
                decryptor.decrypt(in, out, key, version);
            } catch (GeneralSecurityException e) {
                // a known file that matched its SHA-256 can only fail with the wrong key; an unknown one cannot be told apart
                return new Result(Status.WRONG_KEY, version, k != null);
            }
            Result bad = checkPlain(tmp, version, k);
            if (bad != null) {
                discardPending(filesDir);
                return bad;
            }
            replaceAdapter(d, tmp, version);
            discardPending(filesDir);
            return new Result(Status.INSTALLED, version, k != null);
        } catch (IOException e) {
            return new Result(Status.FAILED, version, k != null);
        } catch (OutOfMemoryError e) {   //an Error: the import thread's catch would miss it and the app would close
            return new Result(Status.NO_MEMORY, version, k != null);
        } finally {
            if (key != null) java.util.Arrays.fill(key, (byte) 0);
            tmp.delete();
            if (!keepKey) deleteKey(filesDir);
        }
    }

    /** The encrypted model that comes with the app, opened when a key is there for it. */
    public interface Source { InputStream open() throws IOException; }

    /**
     * After a key was stored: the encrypted file the user loaded is used when there is one, else the one that comes with
     * the app ({@code name}, null when the app has none). Nothing of the app's own file stays in files/ unless it was
     * installed. A key that does not open it is not refused: it may be for a file the user loads next, so it waits as before.
     */
    public static Result tryInstall(File filesDir, String name, Source bundled) {
        return tryInstall(filesDir, name, bundled, PersonalModelCrypto::decrypt);
    }

    static synchronized Result tryInstall(File filesDir, String name, Source bundled, Decryptor decryptor) {
        File keyF = keyFile(filesDir);
        String version = versionFromName(name);
        if (version == null || pendingEnc(filesDir).isFile() || !keyF.isFile()) return tryInstall(filesDir, decryptor);
        byte[] line = null;
        try {
            line = Files.readAllBytes(keyF.toPath());
            try (InputStream in = bundled.open()) { storeEncrypted(in, name, filesDir); }
            Result r = tryInstall(filesDir, decryptor);
            if (r.status != Status.WRONG_KEY) return r;
            discardPending(filesDir);
            storeKey(new java.io.ByteArrayInputStream(line), filesDir);
            return new Result(Status.NEED_FILE, null, false);
        } catch (IOException e) {
            deleteKey(filesDir);
            return new Result(Status.FAILED, version, known(version) != null);
        } finally {
            if (line != null) java.util.Arrays.fill(line, (byte) 0);
            discardPending(filesDir);   // the app still has it: the next key opens it again
        }
    }

    /** Renames one after another; undo() takes back those that were done. */
    private static final class Moves {
        private final java.util.ArrayDeque<File[]> done = new java.util.ArrayDeque<>();
        void move(File from, File to) throws IOException {
            if (!from.isFile()) return;
            PersonalModelCrypto.move(from, to);
            done.push(new File[]{from, to});
        }
        void undo() {
            for (File[] m : done) try { PersonalModelCrypto.move(m[1], m[0]); } catch (IOException e) { /* the others are still taken back */ }
        }
    }

    /** Files.mismatch is not on Android: the SHA-256 is compared (only when the sizes are the same). */
    private static boolean sameContent(File a, File b) throws IOException {
        return a.length() == b.length() && sha256(a).equals(sha256(b));
    }

    private static File aside(File f) { return new File(f.getPath() + ".old"); }

    /**
     * Puts a new adapter file in place, with its version (null: a plain .gguf, no version). The adapter in use and its
     * version become the previous one, unless the new file is the same one again (the previous one then stays). The
     * version is written beside first (a full disk stops here, before an adapter is touched); a failed step takes
     * everything back, the older previous one too.
     */
    static synchronized void replaceAdapter(File d, File plain, String version) throws IOException {
        File adapter = new File(d, PlamoModels.ADAPTER_FILE), prev = new File(d, PlamoModels.ADAPTER_FILE + PREV_SUFFIX);
        File ver = new File(d, INSTALLED_VERSION), prevVer = new File(d, INSTALLED_VERSION + PREV_SUFFIX);
        File verTmp = new File(d, INSTALLED_VERSION + ".part");
        Moves m = new Moves();
        boolean done = false;
        try {
            if (version != null) writeText(verTmp, version);
            boolean keep = adapter.isFile() && !sameContent(adapter, plain);
            if (keep) {
                m.move(prev, aside(prev));
                m.move(prevVer, aside(prevVer));
                m.move(adapter, prev);
                m.move(ver, prevVer);
            } else {
                m.move(adapter, aside(adapter));
                m.move(ver, aside(ver));
            }
            m.move(plain, adapter);
            m.move(verTmp, ver);
            done = true;
        } finally {
            if (!done) m.undo();
            verTmp.delete();
            if (done) for (File f : new File[]{prev, prevVer, adapter, ver}) aside(f).delete();
        }
    }

    /** True when there is a previous adapter to go back to. */
    public static boolean hasPrevious(File filesDir) {
        return new File(PlamoModels.dir(filesDir), PlamoModels.ADAPTER_FILE + PREV_SUFFIX).isFile();
    }

    /** What to call the adapter in use, or the previous one: its version, else the date of its file, else null (none). */
    public static String label(File filesDir, boolean previous) {
        File d = PlamoModels.dir(filesDir);
        String suffix = previous ? PREV_SUFFIX : "";
        File a = new File(d, PlamoModels.ADAPTER_FILE + suffix), v = new File(d, INSTALLED_VERSION + suffix);
        if (!a.isFile()) return null;
        if (v.isFile()) try {
            String t = new String(Files.readAllBytes(v.toPath()), StandardCharsets.UTF_8).trim();
            if (!t.isEmpty()) return t;
        } catch (IOException e) { /* the date */ }
        return new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.ROOT).format(new java.util.Date(a.lastModified()));
    }

    /**
     * The previous adapter is used again and the one in use becomes the previous one (a second call takes it back).
     * False when there is none; a failed step leaves both as they were.
     */
    public static synchronized boolean switchToPrevious(File filesDir) throws IOException {
        if (!hasPrevious(filesDir)) return false;
        File d = PlamoModels.dir(filesDir);
        File adapter = new File(d, PlamoModels.ADAPTER_FILE), prev = new File(d, PlamoModels.ADAPTER_FILE + PREV_SUFFIX);
        File ver = new File(d, INSTALLED_VERSION), prevVer = new File(d, INSTALLED_VERSION + PREV_SUFFIX);
        Moves m = new Moves();
        boolean done = false;
        try {
            m.move(adapter, aside(adapter));
            m.move(ver, aside(ver));
            m.move(prev, adapter);
            m.move(prevVer, ver);
            m.move(aside(adapter), prev);
            m.move(aside(ver), prevVer);
            done = true;
            return true;
        } finally {
            if (!done) m.undo();
        }
    }

    /** Deletes every adapter and piece of one: in use, previous, half-written, waiting for its key, and the key. */
    static synchronized void deleteAll(File filesDir) {
        File d = PlamoModels.dir(filesDir);
        for (String base : new String[]{PlamoModels.ADAPTER_FILE, INSTALLED_VERSION}) {
            for (String suffix : new String[]{"", PREV_SUFFIX}) {
                File f = new File(d, base + suffix);
                f.delete();
                aside(f).delete();
            }
            new File(d, base + ".part").delete();
        }
        new File(d, PlamoModels.ADAPTER_FILE + ".dec").delete();
        new File(d, PENDING_ENC + ".part").delete();
        discardPending(filesDir);
        deleteKey(filesDir);
    }

    /** null when the decrypted file is fine: a GGUF, and for a known version the expected size and SHA-256. */
    static Result checkPlain(File plain, String version, String[] k) throws IOException {
        boolean gguf;
        try (InputStream in = new java.io.BufferedInputStream(new FileInputStream(plain))) { gguf = PlamoModels.looksLikeGguf(in); }
        if (!gguf) return new Result(Status.CORRUPT, version, k != null);
        if (k != null && (plain.length() != Long.parseLong(k[3]) || !sha256(plain).equals(k[4])))
            return new Result(Status.CORRUPT, version, true);
        return null;
    }

    static void discardPending(File filesDir) {
        pendingEnc(filesDir).delete();
        pendingVersion(filesDir).delete();
    }

    private static void copy(InputStream in, File to, long max) throws IOException {
        long total = 0;
        try (FileOutputStream o = new FileOutputStream(to)) {
            byte[] buf = new byte[1 << 16];
            int r;
            while ((r = in.read(buf)) > 0) {
                total += r;
                if (total > max) throw new IOException("too large");
                o.write(buf, 0, r);
            }
        } catch (IOException e) {
            to.delete();
            throw e;
        }
    }

    private static byte[] readAll(InputStream in, int max) throws IOException {
        java.io.ByteArrayOutputStream b = new java.io.ByteArrayOutputStream();
        byte[] buf = new byte[1024];
        int r;
        while ((r = in.read(buf)) > 0) {
            b.write(buf, 0, r);
            if (b.size() > max) throw new IllegalArgumentException("not a key file");
        }
        return b.toByteArray();
    }

    static void move(File from, File to) throws IOException {
        try {
            Files.move(from.toPath(), to.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (java.nio.file.AtomicMoveNotSupportedException e) {
            Files.move(from.toPath(), to.toPath(), StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private static void writeText(File f, String text) throws IOException {
        File parent = f.getParentFile();
        if (parent != null && !parent.isDirectory() && !parent.mkdirs()) throw new IOException("cannot create " + parent);
        try (FileOutputStream o = new FileOutputStream(f)) { o.write(text.getBytes(StandardCharsets.UTF_8)); }
    }
}
