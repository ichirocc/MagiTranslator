package nie.translator.rtranslator.tools;

public class OneShotTimer {
    private CustomCountDownTimer countDownTimer;
    private volatile boolean isFinished = false;   //magi.212: read without the lock
    private Callback callback;
    private final Object lock = new Object();

    public OneShotTimer(long duration) {
        countDownTimer = new CustomCountDownTimer(duration, duration) {
            @Override
            public void onTick(long millisUntilFinished) {
            }

            @Override
            public void onFinish() {
                synchronized (lock) {
                    isFinished = true;
                    if (callback != null) {
                        callback.onFinished();
                    }
                }
            }
        };
    }

    public void start() {
        countDownTimer.start();
    }

    public void cancel() {
        synchronized (lock) {
            countDownTimer.cancel();
            callback = null;
        }
    }

    public boolean isFinished() {
        return isFinished;
    }

    public void setCallback(Callback callback) {
        //magi.212: under the lock, and told at once when the timer already ended (it was never told)
        boolean now;
        synchronized (lock) {
            this.callback = callback;
            now = isFinished && callback != null;
        }
        if (now) callback.onFinished();
    }

    public static abstract class Callback {
        public abstract void onFinished();
    }
}
