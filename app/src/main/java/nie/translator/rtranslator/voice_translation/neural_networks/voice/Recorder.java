// Modified for MagiTranslator by the MagiTranslator contributors (2026); the changes are in the git history.
/*
 * Copyright 2016 Google Inc. All Rights Reserved.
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

package nie.translator.rtranslator.voice_translation.neural_networks.voice;

import static android.media.AudioManager.GET_DEVICES_INPUTS;

import android.annotation.SuppressLint;
import android.content.Context;
import android.media.AudioAttributes;
import android.media.AudioDeviceCallback;
import android.media.AudioDeviceInfo;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioPlaybackConfiguration;
import android.media.AudioRecord;
import android.media.MediaRecorder;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.konovalov.vad.silero.VadSilero;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentLinkedQueue;

import nie.translator.rtranslator.Global;


/**
 * Continuously records audio and notifies the {@link Recorder.Callback} when voice (or any
 * sound) is heard. Furthermore, when it calls the onVoice method, it passes a buffer obtained from the AudioRecord,
 * and the class that implements the onVoice method (BaseActivity) will perform the recognition of google precisely using the buffer passed,
 * consequently the input to the API of google comes from the AudioRecord of this class.
 *
 *
 * <p>The recorded audio format is always {@link AudioFormat#ENCODING_PCM_16BIT} and
 * {@link AudioFormat#CHANNEL_IN_MONO}. This class will automatically pick the right sample rate
 * for the device. Use {@link #getSampleRate()} to getGroup the selected value.</p>
 */
@SuppressLint("MissingPermission")
public class Recorder {
    private static final String TAG = "recorder";
    /** manual mode: audio kept from before the VAD first heard speech */
    static final double MANUAL_PRE_ROLL_SECONDS = 0.5;
    private AudioRing ring;   // audio thread only
    private final Global global;
    private volatile boolean isRecording;
    private volatile boolean isManualMode = false;
    public static final int[] SAMPLE_RATE_CANDIDATES = new int[]{16000};
    private static final int CHANNEL = AudioFormat.CHANNEL_IN_MONO;
    /** magi.268: setting "micBeamform" (A/B, off): record both microphones (stereo) and steer at the voice
     *  (Beamformer, delay-and-sum, about 3 dB against the room's sound). Read when the record is opened */
    public static final String KEY_BEAMFORM = "micBeamform";
    private boolean stereo = false;
    /** the settings the open record was made with (UNPROCESSED / a mono fallback must not reopen it every start) */
    private boolean openedBf = false, openedVr = false;
    private final Beamformer beamformer = new Beamformer();
    /** setting "tvSkip" (trial, off): both microphones are recorded to learn a TV's path; parts that are only the TV
     *  are not recognised (TvPath). Read when the record is opened */
    public static final String KEY_TV_SKIP = "tvSkip";
    private final TvPath tvPath = new TvPath();
    private boolean openedTv = false, tvSkip = false;
    /** setting rustMic (trial, off): mono sound read by AAudio in Rust; null while AudioRecord reads. Opened at the
     *  start, closed at the stop (lifecycleLock), read by the processVoice thread */
    private volatile RustMic rustMic;
    private float[] stereoBuffer = new float[0];
    private short[] stereoShorts = new short[0];
    private int ENCODING;   //per Recorder: one AudioRecord is created and read with the same format
    private static int VAD_FRAME_SIZE = 512;
    public static final int MAX_AMPLITUDE_THRESHOLD = 15000;
    public static final int DEFAULT_AMPLITUDE_THRESHOLD = 1500; //old: 2000
    public static final int MIN_AMPLITUDE_THRESHOLD = 400;
    public static final int MAX_SPEECH_TIMEOUT_MILLIS = 5000;
    public static final int DEFAULT_SPEECH_TIMEOUT_MILLIS = 1300; //original: 2000
    public static final int MIN_SPEECH_TIMEOUT_MILLIS = 100;
    public static final int MAX_PREV_VOICE_DURATION = 1800;
    public static final int DEFAULT_PREV_VOICE_DURATION = 1300;
    public static final int MIN_PREV_VOICE_DURATION = 100;
    /** magi.408 setting latencyGuards (off by default): a long automatic recording ends at AUTO_PART_CAP_MILLIS, and
     *  PLaMo's ja<->vi answer missing a sentence is kept instead of waiting for HY-MT (Translator) */
    public static final String KEY_LATENCY_GUARDS = "latencyGuards";
    /** device 12-20 09:42-09:54: automatic recordings of 12-20 s (TV, voices) held the queue 15 s behind */
    static final int AUTO_PART_CAP_MILLIS = CutRule.AUTO_PART_CAP_MILLIS;
    private volatile boolean latencyGuards;
    /** setting micSteadyCut (trial, off by default): where an automatic recording begins and ends (AutoCut) */
    private volatile boolean steadyCut;
    /** for AutoCut (audio thread only): samples of the near speech going on, of all near speech in this recording, since
     *  the last automatic recording ended, and whether that one ended at the shorter wait */
    private int nearRunSamples = 0;
    private long autoSpeechSamples = 0, sinceAutoEnd = Long.MAX_VALUE;
    private boolean endedEarly = false;
    static final int MAX_SPEECH_LENGTH_MILLIS = CutRule.MAX_SPEECH_LENGTH_MILLIS; //original: 30 * 1000
    private final Callback mCallback;
    private int sampleRate;
    @Nullable
    private volatile AudioRecord mAudioRecord;   //reopened in executeStart() when the mic was busy at construction
    private int mPrevBufferMaxSize;   //the size of the mPrevBuffer (It depends on the settings of the app (prevVoiceDuration))
    private float[] mBuffer;  //PCM FLOAT data, used for Speech recognition and volume level notification
    /** magi.187: low rumble taken out of every sample before the VAD, the noise gate and Whisper (audio thread only) */
    private HighPass highPass = new HighPass(16000);
    /** magi.375 (setting gateDenoised, off by default): the gate reads the level with the room's steady noise taken
     *  out (SpectralLevel); the recognizers still get the audio as it is */
    private volatile boolean gateDenoised = false;
    private final SpectralLevel spectralLevel = new SpectralLevel(16000);

    /** magi.376 (desk check): the room's raw level while the gate reads the denoised one, for what is compared with
     *  raw samples (amplitudeThreshold: 3x the background) and the dead-microphone check (a quiet room reads ~0
     *  denoised and was taken for a dead microphone).
     *  magi.378 (desk check of the A/B): told what the live gate is told, where it is told (manual mode: a read the VAD
     *  hears as speech is not the room, magi.292; it took every read, so the speaker's own voice raised the background and
     *  the threshold their voice had to pass), and forgotten when the gate forgets the room (it was at every listening start) */
    private final NoiseGate rawRoom;   //magi.378: the live gate's ratio (made with it in the constructor)
    private double lastRawLevel = 0;

    /** the level the noise gate reads for buffer[begin..end) (audio thread); lastRawLevel is set too */
    private double gateLevel(short[] buffer, int begin, int end) {
        lastRawLevel = NoiseGate.rms(buffer, begin, end);
        if (!gateDenoised) return lastRawLevel;
        return spectralLevel.level(buffer, begin, end);
    }

    /** magi.372: the SceneControl version the filter and the gate were last set for */
    private int sceneVersion = 0;

    /** magi.372 (setting sceneControl, off by default): the scene's high-pass and gate cap, when the scene changed */
    private void syncScene() {
        SceneControl c = SceneControl.get();
        int v = c.version();
        if (v == sceneVersion) return;
        sceneVersion = v;
        highPass = new HighPass(16000, c.highPassHz());
        noiseGate.setMaxThreshold(c.gateCap());
        if (rustGate != null) rustGate.setCap(c.gateCap());
        Log.i(TAG, "scene " + c.active() + ": high-pass " + Math.round(c.highPassHz()) + " Hz, gate cap "
                + (Double.isInfinite(c.gateCap()) ? "none" : String.valueOf(Math.round(c.gateCap()))));
    }
    /** magi.187: setting "micNoiseSuppressor" (A/B): the device's noise suppression on the recording. magi.221: on by
     *  default (device 12-09 17:45-17:53: off, quiet speech under a TV was dropped as silence; on, voiced reads 25);
     *  a recording that goes silent with it still turns it off (nsHeldOff). magi.229: off by default again. Android's
     *  audio docs say not to enable noise suppression for voice recognition (the CDD makes VOICE_RECOGNITION capture
     *  disable it), and studies found denoised audio transcribed worse by Whisper than the noisy original; the
     *  magi.221 comparison measured speech detection only, not the transcripts */
    public static final String KEY_NOISE_SUPPRESSOR = "micNoiseSuppressor";
    /** magi.231: setting "micVoiceRecognition" (A/B, off): record from AudioSource.VOICE_RECOGNITION instead of MIC.
     *  The Android CDD asks VOICE_RECOGNITION capture to have no noise reduction and no automatic gain by default and
     *  a flat response (100 Hz - 4 kHz, +-3 dB); MIC's processing is the device's own. RTranslator's note that MIC
     *  gave better results has no measurement behind it. Read when the recorder is created (the next recording) */
    public static final String KEY_VOICE_RECOGNITION_SOURCE = "micVoiceRecognition";
    @Nullable private android.media.audiofx.NoiseSuppressor noiseSuppressor;
    private short[] mBufferShort;  //PCM 16bit data, used for VAD
    private int readSize;   //must be smaller than mBuffer.length or the circular mBuffer array will not work
    private int headIndex;
    private int tailIndex;
    private int startVoiceIndex;
    private volatile boolean isSystemSpeaking = false;
    private volatile boolean isSystemSpeakingInstant = false;
    private AudioManager.AudioPlaybackCallback audioPlaybackCallback;
    private Handler handler;
    private final Object systemSpeakingLock = new Object();
    /**
     * The timestamp of the last time that voice is heard.
     */
    private volatile long mLastVoiceHeardMillis = Long.MAX_VALUE;   //magi.409: volatile, read by the recognizer (voiceToken)
    /** magi.409 setting speculateAsr (off by default): the automatic recording is heard by Parakeet after
     *  SPECULATE_QUIET_MILLIS of quiet, before the recording ends; the result is used when no voice came after */
    public static final String KEY_SPECULATE = "speculateAsr";
    static final int SPECULATE_QUIET_MILLIS = 300;
    /** with endAtSentence: the wait after speech is then this and the recognition (the detector itself has already waited
     *  300 ms, so short breaths do not come here) */
    static final int SENTENCE_QUIET_MILLIS = 100;
    private volatile boolean speculate;
    /** the recording so far is handed over (Callback.onSoFar) until nobody has spoken for this long */
    private static final long SO_FAR_QUIET_MILLIS = 3000;
    /** when it was last (audio thread only) */
    private long soFarMillis = 0;
    /** the samples left out of it at the start of the part that began at soFarPart, from soFarStart (audio thread only) */
    private int soFarSkip = 0, soFarStart = -1;
    private long soFarPart = 0;
    private long speculatedVoice = 0;
    /** setting endAtSentence (off by default, with speculateAsr): the recording ends as soon as the text heard ahead is a
     *  whole sentence (jane.SentenceEnd) and no voice came after it, instead of after the usual quiet */
    public static final String KEY_END_AT_SENTENCE = "endAtSentence";
    private volatile boolean endAtSentence;
    /** setting midSentenceCut (PhraseSplit.MID_SENTENCE_CUT_KEY), read when a recording starts */
    private volatile boolean midSentenceCut;
    /** the last hearing mid-speech: when it was handed on (its token), where the part began then, whether it is back */
    private volatile long midToken = 0;
    private int midStartIndex = -1;
    private volatile boolean midBusy = false;
    /** a cut found by it: {token, samples from the start of the part}; taken by the audio thread */
    private volatile long[] midCutFound = null;
    /** samples of silence trimmed from the front of the audio of the last hearing mid-speech */
    private volatile int midLead;
    /** the voice time (voiceToken) after which a whole sentence had been said; 0: none */
    private volatile long sentenceSaid = 0;
    /** sentenceSaid as it is for the whole of this read (audio thread): the recogniser may answer in the middle of one */
    private long sentenceNow = 0;
    /** conversation mode: the token of the part heard ahead (speechToken) */
    private volatile long aheadToken = 0;
    /** when a part so far was last handed on to be heard ahead (kept when somebody speaks after it) */
    private long aheadHandedAt = 0;
    /**
     * The timestamp when the current voice is started.
     */
    private long mVoiceStartedMillis;

