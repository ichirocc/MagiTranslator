package nie.translator.rtranslator.bigtr;

/** Where the sentences of a conversation are translated once the large model is ready (the user's option). The phone's
 *  own model takes every sentence the other has no answer for. Plain Java, tested. */
public enum Where {
    SERVER("サーバー（返事が無いときは端末）"), BOTH("両方（ふだんは端末、詰まったらサーバー）"), PHONE("端末だけ");

    /** clogged: this many wait after the sentence, or it waited this long itself */
    static final int BEHIND = 2;
    static final long WAITED_MS = 3000;

    public final String label;

    Where(String label) { this.label = label; }

    public static Where of(String name) {
        for (Where w : values()) if (w.name().equals(name)) return w;
        return SERVER;
    }

    /** the sentence's turn has come: does it go there? */
    public boolean now(long waitedMs, int behind) {
        return this == SERVER || this == BOTH && (behind >= BEHIND || waitedMs >= WAITED_MS);
    }

    /** a sentence was just said with {@code before} others not finished: is it asked there at once, while those are
     *  translated? With BOTH only from the second one waiting on */
    public boolean early(int before) {
        return this == SERVER ? before >= 1 : this == BOTH && before >= BEHIND;
    }
}
