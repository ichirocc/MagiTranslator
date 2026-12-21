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

import android.app.Activity;
import android.content.Context;
import android.content.res.ColorStateList;
import android.content.res.TypedArray;
import android.graphics.Color;
import android.os.Bundle;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.style.LocaleSpan;
import android.util.Log;
import android.view.View;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityManager;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.AdapterView;
import android.widget.EditText;
import android.widget.ListView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.widget.SearchView;
import androidx.core.view.AccessibilityDelegateCompat;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat;

import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.google.android.material.textfield.TextInputLayout;

import java.util.ArrayList;
import java.util.Objects;

import nie.translator.rtranslator.R;
import nie.translator.rtranslator.tools.CustomLocale;
import nie.translator.rtranslator.tools.Tools;

public class GuiTools {
    public static int getColor(Context context, int colorAttr) {
        try (TypedArray array = context.obtainStyledAttributes(new int[]{colorAttr})) {
            return array.getColor(0, Color.TRANSPARENT);
        }
    }

    public static ColorStateList getColorStateList(Context context, int colorAttr) {
        try (TypedArray array = context.obtainStyledAttributes(new int[]{colorAttr})) {
            return array.getColorStateList(0);
        }
    }

    public static ColorStateList getTransparentColorStateList(Context context) {
        return context.getResources().getColorStateList(android.R.color.transparent, null);
    }


    /**
     * The language list. magi.417: a bottom sheet (it was a centred dialog); the signature and the three callers
     * (the conversation, the text screen, the setting わたしの言語) are unchanged.
     */
    public static void showLanguageListDialog(Activity activity, String title, ArrayList<CustomLocale> languages, CustomLocale selectedLanguage, boolean showTTSInfo, OnLanguageClickListener clickListener) {
        if (activity == null || activity.isFinishing() || activity.isDestroyed()) return;   //magi.214: a gone window threw BadTokenException
        final LanguageListAdapter listViewAdapter;
        final ListView listView;

        final View content = activity.getLayoutInflater().inflate(R.layout.dialog_languages, null);
        final BottomSheetDialog dialog = Sheets.create(activity, content);
        if (dialog == null) return;

        //initialize dialog gui
        TextView titleView = content.findViewById(R.id.title);
        listView = content.findViewById(R.id.list_view_dialog);
        final SearchView searchView = content.findViewById(R.id.search);
        TextView emptyTextView = content.findViewById(R.id.empty_text_view);
        View listContainer = content.findViewById(R.id.listContainer);

        titleView.setText(title);

        //the list area keeps one height whatever the search leaves in it: about 6/10 of the screen, so that the
        //sheet does not shrink to the bottom edge (behind the keyboard) when few languages match
        if (listContainer != null && listContainer.getLayoutParams() != null) {
            int screen = activity.getResources().getDisplayMetrics().heightPixels;
            listContainer.getLayoutParams().height = Math.max(Tools.convertDpToPixels(activity, 240), Math.round(screen * 0.6f));
        }
        //the list scrolls inside the sheet (without this a drag on the list moved the sheet)
        listView.setNestedScrollingEnabled(true);
        //the keyboard's height is added under the last row, so that every language can be scrolled above it
        final int basePaddingBottom = listView.getPaddingBottom();
        ViewCompat.setOnApplyWindowInsetsListener(listView, (v, insets) -> {
            int ime = insets.getInsets(WindowInsetsCompat.Type.ime()).bottom;
            v.setPadding(v.getPaddingLeft(), v.getPaddingTop(), v.getPaddingRight(), basePaddingBottom + ime);
            return insets;
        });

        //initialize and show dialog list
        listViewAdapter = new LanguageListAdapter(activity, showTTSInfo, languages, selectedLanguage);
        listView.setEmptyView(emptyTextView);
        listView.setAdapter(listViewAdapter);
        listView.setOnItemClickListener(new AdapterView.OnItemClickListener() {
            @Override
            public void onItemClick(AdapterView<?> parent, View view, final int position, long id) {
                CustomLocale language = null;
                Object item = listViewAdapter.getItem(position);
                if(item instanceof CustomLocale){
                    language = (CustomLocale) item;
                }
                clickListener.onItemClick(parent, view, position, id, language);
                dialog.dismiss();
            }
        });

        //initialize search bar
        searchView.setOnClickListener(v -> searchView.setIconified(false));   //make the whole search bar clickable
        searchView.setOnQueryTextListener(new SearchView.OnQueryTextListener() {
            @Override
            public boolean onQueryTextSubmit(String query) {
                // We don't need to do anything on submit, because we filter as the user types
                return false;
            }

            @Override
            public boolean onQueryTextChange(String newText) {
                // Call the built-in filter method on the adapter
                listViewAdapter.getFilter().filter(newText);
                return true;
            }
        });

        //the keyboard comes when the search field is tapped, not by itself when the sheet opens
        if (dialog.getWindow() != null) {
            dialog.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN | WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        }
        dialog.show();
        searchView.clearFocus();

        Log.i("languages_list", "List Showed");
    }

