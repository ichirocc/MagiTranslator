package nie.translator.rtranslator.downloader;

/** Plain-Java test, no framework: which GitHub addresses the app downloads from, and which version is newer. */
public final class GitHubAddressTest {
    private static int failed;

    public static void main(String[] args) {
        // dictionary download from GitHub: only https GitHub addresses, capped size
        yes(GitHubFiles.isAllowed("https://github.com/ichirocc/MagiTranslator/releases/download/v1/dict.tsv"), "github release asset allowed");
        yes(GitHubFiles.isAllowed("https://raw.githubusercontent.com/o/r/main/d.tsv"), "raw file allowed");
        yes(!GitHubFiles.isAllowed("http://github.com/o/r/d.tsv"), "http refused");
        yes(!GitHubFiles.isAllowed("https://github.com.evil.example/d.tsv"), "look-alike host refused");
        yes(!GitHubFiles.isAllowed("https://user@github.com/d.tsv"), "user info refused");
        eq("https://raw.githubusercontent.com/ichirocc/MagiTranslator/main/dictionaries/phrases.tsv",
                GitHubFiles.rawUrl("https://github.com/ichirocc/MagiTranslator/blob/main/dictionaries/phrases.tsv"), "file page address -> raw file");
        eq("https://raw.githubusercontent.com/o/r/main/d.tsv", GitHubFiles.rawUrl("https://github.com/o/r/blob/main/d.tsv?plain=1"), "page address with query");
        eq("https://github.com/o/r/releases/download/v1/d.tsv", GitHubFiles.rawUrl("https://github.com/o/r/releases/download/v1/d.tsv"), "release asset unchanged");
        try {
            yes(GitHubFiles.resolve("https://github.com/o/r/releases/download/v1/d.tsv", "https://objects.githubusercontent.com/x?y=1")
                    .equals("https://objects.githubusercontent.com/x?y=1"), "absolute redirect kept");
            yes(GitHubFiles.resolve("https://github.com/o/r/a/b.tsv", "/o/r/c.tsv").equals("https://github.com/o/r/c.tsv"), "relative redirect resolved");
            boolean refused = false;
            try { GitHubFiles.resolve("https://github.com/o", "bad location with spaces"); } catch (GitHubFiles.DownloadException e) { refused = true; }
            yes(refused, "malformed redirect refused");
        } catch (GitHubFiles.DownloadException e) {
            yes(false, "redirect resolution threw: " + e.getMessage());
        }
        yes(!GitHubFiles.isAllowed("file:///sdcard/d.tsv"), "file refused");
        // magi.502: the version row of the settings
        eq("v3.0.0-magi.502", AppUpdate.tagOf("https://github.com/ichirocc/MagiTranslator/releases/tag/v3.0.0-magi.502"), "tag of the release page");
        yes(AppUpdate.tagOf("https://github.com/ichirocc/MagiTranslator/releases/tag/models-v1") == null, "a model release is no version");
        yes(AppUpdate.tagOf("https://github.com/o/r/releases/tag/v3.0.0-magi.999") == null, "another repository is no version");
        yes(AppUpdate.tagOf("https://github.com/login") == null && AppUpdate.tagOf(null) == null, "no release page, no version");
        eq("https://github.com/ichirocc/MagiTranslator/releases/download/v3.0.0-magi.577/MagiTranslator-3.0.0-magi.577.apk", AppUpdate.apkAddress("v3.0.0-magi.577"), "the APK of a release");
        eq("https://github.com/ichirocc/MagiTranslator/releases/download/v3.0.0-magi.577/MagiTranslator-3.0.0-magi.577.from-575.patch", AppUpdate.patchAddress("3.0.0-magi.575", "v3.0.0-magi.577"), "the patch of a release for the installed version");
        yes(AppUpdate.newer("3.0.0-magi.501", "v3.0.0-magi.502"), "newer version found");
        yes(AppUpdate.newer("3.0.0-magi.999", "v3.0.0-magi.1000"), "compared as numbers");
        yes(!AppUpdate.newer("3.0.0-magi.502", "v3.0.0-magi.502") && !AppUpdate.newer("3.0.0-magi.503", "v3.0.0-magi.502"), "same or older is not newer");
        yes(!AppUpdate.newer("unknown", "v3.0.0-magi.502"), "an unknown installed version claims nothing");
        try {
            java.io.InputStream in = GitHubFiles.capped(new java.io.ByteArrayInputStream(new byte[100]), 50);
            in.read(new byte[100]);
            yes(false, "cap enforced");
        } catch (java.io.IOException e) { yes(e instanceof GitHubFiles.DownloadException, "cap enforced"); }
        if (failed > 0) { System.out.println(failed + " failed"); System.exit(1); }
        System.out.println("all passed");
    }

    private static void eq(Object want, Object got, String what) {
        yes(want.equals(got), what + (want.equals(got) ? "" : ": want " + want + ", got " + got));
    }

    private static void yes(boolean ok, String what) {
        System.out.println((ok ? "ok   " : "FAIL ") + what);
        if (!ok) failed++;
    }
}
