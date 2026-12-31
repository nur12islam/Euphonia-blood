package com.euphonia.blood;
import java.nio.ByteBuffer;

/**
 * Direct JNI gateway into the native Blood engine (libeuphonia_core.so).
 * All palette tokens, 15-band RBJ biquad EQ math, presets, and LRC
 * timestamp parsing/sync execute natively inside compiled Blood code.
 */
public final class BloodBridge {
    static {
        System.loadLibrary("euphonia_core");
        System.loadLibrary("euphonia_jni");
    }

    public static final String[] PRESET_NAMES = {
        "Default",
        "Studio Master",
        "Acoustic",
        "Vocal Clarity",
        "Classical",
        "Jazz",
        "Rock",
        "Pop",
        "Treble Air",
        "Deep Bass Clean",
        "Electronic",
        "R&B"
    };

    public static final String[] THEME_NAMES = {
        "Teal Lime",
        "Dark",
        "AMOLED"
    };

    static native boolean prepare(double[] gains, int rate, boolean enabled, ByteBuffer plan);
    static native boolean process(ByteBuffer plan, ByteBuffer state, ByteBuffer pcm, int bytes, int channels);

    public static native int themePrimary(int variant);
    public static native int themeBackground(int variant);
    public static native int themeSurface(int variant);
    public static native int themeSurfaceHigh(int variant);
    public static native int themeSecondary(int variant);

    public static native int presetCount();
    public static native int bandCount();
    public static native int bandFreqHz(int index);
    public static native double presetGainDb(int preset, int band);
    public static native double clampGainDb(double db);
    public static native double presetResponseDb(int preset, double preampDb, double sampleRate, double freqHz);
    public static native double customResponseDb(double[] gainsDb, double preampDb, double sampleRate, double freqHz);

    public static native long lrcTimestampMs(String line);
    public static native int lrcActiveIndex(long[] timestampsMs, long positionMs);

    public static String bandLabel(int hz) {
        if (hz >= 1000) return (hz % 1000 == 0 ? String.valueOf(hz / 1000) : String.valueOf(hz / 1000.0)) + "k";
        return String.valueOf(hz);
    }

    private BloodBridge() {}
}