    private final boolean useBluetoothHeadset;
    /** near speech vs the sound of the room (audio thread only, through isHearingVoice) */
    private final NoiseGate noiseGate;
    private final RustGate rustGate;   //setting rustFlow, from the start of this recorder; null: off
    private final GateRelief gateRelief = new GateRelief();   //listening with a button: a voice under the gate over a sound that is not a voice
    /** magi.322: setting abCompareMic, null when off */
    private final MicAbGate micAb;
    /** magi.292: set when manual mode starts again, consumed on the audio thread */
    private volatile boolean gateResetPending = false;
    private volatile AudioDeviceInfo connectedBleHeadset = null;   //magi.212: device callback (main), destroy and the audio thread
    private AudioDeviceCallback audioDeviceCallback;
    AudioManager audioManager;
    private VadSilero vad;
    /** Manual mode, audio thread only: when the VAD last heard speech in this utterance (0 = not yet). */
    private volatile long manualLastSpeechMillis = 0;   //magi.414: volatile, read by heardSpeechLately (main thread)
    /** magi.214: reads with speech in the current manual part (logged at the cut; audio thread only) */
    private int partSpeechReads = 0;
    /** magi.215: of those, the voiced ones (Voicing >= 0.5), and the most voiced read (audio thread only) */
    private int partVoicedReads = 0;
    private double partMaxVoicing = 0;
    /** magi.486: the part begins with speech carried over from a cut at the length cap (up to 3 s), which its counts leave out (audio thread only) */
    private boolean partCarried = false;
    /** the part being recorded begins with speech the one before it held too (its lead-in). Audio thread only. */
    private boolean partLeadSpoken = false;
    /** Manual mode with phrase splitting (PhraseSplit): when the last part was cut off and handed on, 0 for none. Audio thread. */
    private long phraseCutMillis = 0;
    private long partSpeechStartMillis = 0;
    /** Manual mode: cut the recording at pauses and hand on each part while recording goes on (simultaneous translation). */
    private volatile boolean phraseSplitting = false;
    /** Conversation mode: a manual recording does not end at a silence, only on a tap or after a long idle time. */
    private volatile boolean keepListening = false;
    /** Asked before a part is cut while the speaker goes on (null: always): false while many parts still wait. */
    private volatile java.util.function.BooleanSupplier phraseGate = null;
    /** Manual mode: when this recording (thread run) started. Audio thread. */
    private long manualSessionStartMillis = 0;
    /** magi.219: the last speech handed on to be recognised (a voiced part): conversation mode's idle end counts from
     *  here, not from any VAD speech (BGM singing and knocks kept it listening for 11 min in the background, 12-09) */
    private long lastRecognisedSpeechMillis = 0;
    /** Manual mode: silence after speech that ends the utterance by itself. */
    static final int MANUAL_SILENCE_END_MILLIS = CutRule.MANUAL_SILENCE_END_MILLIS;

    // ---- lifecycle: guarded by lifecycleLock, or volatile for lock-free reads ----
    private final Object lifecycleLock = new Object();
    private final ConcurrentLinkedQueue<Runnable> commands = new ConcurrentLinkedQueue<>();
    private volatile Thread mThread;
    private volatile boolean running;
    private volatile boolean destroyed;
    private boolean pendingStart;


    public Recorder(Global global, boolean useBluetoothHeadset, @NonNull Callback callback, @Nullable HeadsetCallback bluetoothHeadsetCallback, VadSilero vad) {
        LIVE.add(this);   //magi.191: anyRecording()
        this.useBluetoothHeadset = useBluetoothHeadset;
        this.global = global;
        // n to n: the speakers are 1-3 m away, their voice is less above the room's sound than at the phone
        this.noiseGate = new NoiseGate(global.isGroupVoiceMode() ? NoiseGate.GROUP_SPEECH_RATIO : NoiseGate.NEAR_SPEECH_RATIO);
        this.rustGate = RustGate.create(androidx.preference.PreferenceManager.getDefaultSharedPreferences(global).getBoolean(CutRule.KEY, false)
                && nie.translator.rtranslator.tools.NativeLibs.available(), noiseGate.ratio());
        this.rawRoom = new NoiseGate(global.isGroupVoiceMode() ? NoiseGate.GROUP_SPEECH_RATIO : NoiseGate.NEAR_SPEECH_RATIO);   //magi.378
        this.micAb = MicAbGate.create(global, global.isGroupVoiceMode() ? NoiseGate.GROUP_SPEECH_RATIO : NoiseGate.NEAR_SPEECH_RATIO);
        headIndex = 0;
        tailIndex = 0;
        global.getMicSensitivity();
        global.getSpeechTimeout();
        global.getPrevVoiceDuration();
        mCallback = callback;
        this.vad = vad;
        this.handler = new Handler(Looper.getMainLooper());

        // set the encoding
        if(Build.MANUFACTURER.equalsIgnoreCase("vivo")){
            ENCODING = AudioFormat.ENCODING_PCM_16BIT;   //this is to avoid a bug where on Vivo phones the audio recording wouldn't work
        }else{
            ENCODING = AudioFormat.ENCODING_PCM_FLOAT;
        }

        // Try to create a new recording session.
        mAudioRecord = createAudioRecord();
        if (mAudioRecord == null) {
            //throw new RuntimeException("Cannot instantiate Recorder");
            Log.e("Recorder error", "Cannot instantiate Recorder");
        }

        this.audioManager = (AudioManager) global.getSystemService(Context.AUDIO_SERVICE);


        //initialize the TTS status listener (to mute audio when TalkBack speaks)
        /*
         * onPlaybackConfigChanged is called when we have a state change in the system audio playback
         * the configs attribute contains only the currently active playback sources.
         */
        audioPlaybackCallback = new AudioManager.AudioPlaybackCallback() {
            @Override
            public void onPlaybackConfigChanged(List<AudioPlaybackConfiguration> configs) {
                boolean speaking = false;
                for (AudioPlaybackConfiguration config : configs) {
                    int usage = config.getAudioAttributes().getUsage();
                    // Check if TalkBack (Accessibility) or the app's TTS (Media) is actively playing audio
                    if (usage == AudioAttributes.USAGE_ASSISTANCE_ACCESSIBILITY ) {
                        speaking = true;
                        break;
                    }
                }
                synchronized (systemSpeakingLock) {
                    isSystemSpeakingInstant = speaking;
                    if (isSystemSpeakingInstant != isSystemSpeaking) {
                        /* when isSystemSpeakingInstant is true we change isSystemSpeaking instantly,
                        * when it is false, we delay the change to isSystemSpeaking, and if, in that time,
                        * isSystemSpeakingInstant doesn't change to true, we update isSystemSpeaking value with false.
                        * This delay is used because, normally, the TTS has an internal delay, but not when a speech is interrupted,
                        * this prevents mic activation when a TTS speech is interrupted.
                         */
                        if (!isSystemSpeakingInstant) {
                            handler.postDelayed(new Runnable() {
                                @Override
                                public void run() {
                                    synchronized (systemSpeakingLock) {
                                        if (!isSystemSpeakingInstant) {
                                            isSystemSpeaking = false;
                                        }
                                    }
                                }
                            }, 300);
                        } else {
                            isSystemSpeaking = true;
                        }
                    }
                }
            }
        };
        if (audioManager != null) {
            audioManager.registerAudioPlaybackCallback(audioPlaybackCallback, null);
        }

        //initialize the bluetooth headset mic management
        if(useBluetoothHeadset) {
            boolean success = setBLEHeadsetConnection();
            if(success) {
                if (bluetoothHeadsetCallback != null) {
                    bluetoothHeadsetCallback.onScoAudioConnected();
                }
            }
            this.audioDeviceCallback = new AudioDeviceCallback() {
                @Override
                public void onAudioDevicesAdded(AudioDeviceInfo[] addedDevices) {
                    if (destroyed) return;   //magi.212: a late callback must not start Bluetooth SCO again
                    if(connectedBleHeadset == null) {
                        boolean success = setBLEHeadsetConnection();
                        if (success) {
                            if (bluetoothHeadsetCallback != null) {
                                bluetoothHeadsetCallback.onScoAudioConnected();
                            }
                        }
                    }
                }

                @SuppressWarnings("deprecation")  // Bluetooth SCO kept: setCommunicationDevice changes headset routing, not testable here
                @Override
                public void onAudioDevicesRemoved(AudioDeviceInfo[] removedDevices) {
                    boolean found = false;
                    for (AudioDeviceInfo removedDevice : removedDevices) {
                        if (removedDevice.equals(connectedBleHeadset)){
                            found = true;
                            break;
                        }
                    }
                    if(found) {
                        connectedBleHeadset = null;
                        audioManager.stopBluetoothSco();
                        if (bluetoothHeadsetCallback != null) {
                            bluetoothHeadsetCallback.onScoAudioDisconnected();
                        }
                    }
                }
            };
            audioManager.registerAudioDeviceCallback(audioDeviceCallback, null);
        }
    }

    // =====================================================================================
    //  Public API
    //
    //  To manage concurrency and avoid to synchronize the process voice thread
    //  (it's not recommended since it executes blocking readings), we execute public commands
    //  with a queue, executed at every start of the loop of the process voice thread, by that
    //  thread itself.
    // =====================================================================================

    public void start() {
        if (destroyed) return;
        synchronized (lifecycleLock) {
            stop();   // Stop recording if it is currently ongoing.
            if (mThread != null) {
                // A session is still unwinding. Defer instead of skipping: the exit hook
                // will run startLocked() the moment it releases the buffers.
                pendingStart = true;
            }else {
                executeStart();
            }
        }
    }

    public void stop() {
        synchronized (lifecycleLock) {
            if(mThread != null) {
                pendingStart = false;    // cancels a deferred start
                running = false;      //this will stop the process voice (at the end of a cycle)
                executeStopAudioRecord();
            }
        }
    }

    /**
     * Dismisses the currently ongoing utterance without emitting it.
     * Asynchronous: takes effect on the next audio thread iteration.
     */
    public void dismiss() {
        post(() -> {
            executeDismiss();
            if (rustRecorder != null) rustRecorder.dismiss();
        });
    }

    /**
     * Closes the current utterance and delivers it through {@link Recorder.Callback#onVoice}.
     * Asynchronous: takes effect on the next audio thread iteration.
     */
    public void end() {
        post(() -> {
            executeEnd();
            if (rustRecorder != null) rustRecorder.end(isManualMode);
        });
    }

    public boolean isManualMode() {
        return isManualMode;
    }

    /**
     * Switches between VAD-driven and manual capture. In manual mode the recorder is idle until
     * {@link #startRecording()} is called; outside it, capture runs continuously.
     */
    public void setManualMode(boolean manualMode) {
        synchronized (lifecycleLock) {
            if (isManualMode == manualMode) {
                return;
            }
            isManualMode = manualMode;
        }
        // Both branches tear down the current session first, and the audio thread emits
        // onVoiceEnd() on its way out if an utterance was in progress. No callback is
        // invoked from this thread, so there is no cross-thread callback race.
        if (manualMode) {
            gateResetPending = true;   //magi.292: the screen came back (maybe another room): the gate learns it anew
            Log.d(TAG, "manual mode activating");
            stop();
            Log.d(TAG, "manual mode activated");
        } else {
            start();
            Log.d(TAG, "manual mode deactivated");
        }
    }

    public boolean isOnHeadsetSco() {
        return connectedBleHeadset != null;
    }

    public void startRecording() {
        userStartMillis = System.currentTimeMillis();   //magi.212: a button press (the automatic restarts use start())
        start();
    }

    /** magi.212: when a button last started the recording (0: the dead-microphone check was used for it) */
    private volatile long userStartMillis = 0;
    /** magi.212: the dead-microphone check looks only this long after a button press */
    static final long DEAD_CHECK_MILLIS = 20_000;

    /**
     * Manual mode: the recording is cut at the speaker's pauses and each part is handed on through
     * {@link Callback#onPhrase} while recording goes on (see {@link PhraseSplit}); the last part comes through
     * {@link Callback#onVoice} as before, empty when nothing was said after the last cut.
     */
    public void setPhraseSplitting(boolean on) {
        phraseSplitting = on;
    }

    /**
     * Conversation mode (with phrase splitting): a silence hands on what was said but does not end the recording;
     * it ends on a tap, or after {@link PhraseSplit#KEEP_LISTENING_IDLE_MILLIS} without speech.
     */
    public void setKeepListening(boolean on) {
        keepListening = on;
    }

    /** Asked before a part is cut at a pause while the speaker goes on; when it says no, the talk is held and
     *  handed on later as one longer part (null: always cut). */
    public void setPhraseGate(java.util.function.BooleanSupplier gate) {
        phraseGate = gate;
    }

    private final CutRule.State cutState = new CutRule.State();
    /** setting rustFlow: the recording in Rust beside this one; null: off (audio thread only) */
    private RustRecorder rustRecorder;

    private int cutFlags() {
        return (isManualMode ? CutRule.MANUAL : 0) | (phraseSplitting ? CutRule.SPLITTING : 0) | (keepListening ? CutRule.KEEP_LISTENING : 0)
                | (latencyGuards ? CutRule.LATENCY_GUARDS : 0) | (endAtSentence ? CutRule.END_AT_SENTENCE : 0) | (midSentenceCut ? CutRule.MID_SENTENCE : 0);
    }

    /** the recording as it is at this read (audio thread) */
    private CutRule.State cutState(long now) {
        CutRule.State s = cutState;
        s.flags = cutFlags();
        s.samples = getMBufferRangeSize(startVoiceIndex, tailIndex);
        s.sampleRate = sampleRate;
        s.now = now;
        s.voiceStart = mVoiceStartedMillis;
        s.preRoll = global.getPrevVoiceDuration();
        s.speechTimeout = global.getSpeechTimeout();
        s.lastSpeech = manualLastSpeechMillis;
        s.lastCut = phraseCutMillis;
        s.lastRecognised = lastRecognisedSpeechMillis;
        s.sessionStart = manualSessionStartMillis;
        s.aheadAt = aheadToken;
        s.sentenceFor = sentenceNow;
        s.partSpeechStart = partSpeechStartMillis;
        s.lastMid = midToken;
        s.midBusy = midBusy;
        s.lastAhead = aheadHandedAt;
        s.heardFor = speculatedVoice;
        return s;
    }

    private boolean phraseGateOpen() {
        java.util.function.BooleanSupplier g = phraseGate;
        boolean open = g == null || g.getAsBoolean();
        if (rustRecorder != null) rustRecorder.gateOpen = open;
        return open;
    }

    /**
     * Starts the recorder unless it is already running. {@link #start()} restarts a running recorder, and the
     * utterance in progress was lost: the end of a translation turned the mic "on" again while the speaker was
     * already saying the next sentence, and that sentence was never recognised.
     */
    public void startIfIdle() {
        synchronized (lifecycleLock) {
            if (mThread != null && running && !destroyed) return;
        }
        start();
    }

    public void stopRecording() {
        // Posted before running is cleared, so the final drain in the run loop's finally block
        // delivers the utterance even though stop() is about to kill the thread.
        end();
        stop();
    }

