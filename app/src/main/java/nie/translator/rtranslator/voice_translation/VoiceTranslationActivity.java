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
import android.content.DialogInterface;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.widget.ImageView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.CallSuper;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;
import androidx.coordinatorlayout.widget.CoordinatorLayout;
import androidx.core.app.NotificationCompat;
import androidx.core.app.NotificationManagerCompat;
import androidx.core.app.TaskStackBuilder;
import androidx.fragment.app.Fragment;
import androidx.fragment.app.FragmentManager;
import androidx.fragment.app.FragmentTransaction;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import java.util.ArrayList;
import java.util.List;

import nie.translator.rtranslator.GeneralActivity;
import nie.translator.rtranslator.Global;
import nie.translator.rtranslator.R;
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
    public static final int DEFAULT_FRAGMENT = TRANSLATION_FRAGMENT;
    //objects
    private Global global;
    private CoordinatorLayout fragmentContainer;
    private int currentFragment = -1;
    private int startingVoiceMode = -1;   //the face-to-face mode (1 to 1 or n to n) to open once the mic permission is granted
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
        global = (Global) getApplication();
        if (global.getTranslator() == null || (!Global.ONLY_TEXT_TRANSLATION_MODE && global.getSpeechRecognizer() == null)) {
            //Android recreated the app here after killing it: the models were never loaded (no voice input, and leaving
            //the walkie-talkie crashed). The loading screen loads them and comes back here
            startActivity(new Intent(this, nie.translator.rtranslator.LoadingActivity.class).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_NEW_TASK));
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
    }

    @Override
    protected void onResume() {
        super.onResume();
        showMicSourceGuide();
        // when we return to the app's gui based on the service that was saved in the last closure we choose which fragment to start
        // or we start the fragment indicated by an eventual intent received (usually by the widget but also from any third party way).
        int fragment = DEFAULT_FRAGMENT;
        boolean startedByIntent = false;
        Intent intent = getIntent();
        if(intent != null && intent.hasExtra("start_mode")) {
            if("walkieTalkie".equals(intent.getStringExtra("start_mode"))){
                fragment = WALKIE_TALKIE_FRAGMENT;
                startedByIntent = true;
                /* We remove the extra from the activity intent.
                 * This is because otherwise, the next time we launch this Activity without an intent, this intent will be used again and again.
                 * For this reason, the intent request must be executed only one time for each time it is passed from outside.
                 */
                intent.removeExtra("start_mode");
            }
        }
        if(!startedByIntent){
            SharedPreferences sharedPreferences = this.getSharedPreferences("default", Context.MODE_PRIVATE);
            fragment = sharedPreferences.getInt("fragment", WALKIE_TALKIE_FRAGMENT);  //MagiTranslator: first launch opens the 1-phone face-to-face mode
            if (fragment != WALKIE_TALKIE_FRAGMENT && fragment != TRANSLATION_FRAGMENT && fragment != GROUP_FRAGMENT) fragment = WALKIE_TALKIE_FRAGMENT;
        }
        setFragment(fragment, fragment == WALKIE_TALKIE_FRAGMENT || fragment == GROUP_FRAGMENT);
        if(getResources() != null) {
            config = getResources().getConfiguration();
        }
    }

    public void setFragment(int fragmentName) {
        setFragment(fragmentName, false);
    }

    public void setFragment(int fragmentName, boolean requestPermission) {
        switch (fragmentName) {
            case WALKIE_TALKIE_FRAGMENT:
            case GROUP_FRAGMENT: {
                // the two face-to-face modes share the screen and the service; the recorder is set up for one of them
                // when the service starts, so switching between them restarts the service
                boolean group = fragmentName == GROUP_FRAGMENT;
                int current = getCurrentFragmentId();
                if (current != fragmentName) {
                    if (Tools.hasPermissions(this, Global.REQUIRED_PERMISSIONS_VOICE) || !requestPermission) {
                        if (current == WALKIE_TALKIE_FRAGMENT || current == GROUP_FRAGMENT) stopWalkieTalkieService();
                        global.setGroupVoiceMode(group);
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
                        saveFragment();
                    }else{
                        showPermissionDialog(fragmentName);
                    }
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
                    //fragment=paringFragment;
                }
                break;
            }
        }
    }

    public void saveFragment() {
        new Thread("saveFragment") {
            @Override
            public void run() {
                super.run();
                //save fragment
                SharedPreferences sharedPreferences = VoiceTranslationActivity.this.getSharedPreferences("default", Context.MODE_PRIVATE);
                SharedPreferences.Editor editor = sharedPreferences.edit();
                editor.putInt("fragment", getCurrentFragmentId());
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

    /** magi.261 (Ken 12-11: speech 2 m away recorded too quietly): the comparison setting "micVoiceRecognition" records
     *  without the device's automatic gain (the CDD), so a voice from afar stays quiet. Asked once, while it is on:
     *  "back to the normal microphone?" (the recorder reads the setting at its next start) */
    private static final String KEY_MIC_SOURCE_GUIDE = "micSourceGuideShown";

    private void showMicSourceGuide() {
        android.content.SharedPreferences sp = androidx.preference.PreferenceManager.getDefaultSharedPreferences(this);
        if (!sp.getBoolean(nie.translator.rtranslator.voice_translation.neural_networks.voice.Recorder.KEY_VOICE_RECOGNITION_SOURCE, false) || sp.getBoolean(KEY_MIC_SOURCE_GUIDE, false)) return;
        sp.edit().putBoolean(KEY_MIC_SOURCE_GUIDE, true).apply();
        new MaterialAlertDialogBuilder(this, R.style.MyThemeOverlay_MaterialComponents_MaterialAlertDialog)
                .setTitle(R.string.mic_source_guide_title)
                .setMessage(R.string.mic_source_guide_message)
                .setPositiveButton(R.string.mic_source_guide_switch, (d, w) -> {
                    sp.edit().putBoolean(nie.translator.rtranslator.voice_translation.neural_networks.voice.Recorder.KEY_VOICE_RECOGNITION_SOURCE, false).apply();
                    android.util.Log.i("mic", "guide: back to the normal microphone (MIC)");
                    android.widget.Toast.makeText(this, R.string.mic_source_guide_done, android.widget.Toast.LENGTH_LONG).show();
                })
                .setNegativeButton(R.string.mic_source_guide_keep, (d, w) -> android.util.Log.i("mic", "guide: VOICE_RECOGNITION kept"))
                .show();
    }

    public void showPermissionDialog(int mode){
        final View editDialogLayout = this.getLayoutInflater().inflate(R.layout.dialog_permission, null);

        final MaterialAlertDialogBuilder builder = new MaterialAlertDialogBuilder(this, R.style.MyThemeOverlay_MaterialComponents_MaterialAlertDialog);
        builder.setCancelable(true);

        AlertDialog dialog = builder.create();
        dialog.setView(editDialogLayout, 0, Tools.convertDpToPixels(this, 16), 0, 0);
        dialog.show();
        dialog.setOnDismissListener(new DialogInterface.OnDismissListener() {
            @Override
            public void onDismiss(DialogInterface dialog) {
                //magi.212: not when Continue asked for the permission (the voice screen follows its answer; the text
                //screen was set and saved in between)
                if(currentFragment == -1 && startingVoiceMode == -1){
                    setFragment(DEFAULT_FRAGMENT);
                }
            }
        });

        ImageView icon = editDialogLayout.findViewById(R.id.dialogIcon);
        TextView text = editDialogLayout.findViewById(R.id.textView);
        MaterialButton continueButton = editDialogLayout.findViewById(R.id.apply_button);
        MaterialButton cancelButton = editDialogLayout.findViewById(R.id.cancel_button);

        //the only permission asked here is the mic, for the walkie-talkie mode
        icon.setImageDrawable(getResources().getDrawable(R.drawable.mic, null));
        text.setText(getString(R.string.description_permission_walkietalkie));
        final int voiceMode = mode == GROUP_FRAGMENT ? GROUP_FRAGMENT : WALKIE_TALKIE_FRAGMENT;

        continueButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                startingVoiceMode = voiceMode;   //before dismiss: onDismiss reads it
                dialog.dismiss();
                requestPermissions(Global.REQUIRED_PERMISSIONS_VOICE, Global.REQUEST_CODE_PERMISSIONS_WALKIETALKIE);
            }
        });
        cancelButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                startingVoiceMode = -1;
                dialog.cancel();
            }
        });
    }



    /*@Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        //Save the fragment's instance
        getSupportFragmentManager().putFragment(outState, "myFragmentName", fragment);
    }*/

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

        Fragment fragment = getCurrentFragment();

        if(requestCode == Global.REQUEST_CODE_PERMISSIONS_WALKIETALKIE){
            //magi.211: a request interrupted (rotation, another dialog) returns no results: it is not a grant
            if (grantResults.length == 0 && checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                startingVoiceMode = -1;
                if (currentFragment == -1) setFragment(DEFAULT_FRAGMENT);
                return;
            }
            for (int grantResult : grantResults) {
                if (grantResult == PackageManager.PERMISSION_DENIED) {
                    if(fragment instanceof VoiceTranslationFragment) ((VoiceTranslationFragment) fragment).onMicPermissionResult(false);
                    Toast.makeText(global,  getString(R.string.error_missing_mic_permissions_walkietalkie), Toast.LENGTH_LONG).show();
                    startingVoiceMode = -1;
                    if(currentFragment == -1){
                        setFragment(DEFAULT_FRAGMENT);
                    }
                    return;
                }else{
                    if(fragment instanceof VoiceTranslationFragment) ((VoiceTranslationFragment) fragment).onMicPermissionResult(true);
                }
            }
            //mic permission is granted
            if(startingVoiceMode != -1) {
                int mode = startingVoiceMode;
                startingVoiceMode = -1;
                setFragment(mode);
            }
        }
    }

    @Override
    public void onBackPressed() {
        Fragment fragment = getSupportFragmentManager().findFragmentById(R.id.fragment_container);
        if (fragment != null) {
            if (fragment instanceof WalkieTalkieFragment) {
                setFragment(DEFAULT_FRAGMENT);
            }else{
                super.onBackPressed();
            }
        } else {
            super.onBackPressed();
        }
    }

    public void exitFromVoiceTranslation() {
        setFragment(VoiceTranslationActivity.DEFAULT_FRAGMENT);
    }


    // services management

    public void startWalkieTalkieService(Notification notification, final Global.ResponseListener responseListener) {
        if(notification == null) notification = buildNotification(WALKIE_TALKIE_FRAGMENT);
        final Intent intent = new Intent(this, WalkieTalkieService.class);
        // initialization of the WalkieTalkieService
        CustomLocale firstLanguage = global.getFirstLanguage(false);
        intent.putExtra("firstLanguage", firstLanguage);
        CustomLocale secondLanguage = global.getSecondLanguage(false);
        intent.putExtra("secondLanguage", secondLanguage);
        if(NotificationManagerCompat.from(VoiceTranslationActivity.this).areNotificationsEnabled()) {
            intent.putExtra("notification", notification);
        }else{
            //Toast.makeText(VoiceTranslationActivity.this, getResources().getString(R.string.toast_missing_notification_permission), Toast.LENGTH_LONG).show();
        }
        startService(intent);
        if(responseListener != null) responseListener.onSuccess();
    }

    public synchronized void connectToWalkieTalkieService(final VoiceTranslationService.VoiceTranslationServiceCallback callback, final ServiceCommunicatorListener responseListener) {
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
