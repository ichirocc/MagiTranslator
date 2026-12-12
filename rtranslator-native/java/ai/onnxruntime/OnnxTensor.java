package ai.onnxruntime;

import java.lang.reflect.Array;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;
import java.nio.LongBuffer;

/**
 * Drop-in replacement of onnxruntime's OnnxTensor. Numeric data lives in a
 * direct little-endian ByteBuffer (returned by the private getBuffer(), which
 * RTranslator's CacheContainerNative calls reflectively); a direct buffer
 * passed to createTensor is wrapped without copying, like onnxruntime does.
 */
public class OnnxTensor extends OnnxTensorLike {
    private ByteBuffer buffer;            // numeric tensors (null while the data is native only)
    private final String[] strings;       // string tensors
    private final long[] shape;
    private final OnnxJavaType type;

    OnnxTensor(ByteBuffer buffer, String[] strings, long[] shape, OnnxJavaType type) {
        this.buffer = buffer;
        this.strings = strings;
        this.shape = shape.clone();
        this.type = type;
    }

    // A run's numeric output stays in native memory: passed to the next run as a handle (no copy through Java:
    // Whisper's encoder cache is 110 MB a decoder step) and copied here only when Java reads it. After that the
    // Java buffer is the data (CacheContainerNative writes into getBuffer() in place).
    private static final java.lang.ref.Cleaner CLEANER = java.lang.ref.Cleaner.create();
    private static final class Free implements Runnable {
        private long h;
        Free(long h) { this.h = h; }
        @Override public synchronized void run() { if (h != 0) { nativeFree(h); h = 0; } }
    }
    private Free free;
    private java.lang.ref.Cleaner.Cleanable cleanable;

    static OnnxTensor nativeTensor(long handle, long[] shape, OnnxJavaType type) {
        OnnxTensor t = new OnnxTensor(null, null, shape, type);
        t.free = new Free(handle);
        t.cleanable = CLEANER.register(t, t.free);
        return t;
    }

    /** the native handle while the data has not been read into Java, else 0 */
    synchronized long nativeHandle() { return buffer == null && free != null ? free.h : 0; }

    private synchronized ByteBuffer data() {
        if (buffer == null && free != null && free.h != 0) {
            byte[] b = nativeBytes(free.h);
            ByteBuffer d = ByteBuffer.allocateDirect(b.length).order(ByteOrder.LITTLE_ENDIAN);
            d.put(b);
            d.clear();
            buffer = d;
            cleanable.clean();   // the Java copy is the data from now on
        }
        return buffer;
    }

    private static native byte[] nativeBytes(long handle);
    private static native void nativeFree(long handle);
    private static native int nativeArgmaxLastRow(long handle, int row);

    /** magi.290: index of the largest value in the last row of a float tensor (a decoder step's logits), read in place
     *  while the data is native (no copy into Java); same rule as Utils.getIndexOfLargest. -1 when not float */
    public synchronized int argmaxLastRow() {
        if (type != OnnxJavaType.FLOAT || shape.length == 0) return -1;
        int row = (int) shape[shape.length - 1];
        if (buffer == null && free != null && free.h != 0) return nativeArgmaxLastRow(free.h, row);
        ByteBuffer d = data();
        int n = d.capacity() / 4;
        if (row <= 0 || n < row) return -1;
        int best = 0;
        float largest = -Float.MAX_VALUE;
        for (int i = 0; i < row; i++) {
            float x = d.getFloat((n - row + i) * 4);
            if (x > largest) { best = i; largest = x; }
        }
        return best;
    }

    private static long elements(long[] shape) {
        long n = 1;
        for (long d : shape) n *= d;
        return n;
    }

    private static ByteBuffer alloc(long n, int size) {
        return ByteBuffer.allocateDirect((int) (n * size)).order(ByteOrder.LITTLE_ENDIAN);
    }

    public static OnnxTensor createTensor(OrtEnvironment env, FloatBuffer data, long[] shape) throws OrtException {
        long n = elements(shape);
        ByteBuffer b = alloc(n, 4);
        FloatBuffer d = data.duplicate();
        for (int i = 0; i < n; i++) b.putFloat(i * 4, d.get(d.position() + i));
        return new OnnxTensor(b, null, shape, OnnxJavaType.FLOAT);
    }

