// Modified for MagiTranslator by the MagiTranslator contributors (2026); the changes are in the git history.
/*
 * Copyright 2016 Luca Martino.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copyFile of the License at
 *
 * http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package nie.translator.rtranslator.voice_translation;

import android.Manifest;
import android.app.Notification;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Messenger;
import android.os.PowerManager;
import android.util.Log;

import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;

import java.util.ArrayList;

import nie.translator.rtranslator.GeneralService;
import nie.translator.rtranslator.Global;
import nie.translator.rtranslator.tools.gui.messages.Message;
import nie.translator.rtranslator.tools.OneShotTimer;
import nie.translator.rtranslator.tools.CustomLocale;
import nie.translator.rtranslator.tools.Tools;
import nie.translator.rtranslator.tools.gui.messages.GuiMessage;
import nie.translator.rtranslator.tools.services_communication.ServiceCallback;
import nie.translator.rtranslator.tools.services_communication.ServiceCommunicator;
import nie.translator.rtranslator.voice_translation.neural_networks.voice.Recognizer;
import nie.translator.rtranslator.voice_translation.neural_networks.voice.RecognizerListener;
import nie.translator.rtranslator.voice_translation.neural_networks.voice.Recorder;


public abstract class VoiceTranslationService extends GeneralService {
    private static final int TIME_BEFORE_REACTIVATING_MIC_AFTER_TTS = 500;

    public static final int AUTO_LANGUAGE = 0;
    public static final int FIRST_LANGUAGE = 1;
    public static final int SECOND_LANGUAGE = 2;
    // commands
    public static final int GET_ATTRIBUTES = 6;
    public static final int START_MIC = 0;
    public static final int STOP_MIC = 1;
    public static final int START_SOUND = 2;
    public static final int STOP_SOUND = 3;
    public static final int SET_EDIT_TEXT_OPEN = 7;
    public static final int RECEIVE_TEXT = 4;
    public static final int SPEAK_TEXT = 18;
    public static final int STOP_SPEAKING_TEXT = 19;
    // callbacks
    public static final int ON_TTS_STARTED = 25;
    public static final int ON_TTS_DONE = 26;
    public static final int ON_ATTRIBUTES = 5;
    public static final int ON_VOICE_STARTED = 0;
    public static final int ON_VOICE_ENDED = 1;
    public static final int ON_VOLUME_LEVEL = 17;
    public static final int ON_MIC_ACTIVATED = 10;
    public static final int ON_MIC_DEACTIVATED = 11;
    public static final int ON_MESSAGE = 2;
    public static final int ON_MESSAGE_REMOVED = 61;
    public static final int ON_BUSY = 62;   //magi.197: recognising / translating / idle, for the operator
    public static final int BUSY_IDLE = 0, BUSY_RECOGNIZING = 1, BUSY_TRANSLATING = 2;   //magi.191: a bubble taken away (an early bubble with nothing to translate)
    public static final int ON_CONNECTED_BLUETOOTH_HEADSET = 15;
    public static final int ON_DISCONNECTED_BLUETOOTH_HEADSET = 16;
    public static final int ON_STOPPED = 6;

    // errors
    public static final int MISSING_MIC_PERMISSION = 400;

    // objects
    Notification notification;
    protected Recorder.Callback mVoiceCallback;
    protected Handler clientHandler;
    @Nullable
    protected Recorder mVoiceRecorder;   //this will be null if the user has not granted mic permission
    protected TTSEngine.TTSEngineListener ttsListener;
    @Nullable
    protected TTSEngine ttsEngine;
    protected Handler mainHandler;
    private static final Object MIC_RESTART_TOKEN = new Object();   //cancels only the delayed mic restart
    /** set first thing in onDestroy: no callback (TTS end, delayed mic restart) may reopen the mic afterwards */
    protected volatile boolean destroyed = false;
    protected Handler mainTTSHandler;
    private static final long WAKELOCK_TIMEOUT = 600 * 1000L;  // 10 minutes, so if the service stopped without calling onDestroyed the wakeLock would still be released within 10 minutes (the wakeLock will be reacquired before the 10 minutes if the service is still running)
    private OneShotTimer wakeLockTimer;  // to reactivate the timer every 10 minutes, so as long as the service is active the wakelock will never expire
    private PowerManager.WakeLock screenWakeLock;

    // variables
    private ArrayList<GuiMessage> messages = new ArrayList<>(); // messages exchanged since the beginning of the service
    //magi.212: volatile: written on the main thread, read by the recorder's and the recognizer's callbacks
    protected volatile boolean isMicMute = false;
    protected volatile boolean isAudioMute = false;
    protected boolean isEditTextOpen = false;
    protected final Object mLock = new Object();
    protected volatile boolean isMicActivated = true;
    protected volatile boolean isMicAutomatic = true;
    protected volatile boolean manualRecognizingFirstLanguage = false;
    protected volatile boolean manualRecognizingSecondLanguage = false;
    protected volatile boolean manualRecognizingAutoLanguage = false;


    @Override
    public void onCreate() {
        super.onCreate();
        mainHandler = new Handler(this.getMainLooper());
        mainTTSHandler = new Handler(this.getMainLooper());
        //reset translator last input and last output text
        /*if(((Global) getApplication())!=null){
            Translator translator = ((Global) getApplication()).getTranslator();
            if(translator != null){
                translator.resetLastInputOutput();
            }
        }*/
        // wake lock initialization (to keep the process active when the phone is on standby)
        acquireWakeLock();
        getApplication().registerActivityLifecycleCallbacks(uiLifecycle);   //magi.244
        // tts initialization
        ttsListener = new TTSEngine.TTSEngineListener() {
            @Override
            void onUtteranceStarting(GuiMessage message, boolean first) {
                //if (ttsEngine != null && shouldDeactivateMicDuringTTS() && ttsEngine.isEmpty() && !ttsEngine.isPaused()) {
                notifyTTSStarted(String.valueOf(message.getMessageID()));
                //a mic restart scheduled at the end of the previous reading must not fire during this one (the mic
                //would hear the TTS)
                mainHandler.removeCallbacksAndMessages(MIC_RESTART_TOKEN);
                //same condition as the restart in onUtteranceFinished, so a mic stopped here is always started again
                //(they once differed and the conversation stopped after the first reading)
                if(first && shouldDeactivateMicDuringTTS()) {
                    if (isMicAutomatic) stopVoiceRecorder();
                    notifyMicDeactivated();   // we notify the client
                }
            }

            @Override
            void onUtteranceFinished(GuiMessage message, boolean last) {
                if(message != null) {
                    notifyTTSDone(String.valueOf(message.getMessageID()));
                }
                if(last) {
                    // start the task because this thread is not allowed to start the Recorder
                    mainHandler.postDelayed(new Runnable() {
                        @Override
                        public void run() {
                            if (destroyed) return;
                            if (ttsEngine != null && !ttsEngine.isEmpty()) return;   //another reading is queued: it restarts the mic when it ends
                            if (shouldDeactivateMicDuringTTS()) {
                                if (!isMicMute) {
                                    startVoiceRecorder();
                                }
                                notifyMicActivated();
                            }
                        }
                    }, MIC_RESTART_TOKEN, TIME_BEFORE_REACTIVATING_MIC_AFTER_TTS);
                }
            }

            @Override
            void onInitError(int reason) {
                ttsEngine = null;
                notifyError(new int[]{reason}, -1);
                isAudioMute = true;
            }
        };
        initializeTTS();
    }

    private void initializeTTS() {
        //magi.327 (owner 12-14: reading aloud is not needed): no engine is made. Every use checks ttsEngine for null,
        //so nothing is spoken, no TextToSpeech is bound, and a translation goes on as one that is not read aloud
        ttsEngine = null;
    }

    public abstract void initializeVoiceRecorder();

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if(intent == null){  //this means that the process has been restarted automatically by Android
            stopForeground(STOP_FOREGROUND_REMOVE);
            stopSelf(startId);
            return super.onStartCommand(null, flags, startId);
        }
        if (notification == null) {
            notification = intent.getParcelableExtra("notification", Notification.class);
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            int serviceType;
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
                serviceType = ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE;
            } else {
                serviceType = ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC;
            }
            if (notification != null) {
                startForeground(11, notification, serviceType);
            }
        }else{
            startForeground(11, notification);
        }
        return super.onStartCommand(intent, flags, startId);
    }

    /** magi.212: Android 15+: a data-sync foreground service (no microphone permission) whose daily time is used up
     *  must stop, or the system ends the app; the screen starts it again when it comes back */
    @Override
    public void onTimeout(int startId, int fgsType) {
        android.util.Log.w("service", "foreground time used up (type " + fgsType + "): stopping");
        stopForeground(STOP_FOREGROUND_REMOVE);
        stopSelf();
    }

    /**
     * The app swiped away from the recent apps: listening stops, as with Back (the owner's rule: a closed app does not
     * listen). The microphone is closed here, not in onDestroy: that waits until the screen's binding is gone.
     */
    @Override
    public void onTaskRemoved(Intent rootIntent) {
        android.util.Log.i("service", "removed from the recent apps: stopping");
        isMicMute = true;   //nothing that ends late (speech, a translation) opens it again
        stopVoiceRecorder();   //the automatic recording only
        cancelManualInBackground();
        if (ttsEngine != null) ttsEngine.stop();
        stopForeground(STOP_FOREGROUND_REMOVE);
        stopSelf();
        super.onTaskRemoved(rootIntent);
    }

    protected boolean isAudioMute() {
        return isAudioMute;
    }

    // voice recorder

    /*private static class StartVoiceRecorderTask extends AsyncTask<VoiceTranslationService, Void, VoiceTranslationService> {
        @Override
        protected VoiceTranslationService doInBackground(VoiceTranslationService... voiceTranslationServices) {
            if (voiceTranslationServices.length > 0) {
                return voiceTranslationServices[0];
            }
            return null;
        }

        @Override
        protected void onPostExecute(VoiceTranslationService voiceTranslationService) {
            super.onPostExecute(voiceTranslationService);
            if (voiceTranslationService != null) {
                voiceTranslationService.startVoiceRecorder();
            }
        }
    }*/

    @Nullable
    private volatile String lastNotStarted;

    public void startVoiceRecorder() {
        if (destroyed) return;   // a late callback (TTS end, delayed restart) after onDestroy must not reopen the mic
        //magi.425 (device 12-21 18:22:33 / 18:39:30): this was logged before the mute check, so a late recognition
        //callback after the background stop read as the mic reopening; the mic stays off while isMicMute is set
        //with the microphone off this runs after every utterance: the same "not started" is logged once until it changes
        String said = isMicMute ? (stoppedInBackground ? "recorder not started: stopped in the background"
                : "recorder not started: microphone off (automatic listening; a recording by the button is not this)") : "recorder started";
        if (!isMicMute || !said.equals(lastNotStarted)) Log.i("recorder", said);
        lastNotStarted = isMicMute ? said : null;
        if (!Tools.hasPermissions(this, Global.REQUIRED_PERMISSIONS_VOICE)) {
            notifyError(new int[]{MISSING_MIC_PERMISSION}, -1);
        } else if(isMicAutomatic){
            if(mVoiceRecorder == null){
                initializeVoiceRecorder();
            }
            if (mVoiceRecorder != null && !isMicMute) {
                //not a restart: the end of a translation used to restart a running recorder, and the sentence the
                //speaker was already saying was lost
                keepAwake();
                mVoiceRecorder.startIfIdle();
            }
            //magi.279 (desk check): onDestroy may have run between the check above and here (this runs on the
            //recognition thread): a recorder made or started after it is released at once, never left holding the mic
            if (destroyed) {
                Recorder r = mVoiceRecorder;
                if (r != null) { try { r.stop(); r.destroy(); } catch (RuntimeException ignored) {} }
            }
        }
    }

    public void stopVoiceRecorder() {
        Log.i("recorder", "recorder stopped");
        if (mVoiceRecorder != null && isMicAutomatic) {
            mVoiceRecorder.stop();
        }
    }

    public void endVoice() {
        if(mVoiceRecorder != null) {
            mVoiceRecorder.end();
        }
    }

    protected int getVoiceRecorderSampleRate() {
        if (mVoiceRecorder != null) {
            return mVoiceRecorder.getSampleRate();
        } else {
            return 0;
        }
    }

    protected boolean isMetaText(String text){
        return nie.translator.rtranslator.voice_translation.neural_networks.voice.HeldPart.isMeta(text);
    }

    // tts
    public synchronized void speak(GuiMessage message, CustomLocale language) {
        if (nie.translator.rtranslator.tools.StaleQueueDrop.isMark(message.getMessage().getText())) return;   //a mark, no translation
        synchronized (mLock) {
            if (ttsEngine != null && ttsEngine.isActive()) {
                ttsEngine.speak(message, language);
            }
        }
    }

    protected boolean shouldDeactivateMicDuringTTS() {
        return true;
    }

    protected boolean isBluetoothHeadsetConnected() {
        return false;
    }

    // messages

    protected void addOrUpdateMessage(GuiMessage message) {
        nie.translator.rtranslator.tools.ScreenOffKeeper.rowsChanged();
        nie.translator.rtranslator.tools.TalkHistory.rowsChanged();
        if(message.getMessageID() != -1) {
            for (int i = 0; i < messages.size(); i++) {
                if (messages.get(i).getMessageID() == message.getMessageID()) {
                    messages.set(i, message);
                    return;
                }
            }
        }
        messages.add(message);
    }

    /** the last row that is such a one, or null */
    protected GuiMessage lastRow(java.util.function.Predicate<GuiMessage> such) {
        for (int i = messages.size() - 1; i >= 0; i--) if (such.test(messages.get(i))) return messages.get(i);
        return null;
    }

    protected boolean isLastRow(long messageID) {
        return !messages.isEmpty() && messages.get(messages.size() - 1).getMessageID() == messageID;
    }

    /** the rows to keep while the screen is off (any thread); a row that only says "listening" is none */
    protected java.util.List<nie.translator.rtranslator.tools.ScreenOffStore.Row> rowsToKeep() {
        java.util.List<nie.translator.rtranslator.tools.ScreenOffStore.Row> rows = new ArrayList<>();
        for (GuiMessage m : new ArrayList<>(messages)) {
            if (m == null || m.getState() != GuiMessage.STATE_NORMAL || m.getMessage() == null
                    || m.getSourceLanguage() == null || m.getContentLanguage() == null) continue;
            rows.add(new nie.translator.rtranslator.tools.ScreenOffStore.Row(m.getTime(), m.isMine(), m.isFinal(),
                    m.getSourceLanguage().getCode(), m.getContentLanguage().getCode(), m.getMessage().getTextToTranslate(), m.getMessage().getText()));
        }
        return rows;
    }

    // other

    private void startWakeLockReactivationTimer(final OneShotTimer.Callback callback) {
        mainHandler.post(new Runnable() {
            @Override
            public void run() {
                wakeLockTimer = new OneShotTimer(WAKELOCK_TIMEOUT - 10000);  //si riattiva 10 secondi prima cosi da essere sicuri che non ci siano istanti in cui il wakelock è rilasciato
                wakeLockTimer.setCallback(callback);
                wakeLockTimer.start();
            }
        });
    }

    private void resetWakeLockReactivationTimer() {
        mainHandler.post(new Runnable() {
            @Override
            public void run() {
                if (wakeLockTimer != null) {
                    wakeLockTimer.cancel();
                    wakeLockTimer = null;
                }
            }
        });
    }

    // ===== magi.244 (Ken 12-11: the conversation is not used with the screen off): device 12-10 20:42-02:53, the app
    // in the background kept the microphone and its wake lock for 6 hours: 56 parts of household noise recognised at
    // 3-5 s each (the background CPU is slower), translations refused for memory. Once no screen of the app has been
    // visible for BACKGROUND_STOP_MS, recording stops and the wake lock is let go; it starts again when the app is
    // shown (unless the user had turned the microphone off himself) =====
    static final long BACKGROUND_STOP_MS = 60_000L;
    private boolean stoppedInBackground = false;
    private final Runnable backgroundStop = this::stopInBackground;
    /** magi.326: screens of the app started and not stopped (the process importance is always 125 while a foreground
     *  service runs, so it never told that the app was out of sight) */
    private final java.util.Set<Integer> shownActivities = new java.util.HashSet<>();
    /** magi.406: settings screens shown (recording stops while one is shown) */
    private final java.util.Set<Integer> settingsShown = new java.util.HashSet<>();
    private final android.app.Application.ActivityLifecycleCallbacks uiLifecycle = new android.app.Application.ActivityLifecycleCallbacks() {
        @Override public void onActivityStarted(@androidx.annotation.NonNull android.app.Activity a) {
            //magi.406 (device 12-20 08:56:31-08:57:44): the settings screen counted as the app shown and the microphone
            //went on cutting the TV's songs (6 parts). The settings screen stops recording at once; the conversation
            //screen shown again starts it as after the background stop
            if (a instanceof nie.translator.rtranslator.settings.SettingsActivity) {
                settingsShown.add(System.identityHashCode(a));
                mainHandler.removeCallbacks(backgroundStop);
                if (shownActivities.isEmpty()) mainHandler.post(backgroundStop);
                return;
            }
            shownActivities.add(System.identityHashCode(a));
            mainHandler.removeCallbacks(backgroundStop);
            if (stoppedInBackground && !destroyed) {
                stoppedInBackground = false;
                lastVoiceAt = android.os.SystemClock.elapsedRealtime();   //magi.325: the quiet time counts again from here
                isMicMute = false;
                acquireWakeLock();
                startVoiceRecorder();
                android.util.Log.i("background", "app shown again: recording restarted");
            }
        }
        @Override public void onActivityStopped(@androidx.annotation.NonNull android.app.Activity a) {
            if (settingsShown.remove(System.identityHashCode(a))) {   //magi.406
                if (!shownActivities.isEmpty() || stoppedInBackground) return;
                mainHandler.removeCallbacks(backgroundStop);
                mainHandler.postDelayed(backgroundStop, BACKGROUND_STOP_MS);
                return;
            }
            shownActivities.remove(System.identityHashCode(a));   //one started before the service is not in it
            mainHandler.removeCallbacks(backgroundStop);
            if (!shownActivities.isEmpty()) return;   //another screen of the app is shown
            mainHandler.postDelayed(backgroundStop, settingsShown.isEmpty() ? BACKGROUND_STOP_MS : 0);
        }
        @Override public void onActivityCreated(@androidx.annotation.NonNull android.app.Activity a, android.os.Bundle b) {}
        @Override public void onActivityResumed(@androidx.annotation.NonNull android.app.Activity a) {}
        @Override public void onActivityPaused(@androidx.annotation.NonNull android.app.Activity a) {}
        @Override public void onActivitySaveInstanceState(@androidx.annotation.NonNull android.app.Activity a, @androidx.annotation.NonNull android.os.Bundle b) {}
        @Override public void onActivityDestroyed(@androidx.annotation.NonNull android.app.Activity a) {}
    };

    /** no screen of this app is shown, the settings neither (main thread) */
    protected final boolean otherAppShown() { return shownActivities.isEmpty() && settingsShown.isEmpty(); }

    /** the app's screens are no longer visible (checked again here: another screen of the app may have come up) */
    private void stopInBackground() {
        if (destroyed || stoppedInBackground) return;
        if (!shownActivities.isEmpty()) return;   //magi.326: a screen of the app is shown (its own stop posts the check again)
        //magi.324: the screen only turned off over the app: recording goes on (asked again later: once the screen is
        //on and another app is shown, it stops as before)
        PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
        boolean screenOffIdle = false;
        //magi.399 (device 12-19 13:22:40): the lock screen shown over the app counts as the screen off (it stopped
        //recording as "another app shown" 60 s after the screen went off)
        android.app.KeyguardManager km = (android.app.KeyguardManager) getSystemService(Context.KEYGUARD_SERVICE);
        boolean locked = km != null && km.isKeyguardLocked();
        //magi.654 (the owner, 12-30): another app in front counts as the screen off too; only the settings stop recording
        boolean otherApp = otherAppShown() && pm != null && pm.isInteractive() && !locked;
        if (otherApp || pm != null && (!pm.isInteractive() || locked)) {
            //magi.325 (Ken 12-14: chosen in the settings): with the screen off, recording stops once no voice came for
            //the chosen time (a forgotten microphone overnight: device 12-10, 6 hours of household noise; a manual
            //recording left on cut every 29 s); 0 = never (magi.324 as it was)
            long limit = screenOffStopMillis();
            long quiet = android.os.SystemClock.elapsedRealtime() - lastVoiceAt;
            if (limit <= 0 || quiet < limit) {
                mainHandler.removeCallbacks(backgroundStop);
                mainHandler.postDelayed(backgroundStop, BACKGROUND_STOP_MS);
                return;
            }
            screenOffIdle = true;
        }
        cancelManualInBackground();   //magi.326: a manual recording went on (stopVoiceRecorder stops the automatic one only)
        //with the microphone off by the user nothing is marked as stopped, and each screen that closed came here and logged again
        boolean again = isMicMute && !stoppedInBackground && screenWakeLock == null;
        if (!isMicMute) {   //the user's own "off" is kept as it is (not turned on again on return)
            stoppedInBackground = true;
            isMicMute = true;
            stopVoiceRecorder();
        }
        resetWakeLockReactivationTimer();
        if (screenWakeLock != null) {
            try { while (screenWakeLock.isHeld()) screenWakeLock.release(); } catch (RuntimeException ignored) {}
            screenWakeLock = null;
        }
        if (restSince == 0) restSince = android.os.SystemClock.elapsedRealtime();
        if (!again) android.util.Log.i("background", (screenOffIdle ? (otherApp ? "another app shown" : "screen off") + " and no voice for " + screenOffStopMillis() / 60000 + " min"
                : !settingsShown.isEmpty() ? "settings shown" : "app not shown for " + BACKGROUND_STOP_MS / 1000 + " s") + ": recording stopped, wake lock released");
    }

    /** magi.326: a manual recording still running is dropped when recording stops in the background */
    protected void cancelManualInBackground() {}

    /** magi.325: setting screenOffStop, minutes without voice before recording stops with the screen off (0: never, the default since 12-29) */
    public static final String KEY_SCREEN_OFF_STOP = "screenOffStop";
    /** when a voice last began (or the service started) */
    private volatile long lastVoiceAt = android.os.SystemClock.elapsedRealtime();

    private long screenOffStopMillis() {
        try {
            String v = androidx.preference.PreferenceManager.getDefaultSharedPreferences(this).getString(KEY_SCREEN_OFF_STOP, "0");
            return Math.max(0, Long.parseLong(v)) * 60_000L;
        } catch (RuntimeException e) {
            return 0;
        }
    }

    /**
     * Since when the conversation is only open: no microphone, nothing recognised or translated, no wake lock; 0: at work. A recording by a language
     * button ends after 10 minutes of silence, and the wake lock was still renewed for 5 hours, and the new version waited for the conversation to be
     * closed (device magi.691, 2027-01-01 18:43 - 00:05).
     */
    private static volatile long restSince = 0;

    /** how long the conversation has been only open, 0 while it is at work or there is none */
    public static long restingMillis() {
        long since = restSince;
        return since == 0 ? 0 : Math.max(1, android.os.SystemClock.elapsedRealtime() - since);
    }

    /** the microphone is open, or opens again by itself after a reading aloud, or something is recognised or translated */
    private boolean atWork() {
        return isMicAutomatic && !isMicMute || lastBusyState != BUSY_IDLE || nie.translator.rtranslator.voice_translation.neural_networks.voice.Recorder.anyOpen();
    }

    /** a recording begins: the phone is kept awake again if it was let go */
    protected void keepAwake() {
        mainHandler.post(() -> { if (screenWakeLock == null) acquireWakeLock(); });
    }

    private void renewWakeLock() {
        if (destroyed) return;
        if (atWork()) { acquireWakeLock(); return; }
        PowerManager.WakeLock old = screenWakeLock;
        screenWakeLock = null;
        if (old != null) { try { if (old.isHeld()) old.release(); } catch (RuntimeException ignored) {} }
        restSince = android.os.SystemClock.elapsedRealtime();
        android.util.Log.i("background", "nothing to hear or translate: wake lock released until the next recording");
    }

    private void acquireWakeLock() {
        if (destroyed) return;   //magi.212: a renewal timer firing after onDestroy took a new lock
        restSince = 0;
        PowerManager pm = (PowerManager) this.getSystemService(Context.POWER_SERVICE);
        PowerManager.WakeLock old = screenWakeLock;
        screenWakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "speechGoogleUserEdition:screenWakeLock");
        screenWakeLock.acquire(WAKELOCK_TIMEOUT);
        //magi.212: the previous lock released once the new one holds (each renewal left one held to its timeout)
        if (old != null) { try { if (old.isHeld()) old.release(); } catch (RuntimeException ignored) {} }
        android.util.Log.i("performance", "WakeLock acquired");
        startWakeLockReactivationTimer(new OneShotTimer.Callback() {
            @Override
            public void onFinished() {
                renewWakeLock();
            }
        });
    }

    @Override
    public synchronized void onDestroy() {
        destroyed = true;
        restSince = 0;
        try { getApplication().unregisterActivityLifecycleCallbacks(uiLifecycle); } catch (RuntimeException ignored) {}   //magi.244
        if (mainHandler != null) mainHandler.removeCallbacks(backgroundStop);
        super.onDestroy();
        // Stop listening to voice
        stopVoiceRecorder();
        if(mVoiceRecorder != null) {
            mVoiceRecorder.destroy();
            mVoiceRecorder = null;
        }
        //stop tts
        if(ttsEngine != null) {
            ttsEngine.stop();
            ttsEngine.shutdown();
            ttsEngine = null;   //magi.214: no late call reaches the shut-down engine
        }
        // drop the delayed mic restart that ttsEngine.stop() may just have scheduled (onUtteranceFinished)
        if (mainHandler != null) mainHandler.removeCallbacksAndMessages(null);
        // and a delayed TTS resume posted at the end of an utterance (it would call resume() on the shut-down engine)
        if (mainTTSHandler != null) mainTTSHandler.removeCallbacksAndMessages(null);
        //stop foreground
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            stopForeground(Service.STOP_FOREGROUND_REMOVE);
        } else {
            stopForeground(STOP_FOREGROUND_REMOVE);
        }
        //reset translator last input and last output text
        /*if(((Global) getApplication())!=null){
            Translator translator = ((Global) getApplication()).getTranslator();
            if(translator != null){
                translator.resetLastInputOutput();
            }
        }*/
        //release wake lock
        resetWakeLockReactivationTimer();
        if (screenWakeLock != null) {
            while (screenWakeLock.isHeld()) {
                screenWakeLock.release();
                android.util.Log.i("performance", "WakeLock released");
            }
            screenWakeLock = null;
        }
    }

    // communication

    @Nullable
    @Override
    public IBinder onBind(Intent intent) {
        return new Messenger(clientHandler).getBinder();
    }

    @Override
    public boolean onUnbind(Intent intent) {
        return true;
    }

    @Override
    public void onRebind(Intent intent) {
        super.onRebind(intent);
    }

    protected boolean executeCommand(int command, Bundle data) {
        if (!super.executeCommand(command, data)) {
            switch (command) {
                case START_MIC:
                    isMicMute = false;
                    startVoiceRecorder();
                    return true;
                case STOP_MIC:
                    if (data.getBoolean("permanent")) {
                        isMicMute = true;
                        if(mVoiceRecorder != null && mVoiceRecorder.isRecording()) {
                            endVoice();
                        }else {
                            stopVoiceRecorder();
                        }
                    }
                    stopVoiceRecorder();
                    return true;
                case SET_EDIT_TEXT_OPEN:
                    isEditTextOpen = data.getBoolean("value");
                    return true;
                case SPEAK_TEXT:
                    if (ttsEngine != null) {
                        ttsEngine.stop();
                    }
                    String text = data.getString("text");
                    CustomLocale language = nie.translator.rtranslator.tools.CustomLocale.getInstance(data.getString("languageCode"));
                    String id = data.getString("utteranceId");
                    if(id == null) id = String.valueOf(System.currentTimeMillis());
                    GuiMessage message = new GuiMessage(new Message(text, this, text), language, language, Long.parseLong(id), true, true);
                    speak(message, language);
                    return true;
                case STOP_SPEAKING_TEXT:
                    if (ttsEngine != null) {
                        ttsEngine.stop();
                    }
                    return true;
                case GET_ATTRIBUTES:
                    Bundle bundle = new Bundle();
                    bundle.putInt("callback", ON_ATTRIBUTES);
                    bundle.putParcelableArrayList("messages", messages);
                    bundle.putBoolean("isMicMute", isMicMute);
                    bundle.putBoolean("isAudioMute", isAudioMute);
                    bundle.putBoolean("isTTSError", ttsEngine == null);
                    bundle.putBoolean("isEditTextOpen", isEditTextOpen);
                    bundle.putBoolean("isBluetoothHeadsetConnected", isBluetoothHeadsetConnected());
                    bundle.putBoolean("isMicAutomatic", isMicAutomatic);
                    bundle.putBoolean("isMicActivated", isMicActivated);
                    bundle.putLong("speakingUtteranceId", ttsEngine != null && ttsEngine.getExecutingMessage() != null ? ttsEngine.getExecutingMessage().getMessageID() : -1);
                    if(mVoiceRecorder != null && mVoiceRecorder.isRecording()){
                        if(manualRecognizingFirstLanguage) {
                            bundle.putInt("listeningMic", FIRST_LANGUAGE);
                        } else if(manualRecognizingSecondLanguage) {
                            bundle.putInt("listeningMic", SECOND_LANGUAGE);
                        } else {
                            bundle.putInt("listeningMic", AUTO_LANGUAGE);
                        }
                    }else{
                        bundle.putInt("listeningMic", -1);
                    }
                    super.notifyToClient(bundle);
                    if (lastBusyState != BUSY_IDLE) notifyBusyState(lastBusyState);   //magi.379: after the attributes (same order)
                    return true;
            }
            return false;
        }
        return true;
    }

    public void notifyMessage(GuiMessage message) {
        Bundle bundle = new Bundle();
        bundle.putInt("callback", ON_MESSAGE);
        bundle.putParcelable("message", message);
        super.notifyToClient(bundle);
    }

    /** magi.379 (desk check): the last state sent (main thread). The screen sets its label to idle when it stops and
     *  the state is sent only when it changes, so a screen that came back during a recognition or translation showed
     *  idle (no seconds, no stuck warning) until the state changed: sent again with the attributes */
    private int lastBusyState = BUSY_IDLE;

    /** magi.197: what the app is doing now (BUSY_*), shown to the operator */
    public void notifyBusyState(int state) {
        notifyBusyState(state, BUSY_IDLE);
    }

    /** magi.379 (desk check): with what ended meanwhile (progress: BUSY_RECOGNIZING a recognition, BUSY_TRANSLATING a
     *  part's translation, BUSY_IDLE nothing), sent even when the state stays the same: the screen counts the wait
     *  from the last one that ended (tools.BusyClock) */
    public void notifyBusyState(int state, int progress) {
        lastBusyState = state;
        Bundle bundle = new Bundle();
        bundle.putInt("callback", ON_BUSY);
        bundle.putInt("state", state);
        bundle.putInt("progress", progress);
        super.notifyToClient(bundle);
    }

    /** magi.191: takes the bubble with this ID away, here (restored lists) and on screen. Main thread. */
    public void notifyMessageRemoved(long messageID) {
        for (int i = messages.size() - 1; i >= 0; i--) {
            if (messages.get(i).getMessageID() == messageID) messages.remove(i);
        }
        nie.translator.rtranslator.tools.ScreenOffKeeper.rowsChanged();
        nie.translator.rtranslator.tools.TalkHistory.rowsChanged();
        Bundle bundle = new Bundle();
        bundle.putInt("callback", ON_MESSAGE_REMOVED);
        bundle.putLong("messageID", messageID);
        super.notifyToClient(bundle);
    }

    protected void notifyVoiceStart() {
        lastVoiceAt = android.os.SystemClock.elapsedRealtime();   //magi.325
        Bundle bundle = new Bundle();
        bundle.clear();
        if(manualRecognizingFirstLanguage){
            bundle.putInt("mode", FIRST_LANGUAGE);
        }else if(manualRecognizingSecondLanguage){
            bundle.putInt("mode", SECOND_LANGUAGE);
        }else{
            bundle.putInt("mode", AUTO_LANGUAGE);
        }
        bundle.putInt("callback", ON_VOICE_STARTED);
        super.notifyToClient(bundle);
    }

    protected void notifyVoiceEnd() {
        Bundle bundle = new Bundle();
        bundle.clear();
        bundle.putInt("callback", ON_VOICE_ENDED);
        super.notifyToClient(bundle);
    }

    protected void notifyVolumeLevel(float volumeLevel) {
        Bundle bundle = new Bundle();
        bundle.clear();
        bundle.putInt("callback", ON_VOLUME_LEVEL);
        bundle.putFloat("volumeLevel", volumeLevel);
        super.notifyToClient(bundle);
    }

    protected void notifyMicActivated() {
        isMicActivated = true;
        Bundle bundle = new Bundle();
        bundle.clear();
        bundle.putInt("callback", ON_MIC_ACTIVATED);
        super.notifyToClient(bundle);
    }

    protected void notifyMicDeactivated() {
        isMicActivated = false;
        Bundle bundle = new Bundle();
        bundle.clear();
        bundle.putInt("callback", ON_MIC_DEACTIVATED);
        super.notifyToClient(bundle);
    }

    public void notifyError(int[] reasons, long value) {
        super.notifyError(reasons, value);
    }

    // connection with clients
    protected void notifyTTSStarted(String utteranceId) {
        Bundle bundle = new Bundle();
        bundle.clear();
        bundle.putInt("callback", ON_TTS_STARTED);
        bundle.putString("utteranceId", utteranceId);
        super.notifyToClient(bundle);
    }

    protected void notifyTTSDone(String utteranceId) {
        Bundle bundle = new Bundle();
        bundle.clear();
        bundle.putInt("callback", ON_TTS_DONE);
        bundle.putString("utteranceId", utteranceId);
        super.notifyToClient(bundle);
    }

    public static abstract class VoiceTranslationServiceCommunicator extends ServiceCommunicator {
        private ArrayList<VoiceTranslationServiceCallback> clientCallbacks = new ArrayList<>();
        private ArrayList<AttributesListener> attributesListeners = new ArrayList<>();

        protected VoiceTranslationServiceCommunicator(int id) {
            super(id);
        }

        protected boolean executeCallback(int callback, Bundle data) {
            if (callback != -1) {
                switch (callback) {
                    case ON_ATTRIBUTES: {
                        ArrayList<GuiMessage> messages = data.getParcelableArrayList("messages", GuiMessage.class);
                        boolean isMicMute = data.getBoolean("isMicMute");
                        boolean isAudioMute = data.getBoolean("isAudioMute");
                        boolean isTTSError = data.getBoolean("isTTSError");
                        boolean isEditTextOpen = data.getBoolean("isEditTextOpen");
                        boolean isBluetoothHeadsetConnected = data.getBoolean("isBluetoothHeadsetConnected");
                        boolean isMicAutomatic = data.getBoolean("isMicAutomatic");
                        boolean isMicActivated = data.getBoolean("isMicActivated");
                        long speakingUtteranceId = data.getLong("speakingUtteranceId");
                        int listeningMic = data.getInt("listeningMic");
                        while (!attributesListeners.isEmpty()) {
                            attributesListeners.remove(0).onSuccess(messages, isMicMute, isAudioMute, isTTSError, isEditTextOpen, isBluetoothHeadsetConnected, isMicAutomatic, isMicActivated, speakingUtteranceId, listeningMic);
                        }
                        return true;
                    }
                    case ON_VOICE_STARTED: {
                        int mode = data.getInt("mode");
                        for (VoiceTranslationServiceCallback cb : new ArrayList<>(clientCallbacks)) {   //magi.212: a callback that unregisters did skip the next one
                            cb.onVoiceStarted(mode);
                        }
                        return true;
                    }
                    case ON_VOICE_ENDED: {
                        for (VoiceTranslationServiceCallback cb : new ArrayList<>(clientCallbacks)) {
                            cb.onVoiceEnded();
                        }
                        return true;
                    }
                    case ON_VOLUME_LEVEL: {
                        float volumeLevel = data.getFloat("volumeLevel");
                        for (VoiceTranslationServiceCallback cb : new ArrayList<>(clientCallbacks)) {
                            cb.onVolumeLevel(volumeLevel);
                        }
                        return true;
                    }
                    case ON_MIC_ACTIVATED: {
                        for (VoiceTranslationServiceCallback cb : new ArrayList<>(clientCallbacks)) {
                            cb.onMicActivated();
                        }
                        return true;
                    }
                    case ON_MIC_DEACTIVATED: {
                        for (VoiceTranslationServiceCallback cb : new ArrayList<>(clientCallbacks)) {
                            cb.onMicDeactivated();
                        }
                        return true;
                    }
                    case ON_TTS_STARTED: {
                        String utteranceId = data.getString("utteranceId");
                        for (VoiceTranslationServiceCallback cb : new ArrayList<>(clientCallbacks)) {
                            cb.onTTSStarted(utteranceId);
                        }
                        return true;
                    }
                    case ON_TTS_DONE: {
                        String utteranceId = data.getString("utteranceId");
                        for (VoiceTranslationServiceCallback cb : new ArrayList<>(clientCallbacks)) {
                            cb.onTTSDone(utteranceId);
                        }
                        return true;
                    }
                    case ON_MESSAGE: {
                        GuiMessage message = data.getParcelable("message", GuiMessage.class);
                        for (VoiceTranslationServiceCallback cb : new ArrayList<>(clientCallbacks)) {
                            cb.onMessage(message);
                        }
                        return true;
                    }
                    case ON_BUSY: {
                        int state = data.getInt("state");
                        int progress = data.getInt("progress", BUSY_IDLE);   //magi.379
                        for (VoiceTranslationServiceCallback cb : new ArrayList<>(clientCallbacks)) {
                            cb.onBusy(state, progress);
                        }
                        return true;
                    }
                    case ON_MESSAGE_REMOVED: {
                        long id = data.getLong("messageID");
                        for (VoiceTranslationServiceCallback cb : new ArrayList<>(clientCallbacks)) {
                            cb.onMessageRemoved(id);
                        }
                        return true;
                    }
                    case ON_CONNECTED_BLUETOOTH_HEADSET: {
                        for (VoiceTranslationServiceCallback cb : new ArrayList<>(clientCallbacks)) {
                            cb.onBluetoothHeadsetConnected();
                        }
                        return true;
                    }
                    case ON_DISCONNECTED_BLUETOOTH_HEADSET: {
                        for (VoiceTranslationServiceCallback cb : new ArrayList<>(clientCallbacks)) {
                            cb.onBluetoothHeadsetDisconnected();
                        }
                        return true;
                    }
                    case ON_ERROR: {
                        int[] reasons = data.getIntArray("reasons");
                        long value = data.getLong("value");
                        for (VoiceTranslationServiceCallback cb : new ArrayList<>(clientCallbacks)) {
                            cb.onError(reasons, value);
                        }
                        return true;
                    }
                }
            }
            return false;
        }

        @Override
        public void initializeCommunication(Messenger serviceMessenger) {
            super.initializeCommunication(serviceMessenger);
            // we send our serviceMessenger which the service will use to communicate with us
            Bundle bundle = new Bundle();
            bundle.putInt("command", INITIALIZE_COMMUNICATION);
            bundle.putParcelable("messenger", new Messenger(serviceHandler));
            super.sendToService(bundle);
        }

        // commands

        public void getAttributes(AttributesListener responseListener) {
            attributesListeners.add(responseListener);
            if (attributesListeners.size() == 1) {
                Bundle bundle = new Bundle();
                bundle.putInt("command", GET_ATTRIBUTES);
                super.sendToService(bundle);
            }
        }

        public void startMic() {
            Bundle bundle = new Bundle();
            bundle.putInt("command", START_MIC);
            super.sendToService(bundle);
        }

        public void stopMic(boolean permanent) {  //permanent=true se l' ha settato l' utente anzichè essere un automatismo
            Bundle bundle = new Bundle();
            bundle.putInt("command", STOP_MIC);
            bundle.putBoolean("permanent", permanent);
            super.sendToService(bundle);
        }

        public void startSound() {
            Bundle bundle = new Bundle();
            bundle.putInt("command", START_SOUND);
            super.sendToService(bundle);
        }

        public void stopSound() {
            Bundle bundle = new Bundle();
            bundle.putInt("command", STOP_SOUND);
            super.sendToService(bundle);
        }

        public void setEditTextOpen(boolean editTextOpen) {
            Bundle bundle = new Bundle();
            bundle.putInt("command", SET_EDIT_TEXT_OPEN);
            bundle.putBoolean("value", editTextOpen);
            super.sendToService(bundle);
        }

        public void receiveText(String text) {
            Bundle bundle = new Bundle();
            bundle.putInt("command", RECEIVE_TEXT);
            bundle.putString("text", text);
            super.sendToService(bundle);
        }

        public void speakText(String text, String languageCode, String utteranceId) {
            Bundle bundle = new Bundle();
            bundle.putInt("command", SPEAK_TEXT);
            bundle.putString("text", text);
            bundle.putString("languageCode", languageCode);
            bundle.putString("utteranceId", utteranceId);
            super.sendToService(bundle);
        }

        public void stopSpeakingText() {
            Bundle bundle = new Bundle();
            bundle.putInt("command", STOP_SPEAKING_TEXT);
            super.sendToService(bundle);
        }

        public void addCallback(ServiceCallback callback) {
            clientCallbacks.add((VoiceTranslationServiceCallback) callback);
        }

        public int removeCallback(ServiceCallback callback) {
            clientCallbacks.remove(callback);
            return clientCallbacks.size();
        }
    }

    public static abstract class VoiceTranslationServiceCallback extends ServiceCallback {
        public void onVoiceStarted(int mode) {
        }

        public void onVoiceEnded() {
        }

        public void onTTSStarted(String utteranceId) {
        }

        public void onTTSDone(String utteranceId) {
        }

        public void onVolumeLevel(float volumeLevel) {
        }

        public void onMicActivated(){
        }

        public void onMicDeactivated(){
        }

        public void onMessage(GuiMessage message) {
        }

        /** magi.197: recognising / translating / idle (BUSY_*); magi.379: progress is what ended meanwhile (BUSY_RECOGNIZING
         *  a recognition, BUSY_TRANSLATING a part's translation, BUSY_IDLE nothing; the state may be the same) */
        public void onBusy(int state, int progress) {
        }

        /** magi.191: the bubble with this ID was taken away */
        public void onMessageRemoved(long messageID) {
        }

        public void onBluetoothHeadsetConnected() {
        }

        public void onBluetoothHeadsetDisconnected() {
        }
    }

    public interface AttributesListener {
        void onSuccess(ArrayList<GuiMessage> messages, boolean isMicMute, boolean isAudioMute, boolean isTTSError, boolean isEditTextOpen, boolean isBluetoothHeadsetConnected, boolean isMicAutomatic, boolean isMicActivated, long speakingUtteranceId, int listeningMic);
    }

    protected abstract class VoiceTranslationServiceRecognizerListener implements RecognizerListener {
        @Override
        public void onError(int[] reasons, long value) {
            notifyError(reasons, value);
        }
    }
}
