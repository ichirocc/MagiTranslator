package nie.translator.rtranslator.bigtr;

import java.nio.charset.StandardCharsets;
import java.util.Base64;

/** What a run on the user's own Kaggle account needs: the address, the key's form, and the calls and the clock as
 *  interfaces, so that {@link KaggleBatch} is tested without Android or a network. */
public final class KaggleJob {
    private KaggleJob() {}

    public static final String HOST = "https://www.kaggle.com", SLUG = "magi-bigtr-batch", ANSWERS = "replies.jsonl";

    /** between two looks at the state: the first minute closely, a long run seldom */
    public static long pollMs(long waited) { return waited < 60_000 ? 3_000 : waited < 5 * 60_000 ? 10_000 : waited < 30 * 60_000 ? 30_000 : 60_000; }

    public static final class Reply {
        public final int code;
        public final String body;
        public Reply(int code, String body) { this.code = code; this.body = body == null ? "" : body; }
    }

    public interface Http {
        /** body null: GET; redirects are followed, the Authorization header only to Kaggle's own host */
        Reply call(String method, String url, String auth, String body) throws Exception;
    }

    public interface Clock {
        long now();
        /** false: the user gave up */
        boolean sleep(long ms);
    }

    public interface Listener { void step(String line); }

    /** the new keys (KGAT_...) are bearer tokens, the old ones go with the user name */
    public static String auth(String user, String key) {
        if (key.startsWith("KGAT_")) return "Bearer " + key;
        return "Basic " + Base64.getEncoder().encodeToString((user + ":" + key).getBytes(StandardCharsets.UTF_8));
    }
}
