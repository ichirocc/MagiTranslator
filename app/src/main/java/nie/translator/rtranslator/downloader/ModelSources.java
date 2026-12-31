package nie.translator.rtranslator.downloader;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

/**
 * Where MagiTranslator downloads its models from, and the SHA-256 every downloaded file must have.
 *
 * All files are served from this repository's own release (tag {@link #RELEASE_TAG}), not from the
 * upstream author's repositories, so a file changed or removed upstream cannot reach the app.
 * The release is filled by .github/workflows/mirror-models.yml, which copies the upstream files once
 * and refuses any file whose hash differs from models/models.tsv. Keep {@link #SHA256} and
 * models/models.tsv identical (ModelSourcesTest checks it).
 *
 * Pure Java (no Android dependency) so that it can be unit-tested on a PC.
 */
public final class ModelSources {
    private ModelSources() {}

    public static final String RELEASE_TAG = "models-v1";
    public static final String BASE_URL = "https://github.com/ichirocc/MagiTranslator/releases/download/" + RELEASE_TAG + "/";

    /** Download URL of a model file (by file name, e.g. "Madlad.zip"). */
    public static String url(String fileName) {
        return BASE_URL + fileName;
    }

    // file name -> lowercase hex SHA-256 (see models/models.tsv)
    private static final Map<String, String> SHA256;
    static {
        Map<String, String> m = new HashMap<>();
        m.put("NLLB_cache_initializer.onnx", "4150b3cba7db9487a94e3b693f79d0f89772e75d80bffd0e60b06de1b574e3d9");
        m.put("NLLB_decoder.onnx", "86028825495fc34085c7ebb80fb5f0eaa18ac6600f9d4dbc55bc731cc6981159");
        m.put("NLLB_embed_and_lm_head.onnx", "2745a6f932237b8bb0c35ded54987ea3fc455b696215d48d32271c28c785dd50");
        m.put("NLLB_encoder.onnx", "9b25d62f4875e5087ffde53c2794308c07f60f4c77670fc5bbfe308a1ef88cd9");
        m.put("TranslationDictionaries.zip", "250d00e1ae22a6b1e7ea999a5b1dc3746d37e0ef1eba6b884895dc5e7b458477");
        m.put("Mozilla_ja.zip", "7dc89da8423afde983f101e01d14c9739b81dc73bd7750f33ea71ee375cd7e9f");
        m.put("Mozilla_vi.zip", "c6c2dc34448337c3ee61e5d0d10140771323a812b8bc7ea161619c221f3b751f");
        m.put("Madlad.zip", "ec3183e6106182938fe095d8e48057e2412ded278b560c2dc818c72cfedd682d");
        m.put("HY-MT.zip", "15d5dd9b0634fa0daac27fd50a06ec46c940eaadac2409d51361d3aa0ce3aff8");
        m.put("Parakeet_ja_v2.zip", "f0d579a332cce9a8fddd723aca6eafe0233d0cd81a3bbee7684dc2cfdc185c85");   //magi.240
        m.put("Parakeet_ja_v3.zip", "b2824ffbc3d5a46f43c6f4606f652dfd261cbae6b29957f57448393c958048d0");   //magi.248: decoder + joint apart
        m.put("Parakeet_ja_v4.zip", "c6253c2e219e400a98fad0adf21e1162457085bcfd46de5f11d8a107a8eb773b");   //magi.269: + CTC head
        SHA256 = Collections.unmodifiableMap(m);
    }

    public static Map<String, String> expectedHashes() {
        return SHA256;
    }