    public boolean isRecording() {
        return isRecording;
    }

    /**
     * magi.414 (the listening row's check, main thread): is a voice going on? Automatic mode: a recording is. With a
     * language button the recording lasts as long as the session, so it is: speech was heard within the time after
     * which the recorder itself takes the speaker to have stopped (plus a second). A part cut at the length cap
     * sends no onPartSpeech(false); when the speaker stopped just before that cut, this is what ends the voice.
     */
    public boolean heardSpeechLately() {
        if (!isManualMode) return isRecording;
        long last = manualLastSpeechMillis;
        return isRecording && last != 0
                && System.currentTimeMillis() - last <= Math.max(global.getSpeechTimeout(), MANUAL_SILENCE_END_MILLIS) + 1000L;
    }

    /** magi.191: every live recorder (weakly held), so other parts can ask whether speech is being captured now */
    private static final java.util.Set<Recorder> LIVE = java.util.Collections.synchronizedSet(
            java.util.Collections.newSetFromMap(new java.util.WeakHashMap<>()));

    /** magi.191: true while any recorder is capturing speech (voice started, not yet ended) */
    public static boolean anyRecording() {
        synchronized (LIVE) {
            for (Recorder r : LIVE) if (r != null && r.isRecording) return true;
        }
        return false;
    }

    /**
     * Retrieves the sample rate currently used to record audio.
     * Reads a cached value, so it stays valid after {@link #destroy()}.
     */
    public int getSampleRate() {
        return sampleRate;
    }

    /**
     * Stops capture, releases the {@link AudioRecord} and unregisters the audio device callback.
     * Idempotent. Safe to call from any thread except the audio thread itself.
     */
    @SuppressWarnings("deprecation")  // Bluetooth SCO kept: setCommunicationDevice changes headset routing, not testable here
    public void destroy() {
        synchronized (lifecycleLock) {
            if (destroyed) return;
            pendingStart = false;
            running = false;
            executeStopAudioRecord();      // call before setting destroyed, it checks that flag
            destroyed = true;
            if(audioManager != null) {
                if (audioPlaybackCallback != null) audioManager.unregisterAudioPlaybackCallback(audioPlaybackCallback);
                if (useBluetoothHeadset) {
                    if (audioDeviceCallback != null) audioManager.unregisterAudioDeviceCallback(audioDeviceCallback);
                    if (connectedBleHeadset != null) {
                        audioManager.stopBluetoothSco();
                        connectedBleHeadset = null;
                    }
                }
            }
            if (mThread == null && mAudioRecord != null) { releaseNoiseSuppressor(); mAudioRecord.release(); }
            commands.clear();
            if (rustGate != null) rustGate.release();
        }
    }

    // =====================================================================================
    //  Command plumbing
    // =====================================================================================

    private void post(Runnable command) {
        if (!running) {
            // Nothing is alive to drain it. A command posted in the narrow window between this
            // check and a concurrent stop() is still run by the exiting thread's final drain (the
            // finally of ProcessVoice), or else cleared when the thread exits or the next start runs.
            return;
        }
        commands.add(command);
    }

    /** Runs on the audio thread only. */
    private void drainCommands() {
        Runnable command;
        while ((command = commands.poll()) != null) {
            try {
                command.run();
            } catch (Throwable t) {
                Log.e(TAG, "command failed", t);
            }
        }
    }

    // =====================================================================================
    //  Audio thread, Voice Process
    // =====================================================================================

    /** Caller must hold lifecycleLock. */
    private void executeStopAudioRecord() {
        closeRustMic();
        if (mAudioRecord == null || destroyed) {
            return;
        }
        try {
            if (mAudioRecord.getRecordingState() == AudioRecord.RECORDSTATE_RECORDING) {
                mAudioRecord.stop();
            }
        } catch (IllegalStateException e) {
            Log.e(TAG, "AudioRecord.stop() failed", e);
        }
    }

    /** Caller must hold lifecycleLock. */
    private void closeRustMic() {
        RustMic m = rustMic;
        rustMic = null;
        if (m != null) m.close();
    }

    /** magi.255: the microphone could not start (a call or another app has it): the record is let go, so the next
     *  press opens a new one, and the person is told (it looked like recording, in silence). Caller holds lifecycleLock */
    private long micFailShownAt = -60_000;   //under lifecycleLock
    private void micStartFailed() {
        if (mAudioRecord != null) {
            releaseNoiseSuppressor();
            try { mAudioRecord.release(); } catch (Exception ignored) {}
            mAudioRecord = null;
        }
        long now = android.os.SystemClock.elapsedRealtime();
        if (now - micFailShownAt < 10_000) return;   //an automatic restart failing again: told once per 10 s
        micFailShownAt = now;
        if (handler != null) handler.post(() -> {
            try {
                android.widget.Toast.makeText(global, global.getString(nie.translator.rtranslator.R.string.error_mic_start_failed), android.widget.Toast.LENGTH_LONG).show();
            } catch (RuntimeException e) {
                Log.w(TAG, "mic start failure not shown", e);
            }
        });
    }

    /** Caller must hold lifecycleLock. */
    private void executeStart() {
        pendingStart = false;
        if (destroyed || mThread != null) return;
        //magi.239 (device 12-10 13:28): the setting was turned on after the record was opened (MIC) and stayed MIC,
        //though its description says "from the next recording": a record of the other source is opened again here
        if (mAudioRecord != null) {
            boolean vr = androidx.preference.PreferenceManager.getDefaultSharedPreferences(global).getBoolean(KEY_VOICE_RECOGNITION_SOURCE, false);
            int wanted = vr ? MediaRecorder.AudioSource.VOICE_RECOGNITION : MediaRecorder.AudioSource.MIC;
            boolean bf = androidx.preference.PreferenceManager.getDefaultSharedPreferences(global).getBoolean(KEY_BEAMFORM, false);
            boolean tv = androidx.preference.PreferenceManager.getDefaultSharedPreferences(global).getBoolean(KEY_TV_SKIP, false);
            if (openedBf != bf || openedTv != tv || openedVr != vr || (!bf && !tv && mAudioRecord.getAudioSource() != wanted)) {
                releaseNoiseSuppressor();
                try { mAudioRecord.release(); } catch (Exception ignored) {}
                mAudioRecord = null;
            }
        }
        if (mAudioRecord == null) {
            //the mic was busy (a call, another app) when this Recorder was built: try again now instead of staying
            //silent for the whole session
            mAudioRecord = createAudioRecord();
            if (mAudioRecord == null) {
                Log.e(TAG, "cannot open the microphone (16 kHz)");
                micStartFailed();
                return;
            }
        }
        syncNoiseSuppressor(mAudioRecord);   //magi.187: the setting as it is now
        gateDenoised = androidx.preference.PreferenceManager.getDefaultSharedPreferences(global).getBoolean(SpectralLevel.KEY, false);   //magi.375
        speculate = androidx.preference.PreferenceManager.getDefaultSharedPreferences(global).getBoolean(KEY_SPECULATE, false);   //magi.409
        endAtSentence = speculate && androidx.preference.PreferenceManager.getDefaultSharedPreferences(global).getBoolean(KEY_END_AT_SENTENCE, false);
        CutRule.set(androidx.preference.PreferenceManager.getDefaultSharedPreferences(global).getBoolean(CutRule.KEY, false) && nie.translator.rtranslator.tools.NativeLibs.available());
        midSentenceCut = androidx.preference.PreferenceManager.getDefaultSharedPreferences(global).getBoolean(PhraseSplit.MID_SENTENCE_CUT_KEY, false);
        midBusy = false; midCutFound = null; midToken = 0;
        latencyGuards = androidx.preference.PreferenceManager.getDefaultSharedPreferences(global).getBoolean(KEY_LATENCY_GUARDS, false);   //magi.408
        steadyCut = androidx.preference.PreferenceManager.getDefaultSharedPreferences(global).getBoolean(AutoCut.KEY, false);
        tvSkip = stereo && openedTv;
        if (tvSkip) { tvPath.start(); Log.i(TAG, "tvSkip: " + (tvPath.learning() ? "learning the TV for " + TvPath.LEARN_FRAMES / 10 + " s" : "TV path learnt")); }
        commands.clear();
        running = true;
        closeRustMic();
        if (stereo && RustMic.enabled(global)) Log.i("rust_mic", "not used: two microphones are read (micBeamform or tvSkip)");
        if (!stereo && RustMic.enabled(global)) rustMic = RustMic.open(global, sampleRate);
        if (rustMic == null) try {
            mAudioRecord.startRecording();
        } catch (IllegalStateException e) {
            running = false;
            Log.e(TAG, "startRecording() failed", e);
            micStartFailed();
            return;
        }
        if (rustMic == null && mAudioRecord.getRecordingState() != AudioRecord.RECORDSTATE_RECORDING) {
            running = false;
            Log.e(TAG, "AudioRecord did not enter RECORDING state");
            micStartFailed();
            return;
        }
        final ProcessVoice processVoice = new ProcessVoice();
        Thread t = new Thread(() -> {
            try {
                processVoice.run();
            } finally {
                onProcessVoiceExit();     // runs after its own finally block
            }
        }, "processVoice");
        mThread = t;
        t.start();
    }

    /**
     * Creates a new {@link AudioRecord}.
     *
     * @return A newly created {@link AudioRecord}, or null if it cannot be created (missing
     * permissions?).
     */
    private AudioRecord createAudioRecord() {
        boolean bf = androidx.preference.PreferenceManager.getDefaultSharedPreferences(global).getBoolean(KEY_BEAMFORM, false);
        boolean tv = androidx.preference.PreferenceManager.getDefaultSharedPreferences(global).getBoolean(KEY_TV_SKIP, false);
        for (int attempt = 0; attempt < (bf || tv ? 2 : 1); attempt++) {
        boolean st = (bf || tv) && attempt == 0;   //stereo refused: mono as before
        int channel = st ? AudioFormat.CHANNEL_IN_STEREO : CHANNEL;
        for (int sampleRate : SAMPLE_RATE_CANDIDATES) {
            final int minSizeInBytes = AudioRecord.getMinBufferSize(sampleRate, channel, ENCODING);
            if (minSizeInBytes <= 0) {   //ERROR_BAD_VALUE, and also ERROR (the device could not be queried), which was passed on as a size
                Log.w(TAG, "no minimum buffer size for " + sampleRate + " Hz: " + minSizeInBytes);
                continue;
            }
            AudioRecord audioRecord;
            try {
                boolean vr = androidx.preference.PreferenceManager.getDefaultSharedPreferences(global).getBoolean(KEY_VOICE_RECOGNITION_SOURCE, false);
                int source = vr ? MediaRecorder.AudioSource.VOICE_RECOGNITION : MediaRecorder.AudioSource.MIC;   //RTranslator: MIC (unmeasured); magi.231 A/B
                //magi.268: the beamformer wants each microphone as it is: UNPROCESSED (no noise suppression, no gain, no
                //mixing of the microphones by the device) where the phone has it
                if (st && unprocessedSupported()) source = MediaRecorder.AudioSource.UNPROCESSED;
                audioRecord = new AudioRecord(source, sampleRate, channel, ENCODING, minSizeInBytes);
                openedVr = vr;
                Log.i(TAG, "audio source " + (source == MediaRecorder.AudioSource.UNPROCESSED ? "UNPROCESSED" : vr ? "VOICE_RECOGNITION" : "MIC") + ", " + sampleRate + " Hz" + (st ? ", stereo (beamforming)" : ""));
            } catch (IllegalArgumentException e) {   //parameters this device refuses: try the next rate
                Log.w(TAG, "AudioRecord refused " + sampleRate + " Hz", e);
                continue;
            }
            this.sampleRate = sampleRate;
            //audioRecord.setPreferredDevice()
            if (audioRecord.getState() == AudioRecord.STATE_INITIALIZED) {
                stereo = st && audioRecord.getChannelCount() == 2;
                openedBf = bf;
                openedTv = tv;
                beamformer.reset();
                if (stereo) microphoneMetadata(audioRecord, sampleRate);
                int minReadSize = (minSizeInBytes/4)*2 / (st ? 2 : 1);   //mono frames
                readSize = (int) (VAD_FRAME_SIZE * Math.ceil((float) minReadSize / VAD_FRAME_SIZE));  //readSize will be the closed multiple of VAD_FRAME_SIZE that is > minReadSize
                mBuffer = new float[((MAX_SPEECH_LENGTH_MILLIS+1000)/1000)*sampleRate];  //the buffer size will be larger (by one second) than the audio data of duration MAX_SPEECH_LENGTH_MILLIS
                mBufferShort = new short[((MAX_SPEECH_LENGTH_MILLIS+1000)/1000)*sampleRate];
                return audioRecord;
            } else {
                audioRecord.release();
            }
        }
        }
        return null;
    }

