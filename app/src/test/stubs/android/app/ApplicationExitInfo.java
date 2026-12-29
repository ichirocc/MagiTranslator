package android.app;

import java.io.IOException;
import java.io.InputStream;

/** The reason codes keep Android's values (they are compile-time constants in a switch). */
public class ApplicationExitInfo {
    public static final int REASON_EXIT_SELF = 1;
    public static final int REASON_SIGNALED = 2;
    public static final int REASON_LOW_MEMORY = 3;
    public static final int REASON_CRASH = 4;
    public static final int REASON_CRASH_NATIVE = 5;
    public static final int REASON_ANR = 6;
    public static final int REASON_EXCESSIVE_RESOURCE_USAGE = 9;
    public static final int REASON_USER_REQUESTED = 10;

    public long getTimestamp() { return 0; }
    public int getReason() { return 0; }
    public int getStatus() { return 0; }
    public long getPss() { return 0; }
    public long getRss() { return 0; }
    public InputStream getTraceInputStream() throws IOException { return null; }
    public String getProcessName() { return null; }
}
