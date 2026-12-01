import ai.onnxruntime.*;
import java.io.*;
import java.lang.reflect.*;
import java.nio.*;
import java.util.*;

/** Host test of the drop-in ai.onnxruntime package: runs models through the
 *  Java API and compares outputs with arm64 onnxruntime dumps (dump format of
 *  tools/ort_dump_arm). Also exercises the reflective calls RTranslator makes. */
public class OrtShimTest {
    static Map<String, Object[]> readDump(String p) throws IOException {
        DataInputStream in = new DataInputStream(new BufferedInputStream(new FileInputStream(p)));
        Map<String, Object[]> m = new LinkedHashMap<>();
        byte[] b4 = new byte[4], b8 = new byte[8];
        while (in.available() > 0) {
            in.readFully(b4); int nl = ByteBuffer.wrap(b4).order(ByteOrder.LITTLE_ENDIAN).getInt();
            byte[] nb = new byte[nl]; in.readFully(nb);
            in.readFully(b4); int code = ByteBuffer.wrap(b4).order(ByteOrder.LITTLE_ENDIAN).getInt();
            in.readFully(b4); int nd = ByteBuffer.wrap(b4).order(ByteOrder.LITTLE_ENDIAN).getInt();
            long[] shape = new long[nd]; long n = 1;
            for (int i = 0; i < nd; i++) { in.readFully(b8); shape[i] = ByteBuffer.wrap(b8).order(ByteOrder.LITTLE_ENDIAN).getLong(); n *= shape[i]; }
            int es = code == 1 || code == 6 ? 4 : code == 7 ? 8 : 1;
            byte[] data = new byte[(int) (n * es)]; in.readFully(data);
            m.put(new String(nb, "UTF-8"), new Object[]{code, shape, data});
        }
        return m;
    }

    static OnnxTensor tensor(OrtEnvironment env, Object[] v) throws OrtException {
        int code = (Integer) v[0]; long[] shape = (long[]) v[1]; byte[] d = (byte[]) v[2];
        ByteBuffer bb = ByteBuffer.wrap(d).order(ByteOrder.LITTLE_ENDIAN);
        switch (code) {
            case 1: return OnnxTensor.createTensor(env, bb.asFloatBuffer(), shape);
            case 7: return OnnxTensor.createTensor(env, bb.asLongBuffer(), shape);
            case 6: return OnnxTensor.createTensor(env, bb.asIntBuffer(), shape);
            case 9: { ByteBuffer dir = ByteBuffer.allocateDirect(d.length); dir.put(d); dir.clear(); return OnnxTensor.createTensor(env, dir, shape, OnnxJavaType.BOOL); }
            default: throw new RuntimeException("code " + code);
        }
    }

    public static void main(String[] a) throws Exception {
        OrtEnvironment env = OrtEnvironment.getEnvironment();
        int fails = 0;
        for (int k = 0; k + 1 < a.length; k += 2) {
            Map<String, Object[]> dump = readDump(a[k + 1]);
            try (OrtSession.SessionOptions so = new OrtSession.SessionOptions()) {
                so.setOptimizationLevel(OrtSession.SessionOptions.OptLevel.EXTENDED_OPT);
                OrtSession s = env.createSession(a[k], so);
                Map<String, OnnxTensor> in = new HashMap<>();
                for (Map.Entry<String, Object[]> e : dump.entrySet())
                    if (e.getKey().startsWith("@in:")) in.put(e.getKey().substring(4), tensor(env, e.getValue()));
                try (OrtSession.Result r = s.run(in)) {
                    int same = 0, diff = 0;
                    for (Map.Entry<String, OnnxValue> e : r) {
                        Object[] ref = dump.get(e.getKey());
                        if (ref == null) continue;
                        Method gb = e.getValue().getClass().getDeclaredMethod("getBuffer");   // as CacheContainerNative does
                        gb.setAccessible(true);
                        ByteBuffer buf = ((ByteBuffer) gb.invoke(e.getValue())).duplicate();
                        byte[] got = new byte[((byte[]) ref[2]).length]; buf.clear(); buf.get(got);
                        if (Arrays.equals(got, (byte[]) ref[2]) && Arrays.equals(((OnnxTensor) e.getValue()).getInfo().getShape(), (long[]) ref[1])) same++; else diff++;
                    }
                    System.out.println(new File(a[k]).getName() + ": " + same + " outputs identical to arm64 ORT, " + diff + " different");
                    if (diff > 0 || same == 0) fails++;
                    // getValue() and the reflective Result constructor
                    OnnxValue first = r.get(0);
                    Object v = first.getValue();
                    Constructor<OrtSession.Result> c = OrtSession.Result.class.getDeclaredConstructor(String[].class, OnnxValue[].class, boolean[].class);
                    c.setAccessible(true);
                    OrtSession.Result rr = c.newInstance(new String[]{"x"}, new OnnxValue[]{first}, new boolean[]{false});
                    if (!rr.get("x").isPresent() || v == null) { System.out.println("reflection/getValue FAILED"); fails++; }
                }
                s.close();
            }
        }
        fails += chainTest(env, a);
        if (System.getenv("WH_CI") != null) fails += whisperCacheTest(env, System.getenv("WH_CI"), System.getenv("WH_CI_IN"), System.getenv("WH_DEC"));
        System.out.println(fails == 0 ? "ALL OK" : ("FAILURES: " + fails));
        System.exit(fails == 0 ? 0 : 1);
    }

