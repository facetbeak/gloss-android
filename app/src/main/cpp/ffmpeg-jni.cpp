// Write C++ code here.
//
// Do not forget to dynamically load the C++ library into your application.
//
// For instance,
//
// In MainActivity.java:
//    static {
//       System.loadLibrary("demo");
//    }
//
// Or, in MainActivity.kt:
//    companion object {
//      init {
//         System.loadLibrary("demo")
//      }
//    }
#include <jni.h>
#include <string>
#include <android/log.h>

extern "C" {
#include <libavformat/avformat.h>
#include <libavcodec/avcodec.h>
#include <libavutil/opt.h>
#include <libavutil/channel_layout.h>
#include <libavutil/samplefmt.h>
#include <libswresample/swresample.h>
}

#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, "FFmpeg", __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, "FFmpeg", __VA_ARGS__)

extern "C" JNIEXPORT jint JNICALL
Java_org_vosk_demo_FFmpegBridge_convertTo16kWav(
        JNIEnv *env,
        jclass clazz,
        jstring inputPath,
        jstring outputPath) {

    const char *inPath = nullptr;   // 初始化为 nullptr
    const char *outPath = nullptr;  // 初始化为 nullptr

    AVFormatContext *fmtCtx = nullptr;
    AVCodecContext *decCtx = nullptr;
    SwrContext *swrCtx = nullptr;
    AVPacket *pkt = nullptr;
    AVFrame *frame = nullptr;
    AVFrame *outFrame = nullptr;
    const AVCodec *dec = nullptr;

    FILE *outFile = nullptr;
    int ret = 0;
    int audioStreamIndex = -1;
    int64_t totalOutSamples = 0;

    // 提前获取字符串，确保 cleanup 能正确释放
    inPath = env->GetStringUTFChars(inputPath, nullptr);
    outPath = env->GetStringUTFChars(outputPath, nullptr);

    if (!inPath || !outPath) {
        LOGE("Failed to get string chars");
        ret = -1;
        goto cleanup;
    }

    // 打开输入
    ret = avformat_open_input(&fmtCtx, inPath, nullptr, nullptr);
    if (ret < 0) {
        LOGE("Cannot open input");
        goto cleanup;
    }

    ret = avformat_find_stream_info(fmtCtx, nullptr);
    if (ret < 0) {
        LOGE("Cannot find stream info");
        goto cleanup;
    }

    // 找音频流
    for (unsigned i = 0; i < fmtCtx->nb_streams; i++) {
        if (fmtCtx->streams[i]->codecpar->codec_type == AVMEDIA_TYPE_AUDIO) {
            audioStreamIndex = i;
            break;
        }
    }
    if (audioStreamIndex == -1) {
        LOGE("No audio stream found");
        ret = -1;
        goto cleanup;
    }

    // 打开解码器
    dec = avcodec_find_decoder(fmtCtx->streams[audioStreamIndex]->codecpar->codec_id);
    if (!dec) {
        LOGE("Decoder not found for codec_id: %d",
             fmtCtx->streams[audioStreamIndex]->codecpar->codec_id);
        ret = -1;
        goto cleanup;
    }

    decCtx = avcodec_alloc_context3(dec);
    if (!decCtx) {
        LOGE("Failed to allocate decoder context");
        ret = -1;
        goto cleanup;
    }

    ret = avcodec_parameters_to_context(decCtx, fmtCtx->streams[audioStreamIndex]->codecpar);
    if (ret < 0) {
        LOGE("Failed to copy codec params to context");
        goto cleanup;
    }

    ret = avcodec_open2(decCtx, dec, nullptr);
    if (ret < 0) {
        LOGE("Cannot open decoder");
        goto cleanup;
    }

    // 初始化 SwrContext
    //老写法
//    swrCtx = swr_alloc_set_opts(nullptr,
//                                AV_CH_LAYOUT_MONO,
//                                AV_SAMPLE_FMT_S16,
//                                16000,
//                                decCtx->ch_layout ? decCtx->ch_layout : AV_CH_LAYOUT_STEREO,
//                                decCtx->sample_fmt,
//                                decCtx->sample_rate,
//                                0, nullptr);

// ffmpeg 7
    swrCtx = swr_alloc();
    if (!swrCtx) {
        // 错误处理
        LOGE("cannot alloc swr");
    }

// 设置输入声道布局
    AVChannelLayout in_chlayout ;
    av_channel_layout_uninit(&in_chlayout);  // 先取消初始化（安全做法）
    if (decCtx->ch_layout.nb_channels) {
        av_channel_layout_copy(&in_chlayout, &decCtx->ch_layout);
    } else {
        in_chlayout.order = AV_CHANNEL_ORDER_NATIVE; // 明确设置 order
        in_chlayout.nb_channels = 2; // 默认为立体声
        in_chlayout.u.mask = AV_CH_LAYOUT_STEREO;
    }

// 设置输出声道布局 (单声道)
    AVChannelLayout out_chlayout ;
    av_channel_layout_uninit(&out_chlayout);  // 先取消初始化（安全做法）
    out_chlayout.order = AV_CHANNEL_ORDER_NATIVE; // 明确设置 order
    out_chlayout.nb_channels = 1; // 单声道
    out_chlayout.u.mask = AV_CH_LAYOUT_MONO;

    ret = swr_alloc_set_opts2(&swrCtx,
                                  &out_chlayout,  // 输出声道布局
                                  AV_SAMPLE_FMT_S16,  // 输出采样格式
                                  16000,  // 输出采样率
                                  &in_chlayout,  // 输入声道布局
                                  decCtx->sample_fmt,  // 输入采样格式
                                  decCtx->sample_rate,  // 输入采样率
                                  0,  // 日志偏移
                                  NULL);  // 日志上下文

// 释放临时布局
    av_channel_layout_uninit(&in_chlayout);
    av_channel_layout_uninit(&out_chlayout);

    if (ret < 0) {
        // 错误处理
    }


    if (!swrCtx) {
        LOGE("Cannot allocate SwrContext");
        ret = -1;
        goto cleanup;
    }

    ret = swr_init(swrCtx);
    if (ret < 0) {
        LOGE("Cannot init SwrContext");
        goto cleanup;
    }

    // 分配输出帧
    outFrame = av_frame_alloc();
    if (!outFrame) {
        LOGE("Failed to allocate output frame");
        ret = -1;
        goto cleanup;
    }

    outFrame->format = AV_SAMPLE_FMT_S16;


//    outFrame->channel_layout = AV_CH_LAYOUT_MONO;
    outFrame->sample_rate = 16000;
    outFrame->nb_samples = av_rescale_rnd(1024, 16000, decCtx->sample_rate, AV_ROUND_UP);
    outFrame->ch_layout = (AVChannelLayout)AV_CHANNEL_LAYOUT_MONO;
    ret = av_frame_get_buffer(outFrame, 0);
    if (ret < 0) {
        LOGE("Cannot allocate output frame buffer,%s",av_err2str(ret));
        //todo
        goto cleanup;
    }

    // 打开输出文件
    outFile = fopen(outPath, "wb");
    if (!outFile) {
        LOGE("Cannot open output");
        ret = -1;
        goto cleanup;
    }

    {
        // 预写 WAV 头
        uint8_t wavHeader[44] = {0};
        fwrite(wavHeader, 1, 44, outFile);

        pkt = av_packet_alloc();
        if (!pkt) {
            LOGE("Failed to allocate packet");
            ret = -1;
            goto cleanup;
        }

        frame = av_frame_alloc();
        if (!frame) {
            LOGE("Failed to allocate frame");
            ret = -1;
            goto cleanup;
        }

        // 解码 + 重采样循环
        while (av_read_frame(fmtCtx, pkt) >= 0) {
            // 只处理音频，其他流直接跳过
            if (pkt->stream_index != audioStreamIndex) {
                av_packet_unref(pkt);
                continue;
            }

            ret = avcodec_send_packet(decCtx, pkt);
            av_packet_unref(pkt);
            if (ret < 0) {
                LOGE("Error sending packet to decoder");
                continue;
            }

            while (true) {
                ret = avcodec_receive_frame(decCtx, frame);
                if (ret == AVERROR(EAGAIN) || ret == AVERROR_EOF) break;
                if (ret < 0) {
                    LOGE("Error receiving frame from decoder");
                    goto cleanup;
                }

                // 重采样
                const uint8_t **inData = (const uint8_t **) frame->data;
                int inSamples = frame->nb_samples;

                int delaySamples = swr_get_delay(swrCtx, decCtx->sample_rate);
                int outSamples = av_rescale_rnd(delaySamples + inSamples,
                                                16000, decCtx->sample_rate, AV_ROUND_UP);

                // 确保缓冲区足够
                if (outSamples > outFrame->nb_samples) {
                    av_frame_unref(outFrame);
                    // 必须重新设置所有参数！
                    outFrame->format = AV_SAMPLE_FMT_S16;
                    outFrame->sample_rate = 16000;
                    outFrame->nb_samples = outSamples;
                    outFrame->ch_layout = (AVChannelLayout)AV_CHANNEL_LAYOUT_MONO;
                    ret = av_frame_get_buffer(outFrame, 0);
                    if (ret < 0) {
                        char errbuf[AV_ERROR_MAX_STRING_SIZE];
                        av_strerror(ret, errbuf, sizeof(errbuf));
                        LOGE("Cannot allocate output frame buffer: %s", errbuf);
                        goto cleanup;
                    }
                }

                ret = swr_convert(swrCtx, outFrame->data, outSamples, inData, inSamples);
                if (ret < 0) {
                    LOGE("Error in swr_convert");
                    goto cleanup;
                }

                int samplesGot = ret;
                if (samplesGot > 0) {
                    int dataSize = samplesGot * 2;  // mono * 16bit
                    fwrite(outFrame->data[0], 1, dataSize, outFile);
                    totalOutSamples += samplesGot;
                }

                av_frame_unref(frame);
            }
        }

        // 刷新重采样器
        while (true) {
            ret = swr_convert(swrCtx, outFrame->data, outFrame->nb_samples, nullptr, 0);
            if (ret <= 0) break;

            int samplesGot = ret;
            int dataSize = samplesGot * 2;
            fwrite(outFrame->data[0], 1, dataSize, outFile);
            totalOutSamples += samplesGot;
        }

        // 回填 WAV 头
        {
            int dataSize = (int) (totalOutSamples * 2);
            fseek(outFile, 0, SEEK_SET);

            uint32_t chunkSize = 36 + dataSize;
            uint32_t byteRate = 16000 * 1 * 2;
            uint16_t blockAlign = 2;

            memcpy(wavHeader, "RIFF", 4);
            memcpy(wavHeader + 4, &chunkSize, 4);
            memcpy(wavHeader + 8, "WAVE", 4);
            memcpy(wavHeader + 12, "fmt ", 4);
            uint32_t subChunk1Size = 16;
            memcpy(wavHeader + 16, &subChunk1Size, 4);
            uint16_t audioFormat = 1;
            memcpy(wavHeader + 20, &audioFormat, 2);
            uint16_t numChannels = 1;
            memcpy(wavHeader + 22, &numChannels, 2);
            uint32_t sampleRate = 16000;
            memcpy(wavHeader + 24, &sampleRate, 4);
            memcpy(wavHeader + 28, &byteRate, 4);
            memcpy(wavHeader + 32, &blockAlign, 2);
            uint16_t bitsPerSample = 16;
            memcpy(wavHeader + 34, &bitsPerSample, 2);
            memcpy(wavHeader + 36, "data", 4);
            memcpy(wavHeader + 40, &dataSize, 4);

            fwrite(wavHeader, 1, 44, outFile);
        }

        LOGI("Conversion complete");
        ret = 0;
    }

    cleanup:
    if (outFile) {
        fflush(outFile);
        fclose(outFile);
    }
    if (outFrame) av_frame_free(&outFrame);
    if (frame) av_frame_free(&frame);
    if (pkt) av_packet_free(&pkt);
    if (swrCtx) swr_free(&swrCtx);
    if (decCtx) avcodec_free_context(&decCtx);
    if (fmtCtx) avformat_close_input(&fmtCtx);

    // 安全释放 JNI 字符串
    if (inPath) env->ReleaseStringUTFChars(inputPath, inPath);
    if (outPath) env->ReleaseStringUTFChars(outputPath, outPath);

    return ret;
}
