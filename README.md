# MUTE MUSIC — Native Android Engine v0.2.0

This is a native Android project for testing Android playback audio capture on the HONOR X6c / Android 15.

## What this build does
- Requests Android's runtime microphone permission and MediaProjection capture consent.
- Starts a foreground mediaProjection service.
- Captures only eligible playback usages exposed by Android's AudioPlaybackCapture API.
- Displays a live RMS level meter.
- Optionally writes a local stereo PCM16 WAV sample (disabled by default).

## What it does NOT do yet
- No music/speech neural separation model is included.
- It does not mute or replace the original audio from another app.
- TikTok, Facebook, Instagram, DRM-protected, or other apps may block capture.
- System-wide audio replacement requires a separate privileged/OEM-dependent audio routing implementation.

## Build
The GitHub Actions workflow builds a debug APK using Java 17, Android SDK Platform 35, Build Tools 35.0.0, and Gradle 8.9.
Open Actions → Build MUTE MUSIC APK → Run workflow. Download the `MUTE-MUSIC-debug-APK` artifact, extract it, and install `app-debug.apk`.

This is a test APK, signed with the build runner's debug key. It has not yet been tested on the HONOR X6c. A passing build proves compilation/package integrity, not successful playback capture on every app.

## Test on device
1. Install the APK.
2. Tap start and approve Android's capture prompt.
3. Play audio in another app which permits playback capture.
4. Observe the meter; optionally enable WAV recording to save a sample locally.
5. Stop capture when finished.

## Next milestones
1. Test playback capture against target apps on the real device.
2. Integrate a low-latency on-device speech/music separation model such as GTCRN/ONNX Runtime.
3. Evaluate Shizuku/AOSP audio loopback only after validating compatibility with the specific MagicOS build.
4. Measure latency, CPU, temperature, memory and battery before enabling continuous processing.
