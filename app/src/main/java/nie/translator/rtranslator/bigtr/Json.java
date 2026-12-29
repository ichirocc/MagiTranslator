package nie.translator.rtranslator.bigtr;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** A small JSON reader and writer for the high-accuracy mode's messages: plain Java, so the wire is tested without
 *  Android. Objects are {@link Map}, arrays {@link List}, numbers {@link Double}, plus String, Boolean and null. */
public final class Json {
    private Json() {}

    public static String write(Object o) {
        StringBuilder b = new StringBuilder();
        write(b, o);
        return b.toString();
    }

    private static void write(StringBuilder b, Object o) {
        if (o == null || o instanceof Boolean) {
            b.append(o);
        } else if (o instanceof Number) {
            double d = ((Number) o).doubleValue();
            if (d == Math.rint(d) && Math.abs(d) < 1e15) b.append((long) d); else b.append(d);
        } else if (o instanceof Map) {
            b.append('{');
            boolean first = true;
            for (Map.Entry<?, ?> e : ((Map<?, ?>) o).entrySet()) {
                if (!first) b.append(',');
                first = false;
                string(b, String.valueOf(e.getKey()));
                b.append(':');
                write(b, e.getValue());
            }
            b.append('}');
        } else if (o instanceof Iterable) {
            b.append('[');
            boolean first = true;
            for (Object x : (Iterable<?>) o) {
                if (!first) b.append(',');
                first = false;
                write(b, x);
            }
            b.append(']');
        } else if (o instanceof Object[]) {
            b.append('[');
            Object[] a = (Object[]) o;
            for (int i = 0; i < a.length; i++) {
                if (i > 0) b.append(',');
                write(b, a[i]);
            }
            b.append(']');
        } else {
            string(b, o.toString());
        }
    }

    private static void string(StringBuilder b, String s) {
        b.append('"');
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"': b.append("\\\""); break;
                case '\\': b.append("\\\\"); break;
                case '\n': b.append("\\n"); break;
                case '\r': b.append("\\r"); break;
                case '\t': b.append("\\t"); break;
                default:
                    if (c < 0x20) b.append(String.format("\\u%04x", (int) c)); else b.append(c);
            }
        }
        b.append('"');
    }

    /** @throws IllegalArgumentException when the text is not JSON */
    public static Object read(String s) {
        if (s == null) throw new IllegalArgumentException("no text");
        int[] at = {0};
        Object o = value(s, at);
        space(s, at);
        if (at[0] != s.length()) throw new IllegalArgumentException("text after the value at " + at[0]);
        return o;
    }

    private static void space(String s, int[] at) {
        while (at[0] < s.length() && Character.isWhitespace(s.charAt(at[0]))) at[0]++;
    }

    private static Object value(String s, int[] at) {
        space(s, at);
        if (at[0] >= s.length()) throw new IllegalArgumentException("ends early");
        char c = s.charAt(at[0]);
        if (c == '{') {
            Map<String, Object> m = new LinkedHashMap<>();
            at[0]++;
            space(s, at);
            if (peek(s, at) == '}') { at[0]++; return m; }
            while (true) {
                space(s, at);
                String k = str(s, at);
                space(s, at);
                expect(s, at, ':');
                m.put(k, value(s, at));
                space(s, at);
                if (peek(s, at) == ',') { at[0]++; continue; }
                expect(s, at, '}');
                return m;
            }
        }
        if (c == '[') {
            List<Object> l = new ArrayList<>();
            at[0]++;
            space(s, at);
            if (peek(s, at) == ']') { at[0]++; return l; }
            while (true) {
                l.add(value(s, at));
                space(s, at);
                if (peek(s, at) == ',') { at[0]++; continue; }
                expect(s, at, ']');
                return l;
            }
        }
        if (c == '"') return str(s, at);
        if (s.startsWith("true", at[0])) { at[0] += 4; return Boolean.TRUE; }
        if (s.startsWith("false", at[0])) { at[0] += 5; return Boolean.FALSE; }
        if (s.startsWith("null", at[0])) { at[0] += 4; return null; }
        int from = at[0];
        while (at[0] < s.length() && "+-0123456789.eE".indexOf(s.charAt(at[0])) >= 0) at[0]++;
        if (from == at[0]) throw new IllegalArgumentException("not a value at " + from);
        try {
            return Double.valueOf(s.substring(from, at[0]));
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("not a number at " + from);
        }
    }

    private static char peek(String s, int[] at) {
        if (at[0] >= s.length()) throw new IllegalArgumentException("ends early");
        return s.charAt(at[0]);
    }

    private static void expect(String s, int[] at, char c) {
        if (peek(s, at) != c) throw new IllegalArgumentException("'" + c + "' expected at " + at[0]);
        at[0]++;
    }

    private static String str(String s, int[] at) {
        expect(s, at, '"');
        StringBuilder b = new StringBuilder();
        while (true) {
            char c = peek(s, at);
            at[0]++;
            if (c == '"') return b.toString();
            if (c != '\\') { b.append(c); continue; }
            char e = peek(s, at);
            at[0]++;
            switch (e) {
                case 'n': b.append('\n'); break;
                case 'r': b.append('\r'); break;
                case 't': b.append('\t'); break;
                case 'b': b.append('\b'); break;
                case 'f': b.append('\f'); break;
                case 'u':
                    if (at[0] + 4 > s.length()) throw new IllegalArgumentException("ends early");
                    try {
                        b.append((char) Integer.parseInt(s.substring(at[0], at[0] + 4), 16));
                    } catch (NumberFormatException x) {
                        throw new IllegalArgumentException("bad \\u at " + at[0]);
                    }
                    at[0] += 4;
                    break;
                default: b.append(e);
            }
        }
    }
}
