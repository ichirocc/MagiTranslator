package nie.translator.rtranslator.downloader;

import java.io.IOException;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * magi.502: is there a newer version of the app? Asked when the user taps the version row in the settings, and
 * once a day with the setting autoUpdate (tools.AppUpdater):
 * the page of the latest release redirects to the release itself, so its address tells the version and nothing is
 * downloaded. Plain Java (no Android classes): unit-tested in GitHubAddressTest.
 */
public final class AppUpdate {
    private AppUpdate() {}

    public static final String RELEASES = "https://github.com/ichirocc/MagiTranslator/releases/";
    private static final Pattern VERSION = Pattern.compile("(?:v?\\d+\\.\\d+\\.\\d+-)?magi\\.(\\d{1,6})");

    /** 501 for "3.0.0-magi.501" and "v3.0.0-magi.501"; -1 when it is no version of this app. */
    public static int number(String version) {
        if (version == null) return -1;
        Matcher m = VERSION.matcher(version.trim());
        return m.matches() ? Integer.parseInt(m.group(1)) : -1;
    }

    /** The version tag in the address of a release page of this app; null for any other address (a model release, a sign-in page). */
    public static String tagOf(String address) {
        String start = RELEASES + "tag/";
        if (address == null || !address.regionMatches(true, 0, start, 0, start.length())) return null;
        String tag = address.substring(start.length());
        return number(tag) >= 0 ? tag : null;
    }

    /** the APK of a release, as the release build names it */
    public static String apkName(String tag) { return "MagiTranslator-" + tag.replaceFirst("^v", "") + ".apk"; }

    public static String apkAddress(String tag) { return RELEASES + "download/" + tag + "/" + apkName(tag); }

    /** what changed since the installed version, made by the release build for the last versions only (tools/apk_patch.py) */
    public static String patchName(String installed, String tag) {
        return "MagiTranslator-" + tag.replaceFirst("^v", "") + ".from-" + number(installed) + ".patch";
    }

    public static String patchAddress(String installed, String tag) {
        return RELEASES + "download/" + tag + "/" + patchName(installed, tag);
    }

    public static boolean newer(String installed, String tag) {
        return number(installed) >= 0 && number(tag) > number(installed);
    }

    /** The tag of the latest release (network: never on the main thread). */
    public static String latestTag() throws IOException {
        String tag = tagOf(GitHubFiles.redirectOf(RELEASES + "latest"));
        if (tag == null) throw new GitHubFiles.DownloadException("the latest release is no version of the app");
        return tag;
    }
}
