// JNI bridge between OfflineEngine (Offline.kt) and TinyASR's C API.
#define _GNU_SOURCE
#include <android/asset_manager_jni.h>
#include <jni.h>
#include <sched.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

#include "tinyasr.h"
#include "tinylid.h"

#define MAX_THREADS 4
#define PUSH_SAMPLES 16000
// The language detector listens to the first 30 s of speech, so a minute is enough.
#define DETECT_SAMPLES (60 * 16000)

static void fail(JNIEnv *env, const char *reason) {
    jclass type = (*env)->FindClass(env, "java/lang/IllegalStateException");
    if (type != NULL) (*env)->ThrowNew(env, type, reason);
}

// From tinyasr.h: pin the calling thread to the fastest cores. Returns 0 when unknown.
static int pin_to_big_cores(void) {
    int cap[CPU_SETSIZE], n = 0, max = 0, big = 0;
    for (; n < CPU_SETSIZE; n++) {
        char path[64];
        snprintf(path, sizeof path, "/sys/devices/system/cpu/cpu%d/cpu_capacity", n);
        FILE *f = fopen(path, "r");
        if (f == NULL) break;
        if (fscanf(f, "%d", &cap[n]) != 1) cap[n] = 0;
        fclose(f);
        if (cap[n] > max) max = cap[n];
    }
    cpu_set_t set;
    CPU_ZERO(&set);
    for (int i = 0; i < n; i++)
        if (max > 0 && cap[i] * 10 >= max * 9) {
            CPU_SET(i, &set);
            big++;
        }
    if (big > 0) sched_setaffinity(0, sizeof set, &set);
    return big;
}

static AAsset *open_asset(JNIEnv *env, AAssetManager *assets, jstring name) {
    const char *path = (*env)->GetStringUTFChars(env, name, NULL);
    if (path == NULL) return NULL;
    AAsset *asset = AAssetManager_open(assets, path, AASSET_MODE_BUFFER);
    (*env)->ReleaseStringUTFChars(env, name, path);
    return asset;
}

JNIEXPORT jlong JNICALL Java_app_voiceflow_NativeAsr_load(JNIEnv *env, jobject self, jobject manager,
                                                         jstring pack, jstring vad) {
    (void)self;
    AAssetManager *assets = AAssetManager_fromJava(env, manager);
    AAsset *asr_file = open_asset(env, assets, pack);
    AAsset *vad_file = open_asset(env, assets, vad);
    const void *asr_data = asr_file ? AAsset_getBuffer(asr_file) : NULL;
    const void *vad_data = vad_file ? AAsset_getBuffer(vad_file) : NULL;
    char err[512] = "Speech pack is missing";
    tinyasr_models *models = NULL;
    if (asr_data != NULL && vad_data != NULL)
        models = tinyasr_load(asr_data, (size_t)AAsset_getLength64(asr_file), vad_data,
                              (size_t)AAsset_getLength64(vad_file), err, sizeof err);
    if (asr_file) AAsset_close(asr_file);
    if (vad_file) AAsset_close(vad_file);
    if (models == NULL) {
        fail(env, err);
        return 0;
    }
    int big = pin_to_big_cores();
    tinyasr_set_threads(models, big < 1 ? 1 : big > MAX_THREADS ? MAX_THREADS : big);
    return (jlong)(intptr_t)models;
}

typedef struct {
    char *data;
    size_t size, capacity;
} text;

static int append_line(text *out, const char *line) {
    size_t n = strlen(line);
    if (out->size + n + 1 > out->capacity) {
        size_t capacity = (out->size + n + 1) * 2;
        char *data = realloc(out->data, capacity);
        if (data == NULL) return 0;
        out->data = data;
        out->capacity = capacity;
    }
    memcpy(out->data + out->size, line, n);
    out->data[out->size + n] = '\n';
    out->size += n + 1;
    return 1;
}

static int drain(tinyasr_file *file, text *out) {
    const char *words;
    while ((words = tinyasr_file_next(file)) != NULL)
        if (!append_line(out, words)) return 0;
    return 1;
}

