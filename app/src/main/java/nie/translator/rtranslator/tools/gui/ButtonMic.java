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

package nie.translator.rtranslator.tools.gui;

import android.graphics.PorterDuffColorFilter;
import android.animation.Animator;
import android.animation.AnimatorSet;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.PorterDuff;
import android.graphics.drawable.Drawable;
import android.util.AttributeSet;
import android.view.View;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import nie.translator.rtranslator.R;
import nie.translator.rtranslator.tools.Tools;
import nie.translator.rtranslator.tools.gui.animations.CustomAnimator;
import nie.translator.rtranslator.voice_translation.VoiceTranslationActivity;


public class ButtonMic extends DeactivableButton {
    public static final int SIZE_MUTED_DP = 56;
    public static final int SIZE_NORMAL_DP = 66;
    public static final int SIZE_LISTENING_DP = 76;
    public static final float SIZE_ICON_DP = 48;

    public static final int MAX_LENGTH_LEFT_LINE_DP = 21;
    public static final int MAX_LENGTH_CENTER_LINE_DP = 26;
    public static final int MAX_LENGTH_RIGHT_LINE_DP = 15;
    public static final int MIN_LINE_LENGTH_DP = 5;

    public static final int STATE_NORMAL = 0;
    public static final int STATE_RETURN = 1;
    public static final int STATE_SEND = 2;

    public static ButtonMicColor colorActivated;
    public static ButtonMicColor colorMutedActivated;
    public static ButtonMicColor colorDeactivated;
    public static ButtonMicColor colorMutedDeactivated;

    //magi.415: the colours of this button when it can be used (open / idle). The two side microphones are in their
    //language's colour; without setPalette the shared colours above are used, as before. The deactivated colours stay
    //shared: grey means "cannot be used" for every microphone.
    @Nullable
    private ButtonMicColor activatedColors;
    @Nullable
    private ButtonMicColor mutedColors;
    //magi.415: a dot beside this button's label, shown while this microphone is the one recording
    @Nullable
    private View liveIndicator;
    //magi.415 (review): true for the two language microphones. In the mode of the language buttons both are open at
    //once, and both were drawn in the solid colour: the one recording differed only in size, bars and the dot. With
    //this, an open microphone that is not recording keeps the soft tint and only the recording one is solid.
    private boolean solidOnlyWhileListening = false;

    private boolean isMute = false;
    private int state = STATE_NORMAL;
    private boolean isListening = false;
    private TextView micInput;
    private EditText editText;

    @Nullable
    private MicrophoneComunicable fragment;
    private View leftLine;
    private View centerLine;
    private View rightLine;
    private Context context;
    private CustomAnimator animator = new CustomAnimator();
    private ButtonMicColor currentColor;
    private float volumeLevel = -1;
    private Animator animationVoice;


    public ButtonMic(Context context) {
        super(context);
        this.context = context;
        colorActivated = new ButtonMicColor(GuiTools.getColorStateList(context,R.attr.colorTextInverted), GuiTools.getColorStateList(context,R.attr.colorPrimary));
        colorMutedActivated = new ButtonMicColor(GuiTools.getColorStateList(context,R.attr.colorPrimaryStrong), GuiTools.getColorStateList(context,R.attr.colorBackgroundColored));
        colorDeactivated = new ButtonMicColor(GuiTools.getColorStateList(context,R.attr.colorTextInverted), GuiTools.getColorStateList(context,R.attr.colorDeactivated));
        colorMutedDeactivated = new ButtonMicColor(GuiTools.getColorStateList(context,R.attr.colorTextLevel3), GuiTools.getColorStateList(context,R.attr.colorDeactivatedLite));
    }

    public ButtonMic(Context context, AttributeSet attrs) {
        super(context, attrs);
        this.context = context;
        colorActivated = new ButtonMicColor(GuiTools.getColorStateList(context,R.attr.colorTextInverted), GuiTools.getColorStateList(context,R.attr.colorPrimary));
        colorMutedActivated = new ButtonMicColor(GuiTools.getColorStateList(context,R.attr.colorPrimaryStrong), GuiTools.getColorStateList(context,R.attr.colorBackgroundColored));
        colorDeactivated = new ButtonMicColor(GuiTools.getColorStateList(context,R.attr.colorTextInverted), GuiTools.getColorStateList(context,R.attr.colorDeactivated));
        colorMutedDeactivated = new ButtonMicColor(GuiTools.getColorStateList(context,R.attr.colorTextLevel3), GuiTools.getColorStateList(context,R.attr.colorDeactivatedLite));
    }