    public static OnnxTensor createTensor(OrtEnvironment env, LongBuffer data, long[] shape) throws OrtException {
        long n = elements(shape);
        ByteBuffer b = alloc(n, 8);
        LongBuffer d = data.duplicate();
        for (int i = 0; i < n; i++) b.putLong(i * 8, d.get(d.position() + i));
        return new OnnxTensor(b, null, shape, OnnxJavaType.INT64);
    }

    public static OnnxTensor createTensor(OrtEnvironment env, IntBuffer data, long[] shape) throws OrtException {
        long n = elements(shape);
        ByteBuffer b = alloc(n, 4);
        IntBuffer d = data.duplicate();
        for (int i = 0; i < n; i++) b.putInt(i * 4, d.get(d.position() + i));
        return new OnnxTensor(b, null, shape, OnnxJavaType.INT32);
    }

    public static OnnxTensor createTensor(OrtEnvironment env, ByteBuffer data, long[] shape) throws OrtException {
        return createTensor(env, data, shape, OnnxJavaType.UINT8);
    }

    public static OnnxTensor createTensor(OrtEnvironment env, ByteBuffer data, long[] shape, OnnxJavaType type) throws OrtException {
        long bytes = elements(shape) * type.size;
        ByteBuffer b;
        if (data.isDirect() && data.order() == ByteOrder.LITTLE_ENDIAN || data.isDirect() && type.size == 1) {
            b = data.slice().order(ByteOrder.LITTLE_ENDIAN);   // no copy, like onnxruntime
        } else {
            b = alloc(elements(shape), type.size);
            ByteBuffer d = data.duplicate().order(data.order());
            for (int i = 0; i < bytes; i++) b.put(i, d.get(d.position() + i));
        }
        if (b.capacity() < bytes) throw new OrtException("buffer too small for shape");
        return new OnnxTensor(b, null, shape, type);
    }

    /** Creates a tensor from a (multi-dimensional) Java array or a scalar. */
    public static OnnxTensor createTensor(OrtEnvironment env, Object data) throws OrtException {
        java.util.ArrayList<Long> dims = new java.util.ArrayList<>();
        Object o = data;
        while (o != null && o.getClass().isArray() && o.getClass().getComponentType() != null) {
            int len = Array.getLength(o);
            dims.add((long) len);
            if (!o.getClass().getComponentType().isArray()) break;
            o = len > 0 ? Array.get(o, 0) : null;
        }
        long[] shape = new long[dims.size()];
        for (int i = 0; i < shape.length; i++) shape[i] = dims.get(i);
        Class<?> leaf = data.getClass();
        while (leaf.isArray()) leaf = leaf.getComponentType();
        if (leaf == String.class) {
            String[] s = new String[(int) elements(shape)];
            fill(data, s, new int[]{0});
            return new OnnxTensor(null, s, shape, OnnxJavaType.STRING);
        }
        OnnxJavaType t = leaf == float.class || leaf == Float.class ? OnnxJavaType.FLOAT
                : leaf == long.class || leaf == Long.class ? OnnxJavaType.INT64
                : leaf == int.class || leaf == Integer.class ? OnnxJavaType.INT32
                : leaf == boolean.class || leaf == Boolean.class ? OnnxJavaType.BOOL
                : leaf == byte.class || leaf == Byte.class ? OnnxJavaType.INT8 : null;
        if (t == null) throw new OrtException("unsupported array type " + leaf);
        ByteBuffer b = alloc(elements(shape), t.size);
        put(data, b, t);
        return new OnnxTensor(b, null, shape, t);
    }

    private static void fill(Object o, String[] out, int[] pos) {
        if (o instanceof String) { out[pos[0]++] = (String) o; return; }
        for (int i = 0; i < Array.getLength(o); i++) fill(Array.get(o, i), out, pos);
    }

    private static void put(Object o, ByteBuffer b, OnnxJavaType t) {
        if (!o.getClass().isArray()) {
            switch (t) {
                case FLOAT: b.putFloat((Float) o); break;
                case INT64: b.putLong((Long) o); break;
                case INT32: b.putInt((Integer) o); break;
                case BOOL: b.put((byte) (((Boolean) o) ? 1 : 0)); break;
                default: b.put((Byte) o);
            }
            return;
        }
        if (o instanceof float[]) { for (float v : (float[]) o) b.putFloat(v); return; }
        if (o instanceof long[]) { for (long v : (long[]) o) b.putLong(v); return; }
        if (o instanceof int[]) { for (int v : (int[]) o) b.putInt(v); return; }
        if (o instanceof boolean[]) { for (boolean v : (boolean[]) o) b.put((byte) (v ? 1 : 0)); return; }
        if (o instanceof byte[]) { b.put((byte[]) o); return; }
        for (int i = 0; i < Array.getLength(o); i++) put(Array.get(o, i), b, t);
    }

