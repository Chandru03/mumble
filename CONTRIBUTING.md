# Contributing to Mumble

Thanks for helping. Bug reports, ideas and code are all welcome. For anything bigger than a small fix, please open an issue first so we can agree on the approach before you put time into it.

## Getting set up

Follow [Build it](README.md#build-it) in the README. You need a 64-bit ARM phone, or an emulator on an ARM computer such as an Apple silicon Mac.

## Tests

```bash
./gradlew :app:testDebugUnitTest
```

These cover text, audio cutting and the live transcript, and don't need a phone. CI runs them on every pull request.

The tests in `app/src/androidTest` run real audio through the real models. They need a phone with the models installed and your own 16 kHz mono clips in `files/test_audio`, as described at the top of `PipelineTest.kt`:

```bash
./gradlew :app:installDebug :app:installDebugAndroidTest
adb shell am instrument -w com.mumble.app.test/androidx.test.runner.AndroidJUnitRunner
```

Don't use Gradle's `connectedAndroidTest`. It uninstalls the app when it finishes, and gigabytes of models go with it.

### Dictating without a microphone

Debug builds play `files/test_audio/mic.wav` (16 kHz mono) in place of the microphone if it exists. You can try the whole app hands-free and give it the same input every time.

## What to keep in mind

- **Offline by default.** Audio never leaves the phone, and nothing else does unless the user turned on cloud rewrites with their own key. No analytics and no crash reporters.
- **Speed matters.** Live words should keep up with speech. If you change `dictation/`, `speech/` or `audio/`, say in the pull request how it behaves on a real phone.
- **Faithful text.** Clean-up may remove fillers and follow self-corrections, but it must never add facts. After changing `Prompts.kt`, run `PipelineTest` several times, because the model's answers vary.
- **Small and plain.** Match the code around you, use comments for the why, and avoid new dependencies unless they earn their place.
- **Licences.** Add any new library, model, font or icon to `licenses/`.

By contributing you agree that your work is released under the [Apache License 2.0](LICENSE), and to follow the [Code of Conduct](CODE_OF_CONDUCT.md).
