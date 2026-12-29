package nie.translator.rtranslator.plamo.tpu;

import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * The adapter (a llama.cpp LoRA GGUF, the file PlamoEngine.setAdapter takes) as the extra inputs of the TPU model
 * set exported with tools/tpu/export_lora_inputs.py: {@code lora_a_{layer}_{qkv|o|gu|down}} [rank][in] and
 * {@code lora_b_...} [out][rank], row-major, B already times alpha / rank. All zeros = no adapter. A model made for a
 * higher rank takes a smaller adapter with the ranks it lacks as zeros: the product B x A is the same.
 */
public final class LoraInputs {
    private static final String[][] GROUPS = {{"attn_qkv", "qkv"}, {"attn_output", "o"}, {"ffn_up", "gu"}, {"ffn_down", "down"}};
    private static final int F32 = 0, F16 = 1;

    private LoraInputs() { }

    /**
     * input name -> values; throws when the file is not such an adapter
     * @param wanted the number of values the model takes for an input name, 0: it has no such input
     */
    public static Map<String, float[]> read(File gguf, java.util.function.ToIntFunction<String> wanted) throws IOException {
        try (RandomAccessFile f = new RandomAccessFile(gguf, "r")) {
            ByteBuffer b = f.getChannel().map(FileChannel.MapMode.READ_ONLY, 0, f.length()).order(ByteOrder.LITTLE_ENDIAN);
            if (b.getInt() != 0x46554747) throw new IOException("not a GGUF file");
            int version = b.getInt();
            if (version < 2) throw new IOException("GGUF version " + version);
            long tensors = b.getLong(), fields = b.getLong();
            float alpha = Float.NaN;
            long align = 32;
            for (long i = 0; i < fields; i++) {
                String key = string(b);
                int type = b.getInt();
                if (key.equals("adapter.lora.alpha") && type == 6) alpha = b.getFloat();
                else if (key.equals("general.alignment") && type == 4) align = b.getInt() & 0xffffffffL;
                else skip(b, type);
            }
            if (Float.isNaN(alpha)) throw new IOException("no adapter.lora.alpha");
            String[] names = new String[(int) tensors];
            int[][] dims = new int[(int) tensors][];
            int[] types = new int[(int) tensors];
            long[] offsets = new long[(int) tensors];
            for (int i = 0; i < tensors; i++) {
                names[i] = string(b);
                dims[i] = new int[b.getInt()];
                for (int d = 0; d < dims[i].length; d++) dims[i][d] = (int) b.getLong();
                types[i] = b.getInt();
                offsets[i] = b.getLong();
            }
            long data = (b.position() + align - 1) / align * align;
            Map<String, float[]> out = new LinkedHashMap<>();
            for (int i = 0; i < tensors; i++) {
                String name = inputName(names[i]);
                if (name == null) continue;
                if (dims[i].length != 2) throw new IOException(names[i] + ": not a matrix");
                boolean a = name.startsWith("lora_a_");
                int rank = a ? dims[i][1] : dims[i][0];   // GGUF lists dimensions last first: A = [in, rank], B = [rank, out]
                float scale = a ? 1f : alpha / rank;
                int n = dims[i][0] * dims[i][1];
                float[] v = new float[n];
                b.position((int) (data + offsets[i]));
                if (types[i] == F32) for (int j = 0; j < n; j++) v[j] = b.getFloat() * scale;
                else if (types[i] == F16) for (int j = 0; j < n; j++) v[j] = half(b.getShort()) * scale;
                else throw new IOException(names[i] + ": tensor type " + types[i]);
                out.put(name, widened(v, a, rank, wanted.applyAsInt(name)));
            }
            if (out.isEmpty()) throw new IOException("no LoRA tensors");
            for (String k : out.keySet()) if (!out.containsKey(k.startsWith("lora_a_") ? "lora_b_" + k.substring(7) : "lora_a_" + k.substring(7))) throw new IOException(k + " has no pair");
            return out;
        }
    }

    /** {@code v} with zeros for the ranks up to those of an input of {@code want} values; as it is when that is no higher rank */
    static float[] widened(float[] v, boolean a, int rank, int want) {
        int other = v.length / rank;
        if (want <= v.length || want % other != 0) return v;
        if (a) return java.util.Arrays.copyOf(v, want);   // [rank][in]: rows of zeros
        int wide = want / other;
        float[] out = new float[want];   // [out][rank]: every row longer
        for (int o = 0; o < other; o++) System.arraycopy(v, o * rank, out, o * wide, rank);
        return out;
    }

    /** the names of the model's adapter inputs, all of them */
    static java.util.List<String> names(int layers) {
        java.util.List<String> out = new java.util.ArrayList<>();
        for (int l = 0; l < layers; l++) for (String[] g : GROUPS) for (String m : new String[]{"lora_a_", "lora_b_"}) out.add(m + l + "_" + g[1]);
        return out;
    }

    /** "blk.3.attn_qkv.weight.lora_a" -> "lora_a_3_qkv"; null for any other tensor */
    static String inputName(String tensor) {
        String[] p = tensor.split("\\.");
        if (p.length != 5 || !p[0].equals("blk") || !p[3].equals("weight") || !(p[4].equals("lora_a") || p[4].equals("lora_b"))) return null;
        for (String[] g : GROUPS) if (g[0].equals(p[2])) return p[4] + "_" + p[1] + "_" + g[1];
        return null;
    }

    /** IEEE half -> float */
    static float half(short h) {
        int s = (h >> 15) & 1, e = (h >> 10) & 0x1f, m = h & 0x3ff;
        float v;
        if (e == 0) v = m * (1f / (1 << 24));
        else if (e == 31) v = m == 0 ? Float.POSITIVE_INFINITY : Float.NaN;
        else v = Float.intBitsToFloat(((e + 112) << 23) | (m << 13));
        return s == 0 ? v : -v;
    }

    private static String string(ByteBuffer b) {
        byte[] s = new byte[(int) b.getLong()];
        b.get(s);
        return new String(s, StandardCharsets.UTF_8);
    }

    private static final int[] SIZE = {1, 1, 2, 2, 4, 4, 4, 1, -1, -1, 8, 8, 8};

    private static void skip(ByteBuffer b, int type) throws IOException {
        if (type < 0 || type >= SIZE.length) throw new IOException("GGUF value type " + type);
        if (type == 8) { long n = b.getLong(); b.position((int) (b.position() + n)); return; }
        if (type == 9) {
            int of = b.getInt();
            long n = b.getLong();
            if (of == 8 || of == 9) { for (long i = 0; i < n; i++) skip(b, of); return; }
            if (of < 0 || of >= SIZE.length) throw new IOException("GGUF array type " + of);
            b.position((int) (b.position() + n * SIZE[of]));
            return;
        }
        b.position(b.position() + SIZE[type]);
    }
}