    @SuppressWarnings("unused")
    private ByteBuffer getBuffer() { return data(); }

    public ByteBuffer getByteBuffer() { return copy(); }
    public FloatBuffer getFloatBuffer() { return type == OnnxJavaType.FLOAT ? copy().asFloatBuffer() : null; }
    public LongBuffer getLongBuffer() { return type == OnnxJavaType.INT64 ? copy().asLongBuffer() : null; }
    public IntBuffer getIntBuffer() { return type == OnnxJavaType.INT32 ? copy().asIntBuffer() : null; }

    private ByteBuffer copy() {
        ByteBuffer src = data();
        ByteBuffer c = ByteBuffer.allocate(src.capacity()).order(ByteOrder.LITTLE_ENDIAN);
        ByteBuffer d = src.duplicate();
        d.clear();
        c.put(d);
        c.flip();
        return c;
    }

    public TensorInfo getInfo() { return new TensorInfo(shape, type); }
    long[] shape() { return shape; }
    OnnxJavaType type() { return type; }
    String[] strings() { return strings; }

    byte[] bytes() {
        int n = (int) (elements(shape) * type.size);
        byte[] out = new byte[n];
        ByteBuffer d = data().duplicate();
        d.clear();
        d.get(out, 0, n);
        return out;
    }

    /** Returns a multi-dimensional Java array (a boxed scalar for rank 0). */
    @Override
    public Object getValue() throws OrtException {
        data();
        int[] pos = {0};
        if (shape.length == 0) return element(pos);
        return build(0, pos);
    }

    private Object element(int[] pos) {
        int i = pos[0]++;
        switch (type) {
            case FLOAT: return buffer.getFloat(i * 4);
            case INT64: return buffer.getLong(i * 8);
            case INT32: return buffer.getInt(i * 4);
            case BOOL: return buffer.get(i) != 0;
            case STRING: return strings[i];
            default: return buffer.get(i);
        }
    }

    private Object build(int dim, int[] pos) {
        int len = (int) shape[dim];
        if (dim == shape.length - 1) {
            switch (type) {
                case FLOAT: { float[] a = new float[len]; for (int i = 0; i < len; i++) a[i] = buffer.getFloat(pos[0]++ * 4); return a; }
                case INT64: { long[] a = new long[len]; for (int i = 0; i < len; i++) a[i] = buffer.getLong(pos[0]++ * 8); return a; }
                case INT32: { int[] a = new int[len]; for (int i = 0; i < len; i++) a[i] = buffer.getInt(pos[0]++ * 4); return a; }
                case BOOL: { boolean[] a = new boolean[len]; for (int i = 0; i < len; i++) a[i] = buffer.get(pos[0]++) != 0; return a; }
                case STRING: { String[] a = new String[len]; for (int i = 0; i < len; i++) a[i] = strings[pos[0]++]; return a; }
                default: { byte[] a = new byte[len]; for (int i = 0; i < len; i++) a[i] = buffer.get(pos[0]++); return a; }
            }
        }
        Object first = null;
        Object[] parts = new Object[len];
        for (int i = 0; i < len; i++) parts[i] = build(dim + 1, pos);
        Class<?> comp = parts.length > 0 ? parts[0].getClass() : leafArrayClass(shape.length - dim - 1);
        Object arr = Array.newInstance(comp, len);
        for (int i = 0; i < len; i++) Array.set(arr, i, parts[i]);
        return arr;
    }

    private Class<?> leafArrayClass(int rank) {
        Class<?> c = type == OnnxJavaType.FLOAT ? float.class : type == OnnxJavaType.INT64 ? long.class
                : type == OnnxJavaType.INT32 ? int.class : type == OnnxJavaType.BOOL ? boolean.class
                : type == OnnxJavaType.STRING ? String.class : byte.class;
        return Array.newInstance(c, new int[rank]).getClass();
    }

    @Override public void close() { if (cleanable != null) cleanable.clean(); }
}
