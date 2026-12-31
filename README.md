# Euphonia Resonance 0.3.0

An experimental Android player with a 15-band software EQ written in [Blood](https://github.com/anomalyco/blood). Resonance installs as `com.euphonia.blood.resonance` alongside [Euphonia](https://github.com/nur12islam/Euphonia) and earlier Blood builds. It has its own library and settings.

## Download for Android

[**Download Euphonia Resonance 0.3.0 (ARM64 APK, 9.04 MiB)**](https://github.com/nur12islam/Euphonia-blood/raw/refs/heads/main/releases/Euphonia-Resonance-0.3.0-arm64.apk)

This debug-signed preview requires Android 9 or later on an ARM64 device. [View the APK in the repository](releases/Euphonia-Resonance-0.3.0-arm64.apk) or [verify its SHA-256 checksum](releases/SHA256SUMS.txt). The older `Euphonia-blood-arm64.apk` is version 0.2.

## Listen and compare

1. Open **Library → Scan Local Music** and choose a track.
2. Open **Lab**. Choose a preset or drag a dot vertically. Sliders allow adjustments in 0.1 dB steps. Your changes are saved in one **My preset** slot.
3. Switch between **A · Dry** and **B · EQ** while listening. Choose **Default** for flat gains. The display shows the modelled frequency response including automatic gain compensation. Before playback it previews at 48 kHz.

The app retains the search, preview, liked tracks and synced lyrics features. Online results depend on third-party services. Local playback uses MediaStore. The Android entry point is [MainActivity](android/java/com/euphonia/blood/MainActivity.java). Older Vulkan experiments are separate from this APK.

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

The script runs Blood, host JNI and Media3 JVM tests, builds both ARM64 shared libraries, assembles a debug APK and verifies its signature, packaged libraries and 16 KB alignment. Output is `build/Euphonia-Resonance-0.3.0-arm64.apk` for Android 9 or later. The local Gradle debug keystore signs the preview. Updates require the same signing key.

## Additional checks

To compare all 12 presets with a separate checkout of the original C++ parametric EQ at 44.1 and 48 kHz, set `EUPHONIA_CPP` to its `app/src/main/cpp` directory and run `bash tests/run-host.sh` with g++ installed. The comparison uses the same center frequencies, Q of 1.4 and preamp. Timings include different limiter and dither paths.

After the host build, run the optional offline stress test with the following command.

```sh
java -ea -Dsoak=true -Djava.library.path=build/host -cp build/host com.euphonia.blood.ResonanceTest
```

Before distributing a release, test 44.1 and 48 kHz tracks on ARM64 Android hardware. Check seeking, rapid preset changes, headphone disconnection, and at least 30 minutes of real-time playback for dropouts, CPU use and battery impact.
