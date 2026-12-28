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

package nie.translator.rtranslator.tools.gui.messages;

import android.os.Parcel;
import android.os.Parcelable;

import nie.translator.rtranslator.tools.CustomLocale;

public class GuiMessage implements Parcelable {
    private Message message;
    private boolean isMine;
    private boolean isFinal;
    private long messageID = -1;
    private long time = System.currentTimeMillis();   //magi.302: when the message was made, shown under the bubble
    private CustomLocale sourceLanguage;    //the language of the original transcription (message -> textToTranslate)
    private CustomLocale contentLanguage;   //the language of the message translated (message -> data)
    /** magi.414 (setting instantRow): an ordinary row */
    public static final int STATE_NORMAL = 0;
    /** magi.414: a voice is being heard, nothing is recognised yet (the row says "listening") */
    public static final int STATE_LISTENING = 1;
    /** magi.414: the row shows text heard ahead of the end of speech, not confirmed */
    public static final int STATE_HEARD = 2;
    private int state = STATE_NORMAL;
    /** magi.414: who speaks is not known yet (automatic mode): the row is shown in the middle */
    private boolean sideUnknown = false;
    /** the row's colour is its language's (setting speakerColors off, a typed or photographed text) */
    public static final int BY_LANGUAGE = -1;
    /** setting speakerColors: the number of the person who spoke (VoicePeople), 0 when not known */
    private int person = BY_LANGUAGE;


    public GuiMessage(Message message, CustomLocale sourceLanguage, CustomLocale contentLanguage, boolean isMine, boolean isFinal) {
        this.message=message;
        this.isMine = isMine;
        this.isFinal = isFinal;
        this.sourceLanguage = sourceLanguage;
        this.contentLanguage = contentLanguage;
    }

    public GuiMessage(Message message, CustomLocale sourceLanguage, CustomLocale contentLanguage, long messageID, boolean isMine, boolean isFinal) {
        this.message=message;
        this.messageID = messageID;
        this.isMine = isMine;
        this.isFinal = isFinal;
        this.sourceLanguage = sourceLanguage;
        this.contentLanguage = contentLanguage;
    }

    public Message getMessage() {
        return message;
    }

    public void setMessage(Message message) {
        this.message = message;
    }

    public boolean isMine() {
        return isMine;
    }

    public void setMine(boolean mine) {
        isMine = mine;
    }

    public boolean isFinal() {
        return isFinal;
    }

    public void setFinal(boolean aFinal) {
        isFinal = aFinal;
    }

    /*@Override
    public boolean equals(@Nullable Object obj) {
        if(obj instanceof GuiMessage && messageID != -1 && ((GuiMessage) obj).messageID != -1){
            return messageID == ((GuiMessage) obj).messageID;
        }
        return super.equals(obj);
    }*/

    //parcel implementation
    public static final Creator<GuiMessage> CREATOR = new Creator<GuiMessage>() {   // this attribute may create problems with the one of ConversationMessage
        @Override
        public GuiMessage createFromParcel(Parcel in) {
            return new GuiMessage(in);
        }

        @Override
        public GuiMessage[] newArray(int size) {
            return new GuiMessage[size];
        }
    };

    private GuiMessage(Parcel in) {
        message = in.readParcelable(Message.class.getClassLoader(), Message.class);
        messageID = in.readLong();
        isMine = in.readByte() != 0;
        isFinal = in.readByte() != 0;
        sourceLanguage = in.readSerializable(CustomLocale.class.getClassLoader(), CustomLocale.class);
        contentLanguage = in.readSerializable(CustomLocale.class.getClassLoader(), CustomLocale.class);
        time = in.readLong();
        state = in.readInt();
        sideUnknown = in.readByte() != 0;
        person = in.readInt();
    }

    @Override
    public int describeContents() {
        return 0;
    }

    @Override
    public void writeToParcel(Parcel parcel, int i) {
        parcel.writeParcelable(message, i);
        parcel.writeLong(messageID);
        parcel.writeByte((byte) (isMine ? 1 : 0));
        parcel.writeByte((byte) (isFinal ? 1 : 0));
        parcel.writeSerializable(sourceLanguage);
        parcel.writeSerializable(contentLanguage);
        parcel.writeLong(time);
        parcel.writeInt(state);
        parcel.writeByte((byte) (sideUnknown ? 1 : 0));
        parcel.writeInt(person);
    }

    /** magi.414: STATE_NORMAL, STATE_LISTENING or STATE_HEARD */
    public int getState() {
        return state;
    }

    /** magi.414: a row of the instant display (listening, or text heard ahead); sideUnknown: shown in the middle */
    public GuiMessage asInstant(int state, boolean sideUnknown) {
        this.state = state;
        this.sideUnknown = sideUnknown;
        return this;
    }

    public boolean isSideUnknown() {
        return sideUnknown;
    }

    public int getPerson() {
        return person;
    }

    public GuiMessage saidBy(int person) {
        this.person = person;
        return this;
    }

    /** a row read back after the app had ended: the time it was made then */
    public GuiMessage madeAt(long time) {
        this.time = time;
        return this;
    }

    public long getTime() {
        return time;
    }

    public long getMessageID() {
        return messageID;
    }

    public void setMessageID(long messageID) {
        this.messageID = messageID;
    }

    public CustomLocale getSourceLanguage() {
        return sourceLanguage;
    }

    public CustomLocale getContentLanguage() {
        return contentLanguage;
    }
}
