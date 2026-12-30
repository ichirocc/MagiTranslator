package nie.translator.rtranslator.bigtr;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Plain main: the models offered before anything is connected. */
public class CatalogTest {
    private static void check(boolean ok, String what) { if (!ok) throw new AssertionError(what); }

    public static void main(String[] a) {
        for (List<Catalog.One> list : java.util.Arrays.asList(Catalog.TALK, Catalog.LATER)) {
            Set<String> ids = new HashSet<>();
            for (Catalog.One o : list) check(o.id.matches("[A-Za-z0-9._-]{1,64}") && ids.add(o.id) && !o.name.isEmpty() && o.gb > 0, o.id);
            check(Catalog.of(list, null) == list.get(0) && Catalog.of(list, "gone") == list.get(0) && Catalog.of(list, list.get(1).id) == list.get(1), "of");
            check(Catalog.at(list, null) == -1 && Catalog.at(list, list.get(1).id) == 1, "at");
        }
        check("plamo8".equals(Catalog.of(Catalog.LATER, null).id), "the user's choice of 12-30");
        for (Catalog.One o : Catalog.TALK) check(o.small == o.gb < 14, "what the smaller machine holds: " + o.id);
        System.out.println("CatalogTest OK");
    }
}
