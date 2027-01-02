# VoiceFlow

VoiceFlow is offline dictation for Android 13 and later. It records after you tap the microphone, transcribes on your phone when you stop, and writes Gujarati or English in English letters. It has no internet permission, so recordings never leave the phone, and it needs no account or API key.

[![VoiceFlow demo](demo/voiceflow.gif)](demo/voiceflow.mp4)

[Watch the full video](demo/voiceflow.mp4) (37 seconds, no sound). It shows v1.0, the earlier version with a floating microphone and Gemini transcription. Speech input and transcription are simulated in the video, see [how it was recorded](demo/README.md).

**[Download the APK](https://github.com/hetpatel733/voiceflow/releases/latest)** for Android 13 or later. Releases are debug builds. v1.0 is the earlier version and needs a Gemini API key, later releases are VoiceFlow Keyboard as described here.

| Recording language | Example output |
| --- | --- |
| Gujarati | Kem cho? Aaje meeting chhe. |
| English | The meeting is at five. |

Choose **Auto**, **Gujarati** or **English** in the app or on the keyboard. **Auto** is the default. It listens to each recording, works out which of the two languages you spoke, and transcribes it in that language. It picks one language per recording, so stop and start again to change language. For very short phrases, a second or two, choosing the language yourself is more reliable.

## Two versions

| | VoiceFlow Keyboard | VoiceFlow floating microphone |
| --- | --- | --- |
| Use it for | Most phones, and sharing with others | Dictating without leaving your usual keyboard |
| How it inserts text | As a voice keyboard you switch to | Through an Android Accessibility service |
| Payment apps | Accessibility is not used | The service turns itself off when a listed payment app opens |
| App ID | `app.voiceflow.keyboard` | `app.voiceflow` |
| Gradle flavor | `keyboard` (default) | `floating` |

The two versions have different app IDs, so they can be installed side by side. If a payment app objects to the floating version, uninstall it or turn off its Accessibility service.

## Set up VoiceFlow Keyboard

1. Install the APK and open **VoiceFlow Keyboard**.
2. Allow the microphone, then tap **Open keyboard settings** and turn on **VoiceFlow**. Android shows a standard warning for every keyboard you add.
3. In any app, tap a text field, tap the keyboard icon at the bottom of the screen and choose **VoiceFlow**.
4. Leave **Auto** selected or choose a language. Tap the mic and speak. Tap it again to insert the text at the cursor.

VoiceFlow returns to your usual keyboard after it inserts text or closes, so it is selected only while you dictate. To stay on VoiceFlow instead, turn off **Return to my usual keyboard** under **Voice**. VoiceFlow does not record in password fields or while the phone is locked, and it never taps Send.

**Record a note** on **Home** tries dictation inside the app. **Usage** shows dictations, success rate, audio minutes and average processing time.

## Set up the floating microphone

Grant microphone access and enable **VoiceFlow dictation** in Android Accessibility settings. Android may show a "Restricted setting" message for apps installed outside an app store. Then open a text field and tap the floating microphone to start and stop.

Some payment and banking apps refuse to open while an Accessibility service is enabled. When you open one on the list, VoiceFlow turns its service off. If the app still complains, close it and open it again. Change the list under **Voice → Choose payment apps**.

The **VoiceFlow** Quick Settings tile turns the service off before you open a payment app, and back on afterwards. Android normally requires you to turn it on in Accessibility settings, so the tile opens that screen. To let the tile turn it on directly, grant this optional permission once over USB. It allows VoiceFlow to change secure system settings:

```powershell
adb shell pm grant app.voiceflow android.permission.WRITE_SECURE_SETTINGS
```

## Build from source

Open the repository root in an Android Studio version that supports SDK 37. Install Android SDK Platform 37 and Build-Tools 36.0.0 through SDK Manager, and use JDK 17 for Gradle. The repository includes the Gradle wrapper.

The first build downloads about 70 MB of offline speech packs from [TinyASR](https://github.com/dkaraush/tinyasr) and checks them. The TinyASR library is already built in **app/src/main/jniLibs**. Run **native/build.ps1** only to rebuild it, which needs Rust and the Android NDK.

From PowerShell in the checkout:

```powershell
.\gradlew.bat :app:assembleKeyboardDebug :app:testKeyboardDebugUnitTest
adb install -r app/build/outputs/apk/keyboard/debug/app-keyboard-debug.apk
```

For the floating version, use `assembleFloatingDebug`, `testFloatingDebugUnitTest` and **app/build/outputs/apk/floating/debug/app-floating-debug.apk**.

With an emulator connected, run `:app:connectedKeyboardDebugAndroidTest` or `:app:connectedFloatingDebugAndroidTest`. The keyboard tests open Contacts and dictate into a new contact without saving it.

To build a release APK, set `KEYSTORE_PATH`, `STORE_PASSWORD` and `KEY_PASSWORD`, then run `:app:assembleKeyboardRelease`. Keep the same signing key for every update, and keep it out of the repository.
