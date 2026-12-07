package nie.translator.rtranslator.tools

import android.app.Activity
import android.app.Application
import android.os.Bundle
import java.util.concurrent.atomic.AtomicInteger

/**
 * magi.175: whether one of the app's activities is on screen (started, not stopped). Gemini Nano (AICore) refuses
 * background use with BACKGROUND_USE_BLOCKED (device log magi.172, visibilityChanged=false): every call then cost
 * 60-320 ms before the usual path translated. Callers skip Nano while this is false.
 * Global.isForeground() is not used: nothing registers Global as a lifecycle observer, so it never changes.
 */
object AppForeground {
    private val started = AtomicInteger(0)

    @JvmStatic
    fun init(app: Application) {
        app.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
            override fun onActivityStarted(activity: Activity) { started.incrementAndGet() }
            override fun onActivityStopped(activity: Activity) { if (started.decrementAndGet() < 0) started.set(0) }
            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {}
            override fun onActivityResumed(activity: Activity) {}
            override fun onActivityPaused(activity: Activity) {}
            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) {}
            override fun onActivityDestroyed(activity: Activity) {}
        })
    }

    @JvmStatic
    fun isForeground(): Boolean = started.get() > 0
}
