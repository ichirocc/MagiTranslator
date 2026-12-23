package nie.translator.rtranslator.voice_translation.neural_networks.voice;

import android.content.Context;

import androidx.annotation.Nullable;

import java.io.File;

import ai.onnxruntime.OrtEnvironment;

/**
 * Nepali speech recognition with a model of the same file form as Parakeet ja (files/Parakeet_ne/), decoded by the same
 * native code (rtranslator-native src/parakeet.rs): the Nepali part of AI4Bharat's IndicConformer-120M (MIT), trained
 * further on care words and on writing nothing for Japanese speech and noise (ColabMagi, asr/). A plain transducer with
 * 40 ms frames: no duration outputs.
 *
 * Used for Nepali parts in place of the Nepali Whisper (files/Whisper_ne/) once it is downloaded and the setting is on.
 * Off, not downloaded or not loadable: the Nepali Whisper as before. Which language a two-language part is in is still
 * decided by the built-in Whisper.
 */
final class ParakeetNe {
    static final String TAG = "parakeet_ne";
    /** setting (on by default): Nepali parts are recognised by this model once it is downloaded */
    static final String KEY = "parakeetNe";
    static final String DIR = "Parakeet_ne";
    static final String[] FILES = {"encoder.int8.onnx", "decoder.int8.onnx", "joint.int8.onnx", "vocab.txt", "mel_fb.bin",
            "window.bin", "config.json"};

    private ParakeetNe() {}

    static File dir(Context c) {
        return new File(c.getFilesDir(), DIR);
    }

    /** whether the model is downloaded (all files, no unpack in progress) */
    static boolean installed(File d) {
        if (new File(d, nie.translator.rtranslator.downloader.Downloader.UNPACKING).exists()) return false;
        for (String f : FILES) if (!new File(d, f).isFile()) return false;
        return true;
    }

    static boolean enabled(Context c) {
        return androidx.preference.PreferenceManager.getDefaultSharedPreferences(c).getBoolean(KEY, true) && installed(dir(c));
    }

    @Nullable
    static ParakeetJa load(Context c, OrtEnvironment env) {
        return ParakeetJa.loadNative(dir(c), TAG, env);
    }
}