    public  interface OnLanguageClickListener {
        void onItemClick(AdapterView<?> parent, View view, final int position, long id, @Nullable CustomLocale item);
    }

    /**
     * This method intercepts TalkBack interaction with the descriptionView and instead of reading the
     * long description directly it reads a placeholder.
     * It also defines a click listener only for TalkBack that if clicked, makes TalkBack read the full description.
     * This way the user will not listen the long description during TalkBack navigation directly, but only with a click.
     * @param descriptionView a TextView that contains a long description
     */
    public static void setDescriptionOptimizationForAccessibility(TextView descriptionView){
        Context context = descriptionView.getContext();
        ViewCompat.setAccessibilityDelegate(descriptionView, new AccessibilityDelegateCompat() {
            @Override
            public void onInitializeAccessibilityNodeInfo(@NonNull View host, @NonNull AccessibilityNodeInfoCompat info) {
                super.onInitializeAccessibilityNodeInfo(host, info);

                // Override what TalkBack reads when it lands on the view
                info.setContentDescription(context.getResources().getString(R.string.description_mode));

                // Add a custom action hint ("Double-tap to read full description")
                AccessibilityNodeInfoCompat.AccessibilityActionCompat readAction =
                        new AccessibilityNodeInfoCompat.AccessibilityActionCompat(
                                AccessibilityNodeInfoCompat.ACTION_CLICK,
                                context.getResources().getString(R.string.description_read_full)
                        );
                info.addAction(readAction);
            }

            //announceForAccessibility is deprecated in Android 16 with no one-call successor: a live region or a state
            //description reads on change, not on this double-tap. Kept until it is checked with TalkBack.
            @SuppressWarnings("deprecation")
            @Override
            public boolean performAccessibilityAction(@NonNull View host, int action, Bundle args) {
                // 3. Handle the double-tap to read the text
                if (action == AccessibilityNodeInfoCompat.ACTION_CLICK) {
                    CharSequence textToRead = ((TextView) host).getText();
                    host.announceForAccessibility(textToRead);
                    return true;
                }
                return super.performAccessibilityAction(host, action, args);
            }
        });
    }

    /**
     * Intercepts TalkBack interaction with the passed view and adds the language info to the text read by it.
     * This way, if the system TTS supports the language, TalkBack with read it with that language (otherwise it will use the default system language).
     * @param view
     * @param language
     */
    public static void setTextLanguageInfoForAccessibility(View view, CustomLocale language){
        ViewCompat.setAccessibilityDelegate(view, new AccessibilityDelegateCompat() {
            @Override
            public void onInitializeAccessibilityNodeInfo(@NonNull View host, @NonNull AccessibilityNodeInfoCompat info) {
                super.onInitializeAccessibilityNodeInfo(host, info);

                // Grab whatever text is currently inside the view
                CharSequence currentText = info.getText();

                if (currentText != null && currentText.length() > 0) {
                    SpannableString accessibleText = new SpannableString(currentText);

                    // Tell TalkBack to read this specific node in the source language
                    accessibleText.setSpan(
                            new LocaleSpan(language.getLocale()),
                            0,
                            accessibleText.length(),
                            Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
                    );

                    info.setText(accessibleText);
                }
            }
        });
    }

    public static void requestAccessibilityFocus(View view) {
        view.post(() -> {
            if (view.isAttachedToWindow()
                    && view.getVisibility() == View.VISIBLE) {

                view.performAccessibilityAction(
                        AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS,
                        null
                );
            }
        });
    }

    public static boolean isTalkBackActive(Context context){
        AccessibilityManager am = (AccessibilityManager) context.getSystemService(Context.ACCESSIBILITY_SERVICE);
        if (am == null) return false;   //magi.214
        boolean isAccessibilityEnabled = am.isEnabled();
        boolean isExploreByTouchEnabled = am.isTouchExplorationEnabled();
        return isAccessibilityEnabled && isExploreByTouchEnabled;
    }
}