    public ButtonMic(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        this.context = context;
        colorActivated = new ButtonMicColor(GuiTools.getColorStateList(context,R.attr.colorTextInverted), GuiTools.getColorStateList(context,R.attr.colorPrimary));
        colorMutedActivated = new ButtonMicColor(GuiTools.getColorStateList(context,R.attr.colorPrimaryStrong), GuiTools.getColorStateList(context,R.attr.colorBackgroundColored));
        colorDeactivated = new ButtonMicColor(GuiTools.getColorStateList(context,R.attr.colorTextInverted), GuiTools.getColorStateList(context,R.attr.colorDeactivated));
        colorMutedDeactivated = new ButtonMicColor(GuiTools.getColorStateList(context,R.attr.colorTextLevel3), GuiTools.getColorStateList(context,R.attr.colorDeactivatedLite));
    }

    public int getState() {
        return state;
    }

    public void setState(int state) {
        int oldState = this.state;
        this.state = state;

        if (state == STATE_NORMAL) {
            if (oldState == STATE_RETURN) {
                if (!isMute && activationStatus == ACTIVATED && fragment != null) {
                    fragment.startMicrophone(false);
                }
                if (micInput != null) {
                    // micInput appearance animation (TextView under mic) and microphone enlargement
                    animator.animateIconToMic(context, this, micInput);
                } else {
                    // microphone enlargement animation
                    animator.animateIconToMic(context, this);
                }
            } else if (oldState == STATE_SEND) {
                // in this case first we switch to the microphone icon with the animation and then we start the animation to delete the editText
                if (!isMute && activationStatus == ACTIVATED && fragment != null) {
                    fragment.startMicrophone(false);
                }
                editText.setText(""); // do it without activating the listener
                if (micInput != null) {
                    // animation micInput (TextView under the mic) and enlargement of the microphone after the change of icon from send to mic
                    Drawable icon = getDrawable(R.drawable.mic_icon);
                    icon.setColorFilter(new PorterDuffColorFilter(currentColor.iconColor.getDefaultColor(), PorterDuff.Mode.SRC_IN));
                    animator.animateIconToMicAndIconChange(context, this, micInput, icon);
                } else {
                    // microphone enlargement animation
                    Drawable icon = getDrawable(R.drawable.mic_icon);
                    icon.setColorFilter(new PorterDuffColorFilter(currentColor.iconColor.getDefaultColor(), PorterDuff.Mode.SRC_IN));
                    animator.animateIconToMicAndIconChange(context, this, icon);
                }
            }
            // change accessibility description
            if(isMute){
                describe(R.string.description_start_microphone);
            }else{
                describe(R.string.description_stop_microphone);
            }
        } else if (state == STATE_RETURN) {
            if (oldState == STATE_NORMAL) {
                if(fragment != null) {
                    fragment.stopMicrophone(false);
                }
                if (micInput != null) {
                    // micInput appearance animation (TextView under mic) and microphone enlargement
                    animator.animateMicToIcon(context, this, micInput);
                } else {
                    // microphone enlargement animation
                    animator.animateMicToIcon(context, this);
                }

            } else if (oldState == STATE_SEND) {
                // change icon animation
                Drawable icon = getDrawable(R.drawable.mic_icon);
                icon.setColorFilter(new PorterDuffColorFilter(currentColor.iconColor.getDefaultColor(), PorterDuff.Mode.SRC_IN));
                animator.animateIconChange(this, icon);
            }
            // change accessibility description
            describe(R.string.description_close_text_mode);
        } else if (state == STATE_SEND) {
            // change icon animation
            Drawable icon = getDrawable(R.drawable.send_icon);
            icon.setColorFilter(new PorterDuffColorFilter(currentColor.iconColor.getDefaultColor(), PorterDuff.Mode.SRC_IN));
            //icon.setColorFilter(new PorterDuffColorFilter(context.getResources().getColorStateList(R.color.primary_very_dark, null).getDefaultColor(), PorterDuff.Mode.SRC_IN));
            animator.animateIconChange(this, icon);
            //this.setImageDrawable(icon);
            // change accessibility description
            describe(R.string.description_send);
        }
    }

    // to be set at the beginning only if micInput is present in the GUI
    public void setMicInput(TextView micInput) {
        this.micInput = micInput;
    }

    public void setEditText(EditText editText) {
        this.editText = editText;
    }

    public boolean isMute() {
        return isMute;
    }

