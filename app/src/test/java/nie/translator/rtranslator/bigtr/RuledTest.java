package nie.translator.rtranslator.bigtr;

import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Plain Java: small rules that rewrite before the model and check after it */
public class RuledTest {
    static int failed;

    static void check(boolean ok, String what) {
        if (!ok) { failed++; System.out.println("FAIL " + what); }
    }

    public static void main(String[] args) {
        Ruled.Rules rules = (r, model) -> {
            if (r.source.equals("phrase")) return "set";
            StringBuilder out = new StringBuilder();
            for (String part : r.source.split("/")) {
                String t = model.apply("read:" + part);
                if (t == null) return null;
                if (part.contains("7") && !t.contains("7")) return null;   //a number lost: thrown away
                out.append(t).append('!');
            }
            return out.toString();
        };
        List<Ruled.Row> rows = Arrays.asList(new Ruled.Row("a", "ja", "ne", "x", "old"), new Ruled.Row("b", "ja", "ne", "y/z/y", "old"),
                new Ruled.Row("c", "ja", "ne", "phrase", "old"), new Ruled.Row("d", "ja", "vi", "7", "old"), new Ruled.Row("e", "ja", "vi", "v/w", "old 7"));
        Map<String, String> ready = new HashMap<>();
        List<KaggleBatch.Item> items = Ruled.ask(rows, rules, ready);
        StringBuilder ids = new StringBuilder();
        for (KaggleBatch.Item i : items) ids.append(i.id).append('=').append(i.text).append(' ');
        check(ids.toString().equals("a-0=read:x b-0=read:y b-1=read:z d-0=read:7 e-0=read:v e-1=read:w "), "sent as the rules give it to a model: " + ids);
        check(ready.size() == 1 && "set".equals(ready.get("c")), "answered by the app, not sent");
        Map<String, String> answers = new LinkedHashMap<>();
        answers.put("a-0", "A");
        answers.put("b-0", "Y");
        answers.put("b-1", "Z");
        answers.put("d-0", "seven");
        answers.put("e-0", "V");
        Map<String, String> done = Ruled.take(rows, rules, answers);
        check("A!".equals(done.get("a")) && "Y!Z!Y!".equals(done.get("b")), "the rules after the model too: " + done);
        check(!done.containsKey("d"), "thrown away by the check");
        check(!done.containsKey("e") && done.size() == 2, "half answered: left out");
        if (failed > 0) System.exit(1);
        System.out.println("RuledTest: all passed");
    }
}
