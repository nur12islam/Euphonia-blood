// Euphonia-blood ANativeActivity shell linking directly against Blood's
// `libeuphonia_core.so` (`aarch64-unknown-linux-android28`).
//
// Renders Euphonia's real palette tokens (`Teal Lime`, `Dark`, `AMOLED`) and
// live 15-band parametric EQ frequency-response bars computed by Blood's RBJ
// biquad DSP engine (`euphonia_dsp_response_db`).
//
// Touch controls:
//   - Tap left half:  cycle curated EQ presets (0..11, from EqualizerPreferences.kt)
//   - Tap right half: cycle theme variant (Teal Lime / Dark / AMOLED)
#include <android/input.h>
#include <android/log.h>
#include <android/native_activity.h>
#include <android/native_window.h>
#include <math.h>
#include <pthread.h>
#include <stdbool.h>
#include <stdint.h>
#include <stdlib.h>
#include <string.h>
#include <unistd.h>

#include "euphonia.h"

#define TAG "EuphoniaBlood"
#define EQ_BANDS 15

typedef struct {
    ANativeActivity *activity;
    ANativeWindow *window;
    AInputQueue *input_queue;
    pthread_t input_thread;
    pthread_mutex_t lock;
    bool running;
    bool blood_ready;
    uint32_t theme_idx;
    uint64_t preset_idx;
    double preamp_db;
} AppCtx;

static inline uint32_t pack_rgba(uint32_t rgb, uint8_t alpha) {
    uint32_t r = (rgb >> 16) & 0xFFu;
    uint32_t g = (rgb >> 8) & 0xFFu;
    uint32_t b = rgb & 0xFFu;
    return ((uint32_t)alpha << 24) | (b << 16) | (g << 8) | r;
}

static inline uint32_t blend_rgb(uint32_t a, uint32_t b, float t) {
    if (t < 0.0f) t = 0.0f;
    if (t > 1.0f) t = 1.0f;
    uint32_t ar = (a >> 16) & 0xFFu, ag = (a >> 8) & 0xFFu, ab = a & 0xFFu;
    uint32_t br = (b >> 16) & 0xFFu, bg = (b >> 8) & 0xFFu, bb = b & 0xFFu;
    uint32_t r = (uint32_t)((float)ar + ((float)br - (float)ar) * t);
    uint32_t g = (uint32_t)((float)ag + ((float)bg - (float)ag) * t);
    uint32_t bl = (uint32_t)((float)ab + ((float)bb - (float)ab) * t);
    return (r << 16) | (g << 8) | bl;
}

static void fill_rect(
    uint32_t *pixels,
    int32_t stride,
    int32_t win_w,
    int32_t win_h,
    int32_t x0,
    int32_t y0,
    int32_t x1,
    int32_t y1,
    uint32_t color
) {
    if (x0 < 0) x0 = 0;
    if (y0 < 0) y0 = 0;
    if (x1 > win_w) x1 = win_w;
    if (y1 > win_h) y1 = win_h;
    for (int32_t y = y0; y < y1; y++) {
        uint32_t *row = pixels + (size_t)y * (size_t)stride;
        for (int32_t x = x0; x < x1; x++) {
            row[x] = color;
        }
    }
}

