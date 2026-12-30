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

import android.app.Notification;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.net.Uri;
import android.view.inputmethod.InputMethodManager;
import android.view.View;
import android.widget.Toast;

import androidx.annotation.CallSuper;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.coordinatorlayout.widget.CoordinatorLayout;
import androidx.core.app.NotificationCompat;
import androidx.core.app.NotificationManagerCompat;
import androidx.core.app.TaskStackBuilder;
import androidx.fragment.app.Fragment;
import androidx.fragment.app.FragmentManager;
import androidx.fragment.app.FragmentTransaction;


import java.util.ArrayList;
import java.util.List;

import nie.translator.rtranslator.GeneralActivity;
import nie.translator.rtranslator.Global;
import nie.translator.rtranslator.R;
import nie.translator.rtranslator.settings.SettingsActivity;
import nie.translator.rtranslator.tools.CustomLocale;
import nie.translator.rtranslator.tools.CustomServiceConnection;
import nie.translator.rtranslator.tools.Tools;
import nie.translator.rtranslator.tools.services_communication.ServiceCommunicatorListener;
import nie.translator.rtranslator.voice_translation._text_translation.TranslationFragment;
import nie.translator.rtranslator.voice_translation._walkie_talkie_mode._walkie_talkie.WalkieTalkieFragment;
import nie.translator.rtranslator.voice_translation._walkie_talkie_mode._walkie_talkie.WalkieTalkieService;


public class VoiceTranslationActivity extends GeneralActivity {
    //flags
    public static final int NORMAL_START = 0;
    public static final int FIRST_START = 1;
    //constants
    // 0 and 1 were the pairing and conversation screens of the two-phone Bluetooth mode (removed); a value saved
    // by an older version that is not one of these falls back to the walkie-talkie mode
    public static final int WALKIE_TALKIE_FRAGMENT = 2;
    public static final int TRANSLATION_FRAGMENT = 3;
    /** n to n: the same face-to-face screen and service, for several people around the phone or one speaking to many */
    public static final int GROUP_FRAGMENT = 4;
    //objects
    private Global global;
    private CoordinatorLayout fragmentContainer;
    private int currentFragment = -1;
    /** magi.417: the face-to-face mode last shown by this instance (the stored "voiceMode" is written on a thread) */
    private int lastVoiceMode = StartRoute.NONE;
    /**
     * magi.417: the intent of this instance has not been looked at yet. True for a newly started activity and after
     * onNewIntent; false for an instance the system created again (text size or colours changed, rotation on the text
     * screen, the activity destroyed in the background): that one gets the first intent back, extras included, and a
     * "start_mode" in it must not move the user to the conversation a second time.
     */
    private boolean intentIsNew = false;
    /**
     * magi.417: Back left the conversation and stopped the listening service. Until this activity is started again
     * nothing may start the service (the conversation screen connects 300 ms after it opens, and a finishing
     * activity is stopped seconds later: the microphone would record behind the closed app).
     */
    private boolean leaving = false;
    /** magi.417: the system no longer shows its microphone dialog (denied twice): only the system settings can grant it */
    private boolean micBlocked = false;
    private boolean micRationaleBefore = false;
    /** the last denial had no rationale before or after and came back late: unclear, the next one counts as blocked */
    private boolean micUnclearDenial = false;
    private long micAskedAt = 0;
    private ArrayList<CustomServiceConnection> walkieTalkieServiceConnections = new ArrayList<>();
    private Handler mainHandler;  // handler that can be used to post to the main thread
    @Nullable
    private Notification currentNotification = null;
    //variables
    private int connectionId = 1;
    Configuration config;


