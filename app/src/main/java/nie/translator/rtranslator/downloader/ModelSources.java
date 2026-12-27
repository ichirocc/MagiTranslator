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
        m.put("Whisper_initializer.onnx", "dbf3281f2399b46527afbf0401a91174596222b79fa4e6646b0f2d49fb397d85");
        m.put("Whisper_encoder.onnx", "0171be36c908738326f70c8a7f58049ba4786a07d7ea79c0e0f9e26550cdfb50");
        m.put("Whisper_decoder.onnx", "704de24c96a812779f3d0d7ed2a47a37b070f44abb0d92ca5e19d31c727718df");
        m.put("Whisper_cache_initializer.onnx", "6e303b22e38ea5a2f6c1e4c29ddbf11b047f77d8e7a99841182e709ee6b2d9d1");
        m.put("Whisper_cache_initializer_batch.onnx", "6da66ede8430347e314a7341fa05481778ac945d5b028106a8340361fdc99986");
        m.put("Whisper_detokenizer.onnx", "713447d18dc0f4cae0759f616aba98a909100185941f80844bf954ef12888e12");
        m.put("NLLB_cache_initializer.onnx", "4150b3cba7db9487a94e3b693f79d0f89772e75d80bffd0e60b06de1b574e3d9");
        m.put("NLLB_decoder.onnx", "86028825495fc34085c7ebb80fb5f0eaa18ac6600f9d4dbc55bc731cc6981159");
        m.put("NLLB_embed_and_lm_head.onnx", "2745a6f932237b8bb0c35ded54987ea3fc455b696215d48d32271c28c785dd50");
        m.put("NLLB_encoder.onnx", "9b25d62f4875e5087ffde53c2794308c07f60f4c77670fc5bbfe308a1ef88cd9");
        m.put("TranslationDictionaries.zip", "250d00e1ae22a6b1e7ea999a5b1dc3746d37e0ef1eba6b884895dc5e7b458477");
        m.put("Mozilla_ja.zip", "7dc89da8423afde983f101e01d14c9739b81dc73bd7750f33ea71ee375cd7e9f");
        m.put("Mozilla_vi.zip", "c6c2dc34448337c3ee61e5d0d10140771323a812b8bc7ea161619c221f3b751f");
        m.put("Madlad.zip", "ec3183e6106182938fe095d8e48057e2412ded278b560c2dc818c72cfedd682d");
        m.put("HY-MT.zip", "15d5dd9b0634fa0daac27fd50a06ec46c940eaadac2409d51361d3aa0ce3aff8");
        m.put("Whisper_ne_v2.zip", "0f510d8a50f177a48e93c946c354dff3a44e41d7f694ec7ae13f320b57c1ec84");
        m.put("Parakeet_ja_v2.zip", "f0d579a332cce9a8fddd723aca6eafe0233d0cd81a3bbee7684dc2cfdc185c85");   //magi.240
        m.put("Parakeet_ja_v3.zip", "b2824ffbc3d5a46f43c6f4606f652dfd261cbae6b29957f57448393c958048d0");   //magi.248: decoder + joint apart
        m.put("Parakeet_ja_v4.zip", "c6253c2e219e400a98fad0adf21e1162457085bcfd46de5f11d8a107a8eb773b");   //magi.269: + CTC head
        m.put("Whisper_ne_v3.zip", "7a0db407d4703b1e96d009ea216a2ec00a46e59405c0befa8fe4d53ade844d10");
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
        //Japanese speech (DeNA parakeet-tdt_ctc-0.6b-ja-dialogue, CC BY 4.0, trained further on words of care work): published by
        //the same repository, its license and sources in the model file
        m.put("Parakeet_ja_v5.zip", new String[]{
                "https://github.com/ichirocc/ColabMagi/releases/download/parakeet-ja-v5/Parakeet_ja_v5.zip",
                "f3c6bfba176a0f7332cc6aded34311de2366be210a350c316b539e9ea283f434"});
        //Vietnamese speech (VietASR, Apache-2.0, trained further on medical talk): published by the same repository, its license
        //and sources in the model file
        m.put("VietASR_v2.zip", new String[]{
                "https://github.com/ichirocc/ColabMagi/releases/download/vietasr-v2/VietASR_v2.zip",
                "18bd53e70e0149fa5d1e31e255b8f7b9faf502bf32664008d3431132bef470fd"});
        //the version before, to go back to: the publisher's files, one for the encoder, the decoder, the joiner and the tokens
        String vi = "https://huggingface.co/zzasdf/viet_iter3_pseudo_label/resolve/e827965a37aab92a4455566fac49c0e80a23afef/";
        m.put("VietASR_encoder.int8.onnx", new String[]{vi + "exp/encoder-epoch-12-avg-8.int8.onnx",
                "b3abdef7a660fea7faf5e076b3c7613b0fc98406707103784d018189bb522124"});
        m.put("VietASR_decoder.int8.onnx", new String[]{vi + "exp/decoder-epoch-12-avg-8.int8.onnx",
                "0cf67da076d09c78b47c39de5fee80cb6608593db8eaf1b6ca9fd0d818220677"});
        m.put("VietASR_joiner.int8.onnx", new String[]{vi + "exp/joiner-epoch-12-avg-8.int8.onnx",
                "38ec49e1c18e4feb0cad4de13e25c83a866cf56f4a66f22e8ff579d591a69a46"});
        m.put("VietASR_tokens.txt", new String[]{vi + "data/Vietnam_bpe_2000_new/tokens.txt",
                "f536d03c2e95ebd2930cf0abec88e823bd17d3c1933da7ae6a82db3b80605e15"});
        //where another person begins to speak (CAM++ of 3D-Speaker, Apache-2.0): the export sherpa-onnx publishes
        m.put("Speaker_campplus_zh_en.onnx", new String[]{
                "https://github.com/k2-fsa/sherpa-onnx/releases/download/speaker-recongition-models/3dspeaker_speech_campplus_sv_zh_en_16k-common_advanced.onnx",
                "53cab20ba8f2eb2f6e2d89ecc18e88ef3222169b61b4419cbc13666744a4574b"});
        DIRECT = Collections.unmodifiableMap(m);
    }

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
