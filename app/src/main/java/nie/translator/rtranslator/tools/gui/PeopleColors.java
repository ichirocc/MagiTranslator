package nie.translator.rtranslator.tools.gui;

/**
 * Setting speakerColors: which colour the third and the fourth person get when the user chose none (AccentPalette):
 * one unlike the two of the pair in use and unlike the other person's. Plain Java, so the desk tests run it.
 */
public final class PeopleColors {
    /** the names in the settings' lists (values/strings.xml speaker_color_values, after "auto") */
    public static final String[] NAMES = {"tangerine", "sky", "cherry", "leaf", "mint", "grape"};

    private PeopleColors() {}

    /** the colours that are, or look like, one of the pair's */
    private static String taken(String pair) {
        switch (pair) {
            case "sora": return "sky tangerine";
            case "sakura": return "cherry leaf";
            case "ai": return "sky grape leaf";   //indigo is near to sky and grape, moss to leaf
            default: return "mint grape";
        }
    }

    /** @param other the name chosen for the other of the two, or "auto" */
    public static String auto(String pair, int number, String other) {
        String taken = ' ' + taken(pair) + ' ' + other + ' ';
        boolean second = number == 4 && other.equals("auto");   //the third person takes the first free one
        for (String name : NAMES) {
            if (taken.contains(' ' + name + ' ')) continue;
            if (second) { second = false; continue; }
            return name;
        }
        return NAMES[0];
    }
}
