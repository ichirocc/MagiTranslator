# MagiTranslator Privacy Policy

[日本語](Privacy_Policy_MagiTranslator_ja.md)

> This describes what the source code (`ichirocc/MagiTranslator`) does as of 2026-12-29. The Japanese version is the original; if the two differ, the Japanese version applies.

Last updated: 2026-12-29

## 1. About this policy

This policy explains the information that the Android app "MagiTranslator" (the "App") handles.
The App is based on RTranslator, an open-source translation app by Luca Martino, and is modified and distributed by the MagiTranslator developer.
Please send questions about the App to the operator below, not to the author of RTranslator.

## 2. Operator (responsible for the handling of personal information)

- Name: MagiTranslator developer
- Contact: https://github.com/ichirocc/MagiTranslator/issues

## 3. Information the operator receives

**The operator receives no information about the users of the App.**
The App has no server of the operator, and it uses nothing for usage analysis, advertising or crash reports (such as Crashlytics).
Google's ML Kit, which reads the text of photos, has a part that sends usage figures to Google. That part has been taken out of the App.

## 4. Information handled on the device

The App handles the following information only on the user's device. Speech recognition and translation are done by models on the device (Parakeet, PLaMo and others) and by functions built into the device (Android's on-device speech recognition, Gemini Nano / AICore). Nothing is sent to the internet for them.

| Information | Used for | Kept |
|---|---|---|
| Sound from the microphone | Speech recognition | Not saved while the screen is on. Only while the screen is off, sound waiting to be recognized is saved for a short time, encrypted (see "While the screen is off" below). Otherwise see "Only when turned on in the settings" below |
| Recognized text and translations | Shown on the screen, and used as context for the next translation | Conversation screen: by default only in memory, while the App is in use. Only while the screen is off, also saved for a short time, encrypted (see "While the screen is off" below) |
| Sentences translated on the text screen, and their translations | Showing the history | The newest 30 are saved on the device (in the App's data). They can be deleted on the history screen, one by one or all at once |
| Text and translations of conversations, and translations of photos (only with the trial setting "New conversation screen" on) | Showing the history | Saved on the device, encrypted (in the App's data). Not deleted by itself, also not when the setting is turned off. It can be deleted as a whole on the history screen |
| Photos taken for camera translation, and copies of images that were chosen, pasted or sent from another app (the original images are left as they are) | Reading the Japanese text of the photo (ML Kit, on the device) | Kept for a short time in the App's cache and deleted after reading. If the App is left before the reading ends, they are deleted when the text screen is opened next or when the next photo is taken |
| Settings, user dictionaries (terms, phrases, words to prefer in speech recognition), name hints | Running the App | Saved on the device (in the App's data) |
| The App's activity record (log) and the record of the last crash | Looking into problems | Saved on the device. By default it contains no text of conversations |

While the screen is off:

When the device's screen turns off with the conversation screen open, the sound waiting to be recognized (at most one hour of speech) and the text of the conversation are saved, encrypted, in the App's data, so that the conversation can go on if the App crashes or is ended by the device. The encryption key is protected by the device's Android Keystore. Nothing is sent outside the device. The sound may contain the voices of people nearby.

- Sound is deleted soon after it has been recognized.
- When the screen turns on, or the user ends the conversation, all of it is deleted.
- If the App was ended in the middle, it is read back and deleted when the conversation screen is opened next. Until then it stays on the device.
- Anything older than 24 hours is not read back, and is deleted when the App is opened next.

Only when turned on in the settings (both are off by default):

- "認識した音声（元の発話）を保存" (save the recognized speech): saves the sound of the recognized parts in the device's "Download/MagiTranslator" folder (the newest 500 files, 20 MB in total at most). File apps and a connected computer can see them, so please delete them when they are no longer needed.
- "ログに会話の文章を出す" (write conversations to the log): keeps the recognized and translated text in the log and in a conversation file (in the App's data, about 1 MB at most).

The App is excluded from the device's backup (`allowBackup=false`).
Information in the App's data is removed when the App's data is cleared or the App is uninstalled. Sound files in "Download/MagiTranslator" are not removed by uninstalling, so please delete them yourself.

## 5. Information sent outside the device

### 5.1 Downloading models (GitHub, Hugging Face)

The models for translation and speech recognition are downloaded at the first start and on the model management screen, from releases on GitHub (`github.com`) and from Hugging Face (`huggingface.co`).
As with any web access, these services then receive the user's IP address and similar information.
They handle it under their own privacy policies. The operator does not receive it.

The App also connects to GitHub in the cases below. What is sent is again the IP address and similar information; conversations and photos are not sent.

- When it looks for and installs a newer version (once a day on an unmetered network such as Wi-Fi, if the setting "Update by itself" is on. It is on by default and can be turned off in the settings, in the row with the version)
- When "Check for a newer version" is tapped in the settings
- When the user enters a GitHub address to load a dictionary or a similar file

### 5.2 Reading aloud

The present version does not read translations aloud, and gives no text to the device's text-to-speech engine.

### 5.3 When the user shares something

The log (and the text of conversations, if that setting is on) is handed to an app the user chooses, such as a mail app, only when the user taps "Share" on the log screen in the settings. The App never sends it by itself.

## 6. Permissions

| Permission | Used for |
|---|---|
| Microphone | Speech recognition |
| Camera | Taking a photo for camera translation |
| Notifications | Showing that a download or the voice mode is running |
| Internet | Downloading models, loading dictionaries and similar files, checking for and downloading a newer version |
| Installing apps | Installing a newer version of the App itself (never another app) |

To offer corrections of misread characters, a copy of the photo may be held in the App's memory for a short time (it is not left in a file and is not sent outside the device). The corrections are looked for by Gemini Nano on the device.

The camera permission is used only to take a photo for camera translation (Android also asks for it when the device's camera app takes the photo). With the setting "Advice while taking a photo" on, what the App's own camera screen shows is looked at on the device only, to say when it is tilted and the like; those images are not kept. The App receives only the saved images that the user chooses, pastes or sends from another app, and does not use the photo permission.
The App does not use the Bluetooth and location permissions.

## 7. Changes to this policy

When the contents change, this page and the date of the last update are changed.

## 8. Contact

Please write to https://github.com/ichirocc/MagiTranslator/issues
