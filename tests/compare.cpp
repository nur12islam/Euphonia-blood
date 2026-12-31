// Optional comparison against a separate checkout of the original app.
#include "ParametricEq.h"
#include "euphonia.h"
#include <algorithm>
#include <cassert>
#include <chrono>
#include <cmath>
#include <cstdio>
using Eq = euphonia::audio::ParametricEq;

int main() {
    blood_thread_enter();
    double maxError = 0;
    int points = 0;
    int32_t types[15] = {};
    float freq[15], gains[15], q[15];
    uint8_t flags[15];
    double settings[15], plan[188];
    for (int rate : {44100, 48000}) {
        for (int preset = 0; preset < 12; ++preset) {
            for (int band = 0; band < 15; ++band) {
                freq[band] = euphonia_band_freq_hz(band);
                settings[band] = euphonia_preset_gain_db(preset, band);
                gains[band] = settings[band];
                q[band] = 1.4f;
                flags[band] = 1;
            }
            assert(resonance_prepare(settings, 15, rate, 1, plan, 188));
            Eq::publish(true, 20 * std::log10(plan[75]), types, freq, gains, q, flags, 15);
            for (int k = 0; k < 112; ++k) {
                double hz = k < 97 ? 20 * std::pow(1000., k / 96.) : freq[k - 97];
                double error = std::abs(Eq::responseDb(rate, hz) - plan[76 + k]);
                assert(std::isfinite(error));
                maxError = std::max(maxError, error);
                ++points;
            }
        }
    }
    std::printf("%d points, max error %.8f dB\n", points, maxError);
    assert(maxError < 0.1);

    // Same 48 kHz stereo input and block size. Full signal paths differ
    // (Blood has a linked limiter, the reference has PCM16 dither).
    Eq eq;
    eq.configure(48000, 2);
    int16_t source[960], block[960];
    double state[275] = {};
    for (int i = 0; i < 960; ++i) source[i] = (i * 1337 % 12000) - 6000;
    for (int mode : {0, 1}) {
        auto start = std::chrono::steady_clock::now();
        for (int chunk = 0; chunk < 6000; ++chunk) {
            std::copy_n(source, 960, block);
            if (mode == 0) assert(resonance_process(plan, 188, state, 275, block, 960, 2));
            else assert(eq.processPcm(reinterpret_cast<uint8_t*>(block), sizeof(block), Eq::kPcm16));
        }
        std::printf("%s, 60 s of stereo in %.3f s\n", mode ? "C++" : "Blood",
            std::chrono::duration<double>(std::chrono::steady_clock::now() - start).count());
    }
}
