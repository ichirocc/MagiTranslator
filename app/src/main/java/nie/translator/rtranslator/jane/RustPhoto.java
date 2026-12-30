package nie.translator.rtranslator.jane;

/**
 * The reading order of a photo in Rust (magi-text src/photo): its kinds go through {@link MagiText}, the ruled lines of a
 * picture through {@link #grid}, as their pixels are no text. Setting rustPhoto (a trial, off; with rustText only).
 */
public final class RustPhoto {
    private RustPhoto() {}

    /** @param grey the grey of each pixel (0 dark .. 255 light), row by row */
    private static native String nativeGrid(byte[] grey, int width, int height);

    /** the ruled lines as PhotoPage.grid writes them: {@code java}'s, or the Rust's, by the mode of {@link MagiText} */
    public static String grid(int[] grey, int width, int height, MagiText.Rule java) {
        if (MagiText.mode() == MagiText.OFF) return java.run();
        String r;
        try {
            byte[] b = new byte[grey.length];
            for (int i = 0; i < b.length; i++) b[i] = (byte) grey[i];
            r = nativeGrid(b, width, height);
        } catch (Exception | UnsatisfiedLinkError e) {
            r = null;
        }
        return MagiText.chosen("photo_grid", r, java);
    }
}
