package nie.translator.rtranslator.bigtr;

/** Where kept sentences are translated again (the user's option): one place with the other as its fail-safe, or one
 *  place only. Plain Java, tested. */
public enum Route {
    AUTO("自動（だめなときは、もう一方で続ける）"), COLAB("Colab だけ"), KAGGLE("Kaggle だけ");

    public final String label;

    Route(String label) { this.label = label; }

    public static Route of(String name) {
        for (Route r : values()) if (r.name().equals(name)) return r;
        return AUTO;
    }

    /**
     * The place to use now, null: none. The two never run at the same time: while the model for the conversation is
     * on, nothing is sent to the other.
     * @param on     the user switched the model for the conversation on and it is not over
     * @param usable it takes sentences now
     * @param kaggle the key is there
     */
    public Route next(boolean on, boolean usable, boolean kaggle) {
        if (on) return this != KAGGLE && usable ? COLAB : null;
        return this != COLAB && kaggle ? KAGGLE : null;
    }
}
