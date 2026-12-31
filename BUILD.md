# 构建 Gloss / Build Gloss

Android Studio · JDK 17 · SDK 36 · NDK 28.2.13676358 · CMake 3.22.1 · arm64-v8a

## 1. FFmpeg

推荐使用 Linux 或 WSL 2（x86-64）。安装 make、gcc、perl、curl、xz-utils 和 Linux 版 Android NDK r27d。将 `ANDROID_NDK_HOME` 指向该 NDK 的绝对路径。源码和 NDK 放在 Linux 文件系统下，例如 `$HOME`，可减少跨盘访问。

Use x86-64 Linux or WSL 2 with make, gcc, perl, curl, xz-utils and the Linux Android NDK r27d. Set `ANDROID_NDK_HOME` to the absolute NDK path. Keep the NDK and FFmpeg source on the Linux filesystem. Run from the Gloss root.

```bash
export ANDROID_NDK_HOME="$HOME/android-ndk-r27d"
src=$(mktemp -d)
curl -fL https://ffmpeg.org/releases/ffmpeg-7.1.tar.xz -o "$src/ffmpeg-7.1.tar.xz"
tar -xf "$src/ffmpeg-7.1.tar.xz" -C "$src"
JOBS=4 bash scripts/build-ffmpeg.sh "$src/ffmpeg-7.1" portable
```

[编译脚本 / Build script](scripts/build-ffmpeg.sh) · [FFmpeg 7.1 source](https://ffmpeg.org/releases/ffmpeg-7.1.tar.xz)

| 参数 / Profile | Android API | CPU | ELF LOAD |
| --- | --- | --- | --- |
| `portable` | 24 | ARMv8-A | 16 KB |
| `original` | 30 | ARMv8-A + dotprod | 4 KB |

项目作者最初在 WSL 中用 NDK r27d 交叉编译。要重现原参数，将上面的 `portable` 改成 `original`。两套配置均以官方 FFmpeg 7.1 为基础。原版要求较新的 Android 和 CPU。兼容版使用 `-Wl,--gc-sections,-z,max-page-size=16384,-z,common-page-size=16384`。

The original WSL build used NDK r27d. Select `original` to reproduce its configure options. Both profiles use upstream FFmpeg 7.1. The portable profile lowers the API and CPU requirements and sets 16 KB ELF alignment. The script uses a temporary prefix, runs configure, make, make install and llvm-strip, and prints the build log location.

构建启用 MOV/MP4、Matroska、AVI 解封装，以及 AAC、MP3、Opus 和 PCM 系列解码器。还会生成 avfilter 和 swscale，应用只复制下列四个库及头文件。设置 `FFMPEG_INSTALL_DIR` 可将产物放到独立目录。默认输出到 `app/src/main/cpp`。

The build enables MOV/MP4, Matroska and AVI demuxers and AAC, MP3, Opus and PCM decoders. The script copies four libraries and their headers to `app/src/main/cpp`. Set `FFMPEG_INSTALL_DIR` to stage them elsewhere. The extra avfilter and swscale builds stay in the temporary install tree.

[CMake](app/src/main/cpp/CMakeLists.txt) 从 `include/` 读取头文件，动态链接 `libs/arm64-v8a/` 中的 avformat、avcodec、avutil、swresample。项目自写的 [C++ JNI](app/src/main/cpp/ffmpeg-jni.cpp) 提取第一条音轨，解码并重采样为 16 kHz、单声道、16 位 PCM WAV，供 Vosk 识别。

CMake links avformat, avcodec, avutil and swresample as shared libraries. The custom C++ JNI bridge decodes the first audio track and resamples it to 16 kHz mono 16-bit PCM WAV for Vosk.

## 2. APK

在 Android Studio 中同步项目并运行，或在同一项目根目录执行对应命令。
Open the same checkout in Android Studio or run the command for your platform.

```powershell
.\gradlew.bat :app:assembleDebug
```

```bash
./gradlew :app:assembleDebug
```

- Debug · `app/build/outputs/apk/debug/app-debug.apk`，含 NASA 英语样例，点「识别内置测试文件」即可体验。The NASA clip is included only in debug builds.
- Release · 使用 `:app:assembleRelease` 构建未签名包。正式版 `app.gloss.subtitles` 和调试版 `org.vosk.demo` 可以同时安装，数据各自独立。请在仓库外保管[发布密钥](https://developer.android.com/studio/publish/app-signing)。Release and debug builds use separate application IDs and store data independently. Keep your signing key outside the repository.
- 发布 APK 时，一并提供实际使用的 FFmpeg 源码包、构建脚本、所选参数和任何补丁。核对[许可清单](THIRD_PARTY.md)和 [16 KB 兼容性](https://developer.android.com/guide/practices/page-sizes)。Distribute the matching FFmpeg source archive, script, selected profile and any patches alongside the APK.
