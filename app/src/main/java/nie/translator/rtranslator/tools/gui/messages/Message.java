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

package nie.translator.rtranslator.tools.gui.messages;

import android.content.Context;
import android.os.Parcel;
import android.os.Parcelable;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

/**
 * The text of one message shown in a conversation list: the translation (text) and, when there is one, the
 * text it was translated from. It used to be the Bluetooth packet of the two-phone conversation mode (with a
 * sender, a receiver and a header); that mode was removed, and only the text is left.
 */
public class Message implements Parcelable {
    private String text;
    @Nullable
    private String textToTranslate;

    /** @param context unused, kept so that the callers read as before */
    public Message(Context context, @NonNull String text) {
        this.text = text;
    }

    /** @param context unused, kept so that the callers read as before */
    public Message(@Nullable String textToTranslate, Context context, @NonNull String text) {
        this.textToTranslate = textToTranslate;
        this.text = text;
    }

    public String getText() {
        return text;
    }

    public void setText(String text) {
        this.text = text;
    }

    @Nullable
    public String getTextToTranslate() {
        return textToTranslate;
    }

    public void setTextToTranslate(@Nullable String textToTranslate) {
        this.textToTranslate = textToTranslate;
    }

    //parcel implementation
    public static final Creator<Message> CREATOR = new Creator<Message>() {
        @Override
        public Message createFromParcel(Parcel in) {
            return new Message(in);
        }

        @Override
        public Message[] newArray(int size) {
            return new Message[size];
        }
    };

    private Message(Parcel in) {
        text = in.readString();
        textToTranslate = in.readString();
    }

    @Override
    public int describeContents() {
        return 0;
    }

    @Override
    public void writeToParcel(Parcel parcel, int i) {
        parcel.writeString(text);
        parcel.writeString(textToTranslate);
    }
}
