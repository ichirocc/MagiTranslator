package nie.translator.rtranslator.bigtr.keeper;

import android.content.Context;
import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;

import java.nio.charset.StandardCharsets;
import java.security.KeyStore;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/** The user's Kaggle name and key, typed in by the user: the key is kept encrypted by a key of the Android Keystore
 *  that never leaves the device. Neither is written to a log. */
public final class KaggleKey {
    private KaggleKey() {}

    private static final String PREFS = "bigtr_kaggle", USER = "user", IV = "iv", CT = "ct", ALIAS = "bigtr_kaggle_key";

    private static SharedPreferences prefs(Context c) { return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE); }

    public static boolean stored(Context c) { return prefs(c).contains(CT) && !user(c).isEmpty(); }

    public static String user(Context c) { return prefs(c).getString(USER, ""); }

    public static void store(Context c, String user, String key) throws Exception {
        Cipher ci = Cipher.getInstance("AES/GCM/NoPadding");
        ci.init(Cipher.ENCRYPT_MODE, secret(true));
        byte[] ct = ci.doFinal(key.getBytes(StandardCharsets.UTF_8));
        prefs(c).edit().putString(USER, user).putString(IV, Base64.encodeToString(ci.getIV(), Base64.NO_WRAP))
                .putString(CT, Base64.encodeToString(ct, Base64.NO_WRAP)).apply();
    }

    /** null: none stored, or it cannot be read any more (the device's key is gone) */
    public static String key(Context c) {
        try {
            SharedPreferences p = prefs(c);
            String iv = p.getString(IV, null), ct = p.getString(CT, null);
            SecretKey k = secret(false);
            if (iv == null || ct == null || k == null) return null;
            Cipher ci = Cipher.getInstance("AES/GCM/NoPadding");
            ci.init(Cipher.DECRYPT_MODE, k, new GCMParameterSpec(128, Base64.decode(iv, Base64.NO_WRAP)));
            return new String(ci.doFinal(Base64.decode(ct, Base64.NO_WRAP)), StandardCharsets.UTF_8);
        } catch (Exception e) {
            return null;
        }
    }

    public static void forget(Context c) {
        prefs(c).edit().clear().apply();
        try {
            KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
            ks.load(null);
            ks.deleteEntry(ALIAS);
        } catch (Exception ignored) { }
    }

    private static SecretKey secret(boolean make) throws Exception {
        KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
        ks.load(null);
        if (ks.containsAlias(ALIAS)) return (SecretKey) ks.getKey(ALIAS, null);
        if (!make) return null;
        KeyGenerator g = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
        g.init(new KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build());
        return g.generateKey();
    }
}