    /**
     * Continuously processes the captured audio and notifies {@link #mCallback} of corresponding
     * events.
     * Always call the isHearing voice method and if it returns true and the time span from the last listening of the voice is greater than a tot (MAX_VALUE)
     * then call the onVoiceStarted method and then onVoice, otherwise only onVoice.
     */
    private class ProcessVoice implements Runnable {
        @Override
        public void run() {
            resetAudioState();
            rustRecorder = RustRecorder.create(CutRule.on() && !tvSkip, sampleRate, mBuffer.length, manualSessionStartMillis);
            try {
                while (running) {
                    drainCommands();
                    if (!running) {
                        break;
                    }
                    // process of voice
                    if (mAudioRecord != null) {
                        int prevVoiceLength;
                        if (isManualMode) {
                            //manual mode: 0.5 s before the VAD heard speech (it was 0.1 s, and the first syllable was cut:
                            //saved parts began 「椅子からベッドに…」 for 「車椅子から…」 and 「移ってお風呂に…」; Whisper then
                            //dropped the whole first sentence of the part, magi.134 device log). Bounded by the audio
                            //recorded since the button was pressed (getMBufferSize below), so no earlier sound comes in.
                            prevVoiceLength = (int) (MANUAL_PRE_ROLL_SECONDS * sampleRate);
                        } else {
                            prevVoiceLength = (global.getPrevVoiceDuration() * sampleRate) / 1000;
                        }
                        int oldTailIndex = tailIndex;
                        // the index arithmetic (short reads, wrap, overwriting the oldest audio) is AudioRing, unit-tested
                        if (ring == null || ring.length != mBuffer.length) ring = new AudioRing(mBuffer.length);
                        ring.head = headIndex;
                        ring.tail = tailIndex;
                        int size = ring.step(Recorder.this::readAudio, readSize);
                        if (size <= 0) {  // Break thread on error or closed stream
                            //magi.237: a dead or failed record is not used again by the next start
                            //magi.255: any error code (also ERROR_INVALID_OPERATION / ERROR_BAD_VALUE, which ended the loop
                            //with the record kept): opened anew at the next start; 0 is a closed stream (stopped)
                            if (size < 0) { recordBroken = true; Log.w(TAG, "audio read failed: " + size); }
                            break;
                        }
                        headIndex = ring.head;
                        tailIndex = ring.tail;
                        if (sinceAutoEnd != Long.MAX_VALUE) sinceAutoEnd += size;
                        if (rustRecorder != null) rustRecorder.push(mBuffer, oldTailIndex, tailIndex);
                        //we notify volume level
                        notifyVolumeLevel(mBuffer, oldTailIndex, tailIndex);
                        //we do the rest of voice processing
                        final long now = System.currentTimeMillis();
                        sentenceNow = sentenceSaid;
                        boolean voice = isHearingVoice(mBufferShort, oldTailIndex, tailIndex);
                        final boolean heardVoice = voice, held = holdForVoice(voice, now);
                        if (held) {
                            if (isManualMode) manualLastSpeechMillis = now;
                            voice = true;
                        }
                        if (voice) {
                            if (mLastVoiceHeardMillis == Long.MAX_VALUE) {    // use Long's maximum limit to indicate that we have no voice (the mic is not listening)
                                mVoiceStartedMillis = now;
                                isRecording = true;
                                mCallback.onVoiceStart();
                                if (!isManualMode && steadyCut) prevVoiceLength = AutoCut.startSamples(prevVoiceLength, nearRunSamples, sinceAutoEnd, endedEarly, sampleRate);
                                if (getMBufferSize() > prevVoiceLength) {
                                    if (tailIndex - prevVoiceLength >= 0) {
                                        startVoiceIndex = tailIndex - prevVoiceLength;
                                    } else {
                                        startVoiceIndex = mBuffer.length + (tailIndex - prevVoiceLength);  //we do a jump
                                    }
                                } else {
                                    startVoiceIndex = headIndex;
                                }
                            }
                            mLastVoiceHeardMillis = now;
                            //the cap is the audio actually held (pre-roll, a part's lead-in and the silence kept in conversation
                            //mode included): measured by time from the start it let a part grow to 34 s once 5 s of silence
                            //were kept, past the 30 s ring buffer (its start overwritten) and Whisper's 30 s input (its end cut)
                            //which of these it is: CutRule (the same rule in Rust with the setting rustFlow)
                            switch (CutRule.next(cutState(now))) {
                                case CutRule.CAP:
                                    executePhrase(now, true, "cap");   // a long talk goes on in parts instead of ending at the cap
                                    // (only while speech goes on: the room's sound alone still ends the recording)
                                    break;
                                case CutRule.SKIP_ALL:
                                    executeSkip(now);   // conversation mode, nobody speaking: the silence is dropped, listening goes on
                                    break;
                                case CutRule.END_AT_CAP:
                                    if (isManualMode && keepListening) phraseCutMillis = now;   // idle end: the silence is not recognised
                                    executeEnd();
                                    if (isManualMode) running = false;   // one press, one utterance (see below)
                                    break;
                                case CutRule.PART_CAP:
                                    executePhrase(now, true, "part cap");   //magi.322: a TV's sound must not hold a part for 26 s
                                    break;
                                case CutRule.AUTO_CAP:
                                    Log.d(TAG, "automatic recording at the cap (" + AUTO_PART_CAP_MILLIS + " ms): ended");   //magi.408
                                    executeEnd();
                                    break;
                                case CutRule.SENTENCE:
                                    // conversation mode: the part heard ahead is a whole sentence and nobody spoke since
                                    executePhrase(now, false, "sentence");
                                    break;
                                case CutRule.STOPPED:
                                    // conversation mode: the speaker stopped; what was said is handed on (even when parts are
                                    // waiting: nothing more is coming), and listening goes on until a tap or a long idle time
                                    executePhrase(now, false, "speaker stopped");
                                    break;
                                case CutRule.IDLE_END:
                                    phraseCutMillis = now;   // the silence since the last part is not recognised
                                    executeEnd();
                                    running = false;
                                    break;
                                case CutRule.SKIP_SILENCE:
                                    // silence is not kept for the next part, nor the silence before the first words
                                    executeSkip(now, PhraseSplit.silenceKeepSamples(sampleRate));
                                    break;
                                case CutRule.QUIET_END:
                                    // the speaker spoke and then stayed quiet: end without waiting for a tap or the 29 s cap
                                    // (device 2026-12-02: every manual utterance ran to the cap, ~20 s after the speaker finished)
                                    executeEnd();
                                    // and the mic closes: kept open, it went on recording the room in 28 s pieces that nobody
                                    // recognized, each one pausing the TTS, even with the app in the background
                                    running = false;
                                    break;
                                case CutRule.PAUSE:
                                    // a pause: the part so far is recognised and translated now, recording goes on
                                    if (phraseGateOpen()) executePhrase(now, false, "pause");
                                    break;
                                default:
                            }
                        } else if (mLastVoiceHeardMillis != Long.MAX_VALUE) {   // use Long's maximum limit to indicate that we have no voice (the mic is not listening)
                            boolean whole = !isManualMode && endAtSentence && sentenceNow == mLastVoiceHeardMillis;
                            if (whole) Log.d(TAG, "automatic recording: a whole sentence, ended after " + (now - mLastVoiceHeardMillis) + " ms of quiet");
                            int timeout = global.getSpeechTimeout();
                            int wait = isManualMode || !steadyCut ? timeout
                                    : AutoCut.waitMillis(getMBufferRangeSize(startVoiceIndex, tailIndex) * 1000L / sampleRate, timeout);
                            if (whole || (now - mLastVoiceHeardMillis > wait) || shouldVirtualMuteMic()) {  //if we had not heard voice for global.getSpeechTimeout() ms or the mic is virtually muted
                                boolean early = !whole && wait < timeout && now - mLastVoiceHeardMillis <= timeout && !shouldVirtualMuteMic();
                                if (early) Log.d(TAG, "automatic recording: long, ended after " + (now - mLastVoiceHeardMillis) + " ms of quiet");
                                executeEnd();
                                endedEarly = early || cutInVoice;
                            } else if (!isManualMode && speculate && now - mLastVoiceHeardMillis >= (endAtSentence ? SENTENCE_QUIET_MILLIS : SPECULATE_QUIET_MILLIS)
                                    && speculatedVoice != mLastVoiceHeardMillis) {
                                //magi.409: quiet for a moment: the recording so far is heard now, while the end is waited for
                                speculatedVoice = mLastVoiceHeardMillis;
                                mCallback.onSpeculate(copyVoice(startVoiceIndex, tailIndex), speculatedVoice);
                            }
                        }
                        long[] found = midCutFound;
                        if (found != null) {
                            midCutFound = null;
                            // the part is still the one that was heard: cut between its two sentences, the rest goes on
                            if (isManualMode && isRecording && found[0] == midToken && midStartIndex == startVoiceIndex
                                    && found[1] > 0 && found[1] < getMBufferRangeSize(startVoiceIndex, tailIndex)) {
                                executePhrase(now, false, "sentence in speech", (int) found[1]);
                            }
                        }
                        int hear = isManualMode && isRecording ? CutRule.hearNow(cutState(now)) : 0;   //the same rule in Rust with the setting rustFlow
                        if ((hear & CutRule.HEAR_MID) != 0) {
                            midToken = now;
                            midStartIndex = startVoiceIndex;
                            midBusy = true;
                            //the silence kept before the speech is trimmed as for a hearing ahead (device magi.624 12-29:
                            //four hearings with 4 to 5 s of it in front wrote nothing; the same speech trimmed was heard)
                            float[] soFar = copyVoice(startVoiceIndex, tailIndex);
                            float[] heard = PhraseSplit.trimLead(soFar, sampleRate, now - partSpeechStartMillis);
                            midLead = soFar.length - heard.length;
                            mCallback.onMidSpeech(heard, now);
                        }
                        if (isManualMode && aheadToken != 0 && manualLastSpeechMillis > aheadToken) {
                            aheadToken = 0;   // somebody spoke after it: not the part any more
                        }
                        if ((hear & CutRule.HEAR_AHEAD) != 0) {
                            speculatedVoice = manualLastSpeechMillis;
                            aheadToken = now;
                            aheadHandedAt = now;
                            mCallback.onSpeculate(PhraseSplit.trimLead(copyVoice(startVoiceIndex, tailIndex), sampleRate,
                                    partSpeechStartMillis > 0 ? now - partSpeechStartMillis : -1), now);
                        }
                        long spokeAt = isManualMode ? manualLastSpeechMillis : mLastVoiceHeardMillis;
                        if (isRecording && spokeAt <= now && now - spokeAt < SO_FAR_QUIET_MILLIS
                                && now - soFarMillis >= NoiseReducer.FEED_EVERY_MS && NoiseReducer.enabled(global)) {
                            soFarMillis = now;
                            mCallback.onSoFar(soFarVoice(now));
                        }
                        if (rustRecorder != null) compareRust(size, now, heardVoice, held, found);
                    }
                }
            } catch (Throwable t) {
                Log.e(TAG, "processVoice aborted", t);
            } finally {
                drainCommands();          // deliver a pending end() from stopRecording()
                if (isRecording) {        // never leave isRecording stuck true
                    isRecording = false;
                    mCallback.onVoiceEnd();
                }
                if (rustRecorder != null) rustRecorder.release();
                rustRecorder = null;
                resetAudioState();
                running = false;
            }
        }
    }

    /** setting rustFlow: the same read by the recording in Rust, and whether it is where this one is */
    private void compareRust(int size, long now, boolean heardVoice, boolean held, long[] midFound) {
        boolean rec = isRecording;
        int bits = (heardVoice ? RustRecorder.VOICE : 0) | (held ? RustRecorder.HOLD : 0) | (cutInVoice ? RustRecorder.IN_VOICE : 0)
                | (cutState.midBusy ? RustRecorder.MID_BUSY : 0) | (shouldVirtualMuteMic() ? RustRecorder.MUTED : 0);
        rustRecorder.compare(size, cutFlags() | (speculate ? RustRecorder.SPECULATE : 0) | (steadyCut ? RustRecorder.STEADY : 0), global.getPrevVoiceDuration(),
                global.getSpeechTimeout(), now, bits, sentenceNow, midFound,
                rec ? 1 : 0, rec ? getMBufferRangeSize(startVoiceIndex, tailIndex) : 0, rec ? mVoiceStartedMillis : 0, mLastVoiceHeardMillis,
                manualLastSpeechMillis, partSpeechStartMillis, phraseCutMillis, lastRecognisedSpeechMillis,
                !rec ? 0 : isManualMode ? partSpeechReads : autoSpeechReads, !rec ? 0 : isManualMode ? partVoicedReads : autoVoicedReads,
                partCarried ? 1 : 0, partLeadSpoken ? 1 : 0, midToken, aheadToken, sinceAutoEnd);
    }

    /** Audio thread only. */
    private void resetAudioState() {
        headIndex = 0;
        tailIndex = 0;
        startVoiceIndex = 0;
        //vadChunkFill = 0;
        mLastVoiceHeardMillis = Long.MAX_VALUE;
        manualLastSpeechMillis = 0;
        partSpeechStartMillis = 0;
        phraseCutMillis = 0;
        manualSessionStartMillis = System.currentTimeMillis();
        lastRecognisedSpeechMillis = 0;
        highPass.reset();   //magi.187: a new recording
        spectralLevel.reset();   //magi.375
        nearRunSamples = 0;
        //of a recording that was stopped without its end: the first part of this one is not its next part
        partCarried = false;
        partLeadSpoken = false;
        clearPartCounts();
        aheadToken = 0;
        aheadHandedAt = 0;
        speculatedVoice = 0;
        autoCounting = false;
        sinceAutoEnd = Long.MAX_VALUE;
        endedEarly = false;
    }

    /** Runs on the dying audio thread, after ProcessVoice has released everything. */
    private void onProcessVoiceExit() {
        synchronized (lifecycleLock) {
            if (mThread != Thread.currentThread()) return;
            mThread = null;
            running = false;
            closeRustMic();   //a failed stream: a new one at the next start
            if (destroyed) {
                releaseNoiseSuppressor();
                if (mAudioRecord != null) mAudioRecord.release();
            } else if (reopenRecord) {
                //magi.210: a silenced recording: a new AudioRecord (executeStart opens one when there is none)
                reopenRecord = false;
                executeStopAudioRecord();
                releaseNoiseSuppressor();
                if (mAudioRecord != null) mAudioRecord.release();
                mAudioRecord = null;
                //magi.384 (desk check): only when the start the reopen asked for still stands. A stop() between the
                //reopen and this exit (a tap, manual mode turned on) clears pendingStart, and the microphone was started
                //again anyway, recording after the person had stopped it
                if (pendingStart) executeStart();
            } else if (recordBroken) {
                recordBroken = false;
                executeStopAudioRecord();
                releaseNoiseSuppressor();
                if (mAudioRecord != null) mAudioRecord.release();
                mAudioRecord = null;   //executeStart opens a new one
                if (pendingStart) executeStart();
            } else if (pendingStart) {
                executeStart();
            } else {
                executeStopAudioRecord();   // the loop may have exited without anyone calling stop(), so we stop mAudioRecord here
            }
        }
    }

