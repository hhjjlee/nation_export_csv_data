#include "ffaudio.h"

#include <libavcodec/avcodec.h>
#include <libavformat/avformat.h>
#include <libavutil/channel_layout.h>
#include <libavutil/display.h>
#include <libavutil/opt.h>
#include <libswresample/swresample.h>
#include <math.h>
#include <stdio.h>
#include <string.h>

#define OUT_CHUNK 32768
#define MAX_GAP_FILL_SECONDS (6 * 3600)

typedef struct {
    const ffaudio_sink *sink;
    int16_t buf[OUT_CHUNK];
    int used;
    int64_t written;  // 넘긴 샘플 수
    int cancelled;
} out_state;

static int flush_out(out_state *o) {
    if (o->used > 0 && !o->cancelled) {
        if (!o->sink->on_pcm(o->sink->user, o->buf, o->used)) o->cancelled = 1;
        o->written += o->used;
    }
    o->used = 0;
    return !o->cancelled;
}

static int put_samples(out_state *o, const int16_t *s, int n) {
    while (n > 0 && !o->cancelled) {
        int room = OUT_CHUNK - o->used;
        int k = n < room ? n : room;
        if (s) memcpy(o->buf + o->used, s, (size_t)k * sizeof(int16_t));
        else memset(o->buf + o->used, 0, (size_t)k * sizeof(int16_t));
        o->used += k;
        if (s) s += k;
        n -= k;
        if (o->used == OUT_CHUNK && !flush_out(o)) return 0;
    }
    return !o->cancelled;
}

static int64_t total_written(const out_state *o) { return o->written + o->used; }

static void set_err(char *err, size_t len, const char *what, int code) {
    char msg[AV_ERROR_MAX_STRING_SIZE] = {0};
    if (code != 0) av_strerror(code, msg, sizeof msg);
    snprintf(err, len, "%s%s%s", what, code != 0 ? ": " : "", msg);
}

static void describe_streams(AVFormatContext *fmt, char *err, size_t len) {
    size_t at = strlen(err);
    for (unsigned i = 0; i < fmt->nb_streams && at + 1 < len; i++) {
        const AVCodecParameters *p = fmt->streams[i]->codecpar;
        int n = snprintf(err + at, len - at, "%s%s:%s", i == 0 ? " [" : ", ",
                         av_get_media_type_string(p->codec_type) ? av_get_media_type_string(p->codec_type) : "?",
                         avcodec_get_name(p->codec_id));
        if (n < 0) break;
        at += (size_t)n;
    }
    if (fmt->nb_streams > 0 && at + 2 < len) strcat(err, "]");
}

int ffaudio_probe(const char *path, char *out, size_t out_len) {
    out[0] = 0;
    AVFormatContext *fmt = NULL;
    int r = avformat_open_input(&fmt, path, NULL, NULL);
    if (r < 0) {
        set_err(out, out_len, "error=open failed", r);
        return 1;
    }
    if (avformat_find_stream_info(fmt, NULL) < 0) {
        avformat_close_input(&fmt);
        snprintf(out, out_len, "error=stream info failed");
        return 1;
    }
    size_t at = 0;
#define PUT(...) do { int n_ = snprintf(out + at, out_len - at, __VA_ARGS__); if (n_ > 0 && (size_t)n_ < out_len - at) at += (size_t)n_; } while (0)
    PUT("format=%s\n", fmt->iformat->name);
    PUT("duration_us=%lld\n", (long long)(fmt->duration > 0 ? av_rescale(fmt->duration, 1000000, AV_TIME_BASE) : 0));
    int v = av_find_best_stream(fmt, AVMEDIA_TYPE_VIDEO, -1, -1, NULL, 0);
    if (v >= 0) {
        AVStream *st = fmt->streams[v];
        const AVCodecParameters *p = st->codecpar;
        double rot = 0;
        const AVPacketSideData *sd = av_packet_side_data_get(p->coded_side_data, p->nb_coded_side_data, AV_PKT_DATA_DISPLAYMATRIX);
        if (sd && sd->size >= 9 * 4) rot = -av_display_rotation_get((const int32_t *)sd->data);
        AVRational fr = st->avg_frame_rate.num > 0 ? st->avg_frame_rate : st->r_frame_rate;
        PUT("video=%s %dx%d rot=%d fps=%.3f\n", avcodec_get_name(p->codec_id), p->width, p->height, (int)lrint(rot),
            fr.den > 0 ? av_q2d(fr) : 0.0);
    }
    int a = av_find_best_stream(fmt, AVMEDIA_TYPE_AUDIO, -1, -1, NULL, 0);
    if (a >= 0) {
        const AVCodecParameters *p = fmt->streams[a]->codecpar;
        PUT("audio=%s %d %d\n", avcodec_get_name(p->codec_id), p->sample_rate, p->ch_layout.nb_channels);
    }
#undef PUT
    avformat_close_input(&fmt);
    return 0;
}

