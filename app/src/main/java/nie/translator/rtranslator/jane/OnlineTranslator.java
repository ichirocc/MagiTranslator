package nie.translator.rtranslator.jane;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;

/**
 * Online Japanese <-> Nepali translation through Microsoft Translator (v3, free tier F0: 2 million characters a
 * month). Used only when the user entered a key in the settings: the app then races it against the on-device
 * translation and takes whichever is first with no hard issue (Translator). Sends the sentence to Microsoft.
 */
public final class OnlineTranslator {
    private static final String ENDPOINT = "https://api.cognitive.microsofttranslator.com/translate?api-version=3.0";
    static final int TIMEOUT_MS = 4000;

    private final String key, region;

    public OnlineTranslator(String key, String region) {
        this.key = key == null ? "" : key.trim();
        this.region = region == null ? "" : region.trim();
    }

    public boolean usable() { return !key.isEmpty(); }

    /** The translation, or an IOException (no network, bad key, quota, timeout). */
    public String translate(String text, String from, String to) throws IOException {
        if (!usable()) throw new IOException("no key");
        URL url = java.net.URI.create(ENDPOINT + "&from=" + URLEncoder.encode(from, "UTF-8") + "&to=" + URLEncoder.encode(to, "UTF-8")).toURL();
        HttpURLConnection c = (HttpURLConnection) url.openConnection();
        try {
            c.setConnectTimeout(TIMEOUT_MS);
            c.setReadTimeout(TIMEOUT_MS);
            c.setRequestMethod("POST");
            c.setDoOutput(true);
            c.setRequestProperty("Content-Type", "application/json; charset=UTF-8");
            c.setRequestProperty("Ocp-Apim-Subscription-Key", key);
            if (!region.isEmpty()) c.setRequestProperty("Ocp-Apim-Subscription-Region", region);
            byte[] body = ("[{\"Text\":" + quote(text) + "}]").getBytes(StandardCharsets.UTF_8);
            try (OutputStream o = c.getOutputStream()) { o.write(body); }
            int code = c.getResponseCode();
            if (code != 200) throw new IOException("online translation HTTP " + code);
            try (InputStream in = c.getInputStream()) {
                String out = firstText(read(in));
                if (out == null || out.trim().isEmpty()) throw new IOException("online translation: empty");
                return out.trim();
            }
        } finally {
            c.disconnect();
        }
    }

    // ---- minimal JSON (no Android classes, so it runs in the desktop tests)

    static String quote(String s) {
        StringBuilder b = new StringBuilder("\"");
        for (char ch : s.toCharArray()) {
            switch (ch) {
                case '"': b.append("\\\""); break;
                case '\\': b.append("\\\\"); break;
                case '\n': b.append("\\n"); break;
                case '\r': b.append("\\r"); break;
                case '\t': b.append("\\t"); break;
                default:
                    if (ch < 0x20) b.append(String.format("\\u%04x", (int) ch));
                    else b.append(ch);
            }
        }
        return b.append('"').toString();
    }

    /** The first "text" value of [{"translations":[{"text":"...","to":"ne"}]}]. */
    static String firstText(String json) {
        int i = json.indexOf("\"translations\"");
        if (i < 0) return null;
        i = json.indexOf("\"text\"", i);
        if (i < 0) return null;
        i = json.indexOf('"', json.indexOf(':', i) + 1);
        if (i < 0) return null;
        StringBuilder b = new StringBuilder();
        for (int j = i + 1; j < json.length(); j++) {
            char ch = json.charAt(j);
            if (ch == '"') return b.toString();
            if (ch == '\\' && j + 1 < json.length()) {
                char e = json.charAt(++j);
                switch (e) {
                    case 'n': b.append('\n'); break;
                    case 'r': b.append('\r'); break;
                    case 't': b.append('\t'); break;
                    case 'b': b.append('\b'); break;
                    case 'f': b.append('\f'); break;
                    case 'u':
                        if (j + 4 < json.length()) { b.append((char) Integer.parseInt(json.substring(j + 1, j + 5), 16)); j += 4; }
                        break;
                    default: b.append(e);
                }
            } else {
                b.append(ch);
            }
        }
        return null;
    }

    private static String read(InputStream in) throws IOException {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        byte[] buf = new byte[4096];
        for (int n; (n = in.read(buf)) > 0; ) o.write(buf, 0, n);
        return new String(o.toByteArray(), StandardCharsets.UTF_8);
    }
}
