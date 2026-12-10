# MUTE MUSIC — Voice Isolation Engine 0.3.0

Native Android test build for the HONOR X6c / Android 15.

## What is new in 0.3.0
- Integrates the streaming DeepFilterNet3 model as optimized native C++.
- Processes 48 kHz mono audio in 512-sample frames (10.67 ms per frame).
- Plays the filtered speech through Android's accessibility audio usage.
- Mutes the original media stream only after non-silent captured audio is detected.
- If the source app blocks playback capture or Android refuses stream mute, the original audio is left alone.
- Optional WAV export saves the filtered output under the app's external Music folder.

## Important limitations
DeepFilterNet3 is a speech-enhancement / voice-isolation model. It reduces music and background noise while preserving speech, but it is not a perfect multi-stem separator and cannot guarantee 100% music removal, especially when loud music overlaps speech.
Android playback capture only receives audio from apps that permit capture. Apps may opt out; those apps will produce silence to this capture path. In that case MUTE MUSIC does not mute the original stream.
The output-stream muting behavior can vary by Android vendor. This build needs real-device validation on the HONOR X6c / MagicOS before being treated as reliable.

## Build
The GitHub Actions workflow downloads the pinned DeepFilterNet3 weights, verifies the Git blob SHA, builds the C++ engine with NDK 27.2.12479018 / CMake 3.22.1, and compiles a debug APK with Java 17 / Gradle 8.9.

To build locally:
1. Install JDK 17, Android SDK Platform 35, NDK 27.2.12479018 and CMake 3.22.1.
2. Run `bash scripts/download-model.sh`.
3. Run `gradle :app:assembleDebug`.

## Device test
1. Install MUTE MUSIC and tap **ابدأ فصل الموسيقى**.
2. Approve Android's screen/audio-capture prompt.
3. Play speech with background music in another app.
4. Watch the input/output meter and the inference time.
5. Tap Stop to restore the original media stream.

The APK is a debug build. GitHub Actions creates a temporary debug signing key per runner, so uninstall an older debug build before installing a later debug build if Android reports a signature conflict.

## Third-party notices
The native DeepFilterNet3 streaming port and optimized weights are adapted from Poise for Android (MIT license). See `LICENSES/POISE-MIT-LICENSE.txt` and `LICENSES/DEEPFILTERNET-MIT-LICENSE.txt`.
The model weights are pinned to Poise commit `2014cd0d06b2effa24b1ab1c95013f785f38dc80` and verified by Git blob SHA `aedd58e2c18895b0eb5a22df8b5052b40ad85770`.
