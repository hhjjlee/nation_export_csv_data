// FfmpegAudio(Kotlin)와 ffaudio.c를 잇는다. 소리 조각은 하나의 short[]를 다시 쓰며 넘긴다.
#include <jni.h>
#include <libavutil/log.h>
#include <string.h>

#include "ffaudio.h"

typedef struct {
    JNIEnv *env;
    jobject sink;
    jmethodID on_pcm;
    jmethodID on_progress;
    jshortArray buf;
    int buf_len;
} jni_sink;

static int on_pcm(void *user, const int16_t *samples, int count) {
    jni_sink *s = user;
    JNIEnv *env = s->env;
    if (count > s->buf_len) return 0;
    (*env)->SetShortArrayRegion(env, s->buf, 0, count, (const jshort *)samples);
    jboolean go = (*env)->CallBooleanMethod(env, s->sink, s->on_pcm, s->buf, count);
    if ((*env)->ExceptionCheck(env)) return 0;  // 예외는 Kotlin으로 그대로 올라간다.
    return go == JNI_TRUE;
}

static void on_progress(void *user, float p) {
    jni_sink *s = user;
    if ((*s->env)->ExceptionCheck(s->env)) return;
    (*s->env)->CallVoidMethod(s->env, s->sink, s->on_progress, p);
}

// 돌려주는 값: "OK", "CANCELLED", 또는 "ERROR:까닭".
JNIEXPORT jstring JNICALL Java_com_subtitlemaker_app_audio_FfmpegAudio_nativeDecode(JNIEnv *env, jclass cls, jstring path,
                                                                                    jint rate, jobject sink) {
    (void)cls;
    av_log_set_level(AV_LOG_QUIET);
    jclass sc = (*env)->GetObjectClass(env, sink);
    jni_sink s = {env, sink, (*env)->GetMethodID(env, sc, "onPcm", "([SI)Z"), (*env)->GetMethodID(env, sc, "onProgress", "(F)V"),
                  NULL, 32768};
    if (!s.on_pcm || !s.on_progress) return NULL;
    s.buf = (*env)->NewShortArray(env, s.buf_len);
    if (!s.buf) return NULL;
    const char *p = (*env)->GetStringUTFChars(env, path, NULL);
    ffaudio_sink fs = {&s, on_pcm, on_progress};
    char err[1024];
    int r = ffaudio_decode(p, rate, &fs, err, sizeof err);
    (*env)->ReleaseStringUTFChars(env, path, p);
    (*env)->DeleteLocalRef(env, s.buf);
    if ((*env)->ExceptionCheck(env)) return NULL;
    if (r == FFAUDIO_OK) return (*env)->NewStringUTF(env, "OK");
    if (r == FFAUDIO_CANCELLED) return (*env)->NewStringUTF(env, "CANCELLED");
    char msg[1100];
    strcpy(msg, "ERROR:");
    strncat(msg, err, sizeof msg - 7);
    return (*env)->NewStringUTF(env, msg);
}

JNIEXPORT jlong JNICALL Java_com_subtitlemaker_app_audio_FfmpegAudio_nativeDurationUs(JNIEnv *env, jclass cls, jstring path) {
    (void)cls;
    av_log_set_level(AV_LOG_QUIET);
    const char *p = (*env)->GetStringUTFChars(env, path, NULL);
    jlong d = ffaudio_duration_us(p);
    (*env)->ReleaseStringUTFChars(env, path, p);
    return d;
}

// 파일 구성("키=값" 줄들). 못 열면 "error=..." 줄.
JNIEXPORT jstring JNICALL Java_com_subtitlemaker_app_audio_FfmpegAudio_nativeProbe(JNIEnv *env, jclass cls, jstring path) {
    (void)cls;
    av_log_set_level(AV_LOG_QUIET);
    const char *p = (*env)->GetStringUTFChars(env, path, NULL);
    char out[1024];
    ffaudio_probe(p, out, sizeof out);
    (*env)->ReleaseStringUTFChars(env, path, p);
    return (*env)->NewStringUTF(env, out);
}
