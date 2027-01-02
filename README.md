# VoiceFlow

VoiceFlow is a keyboard companion for Android 13 and later. It records after you tap the floating microphone, uses Gemini Transcribe when you stop, and writes Gujarati or Hindi in English letters. You can keep your existing keyboard, including Gboard.

[![VoiceFlow demo](demo/voiceflow.gif)](demo/voiceflow.mp4)

[Watch the full video](demo/voiceflow.mp4) (37 seconds, no sound). Speech input and transcription are simulated in the video, see [how it was recorded](demo/README.md).

**[Download the APK](https://github.com/hetpatel733/voiceflow/releases/latest)** for Android 13 or later. It is a debug build, and you need your own Gemini API key.

| Recording language | Example output |
| --- | --- |
| Gujarati | Kem cho? Aaje meeting chhe. |
| Hindi | Aap kaise hain? Aaj meeting hai. |

## Set up and dictate

1. Install a debug APK you built or received. On first launch, grant microphone access and enable **VoiceFlow dictation** in Android Accessibility settings. Accessibility access lets VoiceFlow find the focused editor and insert text at the cursor.
2. Open **API → Open protected key editor → + Add API key**. Add a Gemini API key from [Google AI Studio](https://aistudio.google.com/api-keys), label it **Free** or **Paid**, and save it. The app stores these keys in encrypted local storage.
3. Choose **Gujarati** or **Hindi** on **Home**. Use **Record a note** to try it in VoiceFlow, or open an editable text field in another app so your keyboard appears.
4. Tap the floating microphone to record. The icon turns into a red stop button. Tap again to stop and insert the result. If insertion is unavailable, open VoiceFlow to copy the transcript manually. VoiceFlow never taps Send.

Recording audio goes to Google Gemini after you stop. The app converts the transcript to English letters on your phone. Dictation requires internet access. Password fields and apps that restrict text insertion may limit where the floating microphone works. The key editor is hidden in streamed or captured previews.

## API key order and cost controls

- Add multiple keys and enable or disable each one in the protected editor. VoiceFlow tries enabled free keys in the order you added them, then eligible paid keys.
- A key that fails with a credential, quota, or temporary service error pauses for five minutes, or longer if Gemini asks. Existing keys from an older installed version are carried over.
- Paid requests require **Automatic paid fallback**, a nonzero **Paise per attempt** estimate, and sufficient room under **Monthly limit in paise**. Save those settings after changing them. The app reserves the estimate for each paid attempt. The local limit is an estimate, so check actual charges in Google Cloud Billing.
- Gemini rate limits are per Google project. Multiple keys in the same project share its quota. See [Gemini rate limits](https://ai.google.dev/gemini-api/docs/rate-limits).

**Usage** shows dictations, success rate, audio minutes, and estimated paid spend. Select **Today** or **This month**. Open **Diagnostics** for details.

## Build from source

Open the repository root in an Android Studio version that supports SDK 37. Install Android SDK Platform 37 and Build-Tools 36.0.0 through SDK Manager, and use JDK 17 for Gradle. The repository includes the Gradle wrapper. API keys are entered in the app and are never needed to compile.

From PowerShell in the checkout:

```powershell
.\gradlew.bat :app:assembleDebug :app:testDebugUnitTest
```

The debug APK is written to **app/build/outputs/apk/debug/app-debug.apk**. To install it over USB without opening Android Studio, enable USB debugging, connect your phone, and run these commands with Android Platform-Tools on your PATH:

```powershell
adb devices
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

Keep the same signing key when updating an existing installation. With an Android device or emulator connected, run **gradlew :app:connectedDebugAndroidTest** to check the dashboard and encrypted settings on Android.
