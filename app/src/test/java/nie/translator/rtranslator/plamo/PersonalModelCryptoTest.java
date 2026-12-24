package nie.translator.rtranslator.plamo;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;

/**
 * The encrypted personal model: format round trip, wrong key / version / truncation, key lines, file names, the
 * install flow (a bad file keeps the previous adapter). Keys are random, made here; none is stored anywhere.
 * Run: java nie.translator.rtranslator.plamo.PersonalModelCryptoTest
 */
public class PersonalModelCryptoTest {
    static int failures = 0;
    static final SecureRandom RND = new SecureRandom();

    static void check(boolean ok, String what) {
        if (ok) System.out.println("ok   " + what);
        else { failures++; System.out.println("FAIL " + what); }
    }

    static byte[] rnd(int n) { byte[] b = new byte[n]; RND.nextBytes(b); return b; }

    static byte[] gguf(int n) { byte[] b = rnd(n); b[0] = 'G'; b[1] = 'G'; b[2] = 'U'; b[3] = 'F'; return b; }

    static boolean decrypts(byte[] enc, byte[] key, String version, byte[] expect) {
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            PersonalModelCrypto.decrypt(new ByteArrayInputStream(enc), out, key, version);
            return expect == null || Arrays.equals(out.toByteArray(), expect);
        } catch (Exception e) {
            return false;
        }
    }

    static String keyLine(byte[] key) { return PersonalModelCrypto.KEY_TAG + "\t" + Base64.getEncoder().encodeToString(key) + "\n"; }

    public static void main(String[] args) throws Exception {
        byte[] key = rnd(32), plain = rnd(200_000);
        String v = "20990101-1";
        byte[] enc = PersonalModelCrypto.encrypt(plain, key, rnd(12), v);
        check(enc.length == plain.length + 28, "size = nonce + data + tag");
        check(decrypts(enc, key, v, plain), "round trip");
        check(!decrypts(enc, rnd(32), v, null), "wrong key fails");
        check(!decrypts(enc, key, "20990101-2", null), "wrong version (AAD) fails");
        check(!decrypts(Arrays.copyOf(enc, enc.length - 1), key, v, null), "truncated by one byte fails");
        check(!decrypts(Arrays.copyOf(enc, 20), key, v, null), "truncated to 20 bytes fails");
        check(!decrypts(Arrays.copyOf(enc, 5), key, v, null), "shorter than the nonce fails");
        byte[] flipped = enc.clone(); flipped[100] ^= 1;
        check(!decrypts(flipped, key, v, null), "a changed byte fails");

        // key lines
        check(Arrays.equals(PersonalModelCrypto.parseKeyLine(keyLine(key)), key), "key line parsed");
        check(Arrays.equals(PersonalModelCrypto.parseKeyLine("\ufeff" + keyLine(key).replace("\n", "\r\n")), key), "key line with BOM and CRLF");
        check(bad("personal-model-key\t!!notbase64!!"), "bad base64 refused");
        check(bad("personal-model-key\t" + Base64.getEncoder().encodeToString(rnd(16))), "16-byte key refused");
        check(bad("other-key\t" + Base64.getEncoder().encodeToString(key)), "wrong tag refused");
        check(bad("personal-model-key " + Base64.getEncoder().encodeToString(key)), "no tab refused");
        check(bad(""), "empty refused");
        java.io.BufferedInputStream ks = new java.io.BufferedInputStream(new ByteArrayInputStream(keyLine(key).getBytes(StandardCharsets.UTF_8)));
        check(PersonalModelCrypto.looksLikeKey(ks) && ks.read() == 'p', "key file recognised, stream reset");
        check(!PersonalModelCrypto.looksLikeKey(new java.io.BufferedInputStream(new ByteArrayInputStream("ja\tne\n".getBytes(StandardCharsets.UTF_8)))), "dictionary is not a key");

        // names
        check("20261224-1".equals(PersonalModelCrypto.versionFromName("plamo-3-translate-0.8b-personal-20261224-1.gguf.enc")), "version from name");
        check("20261224-1".equals(PersonalModelCrypto.versionFromName("/x/plamo-3-translate-0.8b-personal-20261224-1 (1).gguf.enc")), "version from a renamed copy");
        check(PersonalModelCrypto.versionFromName("plamo-3-translate-0.8b-personal-.gguf.enc") == null, "empty version refused");
        check(PersonalModelCrypto.versionFromName("other-20261224-1.gguf.enc") == null, "other prefix refused");
        check(PersonalModelCrypto.versionFromName("plamo-3-translate-0.8b-personal-20261224-1.gguf") == null, "not .enc refused");
        check(PersonalModelCrypto.isEncryptedName("A.GGUF.ENC") && !PersonalModelCrypto.isEncryptedName("a.gguf"), "encrypted name");
        check(PersonalModelCrypto.known("20261224-1") != null && PersonalModelCrypto.known(v) == null, "known table");

        // install flow
        File scratch = Files.createTempDirectory("pmtest").toFile();
        try {
            install(scratch);
        } finally {
            deleteTree(scratch);
        }
        System.out.println(failures == 0 ? "all passed" : failures + " failed");
        if (failures != 0) System.exit(1);
    }

    static boolean bad(String line) {
        try { PersonalModelCrypto.parseKeyLine(line); return false; } catch (IllegalArgumentException e) { return true; }
    }

    static void install(File root) throws Exception {
        File fd = new File(root, "files");
        fd.mkdirs();
        File d = PlamoModels.dir(fd);
        d.mkdirs();
        File adapter = new File(d, PlamoModels.ADAPTER_FILE);
        byte[] old = gguf(1000);
        Files.write(adapter.toPath(), old);

        String v = "20990101-1";
        String name = PersonalModelCrypto.NAME_PREFIX + v + PersonalModelCrypto.NAME_SUFFIX;
        byte[] key = rnd(32), plain = gguf(50_000);
        byte[] enc = PersonalModelCrypto.encrypt(plain, key, rnd(12), v);

        check(PersonalModelCrypto.tryInstall(fd).status == PersonalModelCrypto.Status.NEED_FILE, "nothing stored: needs the file");
        PersonalModelCrypto.storeEncrypted(new ByteArrayInputStream(enc), name, fd);
        check(PersonalModelCrypto.tryInstall(fd).status == PersonalModelCrypto.Status.NEED_KEY, "file only: needs the key");

        // wrong key: the key is dropped, the file waits, the old adapter stays
        PersonalModelCrypto.storeKey(new ByteArrayInputStream(keyLine(rnd(32)).getBytes(StandardCharsets.UTF_8)), fd);
        PersonalModelCrypto.Result r = PersonalModelCrypto.tryInstall(fd);
        check(r.status == PersonalModelCrypto.Status.WRONG_KEY, "wrong key reported: " + r);
        check(!PersonalModelCrypto.keyFile(fd).exists() && PersonalModelCrypto.pendingEnc(fd).exists(), "wrong key dropped, file kept");
        check(Arrays.equals(Files.readAllBytes(adapter.toPath()), old), "old adapter kept after a wrong key");

        // a bad key file is refused before it is stored
        try {
            PersonalModelCrypto.storeKey(new ByteArrayInputStream("personal-model-key\tAAAA".getBytes(StandardCharsets.UTF_8)), fd);
            check(false, "short key refused at import");
        } catch (IllegalArgumentException e) { check(!PersonalModelCrypto.keyFile(fd).exists(), "short key refused at import"); }

        // right key: installed, old kept as .prev, key and file deleted, version recorded
        PersonalModelCrypto.storeKey(new ByteArrayInputStream(keyLine(key).getBytes(StandardCharsets.UTF_8)), fd);
        r = PersonalModelCrypto.tryInstall(fd);
        check(r.status == PersonalModelCrypto.Status.INSTALLED && v.equals(r.version) && !r.knownVersion, "installed (unknown version): " + r);
        check(Arrays.equals(Files.readAllBytes(adapter.toPath()), plain), "adapter is the plaintext");
        check(Arrays.equals(Files.readAllBytes(new File(d, PlamoModels.ADAPTER_FILE + ".prev").toPath()), old), "previous adapter kept as .prev");
        check(!PersonalModelCrypto.keyFile(fd).exists() && !PersonalModelCrypto.pendingEnc(fd).exists(), "key and encrypted file deleted");
        check(v.equals(PersonalModelCrypto.installedVersion(fd)), "installed version recorded");
        check(!new File(d, PlamoModels.ADAPTER_FILE + ".dec").exists(), "no temporary file left");

        // a known version whose file does not match its SHA-256: refused, the working adapter stays
        String kv = "20261224-1";
        byte[] key2 = rnd(32);
        byte[] enc2 = PersonalModelCrypto.encrypt(gguf(3000), key2, rnd(12), kv);
        PersonalModelCrypto.storeEncrypted(new ByteArrayInputStream(enc2), PersonalModelCrypto.NAME_PREFIX + kv + PersonalModelCrypto.NAME_SUFFIX, fd);
        PersonalModelCrypto.storeKey(new ByteArrayInputStream(keyLine(key2).getBytes(StandardCharsets.UTF_8)), fd);
        r = PersonalModelCrypto.tryInstall(fd);
        check(r.status == PersonalModelCrypto.Status.CORRUPT, "sha mismatch reported as damaged: " + r);
        check(Arrays.equals(Files.readAllBytes(adapter.toPath()), plain), "working adapter kept after a sha mismatch");
        check(!PersonalModelCrypto.pendingEnc(fd).exists() && PersonalModelCrypto.keyFile(fd).exists(), "damaged file dropped, key kept");

        // plaintext sha check on its own
        File t = new File(d, "t.gguf");
        Files.write(t.toPath(), gguf(10));
        check(PersonalModelCrypto.checkPlain(t, kv, PersonalModelCrypto.known(kv)) != null, "plaintext sha mismatch refused");
        check(PersonalModelCrypto.checkPlain(t, v, null) == null, "unknown version: GGUF accepted");
        Files.write(t.toPath(), rnd(10));
        check(PersonalModelCrypto.checkPlain(t, v, null) != null, "not GGUF refused");
    }

    static void deleteTree(File f) {
        File[] c = f.listFiles();
        if (c != null) for (File x : c) deleteTree(x);
        f.delete();
    }
}