    /** when the part was first held open for a voice only the second detector heard (0: not yet), the start of that part,
     *  and whether somebody still spoke when it was last looked at (audio thread only) */
    private long heldSince = 0;
    private int heldPart = -1;
    private boolean cutInVoice = false;

    /** Quiet long enough to cut the part here, but its end is still a voice (AutoCut.goesOn): not cut yet. Audio thread only. */
    private boolean holdForVoice(boolean heard, long now) {
        if (heldPart != startVoiceIndex || mLastVoiceHeardMillis == Long.MAX_VALUE) { heldPart = startVoiceIndex; heldSince = 0; }
        cutInVoice = !isManualMode && heard;   //a recording that ends now (the length cap) ends in a voice
        if (mLastVoiceHeardMillis == Long.MAX_VALUE || sampleRate != SAMPLE_RATE_CANDIDATES[0] || shouldVirtualMuteMic()) return false;
        int held = getMBufferRangeSize(startVoiceIndex, tailIndex);
        if (isManualMode) {
            long quiet = now - manualLastSpeechMillis;
            if (!PhraseSplit.saidSinceCut(manualLastSpeechMillis, phraseCutMillis) || quiet <= PhraseSplit.PAUSE_MILLIS || quiet > 2 * PhraseSplit.PAUSE_MILLIS) return false;
        } else {
            int timeout = global.getSpeechTimeout();
            if (heard || endAtSentence && sentenceNow == mLastVoiceHeardMillis
                    || now - mLastVoiceHeardMillis <= (steadyCut ? AutoCut.waitMillis(held * 1000L / sampleRate, timeout) : timeout)) return false;
        }
        int size = Math.min(held, 10 * sampleRate);
        float[] part = copyVoice((tailIndex - size + mBuffer.length) % mBuffer.length, tailIndex);
        try {
            float[] end = java.util.Arrays.copyOfRange(part, Math.max(0, part.length - AutoCut.TAIL_HEARD_MILLIS * sampleRate / 1000), part.length);
            cutInVoice = AutoCut.goesOn(part, PartVoice.voices(PartVoice.forCheck(end)), sampleRate);   //a soft voice is heard louder here
        } catch (Exception | LinkageError | OutOfMemoryError e) {
            Log.w(TAG, "end of the part not looked at: " + e.getClass().getSimpleName());
        }
        if (!cutInVoice) return false;
        if (heldSince == 0) heldSince = now;
        boolean hold = now - heldSince <= AutoCut.TAIL_HOLD_MILLIS;
        Log.i(TAG, "quiet, but the end is still a voice: " + (hold ? "goes on" : "cut there, held " + (now - heldSince) + " ms"));
        return hold;
    }

    /**
     * Closes the current utterance and hands it to the callback. Audio thread only —
     * public callers reach this through {@link #end()}.
     */
    private void executeEnd() {
        if (mLastVoiceHeardMillis == Long.MAX_VALUE) {
            return; // no utterance in progress; emitting here would ship stale buffer contents
        }
        // after a phrase cut with nothing said since, what is left is silence: handed on empty (the recording is
        // over, nothing to recognise; Whisper makes up text for silence)
        final boolean silentTail = phraseCutMillis != 0 && !PhraseSplit.saidSinceCut(manualLastSpeechMillis, phraseCutMillis);
        //magi.421 (BUG-02): manual mode, not one speech read in the whole part: nothing to recognise, handed on empty
        //like the silent tail (both counts zero only: a part with any read is kept, magi.246)
        final boolean noSpeech = isManualMode && !silentTail && partSpeechReads == 0 && partVoicedReads == 0 && !partCarried;
        final boolean onlyTv = tvSkip && !silentTail && !noSpeech && tvPath.dropPart();
        if (onlyTv) Log.i(TAG, "tvSkip: only the TV in " + Math.round(tvPath.partShare() * 100) + "% of " + tvPath.partFrames() + " frames, nothing sent");
        final float[] data = silentTail || noSpeech || onlyTv ? new float[0] : copyVoice(startVoiceIndex, tailIndex);
        final int voiceLength = data.length;
        if (rustRecorder != null) rustRecorder.handed(data);
        long endNow = System.currentTimeMillis();
        //magi.217: automatic mode, almost no voiced speech: still handed on (the recognizer answers it, so listening
        //resumes as after any result) but marked not to be recognised
        lastVoiceUnvoiced = !isManualMode && !silentTail && data.length > 0 && (PhraseSplit.unvoicedPart(autoSpeechReads, autoVoicedReads)
                || steadyCut && AutoCut.noVoice(autoSpeechSamples, autoVoicedReads, sampleRate));
        if (!isManualMode) { sinceAutoEnd = 0; endedEarly = false; }
        if (cutInVoice && data.length > 0) PhraseSplit.putCapCut(data);
        //magi.307: the end of an automatic recording too (only cut parts were kept): the recognizer skips it while busy
        if (!isManualMode && speculate && data.length > 0) PhraseSplit.putSpeculationToken(data, mLastVoiceHeardMillis);   //magi.409
        if (!isManualMode && !silentTail && data.length > 0) PhraseSplit.putPartVoicing(data, autoVoicedReads, autoMaxVoicing, autoSpeechReads, true);
        //BUG-25: the last part of a manual recording too: without its counts the recognizer could not tell noise from speech.
        //magi.486: not after a cut at the cap: speech carried over is not counted, so a real sentence would be "more than was said"
        if (isManualMode && data.length > 0 && !partCarried) PhraseSplit.putPartVoicing(data, partVoicedReads, partMaxVoicing, partSpeechReads, false);
        if (!isManualMode) Log.d(TAG, "automatic recording: speech reads " + autoSpeechReads + ", voiced reads " + autoVoicedReads + ", a read " + readSize * 1000 / Math.max(1, sampleRate) + " ms" + (lastVoiceUnvoiced ? ": not recognised" : ""));
        autoCounting = false;
        Log.d(TAG, "recording end: " + (silentTail ? "silence after the last cut, nothing sent" : noSpeech ? "no speech read, nothing sent" : data.length * 1000L / Math.max(1, sampleRate) + " ms sent")
                + (phraseCutMillis > 0 ? ", " + (endNow - phraseCutMillis) + " ms after the last cut" : "")
                + (manualLastSpeechMillis > 0 ? ", quiet " + (endNow - manualLastSpeechMillis) + " ms" : "")
                + ", speech reads " + (isManualMode ? partSpeechReads : autoSpeechReads)
                + ", voiced reads " + (isManualMode ? partVoicedReads : autoVoicedReads));   //magi.216 (magi.410: the automatic counts)
        //magi.220: the timeline of what is handed on to be recognised (the part's first speech, its end)
        if (!silentTail && data.length > 0) {
            long first = isManualMode ? (partSpeechStartMillis > phraseCutMillis ? partSpeechStartMillis : 0) : autoSpeechStartMillis;
            nie.translator.rtranslator.tools.Timeline.audio(data, first, lastVoiceMillis(), endNow);
        }
        mLastVoiceHeardMillis = Long.MAX_VALUE;
        manualLastSpeechMillis = 0;
        partSpeechStartMillis = 0;
        phraseCutMillis = 0;
        startVoiceIndex = 0;
        clearPartCounts();
        partCarried = false;
        if (partLeadSpoken && data.length > 0) PhraseSplit.putLeadSpoken(data);
        partLeadSpoken = false;

        mCallback.onVoice(data, voiceLength);
        isRecording = false;
        mCallback.onVoiceEnd();
    }

    /** Audio thread only — public callers reach this through {@link #dismiss()}. */
    private void executeDismiss() {
        isRecording = false;   //magi.212: the utterance is gone (it stayed true until stop(); isAnyRecording read it)
        mLastVoiceHeardMillis = Long.MAX_VALUE;
        manualLastSpeechMillis = 0;
        partSpeechStartMillis = 0;
        phraseCutMillis = 0;
        autoCounting = false;   //its reads are not those of the next recording
        clearPartCounts();
        partCarried = false;
        partLeadSpoken = false;
    }

    /** the manual part's counts: a next recording without speech must not be sent on the last one's. Audio thread only. */
    private void clearPartCounts() {
        tvPath.resetPart();
        partSpeechReads = 0;
        partVoicedReads = 0;
        partMaxVoicing = 0;
    }

    /**
     * The recording so far for the noise reduction. In conversation mode the recognition hears a part from 1.5 s before its
     * speech (PhraseSplit.trimLead), but the part keeps up to 5 s of the silence before it: handed over whole, that came
     * first, and the reducer was still behind when the part was heard (device log magi.652: the first part after a quiet
     * spell, every time). It starts a little before the trimmed start, the same for the whole part. Audio thread only.
     */
    private float[] soFarVoice(long now) {
        if (!isManualMode || partSpeechStartMillis <= 0) return copyVoice(startVoiceIndex, tailIndex);
        int size = getMBufferRangeSize(startVoiceIndex, tailIndex);
        if (soFarPart != partSpeechStartMillis || soFarStart != startVoiceIndex) {
            soFarSkip = PhraseSplit.soFarSkip(size, sampleRate, now - partSpeechStartMillis);
            soFarPart = partSpeechStartMillis;
            soFarStart = startVoiceIndex;
        }
        return copyVoice((startVoiceIndex + Math.min(soFarSkip, size)) % mBuffer.length, tailIndex);
    }

    /** The audio between begin and end (circular). Audio thread only. */
    private float[] copyVoice(int begin, int end) {
        final int length = getMBufferRangeSize(begin, end);
        final float[] data = new float[length];
        int circularIndex = begin;
        for (int i = 0; i < length; i++) {
            data[i] = mBuffer[circularIndex];
            circularIndex = (circularIndex + 1 == mBuffer.length) ? 0 : circularIndex + 1;
        }
        return data;
    }

    /** Conversation mode, nobody speaking: drops the audio so far (silence) and goes on listening. Audio thread only. */
    private void executeSkip(long now) {
        executeSkip(now, PhraseSplit.leadInSamples(getMBufferRangeSize(startVoiceIndex, tailIndex), sampleRate));
    }

    private long silenceDroppedMs = 0;   //audio thread only
    private long lastReopenMillis = 0;   //audio thread only
    private int deadWindows = 0;   //audio thread only
    private volatile boolean nsHeldOff = false;
    /** magi.210: a 5 s window whose loudest read stays below this is a dead microphone, not a quiet room */
    //magi.212: device log magi.211: quiet rooms at max 6-54 were taken for a dead microphone at 60; only zeros now
    static final double DEAD_LEVEL = 2;
    private boolean reopenRecord = false;   //under lifecycleLock
    private volatile boolean recordBroken = false;   //magi.237: the read loop ended on ERROR / ERROR_DEAD_OBJECT
    /** magi.217: automatic mode, the recording's speech and voiced reads (audio thread) */
    private int autoSpeechReads = 0, autoVoicedReads = 0;
    /** magi.308: the most voiced read of the automatic recording (magi.307 logged the manual part's value instead) */
    private double autoMaxVoicing = 0;
    private boolean autoCounting = false;
    /** magi.220: automatic mode, the recording's first speech read (wall clock) */
    private long autoSpeechStartMillis = 0;
    /** magi.217: the recording just handed on (onVoice) had almost no voiced speech (automatic mode only) */
    private volatile boolean lastVoiceUnvoiced = false;

    /** magi.217: whether the recording just handed on by onVoice had almost no voiced speech (automatic mode) */
    public boolean lastVoiceUnvoiced() { return lastVoiceUnvoiced; }

    /** magi.409: the time voice was last heard in the recording in progress (Long.MAX_VALUE: none) */
    public long voiceToken() { return mLastVoiceHeardMillis; }

    /** conversation mode: when the part so far was handed on to be heard ahead; 0: none, or somebody spoke since */
    public long speechToken() { return aheadToken; }

    /** magi.531: when speech was last heard, for the timeline line (0: not known) */
    private long lastVoiceMillis() {
        if (isManualMode) return manualLastSpeechMillis;
        return mLastVoiceHeardMillis == Long.MAX_VALUE ? 0 : mLastVoiceHeardMillis;
    }

    /** the token of the last hearing mid-speech (onMidSpeech) */
    public long midToken() { return midToken; }

    /** the hearing mid-speech of this token is back. cutMillis: where the part can be cut between two sentences, from
     *  its start; -1: nowhere (or it was not heard) */
    public void midHeard(long token, long cutMillis) {
        if (token != midToken) return;
        if (cutMillis > 0) midCutFound = new long[]{token, midLead + cutMillis * sampleRate / 1000};
        midBusy = false;
    }

    /** whether the setting endAtSentence is on for this recording */
    public boolean endsAtSentence() { return endAtSentence; }

    /** the voice up to this time (voiceToken; speechToken in conversation mode) is a whole sentence: the automatic
     *  recording ends now, the part of a conversation is cut now, unless voice came since */
    public void endAfterSentence(long token) { sentenceSaid = token; }