    // ---- files downloaded directly from their publisher, never mirrored ----
    // PLaMo 3 Translate (PLaMo Community License): redistributing the model obliges the distributor to hand
    // the license to every recipient (Article 4), so this repository does not copy it into its release;
    // the app downloads the publisher's file, pinned by Hugging Face commit and SHA-256 like the others.
    // Not in models/models.tsv (that list is what mirror-models.yml copies).
    private static final Map<String, String[]> DIRECT;   // name -> {url, sha256}
    static {
        Map<String, String[]> m = new HashMap<>();
        m.put("plamo-3-translate-0.8b-Q4_K_M.gguf", new String[]{
                "https://huggingface.co/pfnet/plamo-3-translate-0.8b-GGUF/resolve/7de4409f84a9d70e3a5e87b81e84883d49f77b58/plamo-3-translate-0.8b-Q4_K_M.gguf",
                "70891ec70dc7ab4205745a38307867c2881b99239f20327927633abfe4bc9ec6"});
        m.put("plamo-3-translate-2b-Q4_K_M.gguf", new String[]{
                "https://huggingface.co/pfnet/plamo-3-translate-2b-GGUF/resolve/caf0267797e8a4ae418e7d8c480746be2ea6040c/plamo-3-translate-2b-Q4_K_M.gguf",
                "1ffd9073afcc70e35ccc942428aa2b73d7aa2b9ea779bf504b775369e0276c13"});
        //Nepali speech (AI4Bharat IndicConformer-120M, MIT, trained further): published by the repository that trains and
        //exports it (ColabMagi asr/), its license and sources in the notes of that release
        m.put("Parakeet_ne_v2.zip", new String[]{
                "https://github.com/ichirocc/ColabMagi/releases/download/parakeet-ne-v2/Parakeet_ne_v2.zip",
                "3c49b35f1414f6959679ce454dc3475e432a10fc7538800b0ff967772df348e4"});
        //the same model as published, not trained further (MIT, 8 bit): hears a long number again, which the trained one drops digits of
        m.put("Parakeet_ne_base_v1.zip", new String[]{
                "https://github.com/ichirocc/ColabMagi/releases/download/parakeet-ne-base-v1/Parakeet_ne_base_v1.zip",
                "9056b85841d4be86b29c585fc978c32319c343fb51a1c7c1379c8d4d4e58cbe9"});
        //Japanese speech (DeNA parakeet-tdt_ctc-0.6b-ja-dialogue, CC BY 4.0, trained further on words of care work): published by
        //the same repository, its license and sources in the model file
        m.put("Parakeet_ja_v5.zip", new String[]{
                "https://github.com/ichirocc/ColabMagi/releases/download/parakeet-ja-v5/Parakeet_ja_v5.zip",
                "f3c6bfba176a0f7332cc6aded34311de2366be210a350c316b539e9ea283f434"});
        //Vietnamese speech (VietASR, Apache-2.0, trained further on medical talk and YouTube talk with human subtitles): published
        //by the same repository, its license and sources in the model file. v2 and v3 (vietasr-v2, vietasr-v3) are no longer downloaded
        m.put("VietASR_v4.zip", new String[]{
                "https://github.com/ichirocc/ColabMagi/releases/download/vietasr-v4/VietASR_v4.zip",
                "96cd79396a7204f7fa7de592d0b5de5c49a0154ce9d0bd2b08f008dc5e924041"});
        //where another person begins to speak (CAM++ of 3D-Speaker, Apache-2.0): the export sherpa-onnx publishes
        m.put("Speaker_campplus_zh_en.onnx", new String[]{
                "https://github.com/k2-fsa/sherpa-onnx/releases/download/speaker-recongition-models/3dspeaker_speech_campplus_sv_zh_en_16k-common_advanced.onnx",
                "53cab20ba8f2eb2f6e2d89ecc18e88ef3222169b61b4419cbc13666744a4574b"});
        //the same model compiled for the Tensor G5's TPU, four windows of 1.5 s at once (setting speakerTpu)
        m.put("Speaker_campplus_tpu_g5.tflite", new String[]{
                "https://github.com/ichirocc/ColabMagi/releases/download/tpu-g5-small-2/campplus_b4_fp16_Google_Tensor_G5.tflite",
                "dd9cae7922859ea063d132d854af2f431072950f7d262be17d479fc74bfa6393"});
        //the encoders of the two speech models above compiled for the same TPU (TpuFiles); CC BY 4.0 / MIT as theirs
        m.put("encoder_ja_v5_enc10_w8dq_Google_Tensor_G5.tflite", new String[]{
                "https://github.com/ichirocc/ColabMagi/releases/download/tpu-g5-encja-2/encoder_ja_v5_enc10_w8dq_Google_Tensor_G5.tflite",
                "d9165159d87b30934316a5fd4bbdd089346ddf8829ab66bea23d99bf684dcc32"});
        m.put("encoder_ne_v2_enc10_Google_Tensor_G5.tflite", new String[]{
                "https://github.com/ichirocc/ColabMagi/releases/download/tpu-g5-hearing-4/encoder_ne_v2_enc10_Google_Tensor_G5.tflite",
                "468b842d4c377643ae06aac0d8a6f34f258da984e790cf89dd69509763f823a0"});
        //the lines of a photo read a second time (setting photoSecond): PP-OCRv5's recognition model (PaddleOCR, Apache-2.0)
        //compiled for the same TPU, and the letters it gives
        m.put("Photo_rec_tpu_g5.tflite", new String[]{
                "https://github.com/ichirocc/ColabMagi/releases/download/tpu-g5-small-2/rec_48x320_fp32_Google_Tensor_G5.tflite",
                "5508c5885b82ba161328f215427363cbcf43fe45072dc189632e83e82f037677"});
        m.put("Photo_rec_signs.json", new String[]{
                "https://github.com/ichirocc/ColabMagi/releases/download/tpu-g5-ocr-2/signs.json",
                "ac66577572f6cc86e3ed7f54d3159ce7d9cb088df753bde6671ed063489e2ba7"});
        DIRECT = Collections.unmodifiableMap(m);
    }

    /** bytes of an encoder for the TPU */
    public static long tpuSize(String fileName) { return fileName.startsWith("encoder_ja_") ? 609_223_536L : 235_016_672L; }

    /** Publisher URL (pinned revision) of a file that is not mirrored, or null. */
    public static String directUrl(String fileName) {
        String[] d = DIRECT.get(fileName);
        return d == null ? null : d[0];
    }

    /** Where the app downloads {@code fileName}: the publisher's pinned URL for a direct file (PLaMo), the mirror otherwise. */
    public static String downloadUrl(String fileName) {
        String direct = directUrl(fileName);
        return direct != null ? direct : url(fileName);
    }

    /** Expected SHA-256 of a model file, or null when the file is not a known model file. */
    public static String expectedSha256(String fileName) {
        String h = SHA256.get(fileName);
        if (h != null) return h;
        String[] d = DIRECT.get(fileName);
        return d == null ? null : d[1];
    }

    /**
     * True when the file has the expected hash. A name without a pinned hash is rejected: every file
     * the app downloads must be listed, so a new download cannot silently skip the check.
     */
    public static boolean verify(File file, String fileName) throws IOException {
        String expected = expectedSha256(fileName);
        return expected != null && expected.equals(sha256(file));
    }

    public static String sha256(File file) throws IOException {
        MessageDigest md;
        try {
            md = MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IOException(e);
        }
        byte[] buf = new byte[1 << 20];
        try (InputStream in = new FileInputStream(file)) {
            int n;
            while ((n = in.read(buf)) > 0) md.update(buf, 0, n);
        }
        StringBuilder sb = new StringBuilder();
        for (byte b : md.digest()) sb.append(String.format("%02x", b));
        return sb.toString();
    }
}