    public void setMute(boolean mute){
        setMute(mute, true);
    }

    public void setMute(boolean mute, boolean animate) {
        isMute = mute;
        if (state == STATE_NORMAL) {
            if (mute) {
                if(leftLine != null && centerLine != null && rightLine != null && currentColor != null){   //magi.214: no colour before the first state
                    getDrawable().setColorFilter(new PorterDuffColorFilter(currentColor.iconColor.getDefaultColor(), PorterDuff.Mode.SRC_IN));  //we make the mic icon visible
                    leftLine.setVisibility(GONE);
                    centerLine.setVisibility(GONE);
                    rightLine.setVisibility(GONE);
                    volumeLevel = -1;
                }
                animator.animateMute(context, this, !animate);
                //magi.214: the deactivated colours when deactivated (the activated ones were set and the look disagreed)
                currentColor = activationStatus == DEACTIVATED ? colorMutedDeactivated : getMutedColors();
                describe(R.string.description_start_microphone); // change accessibility description
            } else {
                animator.animateUnmute(context, this, !animate);
                currentColor = activationStatus == DEACTIVATED ? colorDeactivated : getOpenColors();
                describe(R.string.description_stop_microphone);  // change accessibility description
            }
        }
        updateLiveIndicator();
    }

    public void onVoiceStarted(boolean animate) {
        if (activationStatus == ACTIVATED) {  // see if it makes sense to keep this check
            isListening = true;
            if(!isMute) {
                if(leftLine != null && centerLine != null && rightLine != null){
                    getDrawable().setColorFilter(new PorterDuffColorFilter(GuiTools.getTransparentColorStateList(context).getDefaultColor(), PorterDuff.Mode.SRC_IN));  //we make the mic icon invisible
                    leftLine.setVisibility(VISIBLE);
                    centerLine.setVisibility(VISIBLE);
                    rightLine.setVisibility(VISIBLE);
                }
                animator.animateOnVoiceStart(context, this, !animate);
                if (solidOnlyWhileListening) {
                    applyRecordingBackground();
                    //once more after a colour animation that may still be running (a tap in the automatic mode opens
                    //this microphone and starts the recording at once): its last frames would put the tint back
                    removeCallbacks(recordingBackground);
                    postDelayed(recordingBackground, getResources().getInteger(R.integer.durationStandard) + 50);
                }
            }
        }
        updateLiveIndicator();
    }

    public void onVoiceEnded(boolean animate) {
        isListening = false;
        if (!isMute) {
            if(leftLine != null && centerLine != null && rightLine != null){
                getDrawable().setColorFilter(new PorterDuffColorFilter(currentColor.iconColor.getDefaultColor(), PorterDuff.Mode.SRC_IN));  //we make the mic icon visible
                leftLine.setVisibility(GONE);
                centerLine.setVisibility(GONE);
                rightLine.setVisibility(GONE);
                volumeLevel = -1;
            }
            animator.animateOnVoiceEnd(context, this, !animate);
            restoreBackgroundAfterRecording();
        }
        updateLiveIndicator();
    }

    /** magi.212: the screen gone: the volume animation, which restarts itself while listening, is stopped */
    @Override
    protected void onDetachedFromWindow() {
        isListening = false;   //before the cancel: its end callback restarts the animation while listening
        removeCallbacks(recordingBackground);
        Animator a = animationVoice;
        animationVoice = null;
        if (a != null) a.cancel();
        super.onDetachedFromWindow();
    }

    public void updateVolumeLevel(float volumeLevel){
        if(isListening){
            //we make the mic icon invisible (we do this also here because otherwise when the onVoiceStart is called during another animation the icon will not disappear)
            getDrawable().setColorFilter(new PorterDuffColorFilter(GuiTools.getTransparentColorStateList(context).getDefaultColor(), PorterDuff.Mode.SRC_IN));
        }
        if(this.volumeLevel == -1 || this.animationVoice == null || !this.animationVoice.isRunning()) {
            animationVoice = updateVolumeLevel(volumeLevel, new CustomAnimator.EndListener() {
                @Override
                public void onAnimationEnd() {
                    if(isListening()){
                        animationVoice = updateVolumeLevel(ButtonMic.this.volumeLevel, this);
                    }else{
                        ButtonMic.this.volumeLevel = -1;
                        if(animationVoice != null){
                            animationVoice.cancel();
                            animationVoice = null;
                        }
                    }
                }
            });
        }
        this.volumeLevel = volumeLevel;
    }

