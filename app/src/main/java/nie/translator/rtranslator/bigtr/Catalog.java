package nie.translator.rtranslator.bigtr;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * The models a user can choose before anything is connected: a copy of ColabMagi's bigtr/models.json (id, name, size).
 * Once the page answers, its own list is used instead. Plain Java.
 */
public final class Catalog {
    private Catalog() {}

    public static final class One {
        public final String id, name;
        public final double gb;
        /** it runs on the smaller machine too, the one given when no larger one is free */
        public final boolean small;
        One(String id, String name, double gb, boolean small) { this.id = id; this.name = name; this.gb = gb; this.small = small; }

        public String hint() { return Math.round(gb) + " GB・" + (small ? "小さい割り当てでも動く" : "大きい割り当てが取れたときだけ動く"); }
    }

    private static final One PLAMO8 = new One("plamo8", "PLaMo 3 Translate 8B", 5.3, true), QWEN32 = new One("qwen32", "Qwen3 32B", 19.3, false);

    /** during a conversation */
    public static final List<One> TALK = Collections.unmodifiableList(Arrays.asList(PLAMO8, new One("plamo31", "PLaMo 3 Translate 31B", 17.2, false),
            new One("hymt7", "Hy-MT3 7B", 8.7, true), new One("hymt30", "Hy-MT3 30B", 19.5, false), new One("tg27", "TranslateGemma 27B", 16.9, false),
            new One("qwen14", "Qwen3 14B", 10, true), QWEN32));

    /** after a conversation, on Kaggle: those kept ready in the user's account; the first is used until they choose */
    public static final List<One> LATER = Collections.unmodifiableList(Arrays.asList(PLAMO8, QWEN32));

    /** the one with this id; the first of the list for an id it does not hold (none chosen, or no longer offered) */
    public static One of(List<One> list, String id) {
        for (One o : list) if (o.id.equals(id)) return o;
        return list.get(0);
    }

    public static int at(List<One> list, String id) {
        for (int i = 0; i < list.size(); i++) if (list.get(i).id.equals(id)) return i;
        return -1;
    }
}
