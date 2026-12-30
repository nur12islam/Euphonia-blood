# Euphonia-blood

**Euphonia** rebuilt in [**Blood**](https://github.com/anomalyco/blood) (`0.0.28`) for Android (`arm64-v8a`, API 28+, Vulkan 1.1, 16 KB page-aligned ELF).

> Source reference (strictly read-only): [nur12islam/Euphonia](https://github.com/nur12islam/Euphonia)

## What Is Included

| Module | Description |
|---|---|
| [`theme.blood`](theme.blood) | Brand palettes extracted from `Md3SchemeBuilder.kt` (`Teal Lime #C9FB00 / #012226`, `Dark #0C0C0E`, `AMOLED #000000`) |
| [`dsp.blood`](dsp.blood) | Pure-Blood 15-band parametric EQ & RBJ biquad DSP engine (`Peaking`, `LowShelf`, `HighShelf`, `LowPass`, `HighPass`), frequency response calculator, and all 12 curated presets from `EqualizerPreferences.kt` |
| [`model.blood`](model.blood) | Domain models (`Track`, `Playlist`, `Tab`, `RepeatMode`, `EuphoniaState`) and message reducer (`Msg`) |
| [`app_ui.blood`](app_ui.blood) | Native Blood Vulkan UI (`Home`, `Equalizer`, `Library`, `Settings`, transport controls, 15-band EQ bar controls) using the 4 dp spacing rhythm from `DESIGN.md` |
| [`main.blood`](main.blood) | Desktop smoke-test CLI summary entrypoint |
| [`euphonia_tests.blood`](euphonia_tests.blood) | Unit tests for EQ presets, biquad response, theme tokens, and playback state reducer |
| [`android/`](android/) | `ANativeActivity` manifest, adaptive vector icon, Blood C23 Vulkan host sources, and reproducible `build-apk.sh` |

## Prerequisites

- [Blood `0.0.28`](https://github.com/anomalyco/blood) (`blood` on `PATH`)
- Android SDK (`build-tools` 35.0.0, `platforms/android-35`)
- Android NDK `28.2.13676358` (`ANDROID_NDK_HOME`)
- JDK 17+ (`keytool`)

## Build & Test

```sh
# Run unit tests
blood test

# Type-check
blood check

# Run desktop summary
blood run

# Build signed arm64-v8a APK
ANDROID_HOME=/opt/android-sdk ANDROID_NDK_HOME=/opt/android-sdk/ndk/28.2.13676358 bash android/build-apk.sh
```

The signed APK is written to `build/Euphonia-blood-arm64.apk`.

## Architecture Notes

- Uses Blood's `ui` and `ui.android` packages paired with the `ANativeActivity` + Vulkan 1.1 host (`android/host/`).
- Native shared library `lib/arm64-v8a/libeuphonia.so` is compiled for `aarch64-unknown-linux-android28` with `-Wl,-z,max-page-size=16384` for Android 15+ 16 KB page-size compatibility.
- This is an initial native Blood foundation (`v0.1.0`) focusing on extracted theme tokens, core models, 15-band parametric EQ/DSP math, and the Vulkan UI shell. Full streaming backends (InnerTube/Spotify/Apple Music), USB DAC driver, Room DB persistence, and live audio output are planned future milestones.
