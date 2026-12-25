package nie.translator.rtranslator.voice_translation._text_translation;

import java.nio.charset.StandardCharsets;

/** A text file in the ways it is saved. */
public class TextFileTest {
    private static int failed = 0;

    private static void eq(Object got, Object want, String what) {
        boolean ok = want == null ? got == null : want.equals(got);
        if (!ok) failed++;
        System.out.println((ok ? "ok   " : "FAIL ") + what + (ok ? "" : ": got <" + got + "> want <" + want + ">"));
    }

    private static byte[] cat(byte[] a, byte[] b) {
        byte[] c = new byte[a.length + b.length];
        System.arraycopy(a, 0, c, 0, a.length);
        System.arraycopy(b, 0, c, a.length, b.length);
        return c;
    }

    public static void main(String[] args) {
        String t = "血圧は 120 です。\n薬を飲みました。";
        eq(TextFile.decode(t.replace("\n", "\r\n").getBytes(StandardCharsets.UTF_8)), t, "UTF-8 with Windows line ends");
        eq(TextFile.decode(cat(new byte[]{(byte) 0xEF, (byte) 0xBB, (byte) 0xBF}, t.getBytes(StandardCharsets.UTF_8))), t, "UTF-8 with a byte-order mark");
        eq(TextFile.decode(cat(new byte[]{(byte) 0xFF, (byte) 0xFE}, t.getBytes(StandardCharsets.UTF_16LE))), t, "UTF-16 as Notepad's Unicode");
        eq(TextFile.decode(new byte[]{(byte) 0x96, (byte) 0xF2, (byte) 0x82, (byte) 0xC5, (byte) 0x82, (byte) 0xB7}), "薬です", "Shift_JIS");
        eq(TextFile.decode("नमस्ते Xin chào".getBytes(StandardCharsets.UTF_8)), "नमस्ते Xin chào", "Nepali and Vietnamese in UTF-8");
        eq(TextFile.decode(new byte[]{(byte) 0xFF, (byte) 0xFF, (byte) 0x80}), null, "no text");
        if (failed > 0) {
            System.out.println(failed + " failed");
            System.exit(1);
        }
        System.out.println("all passed");
    }
}
