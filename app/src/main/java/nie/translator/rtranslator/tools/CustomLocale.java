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

package nie.translator.rtranslator.tools;

import android.text.TextUtils;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.Locale;
import java.util.MissingResourceException;
import java.util.Set;

public class CustomLocale implements Comparable<CustomLocale>, Serializable {
    @NonNull
    private Locale locale;
    @Nullable
    private String cachedDisplayName;
    @Nullable
    private String cachedIso3Language = null;

    public CustomLocale(String language, String country, String variant) {
        locale = Locale.of(language, country, variant);
        initCacheValues();
    }

    public CustomLocale(String languageCode, String countryCode) {
        locale = Locale.of(languageCode, countryCode);
        initCacheValues();
    }

    public CustomLocale(String languageCode){
        locale = Locale.of(languageCode);
        initCacheValues();
    }

    public CustomLocale(@NonNull Locale locale) {
        this.locale = locale;
        initCacheValues();
    }

    public static CustomLocale getInstance(String code) {
        CustomLocale locale = null;
        if (code == null || code.isEmpty()) return null;   //magi.214: as before for no code, without the exception
        String[] languageCode = code.split("[-_]");   //magi.214: ja_JP (Locale.toString) as well as ja-JP
        if (languageCode.length == 1) {
            locale = new CustomLocale(Locale.of(languageCode[0]));
        } else if (languageCode.length == 2) {
            locale = new CustomLocale(Locale.of(languageCode[0], languageCode[1]));
        } else if (languageCode.length >= 3) {
            locale = new CustomLocale(Locale.of(languageCode[0], languageCode[1], languageCode[2]));
        }
        return locale;
    }


    public String getLanguage() {
        return locale.getLanguage();
    }

    public String getScript() {
        return locale.getScript();
    }

    public String getCountry() {
        return locale.getCountry();
    }

    public String getVariant() {
        return locale.getVariant();
    }

    public String getExtension(char key) {
        return locale.getExtension(key);
    }

    public Set<Character> getExtensionKeys() {
        return locale.getExtensionKeys();
    }

    public Set<String> getUnicodeLocaleAttributes() {
        return locale.getUnicodeLocaleAttributes();
    }

    public String getUnicodeLocaleType(String key) {
        return locale.getUnicodeLocaleType(key);
    }

    public Set<String> getUnicodeLocaleKeys() {
        return locale.getUnicodeLocaleKeys();
    }

    public String toString() {
        return locale.toString();
    }

    public String toLanguageTag() {
        return locale.toLanguageTag();
    }

    public String getISO3Language() throws MissingResourceException {
        /**
         * This method is cached because locale.getISO3Language() is a relatively heavy operation (circa 0.5 ms),
         * and without cache this can impact the performance where this method
         * is called for operations regarding a lot of languages (> 400), for example in the languages list dialogs.
         */
        if (cachedIso3Language == null) {
            cachedIso3Language = locale.getISO3Language();
        }
        return cachedIso3Language;
    }

    public String getISO3Country() throws MissingResourceException {
        return locale.getISO3Country();
    }

    public String getCode() {
        final StringBuilder language = new StringBuilder(locale.getLanguage());
        final String country = locale.getCountry();
        if (!TextUtils.isEmpty(country)) {
            language.append("-");
            language.append(country);
        }
        return language.toString();
    }

    public String getDisplayLanguage() {
        return locale.getDisplayLanguage();
    }

    public String getDisplayLanguage(Locale locale) {
        return this.locale.getDisplayLanguage(locale);   //magi.211: the parameter shadowed the field (the argument's own name came back)
    }

    public String getDisplayScript() {
        return locale.getDisplayScript();
    }

    public String getDisplayScript(Locale inLocale) {
        return locale.getDisplayScript(inLocale);
    }

    public String getDisplayCountry() {
        return locale.getDisplayCountry();
    }

    public String getDisplayCountry(Locale locale) {
        return this.locale.getDisplayCountry(locale);   //magi.211: the parameter shadowed the field (the argument's own name came back)
    }

    public String getDisplayVariant() {
        return locale.getDisplayVariant();
    }

    public String getDisplayVariant(Locale inLocale) {
        return locale.getDisplayVariant(inLocale);
    }