    @Override
    public void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        intentIsNew = savedInstanceState == null;
        global = (Global) getApplication();
        if (global.getTranslator() == null || (!Global.ONLY_TEXT_TRANSLATION_MODE && global.getSpeechRecognizer() == null)) {
            //Android recreated the app here after killing it: the models were never loaded (no voice input, and leaving
            //the walkie-talkie crashed). The loading screen loads them and comes back here
            //magi.417: marked as a restore ("general", as GeneralActivity does), not a launch: the loading screen then asks
            //for no screen and the one the user was on comes back
            startActivity(new Intent(this, nie.translator.rtranslator.LoadingActivity.class).putExtra("activity", "general").addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_NEW_TASK));
            finish();
            return;
        }
        setContentView(R.layout.activity_main);
        mainHandler = new Handler(Looper.getMainLooper());

        // Clean fragments (only if the app is recreated (When user disable permission))
        FragmentManager fragmentManager = getSupportFragmentManager();
        if (fragmentManager.getBackStackEntryCount() > 0) {
            fragmentManager.popBackStack(null, FragmentManager.POP_BACK_STACK_INCLUSIVE);
        }

        // Remove previous fragments (case of the app was restarted after changed permission on android 6 and higher)
        List<Fragment> fragmentList = fragmentManager.getFragments();
        for (Fragment fragment : fragmentList) {
            if (fragment != null) {
                fragmentManager.beginTransaction().remove(fragment).commit();
            }
        }

        // drawn behind the status bar: with targetSdk 36 every window is edge to edge (setDecorFitsSystemWindows(false) is a no-op)

        fragmentContainer = findViewById(R.id.fragment_container);

        /*if (savedInstanceState != null) {
            //Restore the fragment's instance
            fragment = getSupportFragmentManager().getFragment(savedInstanceState, "myFragmentName");
        }*/
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        // Update the original intent with the new one.
        // This is used when this activity is launched when it is already running.
        // If we don't set the newIntent, the new one passed in the launch is ignored.
        setIntent(intent);
        intentIsNew = true;
    }

    private boolean stopping;

    @Override
    protected void onStop() {
        stopping = true;
        super.onStop();
    }

    /** this screen itself goes out of sight and is to come back (home, another app, another screen), not only a part of it */
    public boolean isHiding() { return stopping && !leaving && !isFinishing() && !isChangingConfigurations(); }

    @Override
    protected void onStart() {
        stopping = false;
        leaving = false;   //before the screens start: the app is shown again, the conversation may connect
        //magi.420: after Back a return to the app does not start listening by itself. Decided here, before the screen's
        //onStart reads it (onNewIntent comes before onStart; onResume removes the extras afterwards)
        if (global != null) {
            Intent intent = getIntent();
            int ask = StartRoute.ASK_NONE;
            boolean fromHistory = false;
            if (intentIsNew && intent != null) {
                ask = StartRoute.ask(intent.getStringExtra("start_mode"));
                fromHistory = intent.getBooleanExtra("from_history", false);
            }
            global.setConversationStoppedByBack(StartRoute.staysStopped(global.isConversationStoppedByBack(), ask, fromHistory));
        }
        super.onStart();
    }

    @Override
    protected void onResume() {
        super.onResume();
        // magi.417: a launch and a return to the app are two things (StartRoute). Until magi.416 this ran the same way
        // on every resume: the saved screen, or the conversation whenever the intent still carried "start_mode".
        Intent intent = getIntent();
        String startMode = null;
        if (intent != null && intent.hasExtra("start_mode")) {
            startMode = intent.getStringExtra("start_mode");
            // removed: a request counts once for each time it is passed from outside
            intent.removeExtra("start_mode");
        }
        if (intent != null) intent.removeExtra("from_history");   //magi.420: read in onStart
        int ask = intentIsNew ? StartRoute.ask(startMode) : StartRoute.ASK_NONE;
        intentIsNew = false;
        SharedPreferences sharedPreferences = this.getSharedPreferences("default", Context.MODE_PRIVATE);
        int saved = sharedPreferences.getInt("fragment", StartRoute.NONE);
        int savedVoice = sharedPreferences.getInt("voiceMode", StartRoute.NONE);
        setFragment(StartRoute.target(ask, currentFragment, saved, savedVoice));
        if(getResources() != null) {
            config = getResources().getConfiguration();
        }
    }

    /**
     * Shows one of the three screens. Opening the text screen stops the listening service (as before); one
     * face-to-face mode replacing the other restarts it (the recorder and the notification are built for one mode).
     * magi.417: the conversation is shown without the microphone permission too (it shows how to grant it and does
     * not start the service: WalkieTalkieFragment.onStart); the dialog that asked before the screen opened is gone.
     */
    public void setFragment(int fragmentName) {
        switch (fragmentName) {
            case WALKIE_TALKIE_FRAGMENT:
            case GROUP_FRAGMENT: {
                boolean group = fragmentName == GROUP_FRAGMENT;
                int current = getCurrentFragmentId();
                if (current != fragmentName) {
                    if (StartRoute.stopsService(current, fragmentName)) stopWalkieTalkieService();
                    global.setGroupVoiceMode(group);
                    global.speechModelsBack();
                    WalkieTalkieFragment walkieTalkieFragment = new WalkieTalkieFragment();
                    FragmentTransaction transaction = getSupportFragmentManager().beginTransaction();
                    Bundle bundle = new Bundle();
                    bundle.putBoolean("firstStart", true);
                    bundle.putBoolean("group", group);
                    walkieTalkieFragment.setArguments(bundle);
                    transaction.setTransition(FragmentTransaction.TRANSIT_FRAGMENT_OPEN);
                    transaction.replace(R.id.fragment_container, walkieTalkieFragment);
                    transaction.commit();
                    currentFragment = fragmentName;
                    lastVoiceMode = fragmentName;
                    saveFragment();
                }
                break;
            }
            case TRANSLATION_FRAGMENT:{
                // possible stop of the WalkieTalkie Service
                stopWalkieTalkieService();
                // possible setting of the fragment
                if (getCurrentFragmentId() != TRANSLATION_FRAGMENT) {
                    TranslationFragment translationFragment = new TranslationFragment();
                    FragmentTransaction transaction = getSupportFragmentManager().beginTransaction();
                    Bundle bundle = new Bundle();
                    translationFragment.setArguments(bundle);
                    transaction.setTransition(FragmentTransaction.TRANSIT_FRAGMENT_CLOSE);
                    transaction.replace(R.id.fragment_container, translationFragment);
                    transaction.commit();
                    currentFragment = TRANSLATION_FRAGMENT;
                    saveFragment();
                }
                break;
            }
        }
    }

    /** magi.417: the place switch's テキスト. Listening stops and the conversation's rows are gone, as Back did before. */
    public void openText() {
        setFragment(TRANSLATION_FRAGMENT);
    }

    /**
     * magi.417: the place switch's 会話 and Back on the text screen: the conversation in the mode last used. Listening
     * starts when that screen has connected (about 300 ms after it opens), as the text screen's mode buttons did.
     */
    public void openConversation() {
        if (Global.ONLY_TEXT_TRANSLATION_MODE) return;
        try {
            InputMethodManager imm = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
            if (imm != null && fragmentContainer != null) imm.hideSoftInputFromWindow(fragmentContainer.getWindowToken(), 0);
        } catch (Exception ignored) { }
        int mode = lastVoiceMode;
        if (!StartRoute.isVoice(mode)) {
            SharedPreferences sharedPreferences = this.getSharedPreferences("default", Context.MODE_PRIVATE);
            mode = StartRoute.voiceMode(sharedPreferences.getInt("fragment", StartRoute.NONE), sharedPreferences.getInt("voiceMode", StartRoute.NONE));
        }
        setFragment(mode);
    }

    /** magi.417: ふたり / グループ chosen in the conversation's mode sheet. The service restarts; the rows are not kept. */
    public void switchVoiceMode(boolean group) {
        if (Global.ONLY_TEXT_TRANSLATION_MODE) return;
        setFragment(group ? GROUP_FRAGMENT : WALKIE_TALKIE_FRAGMENT);
    }

    /** magi.417: the one gear of both screens */
    public void openSettings() {
        Intent intent = new Intent(this, SettingsActivity.class);
        intent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        startActivity(intent);
    }

    public void saveFragment() {
        final int shown = getCurrentFragmentId();   //read here: the thread below may run after the next change
        new Thread("saveFragment") {
            @Override
            public void run() {
                super.run();
                //save fragment
                SharedPreferences sharedPreferences = VoiceTranslationActivity.this.getSharedPreferences("default", Context.MODE_PRIVATE);
                SharedPreferences.Editor editor = sharedPreferences.edit();
                editor.putInt("fragment", shown);
                //magi.417: the face-to-face mode last used, kept when the text screen is the saved one (a launch opens it)
                if (StartRoute.isVoice(shown)) editor.putInt("voiceMode", shown);
                editor.apply();
            }
        }.start();
    }

    public int getCurrentFragmentId() {
        if (currentFragment != -1) {
            return currentFragment;
        } else {
            Fragment currentFragment = getSupportFragmentManager().findFragmentById(R.id.fragment_container);
            if (currentFragment != null) {
                if (currentFragment.getClass().equals(WalkieTalkieFragment.class)) {
                    Bundle args = currentFragment.getArguments();
                    return args != null && args.getBoolean("group", false) ? GROUP_FRAGMENT : WALKIE_TALKIE_FRAGMENT;
                }
                if (currentFragment.getClass().equals(TranslationFragment.class)) {
                    return TRANSLATION_FRAGMENT;
                }
            }
        }
        return -1;
    }

    public Fragment getCurrentFragment() {
        return getSupportFragmentManager().findFragmentById(R.id.fragment_container);
    }

    @Override
    public void onConfigurationChanged(@NonNull Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        if (currentFragment == TRANSLATION_FRAGMENT) {
            /* We recreate the activity only for TRANSLATION_FRAGMENT because if we do not do this,
            the keyboard sometimes not go in full screen when the screen has too little space */
            if(config == null) {
                recreate();
            }else if(config.orientation != newConfig.orientation){
                recreate();
            }
        }
        if(getResources() != null) {
            config = getResources().getConfiguration();
        }
    }

    // magi.417: the microphone permission. The conversation screen is shown without it and carries a panel with one
    // button (WalkieTalkieFragment); nothing here opens a dialog by itself, so nothing can stack or repeat. Until
    // magi.416 a dialog was shown before the screen opened, on every resume, and a denial fell back to the text screen.

    public boolean hasMicPermission() {
        return Tools.hasPermissions(this, Global.REQUIRED_PERMISSIONS_VOICE);
    }

    /**
     * true once the system no longer shows its dialog: seen at a denial (StartRoute.micBlocked), or, in a new
     * activity or process, known from the stored mark of an earlier denial (StartRoute.micBlockedAtRest).
     */
    public boolean isMicBlocked() {
        boolean granted = hasMicPermission();
        if (granted) {
            updateMicDeniedMark(true, false);   //a grant made in the system settings clears the mark too
            return false;
        }
        boolean rationale = shouldShowRequestPermissionRationale(android.Manifest.permission.RECORD_AUDIO);
        return micBlocked || StartRoute.micBlockedAtRest(false, rationale, updateMicDeniedMark(false, rationale));
    }

    /**
     * The stored mark "a denial of the microphone was seen" (one boolean, preference "micDeniedSeen"; nothing of the
     * conversation). It lets a later process tell "never asked" from "the system no longer asks" without timing.
     */
    private boolean updateMicDeniedMark(boolean granted, boolean rationale) {
        SharedPreferences sharedPreferences = getSharedPreferences("default", Context.MODE_PRIVATE);
        boolean stored = sharedPreferences.getBoolean("micDeniedSeen", false);
        boolean mark = StartRoute.micDeniedMark(stored, granted, rationale);
        if (mark != stored) sharedPreferences.edit().putBoolean("micDeniedSeen", mark).apply();
        return mark;
    }

    /** The panel's button and a tap on a microphone that cannot be used: the system's dialog, or its settings page. */
    public void requestMicPermission() {
        boolean granted = hasMicPermission();
        switch (StartRoute.micButton(granted, isMicBlocked())) {
            case StartRoute.MIC_NOTHING: {
                micBlocked = false;
                micUnclearDenial = false;
                updateMicDeniedMark(true, false);
                Fragment fragment = getCurrentFragment();
                if (fragment instanceof VoiceTranslationFragment) ((VoiceTranslationFragment) fragment).onMicPermissionResult(true);
                break;
            }
            case StartRoute.MIC_OPEN_SYSTEM_SETTINGS: {
                try {
                    Intent intent = new Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", getPackageName(), null));
                    startActivity(intent);
                } catch (Exception e) {
                    Toast.makeText(this, R.string.error_missing_mic_permissions_walkietalkie, Toast.LENGTH_LONG).show();
                }
                break;
            }
            default: {
                micRationaleBefore = shouldShowRequestPermissionRationale(android.Manifest.permission.RECORD_AUDIO);
                updateMicDeniedMark(false, micRationaleBefore);
                micAskedAt = SystemClock.elapsedRealtime();
                requestPermissions(Global.REQUIRED_PERMISSIONS_VOICE, Global.REQUEST_CODE_PERMISSIONS_WALKIETALKIE);
                break;
            }
        }
    }

    /**
     * Handles user acceptance (or denial) of our permission request.
     */
    @CallSuper
    @Override
    public void onRequestPermissionsResult(int requestCode, @NonNull String[] permissions, @NonNull int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);

        if (requestCode != Global.REQUEST_CODE_PERMISSIONS_WALKIETALKIE) {
            return;
        }
        boolean granted = hasMicPermission();
        if (granted) {
            micBlocked = false;
            micUnclearDenial = false;
            updateMicDeniedMark(true, false);
        } else if (grantResults.length > 0) {
            //magi.211: a request interrupted (rotation, another dialog) returns no results: neither a grant nor a denial
            boolean rationaleAfter = shouldShowRequestPermissionRationale(android.Manifest.permission.RECORD_AUDIO);
            SharedPreferences sharedPreferences = getSharedPreferences("default", Context.MODE_PRIVATE);
            boolean deniedBefore = sharedPreferences.getBoolean("micDeniedSeen", false);   //as stored before this answer
            micBlocked = StartRoute.micBlocked(micRationaleBefore, rationaleAfter, SystemClock.elapsedRealtime() - micAskedAt, deniedBefore, micUnclearDenial);
            //a late answer with no rationale on either side says nothing by itself: the next such answer is taken as blocked
            micUnclearDenial = !micBlocked && !micRationaleBefore && !rationaleAfter;
            updateMicDeniedMark(false, rationaleAfter);
            //no toast (it said "settings or reinstall" while the panel offers the button): the panel states it
        }
        //the screen stays: the conversation shows its panel (or connects), the text screen is not concerned
        Fragment fragment = getCurrentFragment();
        if (fragment instanceof VoiceTranslationFragment) ((VoiceTranslationFragment) fragment).onMicPermissionResult(granted);
    }

    /**
     * magi.417: Back on the conversation leaves the app and stops listening (StartRoute.back). Until magi.416 it
     * opened the text screen. Back on the text screen opens the conversation.
     */
    @Override
    public void onBackPressed() {
        switch (StartRoute.back(getCurrentFragmentId())) {
            case StartRoute.BACK_LEAVE_AND_STOP: {
                Fragment shown = getCurrentFragment();
                //the rows are not kept: asked first when there are rows to lose, as before テキスト (PlaceSwitch)
                if (!(shown instanceof WalkieTalkieFragment) || !((WalkieTalkieFragment) shown).hasRows()
                        || nie.translator.rtranslator.tools.gui.Sheets.choices(this, getString(R.string.back_confirm_title), nie.translator.rtranslator.tools.TalkHistory.keptNote(this, R.string.back_confirm_note),
                                new CharSequence[]{getString(R.string.back_confirm_leave), getString(R.string.place_text_confirm_stay)},
                                null, null, -1, true, index -> {
                                    if (index == 0 && !isFinishing()) leaveConversation();
                                }) == null) leaveConversation();
                break;
            }
            case StartRoute.BACK_TO_CONVERSATION:
                openConversation();
                break;
            default:
                super.onBackPressed();
                break;
        }
    }

    /**
     * magi.417: the listening service is stopped first (microphone, notification and the conversation's rows are
     * gone: the rows live only in the service and are not written anywhere), then the app is left the way the
     * system does it for Back. Also the 「終了」 of the connection error dialog.
     */
    public void leaveConversation() {
        leaving = true;
        global.setConversationStoppedByBack(true);   //magi.420: coming back shows the conversation paused (StartRoute.staysStopped)
        stopWalkieTalkieService();
        super.onBackPressed();
    }


    // services management

    public void startWalkieTalkieService(Notification notification, final Global.ResponseListener responseListener) {
        //magi.417: see StartRoute.mayStartService (after Back, on a finishing activity, on the text screen, without the permission)
        if (!StartRoute.mayStartService(leaving || isConversationStoppedByBack(), isFinishing(), getCurrentFragmentId(), hasMicPermission())) return;
        if(notification == null) notification = buildNotification(WALKIE_TALKIE_FRAGMENT);
        final Intent intent = new Intent(this, WalkieTalkieService.class);
        // initialization of the WalkieTalkieService
        CustomLocale firstLanguage = global.getFirstLanguage(false);
        intent.putExtra("firstLanguage", firstLanguage);
        CustomLocale secondLanguage = global.getSecondLanguage(false);
        intent.putExtra("secondLanguage", secondLanguage);
        //magi.326: always (a foreground service runs with notifications turned off too, only not shown): without it
        //the service was no microphone foreground service and the mic went silent with the screen off or in the background
        intent.putExtra("notification", notification);
        startService(intent);
        if(responseListener != null) responseListener.onSuccess();
    }

    /** magi.420: Back stopped the conversation and the user has not resumed it yet */
    public boolean isConversationStoppedByBack() {
        return global != null && global.isConversationStoppedByBack();
    }

    /** magi.420: the user tapped a microphone (or 再開) on the paused conversation */
    public void resumeConversationAfterBack() {
        if (global != null) global.setConversationStoppedByBack(false);
    }

    public synchronized void connectToWalkieTalkieService(final VoiceTranslationService.VoiceTranslationServiceCallback callback, final ServiceCommunicatorListener responseListener) {
        if (!StartRoute.mayStartService(leaving || isConversationStoppedByBack(), isFinishing(), getCurrentFragmentId(), hasMicPermission())) return;   //magi.417, magi.420
        // possible start of WalkieTalkieService
        startWalkieTalkieService(buildNotification(WALKIE_TALKIE_FRAGMENT), new Global.ResponseListener() {
            @Override
            public void onSuccess() {
                CustomServiceConnection walkieTalkieServiceConnection = new CustomServiceConnection(new WalkieTalkieService.WalkieTalkieServiceCommunicator(connectionId));
                connectionId++;
                walkieTalkieServiceConnection.addCallbacks(callback, responseListener);
                walkieTalkieServiceConnections.add(walkieTalkieServiceConnection);
                bindService(new Intent(VoiceTranslationActivity.this, WalkieTalkieService.class), walkieTalkieServiceConnection, BIND_ABOVE_CLIENT);
            }

            @Override
            public void onFailure(int[] reasons, long value) {
                responseListener.onFailure(reasons, value);
            }
        });
    }

    public void disconnectFromWalkieTalkieService(WalkieTalkieService.WalkieTalkieServiceCommunicator walkieTalkieServiceCommunicator) {
        int index = -1;
        boolean found = false;
        for (int i = 0; i < walkieTalkieServiceConnections.size() && !found; i++) {
            if (walkieTalkieServiceConnections.get(i).getServiceCommunicator().equals(walkieTalkieServiceCommunicator)) {
                index = i;
                found = true;
            }
        }
        if (index != -1) {
            CustomServiceConnection serviceConnection = walkieTalkieServiceConnections.remove(index);
            unbindService(serviceConnection);
            serviceConnection.onServiceDisconnected();
        }
    }

    public void stopWalkieTalkieService() {
        currentNotification = null;
        stopService(new Intent(this, WalkieTalkieService.class));
    }

    //notification
    private Notification buildNotification(int clickAction) {
        String channelID = "service_background_notification";
        // creation of the click on the notification
        Intent resultIntent = new Intent(this, VoiceTranslationActivity.class);
        resultIntent.putExtra("start_mode", "conversation");   //magi.417: the conversation in the running mode, also when the text screen was saved by an older version
        TaskStackBuilder stackBuilder = TaskStackBuilder.create(this);
        stackBuilder.addNextIntentWithParentStack(resultIntent);
        PendingIntent resultPendingIntent = stackBuilder.getPendingIntent(0, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_MUTABLE);
        // creation of the notification
        NotificationCompat.Builder builder = new NotificationCompat.Builder(this, channelID);
        boolean group = global.isGroupVoiceMode();
        builder.setContentTitle(getString(group ? R.string.title_fragment_group : R.string.title_fragment_walkie_talkie))
                .setContentText(getString(group ? R.string.group_mode_running : R.string.walkietalkie_mode_running))
                .setContentIntent(resultPendingIntent)
                .setSmallIcon(R.drawable.mic_icon)
                .setOngoing(true)
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setChannelId(channelID);
        currentNotification = builder.build();
        return currentNotification;
    }


    public CoordinatorLayout getFragmentContainer() {
        return fragmentContainer;
    }
}