static void render_frame(AppCtx *ctx) {
    ANativeWindow *win = ctx->window;
    if (!win) return;

    ANativeWindow_Buffer buf;
    if (ANativeWindow_lock(win, &buf, NULL) != 0) return;

    uint32_t bg_rgb = euphonia_theme_background(ctx->theme_idx);
    uint32_t primary_rgb = euphonia_theme_primary(ctx->theme_idx);
    uint32_t secondary_rgb = 0x38E5B7u;
    uint32_t surface_rgb = blend_rgb(bg_rgb, 0x073F47u, 0.55f);
    uint32_t surface_high_rgb = blend_rgb(bg_rgb, 0x063E45u, 0.78f);
    uint32_t border_rgb = blend_rgb(bg_rgb, 0x23656Eu, 0.75f);

    uint32_t bg = pack_rgba(bg_rgb, 0xFF);
    uint32_t surface = pack_rgba(surface_rgb, 0xFF);
    uint32_t surface_high = pack_rgba(surface_high_rgb, 0xFF);
    uint32_t border = pack_rgba(border_rgb, 0xFF);
    uint32_t primary = pack_rgba(primary_rgb, 0xFF);
    uint32_t secondary = pack_rgba(secondary_rgb, 0xFF);

    uint32_t *pixels = (uint32_t *)buf.bits;
    int32_t w = buf.width;
    int32_t h = buf.height;
    int32_t stride = buf.stride;

    // Full background clear
    fill_rect(pixels, stride, w, h, 0, 0, w, h, bg);

    int32_t pad = w / 20;
    if (pad < 16) pad = 16;

    // Header bar
    int32_t header_h = h / 11;
    fill_rect(pixels, stride, w, h, 0, 0, w, header_h, surface);
    fill_rect(pixels, stride, w, h, 0, header_h - 2, w, header_h, border);
    // Brand lime accent bar on header
    fill_rect(pixels, stride, w, h, pad, header_h / 3, pad + (w / 4), header_h / 3 + 12, primary);

    // Hero Now Playing card
    int32_t hero_top = header_h + pad;
    int32_t hero_h = h / 5;
    fill_rect(pixels, stride, w, h, pad, hero_top, w - pad, hero_top + hero_h, surface_high);
    fill_rect(pixels, stride, w, h, pad, hero_top, w - pad, hero_top + 4, primary);
    // Progress track & active bar
    int32_t prog_y = hero_top + hero_h - pad * 2;
    int32_t prog_x0 = pad * 2;
    int32_t prog_x1 = w - pad * 2;
    int32_t prog_mid = prog_x0 + (int32_t)((float)(prog_x1 - prog_x0) * 0.34f);
    fill_rect(pixels, stride, w, h, prog_x0, prog_y, prog_x1, prog_y + 10, bg);
    fill_rect(pixels, stride, w, h, prog_x0, prog_y, prog_mid, prog_y + 10, primary);

    // 15-band Parametric EQ live visualization card
    int32_t eq_top = hero_top + hero_h + pad;
    int32_t eq_bottom = h - header_h - pad;
    fill_rect(pixels, stride, w, h, pad, eq_top, w - pad, eq_bottom, surface);
    fill_rect(pixels, stride, w, h, pad, eq_top, w - pad, eq_top + 2, border);

    int32_t eq_inner_x0 = pad * 2;
    int32_t eq_inner_x1 = w - pad * 2;
    int32_t eq_inner_y0 = eq_top + pad * 2;
    int32_t eq_inner_y1 = eq_bottom - pad * 2;
    int32_t eq_mid_y = (eq_inner_y0 + eq_inner_y1) / 2;
    int32_t max_bar_h = (eq_inner_y1 - eq_inner_y0) / 2;

    // 0 dB centerline
    fill_rect(pixels, stride, w, h, eq_inner_x0, eq_mid_y - 1, eq_inner_x1, eq_mid_y + 1, border);

    int32_t total_w = eq_inner_x1 - eq_inner_x0;
    int32_t slot_w = total_w / EQ_BANDS;
    int32_t gap = slot_w / 5;
    if (gap < 2) gap = 2;

    for (uint64_t i = 0; i < EQ_BANDS; i++) {
        uint32_t hz = euphonia_band_freq_hz(i);
        double db = euphonia_dsp_response_db(ctx->preset_idx, ctx->preamp_db, 48000.0, (double)hz);
        if (db > 8.0) db = 8.0;
        if (db < -8.0) db = -8.0;

        int32_t bx0 = eq_inner_x0 + (int32_t)i * slot_w + gap;
        int32_t bx1 = eq_inner_x0 + (int32_t)(i + 1) * slot_w - gap;
        if (bx1 <= bx0) bx1 = bx0 + 2;

        // Track background column
        fill_rect(pixels, stride, w, h, bx0, eq_inner_y0, bx1, eq_inner_y1, bg);

        int32_t bh = (int32_t)(fabs(db) / 8.0 * (double)max_bar_h);
        if (bh < 6) bh = 6;
        if (db >= 0.0) {
            fill_rect(pixels, stride, w, h, bx0, eq_mid_y - bh, bx1, eq_mid_y, primary);
        } else {
            fill_rect(pixels, stride, w, h, bx0, eq_mid_y, bx1, eq_mid_y + bh, secondary);
        }
    }

    // Bottom navigation pill indicators
    int32_t nav_top = h - header_h;
    fill_rect(pixels, stride, w, h, 0, nav_top, w, h, surface);
    fill_rect(pixels, stride, w, h, 0, nav_top, w, nav_top + 2, border);
    int32_t pill_w = (w - pad * 5) / 4;
    for (int32_t i = 0; i < 4; i++) {
        int32_t px0 = pad + i * (pill_w + pad);
        int32_t py0 = nav_top + header_h / 4;
        int32_t py1 = h - header_h / 4;
        uint32_t pcol = (i == (int32_t)(ctx->preset_idx % 4)) ? primary : surface_high;
        fill_rect(pixels, stride, w, h, px0, py0, px0 + pill_w, py1, pcol);
    }

    ANativeWindow_unlockAndPost(win);
}

static void log_dsp_snapshot(AppCtx *ctx) {
    uint64_t presets = euphonia_preset_count();
    double r63 = euphonia_dsp_response_db(ctx->preset_idx, ctx->preamp_db, 48000.0, 63.0);
    double r1k = euphonia_dsp_response_db(ctx->preset_idx, ctx->preamp_db, 48000.0, 1000.0);
    double r10k = euphonia_dsp_response_db(ctx->preset_idx, ctx->preamp_db, 48000.0, 10000.0);
    __android_log_print(
        ANDROID_LOG_INFO,
        TAG,
        "Blood DSP ready: presets=%llu active=%llu theme=%u | 63Hz=%.1fdB 1K=%.1fdB 10K=%.1fdB",
        (unsigned long long)presets,
        (unsigned long long)ctx->preset_idx,
        ctx->theme_idx,
        r63,
        r1k,
        r10k
    );
}

