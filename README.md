![Mumble on three Android phones](docs/images/hero.png)

# Mumble

**Say it messy. Read it sharp.** Mumble is a voice dictation app for Android that turns the way you talk into text you can send. It runs entirely on your phone.

You say:

> Um, so let’s move the design review to Thursday, no, Friday at 10, and, uh, I still need to send the new sketches before then.

You get:

> Let’s move the design review to Friday at 10. I still need to send the new sketches before then.

No account, no subscription, no server. Turn on airplane mode and it works just the same.

[![Build](https://github.com/Chandru03/mumble/actions/workflows/build.yml/badge.svg)](https://github.com/Chandru03/mumble/actions/workflows/build.yml)
[![License: Apache 2.0](https://img.shields.io/badge/license-Apache%202.0-4A90D9.svg)](LICENSE)

## What it does

- **Live words.** Text appears while you speak, in English and Lithuanian. It tells the two apart by itself.
- **Clean-up as you go.** Fillers go, self-corrections are followed, punctuation is added. Finished sentences are tidied while you're still talking, so there's little left to wait for when you stop.
- **Five styles.** Clean, Key points, Formal, Short and Long. Switch after the fact without recording again.
- **Voice Edit.** Say "make it friendlier" or "turn this into a list" and the text changes.
- **Your vocabulary.** Teach it names and terms, with the ways they get misheard.
- **Works from anywhere.** A Quick Settings tile, "Edit with Mumble" when you select text in other apps, automatic copy, and optional auto-paste into the field you came from.
- **Keeps recording with the screen off.** The notification shows a timer and a Stop button, never what you said.
- **History and stats.** Search everything you've dictated and see how much typing it saved you.
- **Made for foldables too.** One column when folded, two panes when open.

| Live words | Clean text | Key points |
|:-:|:-:|:-:|
| ![Recording, with the words appearing on screen](docs/images/screens/listening-dark.png) | ![The finished, tidied text](docs/images/screens/result.png) | ![The same kind of note as bullet points](docs/images/screens/key-points.png) |
| **Voice Edit** | **History** | **Stats** |
| ![Text changed by a spoken instruction](docs/images/screens/voice-edit.png) | ![Earlier dictations with search](docs/images/screens/history.png) | ![Time saved, words and speed](docs/images/screens/stats.png) |

The screenshots show demo notes.

## Build it

There's no ready-made APK yet, so you build Mumble yourself. You need:

- an Android 12 or newer phone with a 64-bit ARM processor, and about 4.5 GB free
- JDK 17 or newer and the Android SDK (Android Studio brings both)
- a cable or wireless debugging, with [USB debugging](https://developer.android.com/studio/debug/dev-options) turned on

```bash
git clone https://github.com/Chandru03/mumble.git
cd mumble
./gradlew :app:installRelease     # build and install
./scripts/get-models.sh           # download the models and copy them to the phone
```

The first build also downloads the [sherpa-onnx](https://github.com/k2-fsa/sherpa-onnx) library and checks it. On Windows, run the script from Git Bash or WSL.

### The models

Models aren't part of the app or this repository. The script gets all three, or only the ones you name, such as `./scripts/get-models.sh gemma english`.

| Model | Job | Size |
|---|---|---|
| [Gemma 4 E2B](https://huggingface.co/litert-community/gemma-4-E2B-it-litert-lm) | Clean-up, styles and Voice Edit. Required. | 2.5 GB |
| [Parakeet Ultra](https://huggingface.co/moondream/parakeet-ultra) | English speech to text, and telling the languages apart | 0.7 GB |
| [Kmynas v4](https://huggingface.co/kristijonas/kmynas-parakeet-lt-v4) | Lithuanian speech to text | 1.0 GB |

Without the speech models Gemma does the listening as well, which is slower and less accurate. You can also add Gemma without a computer: download the `.litertlm` file on the phone, then open Settings, On-device model, Choose file.

To sign a build with your own key, put `storeFile`, `storePassword`, `keyAlias` and `keyPassword` in a `keystore.properties` file in the project folder. Without it, builds use your computer's debug key.

## How it works

```mermaid
flowchart LR
    mic[Microphone] --> cut[Cut at pauses]
    cut --> ears["Speech to text<br/>Parakeet, CPU"]
    ears --> live[Live words]
    ears --> writer["Clean-up<br/>Gemma 4, GPU"]
    vocab[Vocabulary] --> writer
    writer --> text[Finished text]
    text --> out[Copy, paste, history]
```

1. Audio is cut at natural pauses, and the unfinished sentence is re-read several times a second so words show up quickly.
2. Once a few sentences are settled, Gemma starts cleaning them up in the background while you keep talking.
3. When you stop, only the last bit is left to do.

| Folder in `app/src/main/java/com/mumble/app` | What's in it |
|---|---|
| `audio/` | Microphones and cutting speech at pauses |
| `speech/` | Speech to text with sherpa-onnx |
| `dictation/` | The recording itself, live transcript, live clean-up and the notification |
| `llm/` | Gemma through LiteRT-LM, the prompts, and the optional Gemini client |
| `text/` | Fillers, vocabulary, splitting long text |
| `data/` | Room database and settings |
| `triggers/` | Quick Settings tile, text selection menu, auto-paste |
| `ui/` | Jetpack Compose screens |

Kotlin, Jetpack Compose with Material 3, coroutines, Room, DataStore, [LiteRT-LM](https://github.com/google-ai-edge/LiteRT-LM) and [sherpa-onnx](https://github.com/k2-fsa/sherpa-onnx).

## Privacy

Audio never leaves the phone. Text only does if you add your own Gemini API key and turn on cloud rewrites, which are off by default. There are no analytics. [PRIVACY.md](PRIVACY.md) has the details, including every permission.

## Good to know

- Tested on a Samsung Galaxy Z Fold 8 and an Android emulator. Reports from other phones are very welcome.
- Only English and Lithuanian are supported.
- Speech recognition and clean-up make mistakes. A correction inside a question ("Thursday, no, Friday at ten?") can slip through, for example. Read important text before you send it.
- On Samsung phones, One UI decides which apps may use the lock screen pill. Where it isn't allowed, you get a normal notification.

## Contributing

Bug reports, ideas and pull requests are welcome. Start with [CONTRIBUTING.md](CONTRIBUTING.md). For security problems, see [SECURITY.md](SECURITY.md).

## Licence

Mumble's code is under the [Apache License 2.0](LICENSE). Libraries, fonts, icons and models have their own licences, listed in [licenses](licenses). The Mumble and Salt Lab names and logos aren't included.

Not related to the [Mumble](https://www.mumble.info) voice chat project.

Made by [Salt Lab](https://www.saltlab.app). Small apps. Sharp purpose.
