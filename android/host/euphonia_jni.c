// JNI bridge connecting Android's Java UI to Blood's native `libeuphonia_core.so`.
#include <jni.h>
#include <stdint.h>
#include <stddef.h>
#include <string.h>

#include "euphonia.h"

JNIEXPORT jint JNICALL
Java_com_euphonia_blood_BloodBridge_themePrimary(JNIEnv *env, jclass cls, jint variant) {
    (void)env; (void)cls;
    return (jint)(0xFF000000u | euphonia_theme_primary((uint32_t)variant));
}

JNIEXPORT jint JNICALL
Java_com_euphonia_blood_BloodBridge_themeBackground(JNIEnv *env, jclass cls, jint variant) {
    (void)env; (void)cls;
    return (jint)(0xFF000000u | euphonia_theme_background((uint32_t)variant));
}

JNIEXPORT jint JNICALL
Java_com_euphonia_blood_BloodBridge_themeSurface(JNIEnv *env, jclass cls, jint variant) {
    (void)env; (void)cls;
    return (jint)(0xFF000000u | euphonia_theme_surface((uint32_t)variant));
}

JNIEXPORT jint JNICALL
Java_com_euphonia_blood_BloodBridge_themeSurfaceHigh(JNIEnv *env, jclass cls, jint variant) {
    (void)env; (void)cls;
    return (jint)(0xFF000000u | euphonia_theme_surface_high((uint32_t)variant));
}

JNIEXPORT jint JNICALL
Java_com_euphonia_blood_BloodBridge_themeSecondary(JNIEnv *env, jclass cls, jint variant) {
    (void)env; (void)cls;
    return (jint)(0xFF000000u | euphonia_theme_secondary((uint32_t)variant));
}

JNIEXPORT jint JNICALL
Java_com_euphonia_blood_BloodBridge_presetCount(JNIEnv *env, jclass cls) {
    (void)env; (void)cls;
    return (jint)euphonia_preset_count();
}

JNIEXPORT jint JNICALL
Java_com_euphonia_blood_BloodBridge_bandCount(JNIEnv *env, jclass cls) {
    (void)env; (void)cls;
    return (jint)euphonia_band_count();
}

JNIEXPORT jint JNICALL
Java_com_euphonia_blood_BloodBridge_bandFreqHz(JNIEnv *env, jclass cls, jint index) {
    (void)env; (void)cls;
    return (jint)euphonia_band_freq_hz((uint64_t)index);
}

JNIEXPORT jdouble JNICALL
Java_com_euphonia_blood_BloodBridge_presetGainDb(JNIEnv *env, jclass cls, jint preset, jint band) {
    (void)env; (void)cls;
    return (jdouble)euphonia_preset_gain_db((uint64_t)preset, (uint64_t)band);
}

JNIEXPORT jdouble JNICALL
Java_com_euphonia_blood_BloodBridge_clampGainDb(JNIEnv *env, jclass cls, jdouble db) {
    (void)env; (void)cls;
    return (jdouble)euphonia_clamp_gain_db((double)db);
}

JNIEXPORT jdouble JNICALL
Java_com_euphonia_blood_BloodBridge_presetResponseDb(
    JNIEnv *env, jclass cls, jint preset, jdouble preampDb, jdouble sampleRate, jdouble freqHz
) {
    (void)env; (void)cls;
    return (jdouble)euphonia_dsp_response_db((uint64_t)preset, (double)preampDb, (double)sampleRate, (double)freqHz);
}

