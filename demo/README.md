# Demo of v1.0

The video shows v1.0, the earlier version with a floating microphone and Gemini. The app is now an offline voice keyboard, see the [main README](../README.md). To repeat the steps below, check out the `v1.0` tag first.

It shows the real app on an Android 13 emulator. Speech input and the Gemini reply are simulated, because the emulator has no microphone input and no API key was used. Converting the Gujarati and Hindi text to English letters, and inserting it into the other app, is the real code.

`demo-build.patch` is for recording only. It points the app at `mock-server.mjs` over plain HTTP and skips the silence check. Never ship a build with it applied.

```bash
git apply demo/demo-build.patch
./gradlew :app:assembleDebug
node demo/mock-server.mjs
git apply -R demo/demo-build.patch
```
