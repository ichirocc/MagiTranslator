package nie.translator.rtranslator.jane;

import java.io.File;
import java.io.PrintStream;
import java.lang.reflect.Array;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Writes every regular expression that the static tables of the compiled classes hold, so tools/android/check_icu_patterns.py can
 * have them read by ICU, the regex engine of Android. Java takes patterns that ICU refuses: such a one passes every test here and
 * takes its whole class down on the phone (magi.437 to 440, magi.444 to 454). A class that cannot be loaded ends the run.
 * Output lines: flags \t pattern in Base64 \t class.field
 * Usage: PatternDump directory-with-classes ... > patterns.tsv
 */
public final class PatternDump {
    private static final Set<Object> SEEN = Collections.newSetFromMap(new IdentityHashMap<>());
    /** flags \t pattern -> where it was found first */
    private static final Map<String, String> FOUND = new LinkedHashMap<>();

    public static void main(String[] args) throws Exception {
        for (String dir : args) {
            Path root = Paths.get(dir);
            List<Path> files;
            try (Stream<Path> all = Files.walk(root)) {
                files = all.filter(p -> p.toString().endsWith(".class")).sorted().collect(Collectors.toList());
            }
            for (Path file : files) {
                String name = root.relativize(file).toString().replace(File.separatorChar, '.').replaceAll("\\.class$", "");
                if (!name.startsWith("nie.") || name.matches(".*(?:Test|Dump)(?:\\$.*)?")) continue;
                Class<?> c = Class.forName(name);
                // tables that are read on first use
                for (Method m : c.getDeclaredMethods())
                    if (Modifier.isStatic(m.getModifiers()) && m.getParameterCount() == 0 && m.getName().matches("rules|rows|check")) {
                        m.setAccessible(true);
                        m.invoke(null);
                    }
                for (Field f : c.getDeclaredFields())
                    if (Modifier.isStatic(f.getModifiers())) {
                        f.setAccessible(true);
                        walk(f.get(null), name + "." + f.getName(), 0);
                    }
            }
        }
        PrintStream out = new PrintStream(System.out, false, "UTF-8");
        for (Map.Entry<String, String> e : FOUND.entrySet()) out.println(e.getKey() + "\t" + e.getValue());
        out.flush();
    }

    private static void add(int flags, String regex, String at) {
        FOUND.putIfAbsent(flags + "\t" + Base64.getEncoder().encodeToString(regex.getBytes(StandardCharsets.UTF_8)), at);
    }

    /** arrays, lists, maps and the app's own objects are followed; a String field named regex is a pattern that is compiled later */
    private static void walk(Object o, String at, int depth) throws Exception {
        if (o == null || depth > 7) return;
        if (o instanceof Pattern) { add(((Pattern) o).flags(), ((Pattern) o).pattern(), at); return; }
        if (o instanceof String || o instanceof Number || o instanceof Boolean || o instanceof Character || !SEEN.add(o)) return;
        if (o.getClass().isArray()) {
            if (o.getClass().getComponentType().isPrimitive()) return;
            for (int i = 0; i < Array.getLength(o); i++) walk(Array.get(o, i), at, depth + 1);
        } else if (o instanceof Map) {
            for (Map.Entry<?, ?> e : new ArrayList<>(((Map<?, ?>) o).entrySet())) {
                walk(e.getKey(), at, depth + 1);
                walk(e.getValue(), at, depth + 1);
            }
        } else if (o instanceof Iterable) {
            for (Object x : (Iterable<?>) o) walk(x, at, depth + 1);
        } else if (o.getClass().getName().startsWith("nie.")) {
            for (Field f : o.getClass().getDeclaredFields()) {
                if (Modifier.isStatic(f.getModifiers())) continue;
                f.setAccessible(true);
                Object v = f.get(o);
                if (v instanceof String && f.getName().matches("(?i).*regex")) add(0, (String) v, at);
                else walk(v, at, depth + 1);
            }
        }
    }
}
