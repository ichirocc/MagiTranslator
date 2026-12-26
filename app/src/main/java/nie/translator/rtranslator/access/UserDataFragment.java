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

package nie.translator.rtranslator.access;

import android.content.Intent;
import android.os.Bundle;
import android.text.method.LinkMovementMethod;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;
import androidx.fragment.app.Fragment;

import nie.translator.rtranslator.Global;
import nie.translator.rtranslator.R;


/**
 * The last setup step before the models are downloaded: the privacy policy (and the voice that reads the
 * translations aloud, hidden while res tts_enabled is false). (It also asked for a name and a picture, shown to the other phone in the two-phone Bluetooth
 * conversation mode; that mode was removed, and so were they.)
 */
public class UserDataFragment extends Fragment {
    /** set when the privacy policy was accepted here: the setup does not start again from the notice */
    public static final String PREF_PRIVACY_ACCEPTED = "privacyAccepted";
    private Button buttonConfirm;
    private CheckBox privacyTermsCheck;
    private TextView privacyTermsText;
    //private CheckBox ageTerms;
    private AccessActivity activity;
    private Global global;
    private Button buttonSelectTTS;
    private TextView ttsDescription;


    public UserDataFragment() {
        // Required empty public constructor
    }


    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, ViewGroup container, Bundle savedInstanceState) {
        // Inflate the layout for this fragment
        return inflater.inflate(R.layout.fragment_user_data, container, false);
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        buttonConfirm = view.findViewById(R.id.buttonConfirm);
        //this.ageTerms = view.findViewById(R.id.checkBoxAge);
        this.privacyTermsCheck = view.findViewById(R.id.checkBoxPrivacy);
        this.privacyTermsText = view.findViewById(R.id.textPrivacy);
        this.privacyTermsText.setMovementMethod(LinkMovementMethod.getInstance());
        buttonSelectTTS = view.findViewById(R.id.buttonChangeTTS);
        ttsDescription = view.findViewById(R.id.ttsDescription);
        ttsDescription.setMovementMethod(LinkMovementMethod.getInstance());
    }

    @SuppressWarnings("deprecation")  // kept: moving these bodies to onViewCreated reorders base/subclass initialisation
    @Override
    public void onActivityCreated(@Nullable Bundle savedInstanceState) {
        super.onActivityCreated(savedInstanceState);
        activity = (AccessActivity) requireActivity();
        global = (Global) activity.getApplication();

        buttonSelectTTS.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Intent intent = new Intent();
                intent.setAction("com.android.settings.TTS_SETTINGS");
                intent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                try {
                    activity.startActivity(intent);
                } catch (android.content.ActivityNotFoundException e) {
                    //magi.212: not every system has this (unofficial) screen: the general settings instead of a crash
                    try { activity.startActivity(new Intent(android.provider.Settings.ACTION_SETTINGS).setFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); } catch (Exception ignored) {}
                }
            }
        });

        buttonConfirm.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                boolean error = false;
                /*if (!ageTerms.isChecked() && !error) {
                    error = true;
                    showAgeTermsError();
                }*/
                if (!privacyTermsCheck.isChecked() && !error) {
                    error = true;
                    showPrivacyTermsError();
                }
                if (!error) {
                    activity.getSharedPreferences("default", android.content.Context.MODE_PRIVATE).edit()
                            .putBoolean(PREF_PRIVACY_ACCEPTED, true).apply();

                    /*//modification of the firstStart
                    global.setFirstStart(false);
                    //start activity
                    Intent intent = new Intent(activity, VoiceTranslationActivity.class);
                    intent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    activity.startActivity(intent);
                    activity.finish();*/
                    activity.startFragment(AccessActivity.DOWNLOAD_FRAGMENT, null);
                }
            }
        });
    }

    private void showAgeTermsError() {
        AlertDialog.Builder builder = new AlertDialog.Builder(this.activity);
        builder.setMessage(R.string.error_age_unchecked);
        builder.setPositiveButton(android.R.string.ok, null);
        builder.create().show();
    }

    private void showPrivacyTermsError() {
        AlertDialog.Builder builder = new AlertDialog.Builder(this.activity);
        builder.setMessage(R.string.error_privacy_unchecked);
        builder.setPositiveButton(android.R.string.ok, null);
        builder.create().show();
    }
}
