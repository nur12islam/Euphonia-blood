# Euphonia Resonance 0.4.0

An experimental Android player with a 15-band software EQ written in [Blood](https://github.com/anomalyco/blood). Resonance installs as `com.euphonia.blood.resonance` alongside [Euphonia](https://github.com/nur12islam/Euphonia). It has its own library and settings.

## Download for Android

[**Download Euphonia Resonance 0.4.0 (ARM64 APK)**](https://github.com/nur12islam/Euphonia-blood/raw/refs/heads/main/releases/Euphonia-Resonance-0.4.0-arm64.apk)

This debug-signed preview requires Android 9 or later on an ARM64 device. [View the APK in the repository](releases/Euphonia-Resonance-0.4.0-arm64.apk) or [verify its SHA-256 checksum](releases/SHA256SUMS.txt). The published 0.4 APK uses the same app ID and signing certificate as the 0.3 APK. It can update that installation in place.

## What's in 0.4

The Android interface follows Euphonia’s Feed, Stats and Library layout. It uses Google Sans Flex, Euphonia’s launcher mark and player icons, a floating navigation bar, a compact player and an expanded queue. The interface uses Android Views and has a smaller feature set than the Compose app.

- **Feed** opens Quick picks with mood filters and a recent listening shelf. The starter mix uses Hindi indie songs. The last results for each mood are cached.
- **Search** supports YouTube Music song metadata, pasted YouTube links and local audio. The old iTunes sample feed has been removed. Opening a previously liked sample searches for its title and artist.
- **Stats** shows play starts and listening time on this device. The track, artist and album counts cover the 40 most recent unique tracks.
- **Library** holds liked songs, device audio and recent tracks.

### YouTube playback

Select a result to open the official YouTube IFrame player. The app imposes no 30-second limit. YouTube controls availability, ads, playback and embedding. Keep the player visible. Leaving the player stops embedded playback and reopening it requests the last playback position. If a video cannot be embedded, choose **Open in YouTube**. Search uses YouTube Music’s unofficial WEB_REMIX metadata endpoint, which can change. The player needs an up-to-date Android System WebView.

### Local audio and Blood EQ

1. Open **Library → Device audio** and grant audio access to scan your music.
2. Play a local track and tap **Equalizer**. The profile button also opens settings and the EQ. Select a preset or drag a dot vertically. Your changes are saved in **My preset**.
3. Compare **A · Dry** and **B · EQ**. Choose **Default** for flat gains. The graph includes automatic gain compensation and previews at 48 kHz before local playback.

Blood EQ and synced lyrics are available for local tracks only. YouTube audio stays inside the embedded player. The Android entry point is [MainActivity](android/java/com/euphonia/blood/MainActivity.java). See [asset credits](android/src/main/assets/NOTICE.txt) for attribution.

## How audio moves through the app

Media3 ExoPlayer passes decoded PCM16 to [ResonanceProcessor](android/java/com/euphonia/blood/ResonanceProcessor.java). A JNI bridge calls [resonance.blood](resonance.blood) once per audio block. The processor supports mono and stereo, bypasses unsupported formats, and clears delay state when the decoder flushes. Encoded passthrough and offload paths can skip software processing. This is an in-app effect.

The UI prepares coefficients, preamp and 112 graph values in a single native call per tuning change. The processor rebuilds the plan when the decoder rate differs. Each channel has independent delay lines. A 256-frame crossfade smooths tuning changes. The preamp offsets positive peaks sampled on the graph. A linked sample-peak limiter catches residual overshoots. The graph does not show the limiter or measure headphones.

## Build on Linux x86-64

Use Blood 0.0.28, a JDK 17 or 21 with JAVA_HOME configured, Gradle 8.11.1 on PATH, a host C compiler, unzip, Android SDK platform 35, build tools 35.0.0 and NDK 28.2.13676358. The first run needs network access for dependencies.

```sh
export ANDROID_HOME="$HOME/Android/Sdk"
export ANDROID_NDK_HOME="$ANDROID_HOME/ndk/28.2.13676358"
bash android/build-apk.sh
```

The script runs Blood, host JNI and Media3 JVM tests, builds both ARM64 shared libraries, assembles the non-debuggable preview APK and verifies its signature, packaged libraries and 16 KB alignment. Output is `build/Euphonia-Resonance-0.4.0-arm64.apk` for Android 9 or later. The local Gradle debug keystore signs the preview. Updates require the same signing key.

## Additional checks

To compare all 12 presets with a separate checkout of the original C++ parametric EQ at 44.1 and 48 kHz, set `EUPHONIA_CPP` to its `app/src/main/cpp` directory and run `bash tests/run-host.sh` with g++ installed. The comparison uses the same center frequencies, Q of 1.4 and preamp. Timings include different limiter and dither paths.

After the host build, run the optional offline stress test with the following command.

```sh
java -ea -Dsoak=true -Djava.library.path=build/host -cp build/host com.euphonia.blood.ResonanceTest
```

Before distributing a release, test 44.1 and 48 kHz tracks on ARM64 Android hardware. Check seeking, rapid preset changes, headphone disconnection, and at least 30 minutes of real-time playback for dropouts, CPU use and battery impact.
