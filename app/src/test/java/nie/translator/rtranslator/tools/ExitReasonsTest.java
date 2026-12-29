package nie.translator.rtranslator.tools;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

import org.junit.Test;

public class ExitReasonsTest {
    private static byte[] varint(long v) {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        do { long x = v & 0x7f; v >>>= 7; o.write((int) (v != 0 ? x | 0x80 : x)); } while (v != 0);
        return o.toByteArray();
    }

    private static byte[] join(byte[]... parts) {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        for (byte[] p : parts) o.write(p, 0, p.length);
        return o.toByteArray();
    }

    private static byte[] number(int field, long v) { return join(varint(field << 3), varint(v)); }
    private static byte[] bytes(int field, byte[] v) { return join(varint(field << 3 | 2), varint(v.length), v); }
    private static byte[] text(int field, String v) { return bytes(field, v.getBytes(StandardCharsets.UTF_8)); }

    private static byte[] thread(int id, String function) {
        byte[] frame = join(number(1, 0x1234ab), number(2, -5), text(4, function), text(6, "/data/app/x/lib/arm64/librtranslator_native.so"));
        return bytes(16, join(number(1, id), bytes(2, join(text(2, "name"), bytes(4, frame)))));
    }

    private static final byte[] RECORD = join(number(5, 100), number(6, 102), bytes(10, join(number(1, 11), text(2, "SIGSEGV"))),
            text(14, "abort message with words"), thread(101, "other"), thread(102, "encode"));

    @Test
    public void showsTheSignalAndThePlaceOfTheCrashedThreadOnly() {
        assertEquals("  SIGSEGV\n  #0 librtranslator_native.so +0x1234ab encode\n", ExitReasons.nativeCrash(RECORD));
    }

    @Test
    public void neverShowsTheAbortMessage() {
        assertFalse(ExitReasons.nativeCrash(RECORD).contains("words"));
    }

    @Test
    public void aRecordCutShortDoesNotThrow() {
        for (int n = 0; n < RECORD.length; n++) assertTrue(ExitReasons.nativeCrash(Arrays.copyOf(RECORD, n)).startsWith("  "));
    }

    @Test
    public void saysWhichProcessEnded() {
        assertEquals("", ExitReasons.where("com.example"));
        assertEquals("", ExitReasons.where(null));
        assertTrue(ExitReasons.where("com.example:npuprobe").contains("NPU"));
        assertEquals("[other] ", ExitReasons.where("com.example:other"));
    }
}
