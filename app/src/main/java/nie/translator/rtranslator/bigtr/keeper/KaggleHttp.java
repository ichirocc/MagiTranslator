package nie.translator.rtranslator.bigtr.keeper;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

import nie.translator.rtranslator.bigtr.KaggleJob;

/** The calls to Kaggle. */
final class KaggleHttp {
    private KaggleHttp() {}

    /** redirects by hand: the key goes to Kaggle's own host only (the answer file is served from elsewhere) */
    static KaggleJob.Reply call(String method, String url, String auth, String body) throws Exception {
        String at = url;
        for (int hop = 0; hop < 5; hop++) {
            URL u = new URL(at);
            if (!"https".equals(u.getProtocol())) throw new java.io.IOException("not https");
            HttpURLConnection h = (HttpURLConnection) u.openConnection();
            h.setInstanceFollowRedirects(false);
            h.setConnectTimeout(20_000);
            h.setReadTimeout(60_000);
            h.setRequestMethod(hop == 0 ? method : "GET");
            if ("www.kaggle.com".equals(u.getHost())) h.setRequestProperty("Authorization", auth);
            h.setRequestProperty("Accept", "application/json");
            h.setRequestProperty("User-Agent", "kaggle-api/v1.7.0");   //the client the calls were checked with on the real Kaggle
            try {
                if (hop == 0 && body != null) {
                    h.setDoOutput(true);
                    h.setRequestProperty("Content-Type", "application/json");
                    h.getOutputStream().write(body.getBytes(StandardCharsets.UTF_8));
                }
                int code = h.getResponseCode();
                String to = h.getHeaderField("Location");
                if (code / 100 == 3 && to != null) { at = new URL(u, to).toString(); continue; }
                InputStream in = code / 100 == 2 ? h.getInputStream() : h.getErrorStream();
                return new KaggleJob.Reply(code, in == null ? "" : new String(all(in), StandardCharsets.UTF_8));
            } finally {
                h.disconnect();
            }
        }
        throw new java.io.IOException("too many redirects");
    }

    static byte[] all(InputStream in) throws java.io.IOException {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        byte[] b = new byte[8192];
        for (int n; (n = in.read(b)) > 0 && o.size() < 4_000_000; ) o.write(b, 0, n);
        return o.toByteArray();
    }
}
