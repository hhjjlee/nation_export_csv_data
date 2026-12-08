#include <jni.h>

#include <atomic>
#include <cstring>
#include <string>

#include "whisper.h"

namespace {

struct Handle {
    whisper_context *ctx = nullptr;
    std::atomic<bool> abort{false};
};

Handle *H(jlong p) { return reinterpret_cast<Handle *>(p); }

bool abortCallback(void *userData) {
    return static_cast<Handle *>(userData)->abort.load(std::memory_order_relaxed);
}

}  // namespace

#define FN(name) Java_com_subtitlemaker_app_transcribe_WhisperNative_##name

extern "C" {

JNIEXPORT jlong JNICALL FN(init)(JNIEnv *env, jobject, jstring modelPath) {
    const char *path = env->GetStringUTFChars(modelPath, nullptr);
    whisper_context_params cparams = whisper_context_default_params();
    cparams.use_gpu = false;
    whisper_context *ctx = whisper_init_from_file_with_params(path, cparams);
    env->ReleaseStringUTFChars(modelPath, path);
    if (ctx == nullptr) return 0;
    auto *h = new Handle();
    h->ctx = ctx;
    return reinterpret_cast<jlong>(h);
}

JNIEXPORT jint JNICALL FN(full)(JNIEnv *env, jobject, jlong handle, jfloatArray samples, jstring language, jint threads) {
    Handle *h = H(handle);
    if (h == nullptr || h->ctx == nullptr) return -1;

    std::string lang = "auto";
    if (language != nullptr) {
        const char *l = env->GetStringUTFChars(language, nullptr);
        lang = l;
        env->ReleaseStringUTFChars(language, l);
    }

    whisper_full_params params = whisper_full_default_params(WHISPER_SAMPLING_GREEDY);
    params.n_threads = threads;
    params.translate = false;
    params.no_context = true;
    params.single_segment = false;
    params.print_realtime = false;
    params.print_progress = false;
    params.print_timestamps = false;
    params.print_special = false;
    params.language = lang.c_str();
    params.detect_language = false;
    params.abort_callback = abortCallback;
    params.abort_callback_user_data = h;

    if (h->abort.load()) return -2;

    const jsize n = env->GetArrayLength(samples);
    jfloat *data = env->GetFloatArrayElements(samples, nullptr);
    const int rc = whisper_full(h->ctx, params, data, n);
    env->ReleaseFloatArrayElements(samples, data, JNI_ABORT);
    return rc;
}

JNIEXPORT jint JNICALL FN(segmentCount)(JNIEnv *, jobject, jlong handle) {
    return whisper_full_n_segments(H(handle)->ctx);
}

JNIEXPORT jlong JNICALL FN(segmentT0)(JNIEnv *, jobject, jlong handle, jint i) {
    return whisper_full_get_segment_t0(H(handle)->ctx, i);
}

JNIEXPORT jlong JNICALL FN(segmentT1)(JNIEnv *, jobject, jlong handle, jint i) {
    return whisper_full_get_segment_t1(H(handle)->ctx, i);
}

JNIEXPORT jbyteArray JNICALL FN(segmentTextBytes)(JNIEnv *env, jobject, jlong handle, jint i) {
    const char *text = whisper_full_get_segment_text(H(handle)->ctx, i);
    const jsize len = text == nullptr ? 0 : static_cast<jsize>(std::strlen(text));
    jbyteArray out = env->NewByteArray(len);
    if (len > 0) env->SetByteArrayRegion(out, 0, len, reinterpret_cast<const jbyte *>(text));
    return out;
}

JNIEXPORT jstring JNICALL FN(detectedLanguage)(JNIEnv *env, jobject, jlong handle) {
    const int id = whisper_full_lang_id(H(handle)->ctx);
    const char *code = id >= 0 ? whisper_lang_str(id) : nullptr;
    return env->NewStringUTF(code != nullptr ? code : "");
}

JNIEXPORT void JNICALL FN(abort)(JNIEnv *, jobject, jlong handle) {
    Handle *h = H(handle);
    if (h != nullptr) h->abort.store(true);
}

JNIEXPORT void JNICALL FN(free)(JNIEnv *, jobject, jlong handle) {
    Handle *h = H(handle);
    if (h == nullptr) return;
    if (h->ctx != nullptr) whisper_free(h->ctx);
    delete h;
}

}  // extern "C"
