package nie.translator.rtranslator.tools;

import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.security.SecureRandom;
import java.util.Arrays;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/** The key of a folder of encrypted files, kept beside them, itself encrypted by a key that never leaves the Android Keystore. */
final class KeystoreFileKey {
    private static final String FILE = "key";
    private static final int NONCE = 12;

    private KeystoreFileKey() {}

    static boolean exists(File dir) { return new File(dir, FILE).exists(); }

    /** a new key, written into the folder */
    static SecretKey make(File dir, String alias) throws IOException, GeneralSecurityException {
        byte[] key = new byte[32];
        new SecureRandom().nextBytes(key);
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        c.init(Cipher.ENCRYPT_MODE, keystoreKey(alias));
        byte[] body = c.doFinal(key), nonce = c.getIV();
        byte[] all = Arrays.copyOf(nonce, nonce.length + body.length);
        System.arraycopy(body, 0, all, nonce.length, body.length);
        Files.write(new File(dir, FILE).toPath(), all);
        return new SecretKeySpec(key, "AES");
    }

    static SecretKey read(File dir, String alias) throws IOException, GeneralSecurityException {
        byte[] all = Files.readAllBytes(new File(dir, FILE).toPath());
        if (all.length < NONCE) throw new IOException("cut short");
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        c.init(Cipher.DECRYPT_MODE, keystoreKey(alias), new GCMParameterSpec(128, all, 0, NONCE));
        return new SecretKeySpec(c.doFinal(all, NONCE, all.length - NONCE), "AES");
    }

    private static SecretKey keystoreKey(String alias) throws GeneralSecurityException, IOException {
        KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
        ks.load(null);
        SecretKey k = (SecretKey) ks.getKey(alias, null);
        if (k != null) return k;
        //usable while the phone is locked: files are written then
        KeyGenerator g = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
        g.init(new KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256).build());
        return g.generateKey();
    }
}
