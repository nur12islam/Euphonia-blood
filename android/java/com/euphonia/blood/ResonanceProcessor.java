package com.euphonia.blood;

import androidx.media3.common.C;
import androidx.media3.common.audio.BaseAudioProcessor;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/** One instance per player. Only the playback thread touches the delay lines. */
final class ResonanceProcessor extends BaseAudioProcessor {
    static final class Plan {
        final int rate;
        final boolean enabled;
        final double[] gains;
        final ByteBuffer data = ByteBuffer.allocateDirect(188 * 8).order(ByteOrder.nativeOrder());

        Plan(double[] gains, boolean enabled, int rate) {
            this.gains = gains.clone();
            this.enabled = enabled;
            this.rate = rate;
            if (!BloodBridge.prepare(this.gains, rate, enabled, data)) {
                throw new IllegalArgumentException("Invalid Resonance settings");
            }
        }

        double point(int index) { return data.getDouble(8 * (76 + index)); }
        double preamp() { return 20 * Math.log10(data.getDouble(75 * 8)); }
    }

    private final ByteBuffer state = ByteBuffer.allocateDirect(275 * 8).order(ByteOrder.nativeOrder());
    private volatile Plan requested;
    private Plan lastRequest;
    volatile Plan active;
    volatile int channels;
    volatile boolean unsupported;

    ResonanceProcessor(Plan initial) { requested = initial; }
    void publish(Plan next) { requested = next; }

    @Override protected AudioFormat onConfigure(AudioFormat format) {
        unsupported = format.encoding != C.ENCODING_PCM_16BIT ||
            format.channelCount < 1 || format.channelCount > 2 ||
            format.sampleRate < 8000 || format.sampleRate > 384000;
        return unsupported ? AudioFormat.NOT_SET : format;
    }

    @Override protected void onFlush() {
        for (int i = 0; i < state.capacity(); i += 8) state.putLong(i, 0L);
        lastRequest = null;
        active = null;
        channels = inputAudioFormat.channelCount;
    }

    @Override public void queueInput(ByteBuffer input) {
        int bytes = input.remaining();
        if (bytes == 0) return;
        Plan next = requested;
        if (next != lastRequest) {
            // Rebuild only on a decoder format change or a racing UI edit.
            active = next.rate == inputAudioFormat.sampleRate ? next :
                new Plan(next.gains, next.enabled, inputAudioFormat.sampleRate);
            lastRequest = next;
        }
        ByteBuffer out = replaceOutputBuffer(bytes);
        out.put(input).flip();
        if (!BloodBridge.process(active.data, state, out, bytes, inputAudioFormat.channelCount)) {
            throw new IllegalStateException("Invalid Resonance buffer");
        }
    }
}
