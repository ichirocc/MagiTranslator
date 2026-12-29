package nie.translator.rtranslator.plamo.tpu;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Map;

public class LoraInputsTest {
    private final ByteArrayOutputStream o = new ByteArrayOutputStream();

    private void bytes(ByteBuffer b) { o.write(b.array(), 0, b.position()); }
    private ByteBuffer le(int n) { return ByteBuffer.allocate(n).order(ByteOrder.LITTLE_ENDIAN); }
    private void i32(int v) { bytes(le(4).putInt(v)); }
    private void i64(long v) { bytes(le(8).putLong(v)); }
    private void f32(float v) { bytes(le(4).putFloat(v)); }
    private void str(String s) { byte[] u = s.getBytes(StandardCharsets.UTF_8); i64(u.length); o.write(u, 0, u.length); }
    private void info(String name, int d0, int d1, int type, long offset) { str(name); i32(2); i64(d0); i64(d1); i32(type); i64(offset); }

    /** A [rank 2][in 3] as F16, B [out 2][rank 2] as F32, alpha 4 (so B comes out doubled), plus fields of other types to skip */
    private File sample(boolean withAlpha) throws IOException {
        o.reset();
        i32(0x46554747); i32(3); i64(3); i64(withAlpha ? 4 : 3);
        str("general.type"); i32(8); str("adapter");
        str("some.list"); i32(9); i32(8); i64(2); str("a"); str("bc");
        str("some.numbers"); i32(9); i32(5); i64(3); i32(1); i32(2); i32(3);
        if (withAlpha) { str("adapter.lora.alpha"); i32(6); f32(4f); }
        info("blk.3.attn_qkv.weight.lora_a", 3, 2, 1, 0);
        info("blk.3.attn_qkv.weight.lora_b", 2, 2, 0, 32);
        info("something.else", 1, 1, 0, 64);
        while (o.size() % 32 != 0) o.write(0);
        short[] half = {0x3c00, (short) 0xc000, 0x3800, 0x0000, 0x4200, 0x0001};   // 1, -2, 0.5, 0, 3, smallest subnormal
        ByteBuffer a = le(32);
        for (short h : half) a.putShort(h);
        a.position(32);
        bytes(a);
        ByteBuffer b = le(32).putFloat(1f).putFloat(2f).putFloat(3f).putFloat(-4f);
        b.position(32);
        bytes(b);
        bytes(le(4).putFloat(9f));
        File f = File.createTempFile("lora", ".gguf");
        f.deleteOnExit();
        Files.write(f.toPath(), o.toByteArray());
        return f;
    }

    @Test
    public void namesAreThoseTheAdaptersTensorsGet() {
        java.util.List<String> names = LoraInputs.names(16);
        assertEquals(128, new java.util.HashSet<>(names).size());
        assertTrue(names.contains(LoraInputs.inputName("blk.0.attn_qkv.weight.lora_a")) && names.contains(LoraInputs.inputName("blk.15.ffn_down.weight.lora_b")));
    }

    @Test
    public void readsBothMatricesAndScalesB() throws IOException {
        Map<String, float[]> m = LoraInputs.read(sample(true), name -> 0);
        assertEquals(2, m.size());
        assertArrayEquals(new float[]{1f, -2f, 0.5f, 0f, 3f, (float) Math.pow(2, -24)}, m.get("lora_a_3_qkv"), 0f);
        assertArrayEquals(new float[]{2f, 4f, 6f, -8f}, m.get("lora_b_3_qkv"), 0f);
    }

    /** the phone's personal adapter has rank 16, the public TPU model takes 32 (magi.625, 12-30) */
    @Test
    public void aSmallerRankIsFilledWithZerosAndSaysTheSame() throws IOException {
        Map<String, float[]> own = LoraInputs.read(sample(true), name -> 0), wide = LoraInputs.read(sample(true), name -> name.startsWith("lora_a_") ? 5 * 3 : 2 * 5);
        float[] a = wide.get("lora_a_3_qkv"), b = wide.get("lora_b_3_qkv");
        assertEquals(15, a.length);
        assertArrayEquals(new float[]{2f, 4f, 0f, 0f, 0f, 6f, -8f, 0f, 0f, 0f}, b, 0f);
        assertArrayEquals(product(own.get("lora_b_3_qkv"), own.get("lora_a_3_qkv"), 2), product(b, a, 5), 0f);
    }

    private static float[] product(float[] b, float[] a, int rank) {
        int out = b.length / rank, in = a.length / rank;
        float[] p = new float[out * in];
        for (int o = 0; o < out; o++) for (int i = 0; i < in; i++) for (int r = 0; r < rank; r++) p[o * in + i] += b[o * rank + r] * a[r * in + i];
        return p;
    }

    @Test
    public void anotherShapeStaysAsItIsAndIsRefusedByItsSize() {
        float[] v = new float[6];
        assertTrue(LoraInputs.widened(v, true, 2, 4) == v && LoraInputs.widened(v, true, 2, 10) == v && LoraInputs.widened(v, false, 2, 0) == v);
    }

    @Test
    public void refusesAFileWithoutAlpha() throws IOException {
        try {
            LoraInputs.read(sample(false), name -> 0);
            fail();
        } catch (IOException e) {
            assertTrue(e.getMessage().contains("alpha"));
        }
    }

    @Test
    public void namesFollowTheExport() {
        assertEquals("lora_a_0_o", LoraInputs.inputName("blk.0.attn_output.weight.lora_a"));
        assertEquals("lora_b_15_gu", LoraInputs.inputName("blk.15.ffn_up.weight.lora_b"));
        assertEquals("lora_b_7_down", LoraInputs.inputName("blk.7.ffn_down.weight.lora_b"));
        assertNull(LoraInputs.inputName("blk.7.ffn_gate.weight.lora_b"));
        assertNull(LoraInputs.inputName("token_embd.weight"));
    }

    @Test
    public void halfFloats() {
        assertEquals(1f, LoraInputs.half((short) 0x3c00), 0f);
        assertEquals(-0.15625f, LoraInputs.half((short) 0xb100), 0f);
        assertEquals(65504f, LoraInputs.half((short) 0x7bff), 0f);
        assertTrue(Float.isInfinite(LoraInputs.half((short) 0x7c00)));
        assertTrue(Float.isNaN(LoraInputs.half((short) 0x7e00)));
    }
}
