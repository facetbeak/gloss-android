# 第三方组件 / Third-party software

Gloss 基于 [Vosk Android Demo](https://github.com/alphacep/vosk-android-demo) 修改，增加了媒体解码、语言模型管理、分段翻译和双语字幕导出。项目沿用 [Apache 2.0](COPYING)。

Gloss adapts Vosk Android Demo with media decoding, model management, translation and bilingual subtitle export. The application code uses the Apache License 2.0.

| 组件 / Component | 用途 / Use | 许可 / License |
| --- | --- | --- |
| [Vosk](https://github.com/alphacep/vosk-api) | 语音识别 / Speech recognition | Apache 2.0 |
| [Vosk models](https://alphacephei.com/vosk/models) | `vosk-model-small-en-us-0.15` (bundled), `vosk-model-small-ru-0.22` (on demand) | Apache 2.0 |
| [FFmpeg 7.1](https://ffmpeg.org/) | 音轨提取与重采样 / Audio decoding and resampling | [LGPL 2.1 or later](https://github.com/FFmpeg/FFmpeg/blob/n7.1/COPYING.LGPLv2.1) with the supplied build script |
| [JNA](https://github.com/java-native-access/jna/tree/5.18.1) | 原生接口 / Native bindings | Apache 2.0 (dual licensed) |
| [libffi](https://github.com/java-native-access/jna/tree/5.18.1/native/libffi) | JNA 原生依赖 / Native dependency | [MIT](licenses/libffi.txt) |
| [Gradle Wrapper](https://github.com/gradle/gradle) | 构建工具 / Build tooling | Apache 2.0 |
| [OkHttp](https://github.com/square/okhttp), [Okio](https://github.com/square/okio), [AndroidX](https://source.android.com/docs/setup/about/licenses), [Material Components](https://github.com/material-components/material-components-android) | 网络和界面 / Networking and UI | Apache 2.0 |

分发 APK 时，保留[版权声明](NOTICE)、许可文本及适用的 NOTICE。按 [FFmpeg 许可说明](https://ffmpeg.org/legal.html) 提供与所发库完全对应的源码、修改及编译配置，并允许用户替换兼容的动态库。记录实际构建使用的版本及选项。[LGPL 2.1 全文](licenses/LGPL-2.1.txt)

When distributing an APK, retain copyright and license texts and applicable NOTICE files. Follow the FFmpeg distribution guidance linked above. Supply the exact source matching the binaries, any changes and the build configuration. Allow replacement with compatible shared libraries.

调试版使用 NASA 空间站导览片段，供教学演示。该片在美国属于公有领域，独立于项目代码许可。[来源与剪辑说明 / NASA debug clip attribution](app/src/debug/assets/SOURCE.txt)

Google、MyMemory 和 DeepSeek 是在线服务，使用时还需遵守各自的服务条款。<br>
Google, MyMemory and DeepSeek are online services governed by their own terms.