int64_t ffaudio_duration_us(const char *path) {
    AVFormatContext *fmt = NULL;
    if (avformat_open_input(&fmt, path, NULL, NULL) < 0) return -1;
    if (avformat_find_stream_info(fmt, NULL) < 0) {
        avformat_close_input(&fmt);
        return -1;
    }
    int64_t d = fmt->duration > 0 ? av_rescale(fmt->duration, 1000000, AV_TIME_BASE) : 0;
    avformat_close_input(&fmt);
    return d;
}

// 디코드한 프레임 하나를 [rate] mono s16으로 바꿔 내보낸다. swr는 프레임 형식이 바뀌면 새로 만든다.
static int emit_frame(SwrContext **swr, int *swr_rate, int *swr_fmt, AVChannelLayout *swr_layout, AVFrame *frame, int rate,
                      out_state *o, char *err, size_t err_len) {
    if (!*swr || *swr_rate != frame->sample_rate || *swr_fmt != frame->format ||
        av_channel_layout_compare(swr_layout, &frame->ch_layout) != 0) {
        if (*swr) {
            // 남은 샘플을 먼저 내보낸다.
            int16_t tail[4096];
            uint8_t *outp[1] = {(uint8_t *)tail};
            int got;
            while ((got = swr_convert(*swr, outp, 4096, NULL, 0)) > 0)
                if (!put_samples(o, tail, got)) return 0;
            swr_free(swr);
        }
        AVChannelLayout mono = AV_CHANNEL_LAYOUT_MONO;
        AVChannelLayout in = {0};
        if (frame->ch_layout.nb_channels > 0) av_channel_layout_copy(&in, &frame->ch_layout);
        else av_channel_layout_default(&in, 1);
        int r = swr_alloc_set_opts2(swr, &mono, AV_SAMPLE_FMT_S16, rate, &in, frame->format, frame->sample_rate, 0, NULL);
        if (r >= 0) r = swr_init(*swr);
        if (r < 0) {
            av_channel_layout_uninit(&in);
            set_err(err, err_len, "swresample init failed", r);
            return -1;
        }
        av_channel_layout_uninit(swr_layout);
        av_channel_layout_copy(swr_layout, &frame->ch_layout);
        av_channel_layout_uninit(&in);
        *swr_rate = frame->sample_rate;
        *swr_fmt = frame->format;
    }
    int cap = swr_get_out_samples(*swr, frame->nb_samples) + 32;
    int16_t stack[8192];
    int16_t *dst = cap <= 8192 ? stack : av_malloc((size_t)cap * sizeof(int16_t));
    if (!dst) {
        set_err(err, err_len, "out of memory", 0);
        return -1;
    }
    uint8_t *outp[1] = {(uint8_t *)dst};
    int got = swr_convert(*swr, outp, cap, (const uint8_t **)frame->extended_data, frame->nb_samples);
    int ok = got < 0 ? 1 : put_samples(o, dst, got);
    if (dst != stack) av_free(dst);
    return ok ? 1 : 0;
}