    private Animator updateVolumeLevel(float volumeLevel, CustomAnimator.EndListener listener){
        if(leftLine != null && centerLine != null && rightLine != null && leftLine.getVisibility() == VISIBLE && centerLine.getVisibility() == VISIBLE && rightLine.getVisibility() == VISIBLE && volumeLevel > 0) {
            int duration_ms = 70;
            //Log.d("volume", "volume: " + volumeLevel);
            float maxLengthLeft = Tools.convertDpToPixels(context, MAX_LENGTH_LEFT_LINE_DP);
            float maxLengthCenter = Tools.convertDpToPixels(context, MAX_LENGTH_CENTER_LINE_DP);
            float maxLengthRight = Tools.convertDpToPixels(context, MAX_LENGTH_RIGHT_LINE_DP);
            float minLength = Tools.convertDpToPixels(context, MIN_LINE_LENGTH_DP);

            AnimatorSet animatorSet = new AnimatorSet();

            Animator leftAnimation = animator.createAnimatorHeight(leftLine, leftLine.getHeight(), (int) (minLength + (volumeLevel * (maxLengthLeft - minLength))), duration_ms);
            Animator centerAnimation = animator.createAnimatorHeight(centerLine, centerLine.getHeight(), (int) (minLength + (volumeLevel * (maxLengthCenter - minLength))), duration_ms);
            Animator rightAnimation = animator.createAnimatorHeight(rightLine, rightLine.getHeight(), (int) (minLength + (volumeLevel * (maxLengthRight - minLength))), duration_ms);

            animatorSet.play(leftAnimation).with(centerAnimation).with(rightAnimation);
            animatorSet.addListener(new Animator.AnimatorListener() {
                @Override
                public void onAnimationStart(@NonNull Animator animation) {

                }

                @Override
                public void onAnimationEnd(@NonNull Animator animation) {
                    if(listener != null){
                        listener.onAnimationEnd();
                    }
                }

                @Override
                public void onAnimationCancel(@NonNull Animator animation) {

                }

                @Override
                public void onAnimationRepeat(@NonNull Animator animation) {

                }
            });
            animatorSet.start();
            return animatorSet;
        }
        return null;
    }

    @Override
    public boolean performClick() {
        return super.performClick();
    }

    @Override
    public void activate(boolean start) {
        super.activate(start);
        animator.animateActivation(context, this);
        currentColor = isMute ? getMutedColors() : getOpenColors();
        if (start && fragment != null) {
            fragment.startMicrophone(false);
        }
    }

    /**
     * magi.210: the listening look (mic icon made transparent, the three volume lines shown) undone. A button turned
     * off while it was listening kept it when no onVoiceEnded came after (screenshot 2026-12-06: the Japanese button
     * dark and empty, no mic icon, while the automatic button was on).
     */
    private void clearListeningLook() {
        isListening = false;
        volumeLevel = -1;
        if (animationVoice != null) {
            animationVoice.cancel();
            animationVoice = null;
        }
        if (leftLine != null && centerLine != null && rightLine != null) {
            leftLine.setVisibility(GONE);
            centerLine.setVisibility(GONE);
            rightLine.setVisibility(GONE);
        }
        if (getDrawable() != null && currentColor != null) {
            getDrawable().setColorFilter(new PorterDuffColorFilter(currentColor.iconColor.getDefaultColor(), PorterDuff.Mode.SRC_IN));
        }
        restoreBackgroundAfterRecording();
        updateLiveIndicator();
    }

    @Override
    public void deactivate(int reason) {
        super.deactivate(reason);
        try {
            deactivateLook(reason);
        } finally {
            clearListeningLook();
        }
    }

    private void deactivateLook(int reason) {
        switch (reason) {
            case DEACTIVATED_FOR_MISSING_MIC_PERMISSION:
                //setImageDrawable(getDrawable(R.drawable.mic));
                animator.animateDeactivation(context, this);
                currentColor = isMute ? colorMutedDeactivated : colorDeactivated;
                if(fragment != null) {
                    fragment.stopMicrophone(false);
                }
                break;
            case DEACTIVATED:
                if (currentColor == null) {  //for differentiating the deactivate at the start of WalkieTalkie mode (color == null) from the one caused by programmatic stop of mic
                    currentColor = isMute ? colorMutedDeactivated : colorDeactivated;
                    //setImageDrawable(getDrawable(R.drawable.mic));
                } else {
                    //setImageDrawable(getDrawable(R.drawable.mic));
                    animator.animateDeactivation(context, this);
                    currentColor = isMute ? colorMutedDeactivated : colorDeactivated;
                }
                break;
        }
    }

