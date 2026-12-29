// 동영상 파일의 소리를 16비트 mono PCM으로 풀어 콜백으로 넘긴다(FFmpeg 사용). JNI와 무관한 순수 C라 PC에서도 시험한다.
#pragma once
#include <stddef.h>
#include <stdint.h>

typedef struct {
    void *user;
    // 샘플 [count]개를 받는다. 0을 돌려주면 그만둔다(취소).
    int (*on_pcm)(void *user, const int16_t *samples, int count);
    // 0~1 진행률.
    void (*on_progress)(void *user, float progress);
} ffaudio_sink;

enum { FFAUDIO_OK = 0, FFAUDIO_ERROR = 1, FFAUDIO_CANCELLED = 2 };

// [path]의 가장 알맞은 소리 트랙을 [rate]Hz mono로 푼다. 실패하면 [err]에 까닭(영어, FFmpeg 메시지 그대로)을 적는다.
// 소리 패킷의 재생 시각이 0.5초 넘게 비면 그만큼 무음을 넣어 뒤 대사가 앞당겨지지 않게 한다.
int ffaudio_decode(const char *path, int rate, const ffaudio_sink *sink, char *err, size_t err_len);

// 파일 구성을 줄마다 "키=값"으로 [out]에 적는다(format, duration_us, video, audio). 못 열면 0이 아닌 값.
//   video=<코덱> <가로>x<세로> rot=<도> fps=<초당 장 수>
//   audio=<코덱> <Hz> <채널 수>
int ffaudio_probe(const char *path, char *out, size_t out_len);

// 컨테이너가 알려 주는 길이(마이크로초). 모르면 0, 못 열면 -1.
int64_t ffaudio_duration_us(const char *path);
