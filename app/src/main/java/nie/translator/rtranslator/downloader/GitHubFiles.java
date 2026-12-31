package nie.translator.rtranslator.downloader;

import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URL;
import java.util.Locale;

/**
 * Downloads a user dictionary / PLaMo adapter from GitHub (a Releases asset or a raw file). Only https on
 * github.com / raw.githubusercontent.com is accepted, redirects are followed only to GitHub's download hosts,
 * and the body is capped (the adapter limit), so a wrong address cannot fill the storage. Plain Java (no
 * Android classes): unit-tested in GitHubAddressTest.
 */
public final class GitHubFiles {
    private GitHubFiles() {}

    /** The largest file accepted (PLaMo adapters are up to 256 MB). */
    public static final long MAX_BYTES = 256L << 20;
    private static final String[] START_HOSTS = {"github.com", "raw.githubusercontent.com"};
    private static final String[] REDIRECT_HOSTS = {"github.com", "raw.githubusercontent.com", "objects.githubusercontent.com",
            "release-assets.githubusercontent.com", "codeload.github.com"};

    /** A download failure (as opposed to a file that is not a dictionary). */
    public static final class DownloadException extends IOException {
        public DownloadException(String m) { super(m); }
    }

    public static boolean isAllowed(String url) { return hostIn(url, START_HOSTS); }

    static boolean hostIn(String url, String[] hosts) {
        try {
            URI u = new URI(url);
            if (!"https".equalsIgnoreCase(u.getScheme()) || u.getHost() == null || u.getUserInfo() != null) return false;
            String h = u.getHost().toLowerCase(Locale.ROOT);
            for (String x : hosts) if (h.equals(x)) return true;
            return false;
        } catch (Exception e) {
            return false;
        }
    }

    /** A redirect's Location (absolute or relative) against the current address. */
    static String resolve(String cur, String location) throws DownloadException {
        try {
            return URI.create(cur).resolve(location).toString();
        } catch (IllegalArgumentException e) {
            throw new DownloadException("bad redirect address");
        }
    }

    /**
     * A file page address (https://github.com/OWNER/REPO/blob/BRANCH/PATH, what the browser shows) as the address
     * of the file itself (https://raw.githubusercontent.com/OWNER/REPO/BRANCH/PATH): the page is HTML, which is
     * not a dictionary. Any other address is returned as given.
     */
    static String rawUrl(String url) {
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("^(?i:https://github\\.com)/([^/?#]+)/([^/?#]+)/blob/(.+?)(?:[?#].*)?$").matcher(url);
        return m.matches() ? "https://raw.githubusercontent.com/" + m.group(1) + "/" + m.group(2) + "/" + m.group(3) : url;
    }

    /** URL from an address (URI.toURL: the URL(String) constructor is deprecated). */
    private static URL toUrl(String s) throws IOException {
        try {
            return URI.create(s).toURL();
        } catch (IllegalArgumentException e) {
            throw new DownloadException("bad address");
        }
    }

    /** Where a page on github.com redirects to, read without following it; null when it does not redirect. */
    static String redirectOf(String url) throws IOException {
        if (!isAllowed(url)) throw new DownloadException("not a GitHub https address");
        HttpURLConnection c = (HttpURLConnection) toUrl(url).openConnection();
        try {
            c.setInstanceFollowRedirects(false);
            c.setRequestMethod("HEAD");
            c.setConnectTimeout(15000);
            c.setReadTimeout(15000);
            c.setRequestProperty("User-Agent", "MagiTranslator");
            int code = c.getResponseCode();
            String next = c.getHeaderField("Location");
            return code >= 300 && code < 400 && next != null ? resolve(url, next) : null;
        } finally {
            c.disconnect();
        }
    }

    /** Opens the file for reading (following up to 5 redirects within GitHub's hosts), capped at MAX_BYTES. */
    public static InputStream open(String url) throws IOException {
        return openIfChanged(url, null, null);
    }

    /**
     * As {@link #open}, for a file fetched before: {@code etag} is the mark the server gave then (null: none), and
     * null comes back when the file still carries it. {@code newEtag[0]} gets the mark of the file opened (or null).
     */
    public static InputStream openIfChanged(String url, String etag, String[] newEtag) throws IOException {
        if (!isAllowed(url)) throw new DownloadException("not a GitHub https address");
        String cur = rawUrl(url.trim());
        for (int hop = 0; hop < 6; hop++) {
            HttpURLConnection c = (HttpURLConnection) toUrl(cur).openConnection();
            c.setInstanceFollowRedirects(false);
            c.setConnectTimeout(15000);
            c.setReadTimeout(30000);
            c.setRequestProperty("User-Agent", "MagiTranslator");
            if (etag != null) c.setRequestProperty("If-None-Match", etag);
            int code;
            try { code = c.getResponseCode(); } catch (IOException e) { c.disconnect(); throw e; }   //magi.212: not left open
            if (code == 304 && etag != null) { c.disconnect(); return null; }
            if (code >= 300 && code < 400) {
                String next = c.getHeaderField("Location");
                c.disconnect();
                if (next == null) throw new DownloadException("redirect without location");
                next = resolve(cur, next);
                if (!hostIn(next, REDIRECT_HOSTS)) throw new DownloadException("redirect outside GitHub");
                cur = next;
                continue;
            }
            if (code != 200) { c.disconnect(); throw new DownloadException("HTTP " + code); }
            if (newEtag != null && newEtag.length > 0) newEtag[0] = c.getHeaderField("ETag");
            long len = c.getContentLengthLong();
            if (len > MAX_BYTES) { c.disconnect(); throw new DownloadException("file too large"); }
            InputStream body;
            try { body = c.getInputStream(); } catch (IOException e) { c.disconnect(); throw e; }
            InputStream capped = capped(body, MAX_BYTES);
            return new FilterInputStream(capped) {   //magi.212: closing the stream ends the connection too
                @Override public void close() throws IOException { try { super.close(); } finally { c.disconnect(); } }
            };
        }
        throw new DownloadException("too many redirects");
    }

    /** A stream that fails once more than {@code max} bytes have been read. */
    static InputStream capped(InputStream in, long max) {
        return new FilterInputStream(in) {
            long n;
            private void count(long k) throws IOException { if (k > 0 && (n += k) > max) throw new DownloadException("file too large"); }
            @Override public int read() throws IOException { int b = super.read(); if (b >= 0) count(1); return b; }
            @Override public int read(byte[] b, int off, int len) throws IOException { int r = super.read(b, off, len); count(r); return r; }
            //magi.212: skipped bytes count too (skip went past the cap unseen)
            @Override public long skip(long k) throws IOException { long r = super.skip(k); count(r); return r; }
        };
    }
}