    public void initialize(@Nullable MicrophoneComunicable fragment) {  //da fare: cancellarlo quando avrò implementato l'animazione in base al volume anche in Conversation
        this.fragment = fragment;
    }

    public void initialize(@Nullable MicrophoneComunicable fragment, View leftLine, View centerLine, View rightLine) {
        this.fragment = fragment;
        this.leftLine = leftLine;
        this.centerLine = centerLine;
        this.rightLine = rightLine;
    }

    public Drawable getDrawable(int id) {
        Drawable drawable = getResources().getDrawable(id, getContext().getTheme());
        drawable.setTintList(currentColor.iconColor);
        return drawable;
    }

    /**
     * magi.415: this button's own colours. Call it before the first state is set (right after initialize).
     * @param activated icon and background while the microphone is open
     * @param muted     icon and background while it is idle but can be tapped
     */
    public void setPalette(@Nullable ButtonMicColor activated, @Nullable ButtonMicColor muted) {
        this.activatedColors = activated;
        this.mutedColors = muted;
    }

    public ButtonMicColor getActivatedColors() {
        return activatedColors != null ? activatedColors : colorActivated;
    }

    public ButtonMicColor getMutedColors() {
        return mutedColors != null ? mutedColors : colorMutedActivated;
    }

    /**
     * magi.415 (review): the colours of this button while it is open (can record) and no voice is being recorded:
     * the solid colours, or the soft tint when {@link #setSolidOnlyWhileListening} is on.
     */
    public ButtonMicColor getOpenColors() {
        return solidOnlyWhileListening ? getMutedColors() : getActivatedColors();
    }

    /** magi.415 (review): see the field. Call it with setPalette, before the first state is set. */
    public void setSolidOnlyWhileListening(boolean on) {
        this.solidOnlyWhileListening = on;
    }

    private final Runnable recordingBackground = new Runnable() {
        @Override
        public void run() {
            applyRecordingBackground();
        }
    };

    /** the solid colour behind the volume bars, only while this microphone is the one recording */
    private void applyRecordingBackground() {
        if (!solidOnlyWhileListening || !isListening || isMute || activationStatus != ACTIVATED || getBackground() == null) return;
        getBackground().setColorFilter(new PorterDuffColorFilter(getActivatedColors().backgroundColor.getDefaultColor(), PorterDuff.Mode.SRC_IN));
    }

    /** the recording ended (or was cleared): back to the colour of the state this button is in */
    private void restoreBackgroundAfterRecording() {
        if (!solidOnlyWhileListening) return;
        removeCallbacks(recordingBackground);
        if (currentColor == null || getBackground() == null) return;
        getBackground().setColorFilter(new PorterDuffColorFilter(currentColor.backgroundColor.getDefaultColor(), PorterDuff.Mode.SRC_IN));
    }

    /** magi.415: a view shown only while this microphone is recording a voice (hidden when idle, muted or deactivated) */
    public void setLiveIndicator(@Nullable View dot) {
        this.liveIndicator = dot;
        updateLiveIndicator();
    }

    private void updateLiveIndicator() {
        if (liveIndicator == null) return;
        boolean live = isListening && !isMute && activationStatus == ACTIVATED;
        liveIndicator.setVisibility(live ? VISIBLE : INVISIBLE);
    }

    public ButtonMicColor getCurrentColor(){
        return currentColor;
    }

    public boolean isListening() {
        return isListening;
    }


    public static class ButtonMicColor {
        public ColorStateList iconColor;
        public ColorStateList backgroundColor;

        public ButtonMicColor(ColorStateList iconColor, ColorStateList backgroundColor){
            this.iconColor = iconColor;
            this.backgroundColor = backgroundColor;
        }
    }

    // ---- accessibility: which language this mic is for (walkie-talkie has one mic per language,
    // and both said only "start microphone" to a screen reader)
    private String languageLabel;

    public void setLanguageLabel(String label) {
        languageLabel = label == null || label.trim().isEmpty() ? null : label.trim();
        CharSequence d = getContentDescription();
        if (d != null && lastDescriptionRes != 0) describe(lastDescriptionRes);
    }

    private int lastDescriptionRes;

    private void describe(int resId) {
        lastDescriptionRes = resId;
        String d = getResources().getString(resId);
        setContentDescription(languageLabel == null ? d : d + ", " + languageLabel);
    }
}
