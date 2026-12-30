package nie.translator.rtranslator.bigtr.keeper;

import android.os.Handler;
import android.os.Looper;

import org.json.JSONException;
import org.json.JSONObject;
import org.mozilla.geckoview.GeckoResult;
import org.mozilla.geckoview.GeckoRuntime;
import org.mozilla.geckoview.GeckoSession;
import org.mozilla.geckoview.WebExtension;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;

import nie.translator.rtranslator.bigtr.BigTr;

/**
 * The way from the app to the notebook of the high-accuracy mode: a small built-in extension (assets/bigtr_ext) sits in
 * the kept page and its output frames, and once the notebook's own cell has put its function there (the user pressed
 * play) it carries one JSON message there and the answer back. No click and no typing is done on the page.
 * {@link #call} is for worker threads (it waits); everything else runs on the main thread.
 */
public final class Bridge implements BigTr.Carrier {
    private static final String EXTENSION = "resource://android/assets/bigtr_ext/", ID = "magi-bridge@magitranslator", APP = "magi";

    private final KeepLog log;
    private final Runnable played;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final List<GeckoSession> sessions = new ArrayList<>();
    private final ConcurrentHashMap<Integer, CompletableFuture<String>> waiting = new ConcurrentHashMap<>();
    private final AtomicInteger next = new AtomicInteger();
    private WebExtension extension;
    private volatile WebExtension.Port port;   //the frame that holds the notebook's function; null: not there (yet)

    private final WebExtension.PortDelegate portDelegate = new WebExtension.PortDelegate() {
        @Override
        public void onPortMessage(Object message, WebExtension.Port from) {
            if (!(message instanceof JSONObject)) return;
            JSONObject m = (JSONObject) message;
            if ("ready".equals(m.optString("type"))) {
                port = from;
                log.add("橋: つながりました");
                return;
            }
            CompletableFuture<String> f = waiting.remove(m.optInt("n", -1));
            if (f != null) f.complete(m.optString("reply", ""));
        }

        @Override
        public void onDisconnect(WebExtension.Port gone) {
            if (gone == port) {
                port = null;
                log.add("橋: 切れました");
                for (Integer n : new ArrayList<>(waiting.keySet())) {
                    CompletableFuture<String> f = waiting.remove(n);
                    if (f != null) f.completeExceptionally(new IOException("bridge closed"));
                }
            }
        }
    };

    private final WebExtension.MessageDelegate messages = new WebExtension.MessageDelegate() {
        @Override
        public void onConnect(WebExtension.Port p) {
            p.setDelegate(portDelegate);
        }

        @Override
        public GeckoResult<Object> onMessage(String app, Object message, WebExtension.MessageSender sender) {
            if (message instanceof JSONObject && "play".equals(((JSONObject) message).optString("type"))) ui.post(played);
            return null;
        }
    };

    /** @param played the user pressed the notebook's ▶ */
    Bridge(GeckoRuntime runtime, KeepLog log, Runnable played) {
        this.log = log;
        this.played = played;
        runtime.getWebExtensionController().ensureBuiltIn(EXTENSION, ID).accept(ext -> {
            extension = ext;
            for (GeckoSession s : sessions) s.getWebExtensionController().setMessageDelegate(ext, messages, APP);
        }, e -> log.add("橋: 拡張を入れられませんでした " + e));
    }

    /** every window of the keeper: the notebook's output frame may be in any of them */
    void attach(GeckoSession s) {
        sessions.add(s);
        if (extension != null) s.getWebExtensionController().setMessageDelegate(extension, messages, APP);
    }

    /** whether the notebook's function is in reach (the cell was run and its frame is alive) */
    public boolean connected() {
        return port != null;
    }

    @Override
    public String call(String path, String body, long waitMs) throws Exception {
        final WebExtension.Port p = port;
        if (p == null) throw new IOException("no bridge");
        final int n = next.incrementAndGet();
        CompletableFuture<String> f = new CompletableFuture<>();
        waiting.put(n, f);
        ui.post(() -> {
            try {
                p.postMessage(new JSONObject().put("n", n).put("path", path).put("body", body));
            } catch (JSONException | RuntimeException e) {
                CompletableFuture<String> w = waiting.remove(n);
                if (w != null) w.completeExceptionally(e);
            }
        });
        try {
            return f.get(waitMs, TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            waiting.remove(n);   //a late answer to this number is dropped (stage 1)
            throw e;
        }
    }
}
