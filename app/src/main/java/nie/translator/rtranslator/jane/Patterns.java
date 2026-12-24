package nie.translator.rtranslator.jane;

import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/**
 * Makes the patterns of the rule tables. Android reads patterns with ICU, which refuses some that Java accepts. A refused
 * pattern in a static table took down its whole class (ExceptionInInitializerError) and with it every translation that used
 * the table. Here such a rule finds nothing, one line goes to the log, and the other rules go on working.
 * CI gives every pattern to ICU (tools/android/check_icu_patterns.py); this is the second line of defence.
 */
public final class Patterns {
    private Patterns() {}

    private static final Pattern NEVER = Pattern.compile("(?!)");
    private static volatile int refused = 0;

    public static Pattern of(String regex) { return of(regex, 0); }

    public static Pattern of(String regex, int flags) {
        try {
            return Pattern.compile(regex, flags);
        } catch (PatternSyntaxException e) {
            refused++;
            System.err.println("jane: rule left out, pattern not readable: " + regex);
            return NEVER;
        }
    }

    /** how many were refused so far, for the tests */
    static int refused() { return refused; }
}
