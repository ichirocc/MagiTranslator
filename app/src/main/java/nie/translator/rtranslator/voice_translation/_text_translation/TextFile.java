package nie.translator.rtranslator.voice_translation._text_translation;

import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;

/** The text of a text file chosen for translation (pure Java). */
public final class TextFile {
    /** more is not read (a text file of 400 KB is far longer than one translation) */
    public static final int MAX_BYTES = 400_000;

    private TextFile() {}

    /**
     * UTF-8 or UTF-16 with a byte-order mark, UTF-8 without one, else Shift_JIS (windows-31j, as Windows' Notepad saves
     * Japanese); line ends as \n. Null when it is none of these.
     */
    public static String decode(byte[] b) {
        String t;
        if (b.length >= 3 && (b[0] & 0xFF) == 0xEF && (b[1] & 0xFF) == 0xBB && (b[2] & 0xFF) == 0xBF) {
            t = strict(b, 3, StandardCharsets.UTF_8);
        } else if (b.length >= 2 && (b[0] & 0xFF) == 0xFF && (b[1] & 0xFF) == 0xFE) {
            t = strict(b, 2, StandardCharsets.UTF_16LE);
        } else if (b.length >= 2 && (b[0] & 0xFF) == 0xFE && (b[1] & 0xFF) == 0xFF) {
            t = strict(b, 2, StandardCharsets.UTF_16BE);
        } else {
            t = strict(b, 0, StandardCharsets.UTF_8);
            if (t == null && Charset.isSupported("windows-31j")) t = strict(b, 0, Charset.forName("windows-31j"));
        }
        return t == null ? null : t.replace("\r\n", "\n").replace('\r', '\n');
    }

    private static String strict(byte[] b, int from, Charset cs) {
        try {
            return cs.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(b, from, b.length - from)).toString();
        } catch (CharacterCodingException e) {
            return null;
        }
    }
}