int ffaudio_decode(const char *path, int rate, const ffaudio_sink *sink, char *err, size_t err_len) {
    err[0] = 0;
    AVFormatContext *fmt = NULL;
    AVCodecContext *dec = NULL;
    SwrContext *swr = NULL;
    AVPacket *pkt = NULL;
    AVFrame *frame = NULL;
    AVChannelLayout swr_layout = {0};
    int swr_rate = 0, swr_fmt = -1;
    int result = FFAUDIO_ERROR;
    static out_state o;  // 큰 버퍼: 스택 대신(한 번에 하나만 쓰도록 Kotlin에서 잠근다)
    memset(&o, 0, sizeof o);
    o.sink = sink;

    int r = avformat_open_input(&fmt, path, NULL, NULL);
    if (r < 0) {
        set_err(err, err_len, "open failed", r);
        goto done;
    }
    r = avformat_find_stream_info(fmt, NULL);
    if (r < 0) {
        set_err(err, err_len, "stream info failed", r);
        goto done;
    }
    const AVCodec *codec = NULL;
    int idx = av_find_best_stream(fmt, AVMEDIA_TYPE_AUDIO, -1, -1, &codec, 0);
    if (idx < 0) {
        set_err(err, err_len, idx == AVERROR_DECODER_NOT_FOUND ? "no decoder for the audio track" : "no audio track", 0);
        describe_streams(fmt, err, err_len);
        goto done;
    }
    for (unsigned i = 0; i < fmt->nb_streams; i++) fmt->streams[i]->discard = (int)i == idx ? AVDISCARD_DEFAULT : AVDISCARD_ALL;
    AVStream *st = fmt->streams[idx];
    dec = avcodec_alloc_context3(codec);
    if (!dec || avcodec_parameters_to_context(dec, st->codecpar) < 0) {
        set_err(err, err_len, "decoder setup failed", 0);
        goto done;
    }
    dec->pkt_timebase = st->time_base;
    r = avcodec_open2(dec, codec, NULL);
    if (r < 0) {
        set_err(err, err_len, "decoder open failed", r);
        describe_streams(fmt, err, err_len);
        goto done;
    }
    pkt = av_packet_alloc();
    frame = av_frame_alloc();
    if (!pkt || !frame) {
        set_err(err, err_len, "out of memory", 0);
        goto done;
    }

    int64_t start_pts = st->start_time != AV_NOPTS_VALUE ? st->start_time : AV_NOPTS_VALUE;
    int64_t file_size = fmt->pb ? avio_size(fmt->pb) : 0;
    int64_t duration = fmt->duration > 0 ? fmt->duration : 0;
    int bad_packets = 0, good_frames = 0;
    float last_progress = -1;
    int eof = 0;
    while (!o.cancelled) {
        if (!eof) {
            r = av_read_frame(fmt, pkt);
            if (r == AVERROR(EAGAIN)) continue;
            if (r < 0) {
                eof = 1;
                avcodec_send_packet(dec, NULL);
            } else {
                if (pkt->stream_index == idx) {
                    if (avcodec_send_packet(dec, pkt) < 0) bad_packets++;
                    float p = -1;
                    if (duration > 0 && pkt->pts != AV_NOPTS_VALUE)
                        p = (float)av_rescale_q(pkt->pts, st->time_base, AV_TIME_BASE_Q) / (float)duration;
                    else if (file_size > 0 && pkt->pos >= 0)
                        p = (float)pkt->pos / (float)file_size;
                    if (p >= 0 && p - last_progress >= 0.005f) {
                        last_progress = p > 1 ? 1 : p;
                        sink->on_progress(sink->user, last_progress);
                    }
                }
                av_packet_unref(pkt);
            }
        }
        for (;;) {
            r = avcodec_receive_frame(dec, frame);
            if (r == AVERROR(EAGAIN)) break;
            if (r == AVERROR_EOF) goto finished;
            if (r < 0) {
                bad_packets++;
                break;
            }
            good_frames++;
            // 재생 시각이 지금까지 쓴 것보다 0.5초 넘게 뒤면 그만큼 무음을 넣는다.
            int64_t ts = frame->best_effort_timestamp;
            if (ts != AV_NOPTS_VALUE) {
                if (start_pts == AV_NOPTS_VALUE) start_pts = ts;
                int64_t at = av_rescale_q(ts - start_pts, st->time_base, (AVRational){1, rate});
                int64_t gap = at - total_written(&o);
                while (gap > rate / 2 && gap < (int64_t)rate * MAX_GAP_FILL_SECONDS) {
                    int n = gap > OUT_CHUNK ? OUT_CHUNK : (int)gap;
                    if (!put_samples(&o, NULL, n)) break;
                    gap -= n;
                }
            }
            int e = emit_frame(&swr, &swr_rate, &swr_fmt, &swr_layout, frame, rate, &o, err, err_len);
            av_frame_unref(frame);
            if (e < 0) goto done;
            if (e == 0) break;
        }
        if (eof && o.cancelled) break;
    }
finished:
    if (o.cancelled) {
        result = FFAUDIO_CANCELLED;
        goto done;
    }
    if (swr) {
        int16_t tail[4096];
        uint8_t *outp[1] = {(uint8_t *)tail};
        int got;
        while ((got = swr_convert(swr, outp, 4096, NULL, 0)) > 0)
            if (!put_samples(&o, tail, got)) break;
    }
    flush_out(&o);
    if (o.cancelled) {
        result = FFAUDIO_CANCELLED;
    } else if (good_frames == 0) {
        snprintf(err, err_len, "no audio decoded (%d bad packets, codec %s)", bad_packets, avcodec_get_name(st->codecpar->codec_id));
    } else {
        sink->on_progress(sink->user, 1.0f);
        result = FFAUDIO_OK;
    }
done:
    av_channel_layout_uninit(&swr_layout);
    swr_free(&swr);
    av_frame_free(&frame);
    av_packet_free(&pkt);
    avcodec_free_context(&dec);
    avformat_close_input(&fmt);
    return result;
}