    /** magi.210: whether the system gives this recording silence instead of the microphone (Android 10+) */
    private boolean clientSilenced() {
        if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.Q) return false;
        try {
            AudioRecord r = mAudioRecord;
            android.media.AudioRecordingConfiguration c = r == null ? null : r.getActiveRecordingConfiguration();
            return c != null && c.isClientSilenced();
        } catch (RuntimeException e) {
            return false;
        }
    }
    private long silenceLoggedMillis = 0;
    private double windowMaxLevel = 0;   //audio thread only
    /** reads of the window that were a voice under the gate, and over the gate but no voice (audio thread only) */
    private int windowFarVoices = 0, windowNearNoises = 0;
    /** VAD frames of the window asked, and those too quiet to be asked (anySpeechChunk) */
    private int windowVadAsked = 0, windowVadQuiet = 0;

    /** so many loud reads of 5 s without a voice (of about 79; a second of them): the second VAD looks at them too */
    private static final int SECOND_LOOK_READS = 16;
    private final java.util.concurrent.atomic.AtomicBoolean secondLooking = new java.util.concurrent.atomic.AtomicBoolean();

    /** For the log only: what the part check's VAD (PartVoice) says of the last 5 s, loud but no voice to the VAD that
     *  starts a part (device magi.647: one part 0 of 102 frames to the one, 0.91 to the other). Audio thread; it runs elsewhere. */
    private void secondLook() {
        if (sampleRate != SAMPLE_RATE_CANDIDATES[0] || !secondLooking.compareAndSet(false, true)) return;
        final float[] last = new float[Math.min(5 * sampleRate, mBuffer.length)];
        for (int i = 0, from = tailIndex - last.length + mBuffer.length; i < last.length; i++) last[i] = mBuffer[(from + i) % mBuffer.length];
        Thread t = new Thread(() -> {
            try {
                Log.i(TAG, "second look at the loud 5 s without a voice: highest voice " + Math.round(PartVoice.highest(last) * 100) / 100.0);
            } catch (Exception | LinkageError | OutOfMemoryError e) {
                Log.w(TAG, "no second look: " + e.getClass().getSimpleName());
            } finally {
                secondLooking.set(false);
            }
        }, "second-look");
        t.setPriority(Thread.MIN_PRIORITY);
        t.start();
    }

    private final MissedVoice missedVoice = new MissedVoice();
    private final java.util.concurrent.atomic.AtomicBoolean missedLooking = new java.util.concurrent.atomic.AtomicBoolean();
    /** a voice found in the last seconds: {the cut and the press it belongs to, millis of its first frame, its reads, its voiced reads} */
    private volatile long[] missedFound = null;

    /** listening with a button: a voice may be there that the VAD misses (HeldPart.due) */
    public boolean mayMissVoice() { return isManualMode && missedVoice.likely(); }

    /** whether a part is being spoken (or was a moment ago: its voice is still in the window). Audio thread only. */
    private boolean speechLately(long now) {
        return manualLastSpeechMillis != 0 && (PhraseSplit.saidSinceCut(manualLastSpeechMillis, phraseCutMillis)
                || now - manualLastSpeechMillis < MissedVoice.AFTER_SPEECH_MILLIS);
    }

    /** Hears the last 2 s once more for a voice the VAD missed (MissedVoice). Audio thread; the hearing runs elsewhere. */
    private void lookForMissedVoice(short[] buffer, int end, long now) {
        int size = Math.min(MissedVoice.WINDOW_MILLIS * sampleRate / 1000, getMBufferRangeSize(startVoiceIndex, end));
        if (sampleRate != SAMPLE_RATE_CANDIDATES[0] || size < VAD_FRAME_SIZE || !missedLooking.compareAndSet(false, true)) return;
        final short[] window = new short[size];
        for (int i = 0, from = end - size + buffer.length; i < size; i++) window[i] = buffer[(from + i) % buffer.length];
        final long cut = phraseCutMillis, press = manualSessionStartMillis;
        Thread t = new Thread(() -> {
            try {
                float[] pcm = new float[window.length];
                for (int i = 0; i < pcm.length; i++) pcm[i] = window[i] / 32768f;
                float[] voices = PartVoice.voices(pcm);
                int v5 = MissedVoice.frames(voices), v4 = 0;
                if (v5 < MissedVoice.MIN_FRAMES) return;
                for (boolean b : SpeakerSplit.speech(global, MissedVoice.louder(window, VAD_FRAME_SIZE))) if (b) v4++;
                Log.i(TAG, "missed voice? frames of the last " + window.length * 1000L / sampleRate + " ms: " + v5 + " (v5), " + v4 + " (v4, louder)");
                if (v4 < MissedVoice.MIN_FRAMES) return;
                int voiced = 0;
                double most = 0;
                for (int i = 0; i + 1024 <= window.length; i += 1024) {
                    double v = Voicing.periodicity(window, i, i + 1024, sampleRate);
                    if (v >= Voicing.VOICED) voiced++;
                    most = Math.max(most, v);
                }
                int first = MissedVoice.first(voices) * VAD_FRAME_SIZE;
                missedFound = new long[]{cut, press, now - (window.length - first) * 1000L / sampleRate, v5 / 2, Math.min(voiced, v5 / 2), Math.round(most * 1000)};
            } catch (Exception | LinkageError | OutOfMemoryError e) {
                Log.w(TAG, "missed voice not looked for: " + e.getClass().getSimpleName());
            } finally {
                missedLooking.set(false);
            }
        }, "missed-voice");
        t.setPriority(Thread.MIN_PRIORITY);
        t.start();
    }

    /** as above, keeping the last {@code keepSamples} (at most what there is) */
    private void executeSkip(long now, int keepSamples) {
        int have = getMBufferRangeSize(startVoiceIndex, tailIndex);
        int keep = Math.min(keepSamples, have);
        if (have > keep) partLeadSpoken = false;   //the start of the part is dropped: what is left is silence
        //nobody speaking drops one read (~128 ms) at a time: summed and logged at most every 5 s (it was a line per read)
        if (have - keep > 0) silenceDroppedMs += (have - keep) * 1000L / Math.max(1, sampleRate);
        if (silenceDroppedMs > 0 && now - silenceLoggedMillis >= 5000) {
            //with the loudest input of the window against the gate: tells a silent / muted microphone (max ~0) from
            //speech kept out by the gate (max near or over the threshold) - the per-buffer "volume" line is gone (magi.144)
            boolean silenced = clientSilenced();
            Log.d(TAG, "silence dropped: " + silenceDroppedMs + " ms (last 5 s), max level " + Math.round(windowMaxLevel)
                    + (isManualMode ? ", voice under the gate " + windowFarVoices + " reads, over it without a voice " + windowNearNoises
                            + ", frames asked " + windowVadAsked + ", too quiet to ask " + windowVadQuiet : "")
                    + ", gate threshold " + Math.round(noiseGate.threshold()) + ", background " + Math.round(noiseGate.background())
                    + ", amplitude threshold " + amplitudeThreshold() + "/" + global.getAmplitudeThreshold()
                    + (stereo ? ", beam lag " + beamformer.lag() + " corr " + Math.round(beamformer.lastCorrelation() * 100) / 100.0 : "") + (isManualMode ? ", manual" : "") + (silenced ? ", SILENCED by the system" : ""));
            //magi.210: device log 2026-12-09 02:47:03-35: the first manual recording after opening the screen got only
            //zeros for 32 s (max level 20-34) while the next ones were fine. Android silences a capture it gives to
            //another client (isClientSilenced): the recording is then opened again (at most once a minute)
            //Not every silencing is reported: two manual windows in a row near zero right after a button press, with
            //nothing heard since, are treated the same, and a noise suppressor on that recording is left off until the
            //screen is opened again (the log above: noise suppressor on, then 27 s at 20-34 after the press).
            //magi.212: a quiet room is 7-20 too (device 12-09 04:26-04:28): between parts, with nobody speaking, the
            //recording was opened again every minute; only the first 20 s after a press count now
            long sincePress = now - userStartMillis;
            boolean afterPress = userStartMillis != 0 && sincePress >= 0 && sincePress < DEAD_CHECK_MILLIS && manualLastSpeechMillis == 0;
            deadWindows = isManualMode && afterPress && windowMaxLevel < DEAD_LEVEL ? deadWindows + 1 : 0;
            boolean dead = deadWindows >= 2;
            if ((silenced || dead) && now - lastReopenMillis > 60_000) {
                lastReopenMillis = now;
                deadWindows = 0;
                userStartMillis = 0;   //once per press
                if (dead && noiseSuppressor != null) nsHeldOff = true;
                Log.w(TAG, (silenced ? "the microphone is silenced by the system" : "the microphone gives near zero for 10 s")
                        + (nsHeldOff ? " (noise suppressor left off)" : "") + ": opening the recording again");
                synchronized (lifecycleLock) {
                    reopenRecord = true;
                    pendingStart = true;
                    running = false;
                }
            }
            if (isManualMode && windowNearNoises >= SECOND_LOOK_READS) secondLook();
            windowMaxLevel = 0;
            windowFarVoices = 0; windowNearNoises = 0; windowVadAsked = 0; windowVadQuiet = 0;
            silenceDroppedMs = 0;
            silenceLoggedMillis = now;
        }
        startVoiceIndex = tailIndex - keep >= 0 ? tailIndex - keep : mBuffer.length + (tailIndex - keep);
        mVoiceStartedMillis = now;
    }

    /**
     * Manual mode with phrase splitting: hands on the part recorded so far and goes on recording; the next part
     * starts with a short lead-in of the pause. Audio thread only.
     */
    private void executePhrase(long now) {
        executePhrase(now, false, "pause");
    }

    /**
     * @param atCap the part reached the length cap while the speaker goes on: it is cut at its quietest point near
     *              the end (PhraseSplit.quietestCut) instead of at this instant, and the audio after that point
     *              starts the next part
     */
    private void executePhrase(long now, boolean atCap, String reason) { executePhrase(now, atCap, reason, -1); }

    /** @param cutAt setting midSentenceCut: samples from the start of the part where its first sentence ends (the text
     *              is known: midToken); the audio after it starts the next part, as at the cap. -1: not such a cut */
    private void executePhrase(long now, boolean atCap, String reason, int cutAt) {
        if (mLastVoiceHeardMillis == Long.MAX_VALUE) return;
        long previousCut = phraseCutMillis;
        final float[] all = copyVoice(startVoiceIndex, tailIndex);
        final int cut = cutAt > 0 ? Math.min(cutAt, all.length) : atCap ? CutRule.quietest(all, sampleRate) : all.length;
        float[] cutData = cut == all.length ? all : java.util.Arrays.copyOf(all, cut);
        //magi.219: the silence kept before the first speech (up to SILENCE_KEEP_MILLIS) is trimmed to LEAD_SILENCE_MILLIS:
        //Gemini's time grows with the audio (12-09 17:54:17: 「こんにちは。」 in 12.2 s, Gemini 3.56 s, Whisper 1.18 s)
        //12-29: at the cap and at a cut between two sentences as well (device magi.624: a 13.8 s part with 3.8 s of it)
        long afterCut = (all.length - cut) * 1000L / Math.max(1, sampleRate);
        cutData = PhraseSplit.trimLead(cutData, sampleRate, partSpeechStartMillis > 0 ? now - partSpeechStartMillis - afterCut : -1);
        final float[] data = cutData;
        if (rustRecorder != null) rustRecorder.handed(data);
        if (atCap) Log.d(TAG, "phrase cut at the cap: at " + (cut * 1000L / Math.max(1, sampleRate)) + " ms, "
                + ((all.length - cut) * 1000L / Math.max(1, sampleRate)) + " ms go to the next part");
        //a cut between two sentences keeps no lead-in: the end of the first sentence would be heard again in the next part
        int keep = cutAt > 0 ? all.length - cut : Math.min(all.length, (all.length - cut) + PhraseSplit.leadInSamples(data.length, sampleRate));   //magi.212: never more than was there
        startVoiceIndex = tailIndex - keep >= 0 ? tailIndex - keep : mBuffer.length + (tailIndex - keep);
        // the cut's own time: speech carried over to the next part counts as said after it (else a recording that
        // ended right after the cap judged the carried audio silence and dropped it)
        phraseCutMillis = now - (all.length - cut) * 1000L / Math.max(1, sampleRate);
        mVoiceStartedMillis = now;   // the length cap counts per part
        //magi.214: how many reads (~120 ms each) held speech in this part: measured first, to tell rustling (device
        //12-09 04:28: five parts of rustling recognised) from a short real word (はい) before any part is dropped for it
        //magi.216: why and when it was cut, to trace a sentence cut at 「〜と、」 or a part sent twice from the log alone
        Log.d(TAG, "phrase cut (" + reason + "): " + data.length + " samples (" + data.length * 1000L / Math.max(1, sampleRate)
                + " ms), quiet " + (manualLastSpeechMillis > 0 ? Math.max(0, now - manualLastSpeechMillis) : -1) + " ms before the cut, speech from "
                + (partSpeechStartMillis > 0 ? now - partSpeechStartMillis : -1) + " ms before, "
                + (previousCut > 0 ? (now - previousCut) + " ms after the last cut" : "first part") + ", lead-in " + keep * 1000L / Math.max(1, sampleRate)
                + " ms to the next, speech reads " + partSpeechReads
                + ", voiced reads " + partVoicedReads + ", max voicing " + Math.round(partMaxVoicing * 100) / 100.0);
        //magi.216: a part with almost no voiced speech is not recognised (device 12-09 16:15, audio checked: BGM
        //singing and rustling cut as parts, speech reads 1-2 / voiced reads 0-1, each one costing Whisper two decodes
        //as it wrote out the previous sentence; the real sentence had 19 / 17). Dropped like silence: nothing pending
        boolean unvoiced = PhraseSplit.unvoicedPart(partSpeechReads, partVoicedReads);
        if (!unvoiced && tvSkip && tvPath.dropPart()) {
            Log.i(TAG, "tvSkip: part not recognised, only the TV in " + Math.round(tvPath.partShare() * 100) + "% of " + tvPath.partFrames() + " frames");
            unvoiced = true;
        }
        PhraseSplit.putPartVoicing(data, partVoicedReads, partMaxVoicing, partSpeechReads, !isManualMode);   //magi.271, 307
        if (cutAt > 0) { if (data.length > 0) PhraseSplit.putSpeculationToken(data, midToken); }
        else if (isManualMode && aheadToken != 0 && !atCap && data.length > 0) PhraseSplit.putSpeculationToken(data, aheadToken);
        aheadToken = 0;
        if (unvoiced) Log.i(TAG, "part not recognised: speech reads " + partSpeechReads + ", voiced reads " + partVoicedReads);
        clearPartCounts();
        partCarried = cut < all.length;
        if (partLeadSpoken && !unvoiced) PhraseSplit.putLeadSpoken(data);
        partLeadSpoken = PhraseSplit.leadInSpoken(atCap, cutAt > 0, manualLastSpeechMillis > 0 ? Math.max(0, now - manualLastSpeechMillis) : -1);
        if (!unvoiced) {
            lastRecognisedSpeechMillis = manualLastSpeechMillis;
            nie.translator.rtranslator.tools.Timeline.audio(data, partSpeechStartMillis > previousCut ? partSpeechStartMillis : 0, atCap ? 0 : lastVoiceMillis(), now);   //magi.220
            if (atCap || cutAt > 0 || cutInVoice) PhraseSplit.putCapCut(data);   //magi.642: the recogniser takes off the ending the transducer makes up there
            mCallback.onPhrase(data, data.length, atCap);   //magi.428: a cut at the cap ("cap" / "part cap") said so
        }
        //magi.239: the speaker stopped at this cut (the recording goes on): a part held for the next one waits
        //HELD_MAX, not the 15 s cap (device 12-10 13:38: 「…この」 waited 15 s after 「speaker stopped」)
        if (!atCap && cutAt <= 0) mCallback.onPartSpeech(false);
    }

    private int getMBufferSize(){
        return getMBufferRangeSize(headIndex, tailIndex);
    }

    private int getMBufferRangeSize(int begin, int end){
        if(begin <= end){
            return end - begin;
        }else{    //(begin > end)
            return (mBuffer.length-begin) + end;
        }
    }

    /**
     * magi.187: the device's noise suppressor on this recording when the setting is on and the device has one.
     * Desk check: called at every start (the AudioRecord is made once and kept for the screen's life, so a setting
     * read only when it was made changed nothing until the screen was opened again).
     */
    private void syncNoiseSuppressor(AudioRecord audioRecord) {
        boolean on = androidx.preference.PreferenceManager.getDefaultSharedPreferences(global).getBoolean(KEY_NOISE_SUPPRESSOR, false);
        if (on && nsHeldOff) { releaseNoiseSuppressor(); Log.i(TAG, "noise suppressor: left off (the microphone went silent with it)"); return; }
        if (on && noiseSuppressor != null) return;   //already on this recording
        releaseNoiseSuppressor();
        if (!on) return;
        if (!android.media.audiofx.NoiseSuppressor.isAvailable()) { Log.i(TAG, "noise suppressor: not on this device"); return; }
        try {
            noiseSuppressor = android.media.audiofx.NoiseSuppressor.create(audioRecord.getAudioSessionId());
            if (noiseSuppressor != null) noiseSuppressor.setEnabled(true);
            Log.i(TAG, "noise suppressor: " + (noiseSuppressor != null && noiseSuppressor.getEnabled() ? "on" : "not created"));
        } catch (RuntimeException e) {
            Log.w(TAG, "noise suppressor: " + e.getClass().getSimpleName());
            noiseSuppressor = null;
        }
    }

    private void releaseNoiseSuppressor() {
        if (noiseSuppressor != null) {
            try { noiseSuppressor.release(); } catch (RuntimeException ignored) {}
            noiseSuppressor = null;
        }
    }

    private int readAudio(int offset, int size){
        syncScene();   //magi.372
        int outputSize;
        if (stereo) {   //magi.268: both microphones, steered to one channel
            if (stereoBuffer.length < 2 * size) { stereoBuffer = new float[2 * size]; stereoShorts = new short[2 * size]; }
            int got;
            if (ENCODING == AudioFormat.ENCODING_PCM_FLOAT) {
                got = mAudioRecord.read(stereoBuffer, 0, 2 * size, AudioRecord.READ_BLOCKING);
            } else {
                got = mAudioRecord.read(stereoShorts, 0, 2 * size, AudioRecord.READ_BLOCKING);
                for (int i = 0; i < Math.max(0, got); i++) stereoBuffer[i] = stereoShorts[i] / 32768f;
            }
            if (got < 0) return got;
            outputSize = got / 2;
            if (openedBf) beamformer.process(stereoBuffer, outputSize, mBuffer, offset);
            else for (int i = 0; i < outputSize; i++) mBuffer[offset + i] = stereoBuffer[2 * i];   //tvSkip alone: the first microphone as it is
            if (tvSkip) tvPath.feed(stereoBuffer, outputSize);
            highPass.run(mBuffer, mBufferShort, offset, outputSize, 1f);
        } else if(rustMic != null || ENCODING == AudioFormat.ENCODING_PCM_FLOAT){
            RustMic m = rustMic;
            outputSize = m != null ? m.read(mBuffer, offset, size) : mAudioRecord.read(mBuffer, offset, size, AudioRecord.READ_BLOCKING);
            float gateGain = m != null ? m.gateGain : 1f;
            highPass.run(mBuffer, mBufferShort, offset, outputSize, gateGain);   //magi.187; and the 16-bit copy for the VAD and the gate
        }else{  //ENCODING == AudioFormat.ENCODING_PCM_16BIT
            outputSize = mAudioRecord.read(mBufferShort, offset, size, AudioRecord.READ_BLOCKING);
            for (int i = offset; i < offset + outputSize; i++) mBuffer[i] = (float) mBufferShort[i] / 32768;
            highPass.run(mBuffer, mBufferShort, offset, outputSize, 1f);   //magi.187: the VAD and the gate read the filtered sound too
        }

        // SOFTWARE MUTE: If TalkBack or TTS is speaking and the mic is not connected to BLE headset, zero out the buffers
        if (shouldVirtualMuteMic()) {
            for(int i = offset; i < offset + outputSize; i++){
                mBuffer[i] = 0.0f;
                mBufferShort[i] = 0;
            }
        }

        return outputSize;
    }

    private boolean shouldVirtualMuteMic(){
        return isSystemSpeaking && !isOnHeadsetSco();
    }

    private boolean isHearingVoice(short[] buffer, int begin, int end) {
        if(!isManualMode) {
            // We iterate circularly the buffer from the begin index to the end index, dividing the data into chunks with the correct length for the VAD.
            // We also check if the volume level surpasses the threshold
            int numberOfThreshold = 15;
            int count = begin;
            ArrayList<short[]> chunks = new ArrayList<>();
            chunks.add(new short[VAD_FRAME_SIZE]);
            int chunkCount = 0;
            while (count != end) {
                // fill the chunks
                if(chunkCount >= VAD_FRAME_SIZE){
                    chunks.add(new short[VAD_FRAME_SIZE]);
                    chunkCount = 0;
                }
                chunks.get(chunks.size()-1)[chunkCount] = buffer[count];
                chunkCount++;
                int amplitudeThreshold = amplitudeThreshold();
                // check the volume level
                int s = Math.abs(buffer[count]);
                if (s > amplitudeThreshold) {
                    numberOfThreshold--;
                }
                // increment the counter
                if (count < buffer.length - 1) {
                    count++;
                } else {
                    count = 0;
                }
            }
            // we execute the VAD for every chunk, and if one of them is recognized as voice the method returns true
            boolean isVoice = false;
            for (short[] chunk : chunks) {
                if(chunk.length == VAD_FRAME_SIZE && vad != null && vad.isSpeech(chunk)) {   //magi.212: as the manual branch
                    isVoice = true;
                    break;
                }
            }
            // the room's sound: a voice or a sound farther away than the two speakers is quieter than them
            double level = gateLevel(buffer, begin, end);   //magi.375
            if (lastRawLevel > windowMaxLevel) windowMaxLevel = lastRawLevel;   //for the "silence dropped" line and the dead-microphone check (raw: magi.376)
            boolean near = noiseGate.isNear(level);
            if (rustGate != null) near = rustGate.near(level, false, near);
            if (micAb != null && !isSystemSpeaking) micAb.read(level, isVoice, near, noiseGate, false, gateDenoised);
            if (!isSystemSpeaking) {   // the app's own voice is not the room's sound
                noiseGate.observe(level);
                if (rustGate != null) rustGate.observe(level, false, near, false);
                if (gateDenoised) rawRoom.observe(lastRawLevel);   //magi.378: as the live gate
            }
            boolean nearSpeech = numberOfThreshold <= 0 && isVoice && near;
            boolean confirmed = noiseGate.startConfirmed(nearSpeech);
            int readSamples = getMBufferRangeSize(begin, end);
            nearRunSamples = nearSpeech ? Math.min(nearRunSamples + readSamples, mBuffer.length) : 0;
            //magi.217: automatic mode counts speech and voiced reads too (device 12-09 16:15-16:16: three ja+ne parts
            //of BGM singing and knocks recognised); a read before the start counts when it confirms the start
            if (nearSpeech) {
                if (mLastVoiceHeardMillis == Long.MAX_VALUE && !autoCounting) { autoSpeechReads = 0; autoVoicedReads = 0; autoMaxVoicing = 0; autoSpeechSamples = 0; autoCounting = true; autoSpeechStartMillis = System.currentTimeMillis(); tvPath.resetPart(); }
                autoSpeechReads++;
                autoSpeechSamples += readSamples;
                double v = Voicing.periodicity(buffer, begin, end, sampleRate);
                if (rustRecorder != null) { rustRecorder.speech = true; rustRecorder.voicing = v; }
                if (v >= Voicing.VOICED) autoVoicedReads++;
                if (v > autoMaxVoicing) autoMaxVoicing = v;   //magi.308
            } else if (mLastVoiceHeardMillis == Long.MAX_VALUE && !confirmed) {
                autoCounting = false;   //a short near run that did not start a recording
            }
            if (confirmed && mLastVoiceHeardMillis == Long.MAX_VALUE)
                android.util.Log.i(TAG, "gate start: level " + Math.round(level) + " threshold " + Math.round(noiseGate.threshold())
                        + " background " + Math.round(noiseGate.background()));
            // to start a recording, about 100 ms of near speech in a row (a passing peak of a voice in a crowd is not
            // enough; the audio before the start is kept in the buffer); once recording, one near block continues it
            return mLastVoiceHeardMillis == Long.MAX_VALUE ? confirmed : nearSpeech;
        }else{
            // the recording runs until end() or until speech is followed by silence (see ProcessVoice). Speech counts
            // only when it is also near (the noise gate, as in automatic mode): the VAD alone kept finding "speech" in
            // the room's sound after the speaker had finished, so the 1.5 s of silence never came and every manual
            // utterance ran to the 29 s cap (device 2026-12-02: a 2 s sentence ended 28 s after the press)
            double level = gateLevel(buffer, begin, end);   //magi.375
            if (lastRawLevel > windowMaxLevel) windowMaxLevel = lastRawLevel;   //for the "silence dropped" line and the dead-microphone check (raw: magi.376)
            if (gateResetPending) { gateResetPending = false; noiseGate.reset(); rawRoom.reset(); gateRelief.reset(); if (rustGate != null) rustGate.reset(); if (micAb != null) micAb.reset(); Log.i(TAG, "noise gate reset (listening again)"); }
            boolean near = gateRelief.near(level, noiseGate);
            if (rustGate != null) near = rustGate.near(level, true, near);
            int asked = windowVadAsked;
            boolean voiceHeard = vad != null && anySpeechChunk(buffer, begin, end);
            boolean loudWithoutVoice = near && !voiceHeard && windowVadAsked > asked;
            missedVoice.loud(getMBufferRangeSize(begin, end), loudWithoutVoice && !isSystemSpeaking);
            if (voiceHeard && !near) windowFarVoices++;
            if (near && !voiceHeard) windowNearNoises++;
            //magi.292: a read the VAD hears as speech is not the room's quiet level (a speaker under the threshold next
            //to a TV raised it with their own voice: desk sim TV 450 + speaker 600, heard 4% -> 68%)
            if (micAb != null && !isSystemSpeaking) micAb.read(level, voiceHeard, near, noiseGate, true, gateDenoised);
            if (!isSystemSpeaking) {
                noiseGate.observe(level, voiceHeard);
                if (rustGate != null) rustGate.observe(level, voiceHeard, near, true);
                if (gateDenoised) rawRoom.observe(lastRawLevel, voiceHeard);   //magi.378: as the live gate (magi.292)
                if (gateRelief.read(level, voiceHeard, near, noiseGate)) {
                    Log.i(TAG, "gate relief " + (gateRelief.active() ? "on" : "off") + ": line " + Math.round(gateRelief.line(noiseGate))
                            + ", gate threshold " + Math.round(noiseGate.threshold()) + ", background " + Math.round(noiseGate.background()));
                }
            }
            long nowMillis = System.currentTimeMillis();
            if (rustRecorder != null) rustRecorder.speechAt = nowMillis;
            long[] found = missedFound;
            if (found != null) missedFound = null;
            if (isSystemSpeaking || near && voiceHeard || speechLately(nowMillis)) {
                missedVoice.reset();
            } else if (found != null && found[0] == phraseCutMillis && found[1] == manualSessionStartMillis) {
                //the part begins at the voice's first frame, with the reads it had by then: it is no stray sound (PhraseSplit.unvoicedPart)
                partSpeechStartMillis = Math.max(phraseCutMillis + 1, found[2]); clearPartCounts();
                partSpeechReads = (int) found[3];
                partVoicedReads = (int) found[4];
                partMaxVoicing = found[5] / 1000.0;
                manualLastSpeechMillis = nowMillis;
                if (rustRecorder != null) {
                    rustRecorder.missed = true;
                    rustRecorder.missedStart = found[2]; rustRecorder.missedReads = found[3]; rustRecorder.missedVoiced = found[4];
                }
                missedVoice.reset();
                mCallback.onPartSpeech(true);
                Log.i(TAG, "speech start: a voice the VAD missed, " + (nowMillis - partSpeechStartMillis) + " ms ago, level " + Math.round(level)
                        + ", speech reads " + partSpeechReads + ", voiced reads " + partVoicedReads);
            } else if (missedVoice.read(getMBufferRangeSize(begin, end), loudWithoutVoice)) {
                lookForMissedVoice(buffer, end, nowMillis);
            }
            if (near && voiceHeard) {
                long t = nowMillis;
                //magi.212: the first speech since the last cut (the minimum part length counts from here)
                if (manualLastSpeechMillis <= phraseCutMillis || partSpeechStartMillis <= phraseCutMillis) {
                    //after a cut while somebody spoke, the part begins with the rest of that speech: counted from this read,
                    //trimLead took the rest for silence and cut it off (up to 2 s of the 3.5 s carried over)
                    partSpeechStartMillis = partCarried && manualLastSpeechMillis > phraseCutMillis ? phraseCutMillis + 1 : t;
                    clearPartCounts();
                    //magi.219: the first speech of a part, apart from the button press (which starts listening only)
                    mCallback.onPartSpeech(true);   //magi.239
                    Log.i(TAG, "speech start: level " + Math.round(level) + (gateDenoised ? " (denoised; raw " + Math.round(lastRawLevel) + ")" : "") + ", gate threshold " + Math.round(noiseGate.threshold())
                            + ", background " + Math.round(noiseGate.background()) + (manualSessionStartMillis > 0 ? ", " + (t - manualSessionStartMillis) + " ms after the press" : ""));
                }
                manualLastSpeechMillis = t;
                partSpeechReads++;
                //magi.215: also how voiced (periodic) the read is: rustling passes the VAD and the gate as often as a
                //short word does, but has no pitch period
                double v = Voicing.periodicity(buffer, begin, end, sampleRate);
                if (rustRecorder != null) { rustRecorder.speech = true; rustRecorder.voicing = v; }
                if (v >= Voicing.VOICED) partVoicedReads++;
                if (v > partMaxVoicing) partMaxVoicing = v;
            }
            return true;
        }
    }

    /** magi.268: a voice 2 m away is about 12 dB quieter than at 50 cm: the fixed sample threshold (1500 at the default
     *  sensitivity) let 3% of such speech blocks through (desk test: 37 recordings at -12 dB, median). In a quiet room
     *  it comes down to 3x the room's level (NoiseGate background), never under FAR_VOICE_MIN_THRESHOLD and never over
     *  the user's setting: 60% of those blocks pass, 6% of the quietest blocks (the VAD and the noise gate still decide) */
    static final int FAR_VOICE_MIN_THRESHOLD = 250;
    static final double FAR_VOICE_BACKGROUND_RATIO = 3.0;

    private boolean unprocessedSupported() {
        try {
            android.media.AudioManager am = (android.media.AudioManager) global.getSystemService(android.content.Context.AUDIO_SERVICE);
            return am != null && "true".equals(am.getProperty(android.media.AudioManager.PROPERTY_SUPPORT_AUDIO_SOURCE_UNPROCESSED));
        } catch (RuntimeException e) { return false; }
    }

    /** magi.268: the phone's description of the microphones in use (position in metres, directionality): logged,
     *  and their spacing bounds the beamformer's delays. Before startRecording the active list can be empty: then every microphone the phone has */
    private void microphoneMetadata(AudioRecord audioRecord, int sampleRate) {
        try {
            java.util.List<android.media.MicrophoneInfo> mics = audioRecord.getActiveMicrophones();
            if (mics.isEmpty()) mics = ((android.media.AudioManager) global.getSystemService(android.content.Context.AUDIO_SERVICE)).getMicrophones();
            StringBuilder sb = new StringBuilder("microphones:");
            java.util.List<android.media.MicrophoneInfo.Coordinate3F> pos = new java.util.ArrayList<>();
            for (android.media.MicrophoneInfo m : mics) {
                if (m.getType() != android.media.AudioDeviceInfo.TYPE_BUILTIN_MIC) continue;
                android.media.MicrophoneInfo.Coordinate3F p = m.getPosition();
                sb.append(" [").append(m.getDescription()).append(" dir ").append(m.getDirectionality());
                if (p != android.media.MicrophoneInfo.POSITION_UNKNOWN) { sb.append(String.format(java.util.Locale.ROOT, " at %.3f,%.3f,%.3f m", p.x, p.y, p.z)); pos.add(p); }
                sb.append(']');
            }
            if (pos.size() >= 2) {
                double far = 0;
                for (int i = 0; i < pos.size(); i++) for (int j = i + 1; j < pos.size(); j++) {
                    double dx = pos.get(i).x - pos.get(j).x, dy = pos.get(i).y - pos.get(j).y, dz = pos.get(i).z - pos.get(j).z;
                    far = Math.max(far, Math.sqrt(dx * dx + dy * dy + dz * dz));
                }
                if (far > 0.01 && far < 0.5) beamformer.setSpacing(far, sampleRate);
                sb.append(String.format(java.util.Locale.ROOT, ", spacing %.3f m -> delays +-%d", far, beamformer.searchLag()));
            }
            Log.i(TAG, sb.toString());
        } catch (Exception e) {
            Log.w(TAG, "no microphone metadata: " + e);
        }
    }

    private int amplitudeThreshold() {
        int user = global.getAmplitudeThreshold();
        double bg = gateDenoised ? rawRoom.background() : noiseGate.background();   //magi.376: raw samples, raw background
        return Math.min(user, Math.max(FAR_VOICE_MIN_THRESHOLD, (int) Math.round(bg * FAR_VOICE_BACKGROUND_RATIO)));
    }

    /** Whether any full VAD frame between begin and end (circular) is loud enough and recognized as speech. */
    private boolean anySpeechChunk(short[] buffer, int begin, int end) {
        int threshold = amplitudeThreshold();
        short[] chunk = new short[VAD_FRAME_SIZE];
        int fill = 0, loud = 0;
        for (int i = begin; i != end; i = (i + 1 == buffer.length) ? 0 : i + 1) {
            chunk[fill++] = buffer[i];
            if (Math.abs(buffer[i]) > threshold) loud++;
            if (fill == VAD_FRAME_SIZE) {
                if (loud < 15) windowVadQuiet++;
                else {
                    windowVadAsked++;
                    if (vad.isSpeech(chunk)) return true;
                }
                fill = 0;
                loud = 0;
            }
        }
        return false;
    }

    private boolean isVolumeLevelHigh(float[] buffer, int begin, int end) {   //old method to measure threshold (not used)
        if(!isManualMode) {
            // We iterate circularly the mBuffer from the begin index to the end index, and if one of the values exceed the threshold the method returns true.
            // Also The range with the old ENCODING_PCM_16BIT was [-32768, 32767], while now with the new ENCODING_PCM_FLOAT it is [-1, 1],
            // so to convert the values of the new range into those of the old range (the threshold is based on the old values) I have to multiply them by 32767.
            int numberOfThreshold = 15;
            int count = begin;
            while (count != end) {
                float s = Math.abs(buffer[count]) * 32767;
                int amplitudeThreshold = global.getAmplitudeThreshold();
                if (s > amplitudeThreshold) {
                    numberOfThreshold--;
                }
                if (count < buffer.length - 1) {
                    count++;
                } else {
                    count = 0;
                }
            }
            if (numberOfThreshold <= 0) {
                return true;
            } else {
                return false;
            }
        }else{
            return true;  //in this way if we are in manual mode the recording will run until we call end()
        }
    }

    private void notifyVolumeLevel(float[] buffer, int begin, int end) {
        if(isRecording){
            float[] amplifiedBuffer = new float[getMBufferRangeSize(begin, end)];

            //we make a copy of the buffer with every value amplified and converted to an absolute value
            //so the range of every value from [-1, 1] will become [0, amplification]
            int count = begin;
            int linearCount = 0;
            float amplification = (32767f/global.getAmplitudeThreshold()) * 2;
            while (count != end) {
                amplifiedBuffer[linearCount] = (float) (Math.abs(buffer[count]) * amplification);
                if (count < buffer.length - 1) {
                    count++;
                } else {
                    count = 0;
                }
                linearCount++;
            }

            //we remove the nMinValuesToRemove lower values
            /*int nMinValuesToRemove = 1;
            int nMin = 0;
            while (nMin < nMinValuesToRemove) {
                float min = Float.MAX_VALUE;
                int minIndex = 0;
                for(int i=0; i<amplifiedBuffer.length; i++){
                    if(amplifiedBuffer[i] < min){
                        min = amplifiedBuffer[i];
                        minIndex = i;
                    }
                }
                amplifiedBuffer[minIndex] = 0;    //assign a 0 is equivalent to remove a number because it will not have an effect on the sum (and even on the average because we exclude this number in the number of elements)
                nMin++;
            }*/

            //we do the average of every value in amplifiedBuffer
            float sum = 0;
            for (int i=0; i<amplifiedBuffer.length; i++) {
                sum += amplifiedBuffer[i];
            }
            if (amplifiedBuffer.length == 0) return;   //magi.212: no samples, no level (0/0 sent NaN)
            float average = sum / (amplifiedBuffer.length /*- nMinValuesToRemove*/);

            //Log.d("volume", "volume: " + average);

            //we cap the values between 0 and 1 (and we decrease the sensitivity in the [0.8, 1] range)
            //magi.212: compressed from 0.8 on (it jumped from 1.0 down to 0.8 just above 1)
            if(average > 0.8f){
                average = 0.8f + (average - 0.8f) / 5;
            }
            if(average > 1){
                average = 1;
            }
            if(average < 0){
                average = 0;
            }

            //no log here: it ran for every audio buffer (tens of lines a second, the largest log spam; desk review magi.144)

            mCallback.onVolumeLevel(average);
        }
    }

    @SuppressWarnings("deprecation")  // Bluetooth SCO kept: setCommunicationDevice changes headset routing, not testable here
    private boolean setBLEHeadsetConnection(){
        AudioDeviceInfo[] allDeviceInfo = audioManager.getDevices(GET_DEVICES_INPUTS);
        for (AudioDeviceInfo device : allDeviceInfo) {
            int deviceType = device.getType();
            if (deviceType == AudioDeviceInfo.TYPE_BLUETOOTH_SCO) {
                if (mAudioRecord != null) {
                    audioManager.startBluetoothSco();
                    connectedBleHeadset = device;
                    return true;
                }
                return false;   //magi.212: SCO not started (no recording yet): not "connected" (onScoAudioConnected was sent)
            }
            if(deviceType == AudioDeviceInfo.TYPE_BLE_HEADSET || deviceType == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP){  //untested
                if(mAudioRecord != null) {
                    boolean success = mAudioRecord.setPreferredDevice(device);
                    if (success) {
                        connectedBleHeadset = device;
                        return true;
                    }
                }
            }
        }
        return false;
    }


    public static abstract class Callback {
        /**
         * Called when the recorder starts hearing voice.
         */
        public void onVoiceStart() {
        }

        /**
         * Called when the recorder is hearing voice.
         *
         * @param data The audio data in {@link AudioFormat#ENCODING_PCM_16BIT}.
         * @param size The peersSize of the actual data in {@code data}.
         */
        public void onVoice(@NonNull float[] data, int size) {
        }

        /**
         * Manual mode with phrase splitting: a part of the recording, cut at a pause, while recording goes on
         * (the recording's last part comes through {@link #onVoice}). By default handled like a whole utterance.
         */
        public void onPhrase(@NonNull float[] data, int size) {
            onVoice(data, size);
        }

        /** magi.428: as {@link #onPhrase(float[], int)}; atCap: the part was cut at the length cap while the speaker
         *  goes on (not at a pause), so its last sentence may go on in the next part */
        public void onPhrase(@NonNull float[] data, int size, boolean atCap) {
            onPhrase(data, size);
        }

        /** magi.409: automatic mode, quiet for a moment: the recording so far, to be heard before it ends.
         *  token: the recorder's last voice time, given again to the audio that is handed on (PhraseSplit) */
        public void onSpeculate(@NonNull float[] data, long token) {
        }

        /** setting midSentenceCut, conversation mode: the part so far while the speaker goes on, from its very start.
         *  The receiver answers with {@link Recorder#midHeard(long, long)} once, whatever it did */
        public void onMidSpeech(@NonNull float[] data, long token) {
        }

        /** while somebody speaks, every {@link NoiseReducer#FEED_EVERY_MS}: the recording so far */
        public void onSoFar(@NonNull float[] data) {
        }

        /** magi.239: manual mode, speech of a part started (true) or stopped at a cut (false), the recording going on */
        public void onPartSpeech(boolean on) {
        }

        /**
         * Called when the recorder stops hearing voice.
         */
        public void onVoiceEnd() {
        }

        /**
         * Called continuously when we hear voice
         * @param volumeLevel a value between [0, 1] that represent the volume percentage of the audio captured by the microphone
         */
        public void onVolumeLevel(float volumeLevel){}
    }

    public static abstract class SimpleCallback extends Callback {
        @Override
        public void onVoiceStart() {
            super.onVoiceStart();
        }

        @Override
        public void onVoice(@NonNull float[] data, int size) {
            super.onVoice(data, size);
        }

        @Override
        public void onVoiceEnd() {
            super.onVoiceEnd();
        }
    }

    /** Told when the Bluetooth headset microphone starts or stops being used (with useBluetoothHeadset only). */
    public interface HeadsetCallback {
        void onScoAudioConnected();
        void onScoAudioDisconnected();
    }
}