    public String getDisplayName(ArrayList<CustomLocale> ttsLanguages) {
        String name = getDisplayNameWithoutTTS();
        //magi.289: no TTS list at all (reading aloud off, res tts_enabled=false): no mark on every language
        if (ttsLanguages == null || ttsLanguages.isEmpty() || containsLanguage(ttsLanguages, this)) {
            return name;
        } else {
            return name + " (no TTS)";    // Notice that users cannot use TTS for this language.
        }
    }

    public String getDisplayNameWithoutTTS() {
        /**
         * This method is cached because locale.getDisplayName() and the conversion of the first letter to uppercase, together,
         * are relatively heavy operations (circa 1 ms), and without cache this can impact the performance where this method
         * is called for operations regarding a lot of languages (> 400), for example in the languages list dialogs.
         */
        if (cachedDisplayName != null) {
            return cachedDisplayName;
        }

        String name = locale.getDisplayName();
        if (!name.isEmpty()) {
            cachedDisplayName = name.substring(0, 1).toUpperCase(locale) + name.substring(1);   //we convert the first letter to uppercase
        } else {
            cachedDisplayName = "";
        }

        return cachedDisplayName;
    }

    public String getDisplayName(Locale locale) {
        return this.locale.getDisplayName(locale);   //magi.211: the parameter shadowed the field (the argument's own name came back)
        /*String displayLanguage;
        if (locale.getDisplayCountry().isEmpty()) {
            displayLanguage = locale.getDisplayLanguage();
        } else {
            displayLanguage = locale.getDisplayLanguage() + " (" + locale.getDisplayCountry() + ")";
        }
        return displayLanguage;*/
    }

    @Override
    public Object clone() {
        return new CustomLocale((Locale) locale.clone());   //magi.214: a CustomLocale (a cast of the Locale threw)
    }

    @Override
    public int compareTo(CustomLocale o) {
        return getDisplayNameWithoutTTS().compareTo(((CustomLocale) o).getDisplayNameWithoutTTS());
    }

    @Override
    public boolean equals(Object obj) {
        if (obj instanceof CustomLocale) {
            CustomLocale locale = (CustomLocale) obj;
            if (equalsLanguage(locale) && getCountry() != null && locale.getCountry() != null) {  // if the language matches and the country is present in both
                return getCountry().equals(locale.getCountry());
            }
        }
        return false;
    }

    /** Consistent with {@link #equals}: equals() was overridden alone, so equal locales could hash differently. */
    @Override
    public int hashCode() {
        String language;
        try {
            language = getLanguage() != null ? getISO3Language() : null;
        } catch (MissingResourceException e) {
            language = getLanguage();
        }
        return java.util.Objects.hash(language, getCountry());
    }

    public boolean equalsLanguage(CustomLocale locale) {
        if (getLanguage() != null && locale != null && locale.getLanguage() != null) {
            //magi.214: a code without an ISO 3 form compared by its own code (it threw, as hashCode once did)
            try {
                return getISO3Language().equals(locale.getISO3Language());
            } catch (MissingResourceException e) {
                return getLanguage().equals(locale.getLanguage());
            }
        } else {
            return false;
        }
    }

    public static boolean containsLanguage(ArrayList<CustomLocale> array, CustomLocale locale) {
        boolean found = false;
        if (array != null && locale != null) {
            for (int i = 0; i < array.size() && !found; i++) {
                found = locale.equalsLanguage(array.get(i));
            }
        }
        return found;
    }

    public static int search(@Nullable ArrayList<CustomLocale> array, @Nullable CustomLocale locale) {
        int index = -1;
        if (array != null && locale != null) {
            // look for a locale that matches perfectly
            for (int i = 0; i < array.size() && index == -1; i++) {
                if (locale.equals(array.get(i))) {
                    index = i;
                }
            }
            // if we don't find anything, we look for a locale for which at least the language matches
            for (int i = 0; i < array.size() && index == -1; i++) {
                if (locale.equalsLanguage(array.get(i))) {
                    index = i;
                }
            }
        }
        return index;
    }

    public Locale getLocale() {
        return locale;
    }

    public static CustomLocale getDefault() {
        return new CustomLocale(Locale.getDefault().getLanguage());
    }

    private void initCacheValues(){
        getDisplayNameWithoutTTS();
        try { getISO3Language(); } catch (MissingResourceException ignored) { }   //magi.214: a cache warm-up, not a check
    }
}
