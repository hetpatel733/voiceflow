# VoiceFlow

VoiceFlow is an offline voice keyboard for Android 13 and later. Switch to it in any app, tap the microphone and speak. It writes what you said at the cursor, in English letters, whether you spoke Gujarati or English.

[![VoiceFlow demo](demo/voiceflow.gif)](demo/voiceflow.mp4)

[Watch the full video](demo/voiceflow.mp4) (49 seconds, no sound). It shows the real app in airplane mode, transcribing recorded speech on the device. See [how it was recorded](demo/README.md).

![VoiceFlow Home, recording screen, keyboard while listening, and keyboard in dark mode](docs/screens.png)

Screenshots from an emulator, with simulated sound levels.

- **Offline.** Speech is transcribed on the phone. The app has no internet permission, so recordings never leave it, and it needs no account or API key.
- **Understands which language you spoke.** Choose **Auto**, **Gujarati** or **English** on the keyboard or in the app.
- **No Accessibility access.** It is a normal Android keyboard, and it hands over to your usual keyboard after inserting text.
- **Minimal.** Black and white, in light or dark to match your phone. Sound bars follow your voice while it listens.

| You speak | VoiceFlow writes |
| --- | --- |
| Gujarati | Kem cho? Aaje meeting chhe. |
| English | The meeting is at five. |

**Auto** is the default. It works out the language of each recording, one language per recording, so stop and start again to change language. For very short phrases, a second or two, choosing the language yourself is more reliable.

## Get the app

**[Download the APK](https://github.com/hetpatel733/voiceflow/releases/latest)** for Android 13 or later, or [build it from source](#build-from-source). If Android says the app was not installed, uninstall the older VoiceFlow Keyboard first, because it may be signed with a different key.

Release v1.0 is the earlier version, with a floating microphone and Gemini. It needs a Gemini API key.

## Set up the keyboard

1. Install the app and open **VoiceFlow Keyboard**.
2. Allow the microphone, then tap **Open keyboard settings** and turn on **VoiceFlow**. Android shows a standard warning for every keyboard you add.
3. In any app, tap a text field, tap the keyboard icon at the bottom of the screen and choose **VoiceFlow**.
4. Leave **Auto** selected or choose a language. Tap the mic and speak. Tap it again to insert the text at the cursor.

VoiceFlow returns to your usual keyboard after it inserts text or closes, so it is selected only while you dictate. To stay on VoiceFlow instead, turn off **Return to my usual keyboard** under **Voice**. VoiceFlow does not record in password fields or while the phone is locked, and it never taps Send.

**Record a note** on **Home** tries dictation inside the app. **Usage** shows dictations, success rate, audio minutes and average processing time.

## Floating microphone version

The repository also builds a second version, for dictating without leaving your usual keyboard. It shows a floating microphone over other apps and inserts text through an Android Accessibility service. Choose the keyboard for most phones, and for sharing with others.

| | Keyboard | Floating microphone |
| --- | --- | --- |
| App ID | `app.voiceflow.keyboard` | `app.voiceflow` |
| Gradle flavor | `keyboard` (default) | `floating` |
| Payment apps | Accessibility is not used | The service turns itself off when a listed payment app opens |

The app IDs differ, so both can be installed side by side. If a payment app objects to the floating version, uninstall it or turn off its Accessibility service.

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

Pushing a tag such as `v2.1` runs the unit tests and publishes a debug APK of the keyboard as a GitHub release. Replace it with a release APK built with the same signing key as v2.0, so that people can update without uninstalling.

## Credits

Speech recognition uses [TinyASR](https://github.com/dkaraush/tinyasr). Icons are from [Material Symbols](https://github.com/google/material-design-icons), under the Apache License 2.0. The Gujarati voice in the demo video is from [Google FLEURS](https://huggingface.co/datasets/google/fleurs), under CC BY 4.0.