// pcm: 16-bit little-endian mono at 16 kHz. Returns UTF-8, one JSON word array per line.
JNIEXPORT jbyteArray JNICALL Java_app_voiceflow_NativeAsr_transcribe(JNIEnv *env, jobject self,
                                                                     jlong models, jstring language,
                                                                     jbyteArray pcm) {
    (void)self;
    char err[512] = "Could not start offline transcription";
    const char *code = (*env)->GetStringUTFChars(env, language, NULL);
    if (code == NULL) return NULL;
    tinyasr_file *file =
        tinyasr_file_new((const tinyasr_models *)(intptr_t)models, code, 0, err, sizeof err);
    (*env)->ReleaseStringUTFChars(env, language, code);
    if (file == NULL) {
        fail(env, err);
        return NULL;
    }
    jsize samples = (*env)->GetArrayLength(env, pcm) / 2;
    int16_t *in = malloc(PUSH_SAMPLES * sizeof *in);
    float *audio = malloc(PUSH_SAMPLES * sizeof *audio);
    text out = {0};
    int ok = in != NULL && audio != NULL;
    for (jsize at = 0; ok && at < samples; at += PUSH_SAMPLES) {
        jsize n = samples - at < PUSH_SAMPLES ? samples - at : PUSH_SAMPLES;
        (*env)->GetByteArrayRegion(env, pcm, at * 2, n * 2, (jbyte *)in);
        for (jsize i = 0; i < n; i++) audio[i] = in[i] / 32768.0f;
        tinyasr_file_push(file, audio, (size_t)n);
        ok = drain(file, &out);
    }
    if (ok) {
        tinyasr_file_finish(file);
        ok = drain(file, &out);
    }
    tinyasr_file_free(file);
    free(in);
    free(audio);
    jbyteArray result = NULL;
    if (ok) {
        result = (*env)->NewByteArray(env, (jsize)out.size);
        if (result != NULL && out.size > 0)
            (*env)->SetByteArrayRegion(env, result, 0, (jsize)out.size, (const jbyte *)out.data);
    } else
        fail(env, "Not enough memory for offline transcription");
    free(out.data);
    return result;
}

JNIEXPORT void JNICALL Java_app_voiceflow_NativeAsr_free(JNIEnv *env, jobject self, jlong models) {
    (void)env;
    (void)self;
    tinyasr_free((tinyasr_models *)(intptr_t)models);
}

JNIEXPORT jlong JNICALL Java_app_voiceflow_NativeAsr_loadDetector(JNIEnv *env, jobject self,
                                                                 jobject manager, jstring model,
                                                                 jstring vad) {
    (void)self;
    AAssetManager *assets = AAssetManager_fromJava(env, manager);
    AAsset *lid_file = open_asset(env, assets, model);
    AAsset *vad_file = open_asset(env, assets, vad);
    const void *lid_data = lid_file ? AAsset_getBuffer(lid_file) : NULL;
    const void *vad_data = vad_file ? AAsset_getBuffer(vad_file) : NULL;
    TinylidModel *detector = NULL;
    if (lid_data != NULL && vad_data != NULL) {
        detector = tinylid_load(lid_data, (size_t)AAsset_getLength64(lid_file));
        if (detector != NULL &&
            tinylid_set_vad(detector, vad_data, (size_t)AAsset_getLength64(vad_file)) != 0) {
            tinylid_free(detector);
            detector = NULL;
        }
    }
    if (lid_file) AAsset_close(lid_file);
    if (vad_file) AAsset_close(vad_file);
    if (detector == NULL) fail(env, "Language detector could not load");
    return (jlong)(intptr_t)detector;
}

// Returns the likeliest of the comma-separated candidates and its probability, such as "en 0.97".
// Returns null when there is no speech.
JNIEXPORT jstring JNICALL Java_app_voiceflow_NativeAsr_detect(JNIEnv *env, jobject self,
                                                             jlong detector, jstring candidates,
                                                             jbyteArray pcm) {
    (void)self;
    jsize samples = (*env)->GetArrayLength(env, pcm) / 2;
    if (samples > DETECT_SAMPLES) samples = DETECT_SAMPLES;
    if (samples == 0) return NULL;
    int16_t *in = malloc((size_t)samples * sizeof *in);
    float *audio = malloc((size_t)samples * sizeof *audio);
    const char *codes = (*env)->GetStringUTFChars(env, candidates, NULL);
    char code[32] = "", found[64];
    float p = 0;
    int result = -1;
    if (in != NULL && audio != NULL && codes != NULL) {
        (*env)->GetByteArrayRegion(env, pcm, 0, samples * 2, (jbyte *)in);
        for (jsize i = 0; i < samples; i++) audio[i] = in[i] / 32768.0f;
        result = tinylid_detect((const TinylidModel *)(intptr_t)detector, audio, (size_t)samples, codes,
                                code, sizeof code, &p);
    }
    if (codes != NULL) (*env)->ReleaseStringUTFChars(env, candidates, codes);
    free(in);
    free(audio);
    if (result < 0) {
        if (!(*env)->ExceptionCheck(env)) fail(env, "Language detection failed");
        return NULL;
    }
    if (result == 0) return NULL;
    snprintf(found, sizeof found, "%s %.3f", code, p);
    return (*env)->NewStringUTF(env, found);
}

JNIEXPORT void JNICALL Java_app_voiceflow_NativeAsr_freeDetector(JNIEnv *env, jobject self,
                                                                jlong detector) {
    (void)env;
    (void)self;
    tinylid_free((TinylidModel *)(intptr_t)detector);
}
