package nie.translator.rtranslator.tools;

import android.app.ActivityManager;
import android.app.ApplicationExitInfo;
import android.content.Context;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * Why the app's process ended the last times, as Android recorded it. A crash in native code (Rust, C++) or an end for
 * lack of memory never reaches the Java crash handler of CrashLog. Of a native crash only the signal and the place in
 * the library are shown: the abort message and the memory of the record can hold a piece of the conversation.
 */
final class ExitReasons {
    private static final int SHOWN = 5, OTHERS = 2, LOOKED = 40;
    private static final int FRAMES = 12;

    private ExitReasons() {}

    /** the section of the log screen; "" when Android has no record */
    static String recent(Context context) {
        StringBuilder sb = new StringBuilder();
        try {
            ActivityManager am = (ActivityManager) context.getSystemService(Context.ACTIVITY_SERVICE);
            //the page processes of the high-accuracy mode end often and by design: with the newest SHOWN of all
            //processes they pushed the app's own ends out of the list (device log magi.629)
            int own = 0, others = 0;
            for (ApplicationExitInfo e : am.getHistoricalProcessExitReasons(null, 0, LOOKED)) {
                boolean main = e.getProcessName() == null || e.getProcessName().indexOf(':') < 0;
                if (main ? own++ >= SHOWN : others++ >= OTHERS) continue;
                sb.append(new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(new Date(e.getTimestamp())))
                        .append("  ").append(where(e.getProcessName())).append(name(e.getReason())).append("  status ").append(e.getStatus())
                        .append("  pss ").append(e.getPss() / 1024).append(" MB  rss ").append(e.getRss() / 1024).append(" MB\n");
                if (e.getReason() != ApplicationExitInfo.REASON_CRASH_NATIVE) continue;
                try (InputStream in = e.getTraceInputStream()) {
                    if (in != null) sb.append(nativeCrash(in.readAllBytes()));
                } catch (Exception x) {
                    sb.append("  (").append(x.getClass().getSimpleName()).append(")\n");
                }
            }
        } catch (RuntimeException e) {
            sb.append("(読めませんでした: ").append(e.getClass().getSimpleName()).append(")\n");
        }
        return sb.length() == 0 ? "" : "\n=== アプリが終わった理由（新しい順） ===\n" + sb;
    }

    private static String name(int reason) {
        switch (reason) {
            case ApplicationExitInfo.REASON_CRASH: return "Java のクラッシュ";
            case ApplicationExitInfo.REASON_CRASH_NATIVE: return "ネイティブのクラッシュ";
            case ApplicationExitInfo.REASON_LOW_MEMORY: return "メモリー不足";
            case ApplicationExitInfo.REASON_ANR: return "応答なし";
            case ApplicationExitInfo.REASON_SIGNALED: return "シグナルで終了";
            case ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE: return "使いすぎで終了";
            case ApplicationExitInfo.REASON_USER_REQUESTED: return "利用者が終了";
            case ApplicationExitInfo.REASON_EXIT_SELF: return "自分で終了";
            //magi.614: read as kills for memory in a log review (12-29); these are the system's ordinary ends of a process
            case 16: return "アプリの更新";   //REASON_PACKAGE_UPDATED (API 34)
            case 11: return "利用者が止めた";   //REASON_USER_STOPPED (numbers: the plain-Java test has its own small ApplicationExitInfo)
            case 12: return "頼っていた処理が終了";   //REASON_DEPENDENCY_DIED
            case 8: return "権限の変更";   //REASON_PERMISSION_CHANGE
            case 14: return "凍結中に終了";
            case 15: return "アプリの状態の変更で終了";
            default: return "理由 " + reason;
        }
    }

    /**
     * The NPU measurement runs once per version in a process of its own and ends itself with a signal: about 35 s after
     * each update it was read as the app killed for lack of memory.
     */
    static String where(String process) {
        int colon = process == null ? -1 : process.indexOf(':');
        if (colon < 0) return "";
        return process.endsWith(":npuprobe") ? "[NPU の測定（終わると自分で閉じる）] " : "[" + process.substring(colon + 1) + "] ";
    }

    /** The signal and the crashed thread's innermost frames of Android's record (tombstone.proto of AOSP). */
    static String nativeCrash(byte[] tombstone) {
        StringBuilder sb = new StringBuilder();
        try {
            Proto t = new Proto(tombstone, 0, tombstone.length);
            long tid = -1;
            String signal = "";
            List<Proto> threads = new ArrayList<>();
            while (t.next()) {
                if (t.field == 6) tid = t.number;                        // tid
                else if (t.field == 10) signal = text(t.inner(), 2);     // signal_info.name
                else if (t.field == 16) threads.add(t.inner());          // threads: map<uint32, Thread>
            }
            sb.append("  ").append(signal.isEmpty() ? "signal ?" : signal).append('\n');
            for (Proto entry : threads) {
                long id = -1;
                Proto thread = null;
                while (entry.next()) {
                    if (entry.field == 1) id = entry.number;
                    else if (entry.field == 2) thread = entry.inner();
                }
                if (id != tid || thread == null) continue;
                int n = 0;
                while (thread.next() && n < FRAMES) {
                    if (thread.field != 4) continue;                     // current_backtrace
                    long at = 0;
                    String function = "", file = "";
                    Proto f = thread.inner();
                    while (f.next()) {
                        if (f.field == 1) at = f.number;                 // rel_pc
                        else if (f.field == 4) function = f.string();
                        else if (f.field == 6) file = f.string();
                    }
                    sb.append("  #").append(n++).append(' ').append(file.substring(file.lastIndexOf('/') + 1))
                            .append(" +0x").append(Long.toHexString(at)).append(' ').append(function).append('\n');
                }
            }
        } catch (IndexOutOfBoundsException e) {
            sb.append("  (記録が途中で切れています)\n");
        }
        return sb.toString();
    }

    private static String text(Proto p, int field) {
        while (p.next()) if (p.field == field) return p.string();
        return "";
    }

    /** the fields of one protobuf message, in order */
    private static final class Proto {
        private final byte[] b;
        private final int end;
        private int at, from, to;
        int field;
        long number;

        Proto(byte[] b, int at, int end) { this.b = b; this.at = at; this.end = end; }

        boolean next() {
            if (at >= end) return false;
            long key = varint();
            field = (int) (key >>> 3);
            from = to = at;
            switch ((int) key & 7) {
                case 0: number = varint(); break;
                case 1: at += 8; break;
                case 5: at += 4; break;
                case 2:
                    long n = varint();
                    if (n < 0 || n > end - at) throw new IndexOutOfBoundsException();
                    from = at;
                    at = to = at + (int) n;
                    break;
                default: throw new IndexOutOfBoundsException();
            }
            return true;
        }

        Proto inner() { return new Proto(b, from, to); }
        String string() { return new String(b, from, to - from, StandardCharsets.UTF_8); }

        private long varint() {
            long v = 0;
            for (int s = 0; s < 64; s += 7) {
                if (at >= end) throw new IndexOutOfBoundsException();
                byte x = b[at++];
                v |= (long) (x & 0x7f) << s;
                if (x >= 0) return v;
            }
            throw new IndexOutOfBoundsException();
        }
    }
}
