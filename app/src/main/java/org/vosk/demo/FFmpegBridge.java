package org.vosk.demo;


public class FFmpegBridge {
    static {
        System.loadLibrary("ffmpeg-jni");
    }

    /**
     * 将视频/音频文件转换为 16kHz mono 16bit WAV
     * @param inputPath  输入文件绝对路径
     * @param outputPath 输出 WAV 绝对路径
     * @return 0 成功，负数表示错误码
     */
    public static native int convertTo16kWav(String inputPath, String outputPath);
}