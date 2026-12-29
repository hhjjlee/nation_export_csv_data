/*
 * ffmpeg 프로그램이 시작할 때 바인더 스레드 풀을 켠다(build-ffmpeg.sh가 fftools/ffmpeg.c 끝에 붙인다).
 *
 * 앱(자바) 프로세스는 런타임이 바인더 스레드 풀을 켜 주지만, 따로 실행한 ffmpeg 프로세스에는 없다.
 * 최신 안드로이드(코덱 서비스가 AIDL인 15 이상)에서는 풀이 없으면 MediaCodec이 코덱의 대답을 받지 못해
 * 하드웨어 인코더가 첫 장에서 영원히 멈춘다. FFmpeg 본류는 7.1 뒤에 같은 처리를 넣었다(compat/android/binder.c).
 * libbinder_ndk.so는 Android 10(API 29)부터 있다. 없으면 아무것도 하지 않는다.
 */
#include <dlfcn.h>
#include <stdbool.h>
#include <stdint.h>

__attribute__((constructor)) static void subtitle_start_binder_thread_pool(void) {
    void *lib = dlopen("libbinder_ndk.so", RTLD_NOW | RTLD_LOCAL);
    if (!lib) return;
    bool (*is_started)(void) = (bool (*)(void))dlsym(lib, "ABinderProcess_isThreadPoolStarted");
    bool (*set_max)(uint32_t) = (bool (*)(uint32_t))dlsym(lib, "ABinderProcess_setThreadPoolMaxThreadCount");
    void (*start)(void) = (void (*)(void))dlsym(lib, "ABinderProcess_startThreadPool");
    if (!start) return;
    if (is_started && is_started()) return;
    if (set_max) set_max(4);
    start();
}