JNIEXPORT jdouble JNICALL
Java_com_euphonia_blood_BloodBridge_customResponseDb(
    JNIEnv *env, jclass cls, jdoubleArray gainsArr, jdouble preampDb, jdouble sampleRate, jdouble freqHz
) {
    (void)cls;
    if (!gainsArr) return 0.0;
    jsize len = (*env)->GetArrayLength(env, gainsArr);
    jdouble *elems = (*env)->GetDoubleArrayElements(env, gainsArr, NULL);
    if (!elems) return 0.0;
    blood_thread_enter();
    double resp = euphonia_dsp_custom_response_db(
        (const double *)elems, (size_t)len, (double)preampDb, (double)sampleRate, (double)freqHz
    );
    (*env)->ReleaseDoubleArrayElements(env, gainsArr, elems, JNI_ABORT);
    return (jdouble)resp;
}

JNIEXPORT jlong JNICALL
Java_com_euphonia_blood_BloodBridge_lrcTimestampMs(JNIEnv *env, jclass cls, jstring line) {
    (void)cls;
    if (!line) return -1;
    const char *utf = (*env)->GetStringUTFChars(env, line, NULL);
    if (!utf) return -1;
    size_t len = strlen(utf);
    blood_thread_enter();
    int64_t ms = euphonia_lrc_timestamp_ms((const uint8_t *)utf, len);
    (*env)->ReleaseStringUTFChars(env, line, utf);
    return (jlong)ms;
}

JNIEXPORT jint JNICALL
Java_com_euphonia_blood_BloodBridge_lrcActiveIndex(JNIEnv *env, jclass cls, jlongArray tsArr, jlong posMs) {
    (void)cls;
    if (!tsArr) return -1;
    jsize len = (*env)->GetArrayLength(env, tsArr);
    if (len <= 0) return -1;
    jlong *elems = (*env)->GetLongArrayElements(env, tsArr, NULL);
    if (!elems) return -1;
    blood_thread_enter();
    int32_t idx = euphonia_lrc_active_index((const int64_t *)elems, (size_t)len, (int64_t)posMs);
    (*env)->ReleaseLongArrayElements(env, tsArr, elems, JNI_ABORT);
    return (jint)idx;
}

// The plan is immutable after publication. Delay state and PCM belong to
// Media3's playback thread. Only non-overlapping direct buffers are passed.
JNIEXPORT jboolean JNICALL
Java_com_euphonia_blood_BloodBridge_prepare(
    JNIEnv *env, jclass cls, jdoubleArray gains, jint rate, jboolean enabled, jobject plan
) {
    (void)cls;
    if (!gains || !plan || (*env)->GetArrayLength(env, gains) != 15 ||
        (*env)->GetDirectBufferCapacity(env, plan) != 188 * 8) return JNI_FALSE;
    double *p = (*env)->GetDirectBufferAddress(env, plan);
    if (!p) return JNI_FALSE;
    double g[15];
    (*env)->GetDoubleArrayRegion(env, gains, 0, 15, g);
    if ((*env)->ExceptionCheck(env)) return JNI_FALSE;
    blood_thread_enter();
    return resonance_prepare(g, 15, rate, enabled, p, 188) == 1;
}

JNIEXPORT jboolean JNICALL
Java_com_euphonia_blood_BloodBridge_process(
    JNIEnv *env, jclass cls, jobject plan, jobject state, jobject pcm, jint bytes, jint channels
) {
    (void)cls;
    if (!plan || !state || !pcm || channels < 1 || channels > 2 ||
        bytes <= 0 || bytes % (2 * channels) != 0 ||
        (*env)->GetDirectBufferCapacity(env, plan) != 188 * 8 ||
        (*env)->GetDirectBufferCapacity(env, state) != 275 * 8 ||
        (*env)->GetDirectBufferCapacity(env, pcm) < bytes) return JNI_FALSE;
    const double *p = (*env)->GetDirectBufferAddress(env, plan);
    double *s = (*env)->GetDirectBufferAddress(env, state);
    int16_t *samples = (*env)->GetDirectBufferAddress(env, pcm);
    if (!p || !s || !samples) return JNI_FALSE;
    blood_thread_enter();
    return resonance_process(p, 188, s, 275, samples, (size_t)bytes / 2, (uint64_t)channels) == 1;
}
