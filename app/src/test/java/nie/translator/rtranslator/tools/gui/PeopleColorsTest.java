package nie.translator.rtranslator.tools.gui;

/** Desk test of PeopleColors: the third and fourth person never get a colour of the pair or each other's. */
public final class PeopleColorsTest {
    public static void main(String[] args) {
        String[][] pairs = {{"mint", "mint", "grape"}, {"sora", "sky", "tangerine"}, {"sakura", "cherry", "leaf"}, {"ai", "sky", "grape"}};
        for (String[] p : pairs) {
            String third = PeopleColors.auto(p[0], 3, "auto"), fourth = PeopleColors.auto(p[0], 4, "auto");
            check(!third.equals(fourth) && free(p, third) && free(p, fourth), p[0] + ": " + third + ", " + fourth);
            for (String other : PeopleColors.NAMES)
                for (int n = 3; n <= 4; n++) {
                    String auto = PeopleColors.auto(p[0], n, other);
                    check(!auto.equals(other) && free(p, auto), p[0] + ", person " + n + " beside " + other + ": " + auto);
                }
        }
        System.out.println("PeopleColorsTest: all passed");
    }

    private static boolean free(String[] pair, String name) {
        return !name.equals(pair[1]) && !name.equals(pair[2]);
    }

    private static void check(boolean ok, String what) {
        if (!ok) throw new AssertionError(what);
    }
}