static void *input_loop(void *arg) {
    AppCtx *ctx = (AppCtx *)arg;
    blood_thread_enter();
    while (ctx->running) {
        pthread_mutex_lock(&ctx->lock);
        AInputQueue *q = ctx->input_queue;
        pthread_mutex_unlock(&ctx->lock);
        if (!q) {
            usleep(16000);
            continue;
        }
        AInputEvent *ev = NULL;
        while (AInputQueue_getEvent(q, &ev) >= 0) {
            if (AInputQueue_preDispatchEvent(q, ev)) continue;
            int32_t handled = 0;
            if (AInputEvent_getType(ev) == AINPUT_EVENT_TYPE_MOTION) {
                int32_t action = AMotionEvent_getAction(ev) & AMOTION_EVENT_ACTION_MASK;
                if (action == AMOTION_EVENT_ACTION_UP) {
                    float x = AMotionEvent_getX(ev, 0);
                    pthread_mutex_lock(&ctx->lock);
                    int32_t w = ctx->window ? ANativeWindow_getWidth(ctx->window) : 1080;
                    if (x < (float)w * 0.5f) {
                        uint64_t n = euphonia_preset_count();
                        if (n > 0) ctx->preset_idx = (ctx->preset_idx + 1) % n;
                    } else {
                        ctx->theme_idx = (ctx->theme_idx + 1) % 3u;
                    }
                    log_dsp_snapshot(ctx);
                    render_frame(ctx);
                    pthread_mutex_unlock(&ctx->lock);
                    handled = 1;
                }
            }
            AInputQueue_finishEvent(q, ev, handled);
        }
        usleep(8000);
    }
    blood_thread_leave();
    return NULL;
}

static void on_window_created(ANativeActivity *activity, ANativeWindow *window) {
    AppCtx *ctx = (AppCtx *)activity->instance;
    pthread_mutex_lock(&ctx->lock);
    ctx->window = window;
    ANativeWindow_setBuffersGeometry(window, 0, 0, WINDOW_FORMAT_RGBA_8888);
    log_dsp_snapshot(ctx);
    render_frame(ctx);
    pthread_mutex_unlock(&ctx->lock);
}

static void on_window_resized(ANativeActivity *activity, ANativeWindow *window) {
    AppCtx *ctx = (AppCtx *)activity->instance;
    pthread_mutex_lock(&ctx->lock);
    ctx->window = window;
    render_frame(ctx);
    pthread_mutex_unlock(&ctx->lock);
}

static void on_window_destroyed(ANativeActivity *activity, ANativeWindow *window) {
    (void)window;
    AppCtx *ctx = (AppCtx *)activity->instance;
    pthread_mutex_lock(&ctx->lock);
    ctx->window = NULL;
    pthread_mutex_unlock(&ctx->lock);
}

static void on_input_queue_created(ANativeActivity *activity, AInputQueue *queue) {
    AppCtx *ctx = (AppCtx *)activity->instance;
    pthread_mutex_lock(&ctx->lock);
    ctx->input_queue = queue;
    pthread_mutex_unlock(&ctx->lock);
}

static void on_input_queue_destroyed(ANativeActivity *activity, AInputQueue *queue) {
    (void)queue;
    AppCtx *ctx = (AppCtx *)activity->instance;
    pthread_mutex_lock(&ctx->lock);
    ctx->input_queue = NULL;
    pthread_mutex_unlock(&ctx->lock);
}

static void on_destroy(ANativeActivity *activity) {
    AppCtx *ctx = (AppCtx *)activity->instance;
    if (!ctx) return;
    ctx->running = false;
    pthread_join(ctx->input_thread, NULL);
    pthread_mutex_destroy(&ctx->lock);
    free(ctx);
    activity->instance = NULL;
}

__attribute__((visibility("default")))
void ANativeActivity_onCreate(ANativeActivity *activity, void *saved_state, size_t saved_state_size) {
    (void)saved_state;
    (void)saved_state_size;

    AppCtx *ctx = (AppCtx *)calloc(1, sizeof(AppCtx));
    if (!ctx) return;
    ctx->activity = activity;
    ctx->running = true;
    ctx->theme_idx = 0u;   // Teal Lime
    ctx->preset_idx = 1u;  // Studio Master
    ctx->preamp_db = -1.5;
    pthread_mutex_init(&ctx->lock, NULL);

    activity->instance = ctx;
    activity->callbacks->onNativeWindowCreated = on_window_created;
    activity->callbacks->onNativeWindowResized = on_window_resized;
    activity->callbacks->onNativeWindowDestroyed = on_window_destroyed;
    activity->callbacks->onInputQueueCreated = on_input_queue_created;
    activity->callbacks->onInputQueueDestroyed = on_input_queue_destroyed;
    activity->callbacks->onDestroy = on_destroy;

    blood_thread_enter();
    log_dsp_snapshot(ctx);
    pthread_create(&ctx->input_thread, NULL, input_loop, ctx);
}
