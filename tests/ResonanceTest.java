package com.euphonia.blood;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Arrays;
import java.util.Random;

/** Desktop integration checks through the production Java -> JNI -> Blood path. */
public final class ResonanceTest {
    static ByteBuffer direct(int n) {
        return ByteBuffer.allocateDirect(n).order(ByteOrder.nativeOrder());
    }
    static ByteBuffer prepare(double[] gains, int rate, boolean enabled) {
        ByteBuffer plan = direct(188 * 8);
        assert BloodBridge.prepare(gains, rate, enabled, plan);
        return plan;
    }
    static void run(ByteBuffer plan, ByteBuffer state, ByteBuffer samples, int channels) {
        assert BloodBridge.process(plan, state, samples, samples.capacity(), channels);
    }
    public static void main(String[] args) {
        if (!ResonanceTest.class.desiredAssertionStatus()) throw new IllegalStateException("Use -ea");
        assert BloodBridge.presetCount() == 12;
        double[] gains = new double[15];
        ByteBuffer state = direct(275 * 8);
        ByteBuffer samples = direct(65536 * 2);
        for (int i = 0; i < 65536; i++) samples.putShort(i * 2, (short)i);
        run(prepare(gains, 48000, true), state, samples, 2);
        for (int i = 0; i < 65536; i++) assert samples.getShort(i * 2) == (short)i;
        System.out.println("PASS flat EQ preserves all 65,536 PCM16 values");
        assert !BloodBridge.prepare(gains, 0, true, direct(188 * 8));
        gains[0] = Double.NaN;
        assert !BloodBridge.prepare(gains, 44100, true, direct(188 * 8));
        gains[0] = 0;
        gains[8] = 6;
        for (int rate : new int[]{44100, 48000}) {
            ByteBuffer plan = prepare(gains, rate, true);
            state = direct(275 * 8);
            samples = direct(rate * 4);
            for (int i = 0; i < rate; i++) {
                samples.putShort(4 * i, (short)Math.round(12000 * Math.sin(2 * Math.PI * 1000 * i / rate)));
                samples.putShort(4 * i + 2, (short)0);
            }
            run(plan, state, samples, 2);
            double power = 0;
            for (int i = 0; i < rate; i++) {
                assert samples.getShort(4 * i + 2) == 0;
                if (i >= rate / 2) power += Math.pow(samples.getShort(4 * i), 2);
            }
            double db = 10 * Math.log10(power * 4 / rate / 144000000);
            assert Math.abs(db - plan.getDouble((76 + 97 + 8) * 8)) < 0.01;
            assert Math.abs(20 * Math.log10(plan.getDouble(75 * 8)) + 6) < 0.001;
            System.out.println("PASS " + rate + " Hz, left 1 kHz matches curve, right silent, preamp -6 dB");
            byte[] original = new byte[4096];
            new Random(rate).nextBytes(original);
            samples = direct(original.length);
            samples.put(original);
            run(prepare(gains, rate, false), state, samples, 2);
            for (int i = 256 * 4; i < original.length; i++) assert samples.get(i) == original[i];
            System.out.println("PASS dry after 256 frames");
            assert !BloodBridge.process(plan, state, samples, 3, 2);
            assert !BloodBridge.process(plan, state, samples, 4100, 2);
            assert !BloodBridge.process(plan, state, samples, 4096, 0);
            samples = direct(4096);
            samples.put(original);
            run(plan, direct(275 * 8), samples, 1);
            ByteBuffer half = direct(2048);
            state = direct(275 * 8);
            for (int i = 0; i < 2; i++) {
                half.clear().put(original, i * 2048, 2048);
                run(plan, state, half, 1);
                for (int j = 0; j < 2048; j++) assert half.get(j) == samples.get(i * 2048 + j);
            }
            System.out.println("PASS mono block continuity and invalid input rejection");
        }
        Arrays.fill(gains, 8);
        ByteBuffer plan = prepare(gains, 48000, true);
        for (int i = 76; i < 188; i++) assert plan.getDouble(i * 8) < 0.00001;
        System.out.println("PASS peak compensation at every chart point");
        if (Boolean.getBoolean("soak")) {
            state = direct(275 * 8);
            samples = direct(480 * 4);
            byte[] noise = new byte[samples.capacity()];
            Random random = new Random(42);
            for (int block = 0; block < 180000; block++) {
                if (block % 100 == 0) {
                    for (int i = 0; i < 15; i++) gains[i] = random.nextDouble() * 16 - 8;
                    plan = prepare(gains, 48000, block % 1000 != 0);
                    random.nextBytes(noise);
                }
                samples.clear().put(noise);
                run(plan, state, samples, 2);
                if (block % 1000 == 1) {
                    for (int i = 0; i < noise.length; i++) assert samples.get(i) == noise[i];
                }
            }
            for (int i = 0; i < 275; i++) assert Double.isFinite(state.getDouble(i * 8));
            System.out.println("PASS 30 minutes of offline stereo PCM, 1,800 plans, 180 bypasses");
        }
    }
}