    /** Decoder loop as the app runs it: each step's present.* outputs are the next step's past_key_values.*
     *  inputs. Passed as native handles (no copy through Java) and, for comparison, copied into Java first:
     *  the outputs must be identical. Prints both times. */
    static int chainTest(OrtEnvironment env, String[] a) throws Exception {
        int fails = 0;
        for (int k = 0; k + 1 < a.length; k += 2) {
            if (!new File(a[k]).getName().contains("decoder")) continue;
            Map<String, Object[]> dump = readDump(a[k + 1]);
            OrtSession s = env.createSession(a[k], new OrtSession.SessionOptions());
            Map<String, OnnxTensor> first = new HashMap<>();
            for (Map.Entry<String, Object[]> e : dump.entrySet())
                if (e.getKey().startsWith("@in:")) first.put(e.getKey().substring(4), tensor(env, e.getValue()));
            byte[][] last = new byte[2][];
            long[] ms = new long[2];
            for (int mode = 0; mode < 2; mode++) {   // 0: native handles, 1: copied through Java
                Map<String, OnnxTensor> in = new HashMap<>(first);
                OrtSession.Result prev = null;
                long t0 = System.nanoTime();
                for (int step = 0; step < 4; step++) {
                    OrtSession.Result r = s.run(in);
                    Map<String, OnnxTensor> next = new HashMap<>(in);
                    for (Map.Entry<String, OnnxValue> e : r) {
                        String n = e.getKey();
                        if (!n.startsWith("present")) continue;
                        String past = "past_key_values" + n.substring("present".length());
                        if (!in.containsKey(past)) continue;
                        OnnxTensor t = (OnnxTensor) e.getValue();
                        if (mode == 1) {   // materialise in Java, then pass a Java copy
                            ByteBuffer b = t.getByteBuffer();
                            t = OnnxTensor.createTensor(env, b.asFloatBuffer(), t.getInfo().getShape());
                        }
                        next.put(past, t);
                    }
                    if (prev != null) prev.close();
                    prev = r;
                    in = next;
                }
                ms[mode] = (System.nanoTime() - t0) / 1_000_000;
                ByteBuffer out = ((OnnxTensor) prev.get(0)).getByteBuffer();
                last[mode] = new byte[out.remaining()];
                out.get(last[mode]);
                prev.close();
            }
            boolean same = Arrays.equals(last[0], last[1]);
            System.out.println(new File(a[k]).getName() + " 4-step chain: native handles " + ms[0] + " ms, through Java " + ms[1] + " ms, identical: " + same);
            if (!same) fails++;
            s.close();
        }
        return fails;
    }

    /** The app's Whisper decoding: the cache initializer's encoder keys/values (12 layers x 1500 frames, 110 MB)
     *  go into every decoder step. Native handles vs copies through Java: same outputs, times printed. */
    static int whisperCacheTest(OrtEnvironment env, String ciModel, String ciIn, String decModel) throws Exception {
        OrtSession ci = env.createSession(ciModel, new OrtSession.SessionOptions());
        OrtSession dec = env.createSession(decModel, new OrtSession.SessionOptions());
        Map<String, OnnxTensor> ciInputs = new HashMap<>();
        for (Map.Entry<String, Object[]> e : readDump(ciIn).entrySet()) {
            String k = e.getKey().startsWith("@in:") ? e.getKey().substring(4) : e.getKey();
            if (ci.getInputNames().contains(k)) ciInputs.put(k, tensor(env, e.getValue()));
        }
        byte[][] last = new byte[2][];
        long[] ms = new long[2];
        for (int mode = 0; mode < 2; mode++) {
            OrtSession.Result cache = ci.run(ciInputs);
            Map<String, OnnxTensor> enc = new HashMap<>();
            for (int i = 0; i < 12; i++) for (String kv : new String[]{"key", "value"}) {
                OnnxTensor t = (OnnxTensor) cache.get("present." + i + ".encoder." + kv).get();
                if (mode == 1) t = OnnxTensor.createTensor(env, t.getByteBuffer().asFloatBuffer(), t.getInfo().getShape());
                enc.put("past_key_values." + i + ".encoder." + kv, t);
            }
            long t0 = System.nanoTime();
            OrtSession.Result r = null;
            int[] ids = {50258, 50259, 50359, 50363};
            for (int step = 0; step < ids.length; step++) {
                Map<String, OnnxTensor> in = new HashMap<>(enc);
                in.put("input_ids", OnnxTensor.createTensor(env, java.nio.LongBuffer.wrap(new long[]{ids[step]}), new long[]{1, 1}));
                for (int i = 0; i < 12; i++) for (String kv : new String[]{"key", "value"}) {
                    String n = "past_key_values." + i + ".decoder." + kv;
                    in.put(n, r == null ? OnnxTensor.createTensor(env, java.nio.FloatBuffer.allocate(0), new long[]{1, 12, 0, 64})
                                        : (OnnxTensor) r.get("present." + i + ".decoder." + kv).get());
                }
                OrtSession.Result nr = dec.run(in);
                if (r != null) r.close();
                r = nr;
            }
            ms[mode] = (System.nanoTime() - t0) / 1_000_000;
            ByteBuffer out = ((OnnxTensor) r.get(0)).getByteBuffer();
            last[mode] = new byte[out.remaining()];
            out.get(last[mode]);
            r.close();
            cache.close();
        }
        boolean same = Arrays.equals(last[0], last[1]);
        System.out.println("Whisper 4 decoder steps with the encoder cache: native handles " + ms[0] + " ms, through Java " + ms[1] + " ms, identical: " + same);
        return same ? 0 : 1;
    }
}
