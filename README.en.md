# Gloss · Bilingual subtitles for Android

[简体中文](README.md)

Turn English or Russian audio and video into timed subtitles, with the original text above Simplified Chinese. Gloss works best with one speaker, such as a lecturer or narrator.

## Make your first subtitle file

Use an ARM64 phone running Android 7.0 or later. The app interface is in Simplified Chinese. In debug builds, tap **识别内置测试文件** to try a 50-second space station tour.

1. Open Gloss. English is selected by default. For Russian, tap **管理模型** (Manage models) and download the model once, about 45 MB.
2. Tap **选择音频或视频生成字幕** (Choose audio or video) and pick a file.
3. Select **免费翻译** (Free translation) to get started. For context-aware segmentation and translation, choose **DeepSeek** and enter your own API key when prompted. This uses your API quota.
4. Open the video in your player and load the matching ASS subtitle file. For example, `Lesson.02.mp4` produces `Lesson.02.ass`.

On Android 10 and later, look in **Downloads**. On Android 7–9, choose a save location when prompted. Processing the same file again updates the existing subtitles.

## Common questions

- **Missing Chinese lines?** Reconnect and tap **补译上次任务** (Retry missing translations). You can switch services. Gloss keeps the completed translations and updates the same file.
- **Need to stop early?** Tap **停止并保存已有字幕** (Stop and save) to keep completed lines.
- **Does it work offline?** Speech recognition works offline with the bundled English model or the downloaded Russian model. Translation requires internet access.

Audio and video stay on your phone. Free translation sends the transcript to Google and tries MyMemory if Google fails. DeepSeek receives the transcript, word timings and preceding context. Your key is encrypted on the device. Clear it in **翻译设置** (Translation settings).

[Build from source](BUILD.md) · [Project license](COPYING) · [Third-party software](THIRD_PARTY.md)
