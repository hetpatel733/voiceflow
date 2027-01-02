# How the demo was recorded

The video shows the unmodified VoiceFlow Keyboard on an Android 13 emulator in airplane mode. The transcription is real: the app listens to the emulator's microphone and writes what it hears, on the device.

Nobody speaks live. Two recordings are played into the emulator's microphone as 16 kHz mono audio, through the `injectAudio` call of the emulator's gRPC service (start the emulator with `-grpc <port>`):

- **Gujarati:** a clip from [Google FLEURS](https://huggingface.co/datasets/google/fleurs), licensed under CC BY 4.0.
- **English:** a Windows text-to-speech voice.

The recording language stays on **Auto** for both. The first part uses the light theme and the second the dark theme.

The 3D phone, captions, large sound bars and floating text were added afterwards. The large bars follow the loudness of the recording being dictated, and the floating text repeats exactly what the app typed.
