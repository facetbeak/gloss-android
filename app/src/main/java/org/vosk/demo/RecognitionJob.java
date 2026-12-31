package org.vosk.demo;

import android.content.Context;
import android.net.Uri;
import android.os.SystemClock;

import org.json.JSONObject;

import org.vosk.demo.SubtitleDocument.Line;
import org.vosk.demo.SubtitleSegmenter.Word;
import java.util.ArrayList;
import java.util.List;
import org.vosk.Model;
import org.vosk.Recognizer;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

final class RecognitionJob {
    interface Listener {
        void progress(String label);
        void preview(SubtitlePreview state);
        void finished(SubtitleDocument document, String error);
    }

    private final Context context;
    private final File modelPath;
    private final Uri input;
    private final SubtitleDocument document;
    private final Listener listener;
    private final TranslationService translation;
    private final ExecutorService translations = Executors.newSingleThreadExecutor();
    private volatile boolean stopped;
    private volatile boolean sealed;
    private int recognitionPercent = -1;
    private int processed;
    private int buffered;
    private int submitted;
    private int completed;
    private String provider;
    private int missing;
    private String partial = "";
    private String translating = "";
    private SubtitleDocument.Line latestTranslated;

    RecognitionJob(Context context, File modelPath, Uri input, SubtitleDocument document,
                   TranslationService service, Listener listener) {
        this.context = context;
        this.modelPath = modelPath;
        this.input = input;
        this.document = document;
        this.listener = listener;
        translation = service;
        provider = service.mode == TranslationService.Mode.DEEPSEEK ? "DeepSeek · 积累上下文" : "免费翻译";
    }

    void run() {
        String error = null;
        File media = null;
        File wav = null;
        try {
            listener.progress("正在读取音视频…");
            media = File.createTempFile("subtitle-media-", ".tmp", context.getCacheDir());
            wav = File.createTempFile("subtitle-audio-", ".wav", context.getCacheDir());
            copyMedia(media);
            checkStopped();
            listener.progress("正在转换音频…");
            if (FFmpegBridge.convertTo16kWav(media.getAbsolutePath(), wav.getAbsolutePath()) != 0) {
                throw new IOException("音频转换失败，文件可能没有音轨或使用了不支持的编码");
            }
            checkStopped();
            listener.progress("正在加载识别模型…");
            recognize(wav);
        } catch (Exception | LinkageError failure) {
            error = stopped ? "识别已停止" : failure.getMessage();
            if (error == null || error.isEmpty()) error = "识别中断";
        } finally {
            if (media != null) media.delete();
            if (wav != null) wav.delete();
        }
        if (error != null || stopped) {
            finish(error == null ? "识别已停止" : error);
        } else {
            synchronized (this) {
                submitBuffered(true);
                recognitionPercent = 100;
                partial = "";
                if (processed < document.lines.size()) listener.progress("正在翻译剩余字幕…");
                publish();
            }
            translations.execute(() -> finish(stopped ? "识别已停止" : null));
            translations.shutdown();
        }
    }

    private void copyMedia(File output) throws IOException {
        try (InputStream source = input == null ? context.getAssets().open("input.mp4")
                    : context.getContentResolver().openInputStream(input);
             FileOutputStream target = new FileOutputStream(output)) {
            if (source == null) throw new IOException("无法读取所选文件");
            byte[] buffer = new byte[65536];
            int count;
            while ((count = source.read(buffer)) != -1) {
                checkStopped();
                target.write(buffer, 0, count);
            }
        }
    }

    private void recognize(File wav) throws Exception {
        try (Model model = new Model(modelPath.getAbsolutePath());
             Recognizer recognizer = new Recognizer(model, 16000);
             FileInputStream input = new FileInputStream(wav)) {
            recognizer.setWords(true);
            input.getChannel().position(44);
            long total = Math.max(1, wav.length() - 44);
            long consumed = 0;
            long nextUpdate = 0;
            listener.progress("正在识别语音…");
            byte[] buffer = new byte[8192];
            int read;
            while ((read = input.read(buffer)) != -1) {
                checkStopped();
                consumed += read;
                boolean complete = recognizer.acceptWaveForm(buffer, read);
                long now = SystemClock.elapsedRealtime();
                if (complete || now >= nextUpdate) {
                    String text = complete ? "" : new JSONObject(recognizer.getPartialResult()).optString("partial");
                    synchronized (this) {
                        int percent = (int) Math.min(100, 100 * consumed / total);
                        boolean changed = percent != recognitionPercent || !text.equals(partial);
                        recognitionPercent = percent;
                        partial = text;
                        if (complete) addResult(recognizer.getResult());
                        if (changed || complete) publish();
                    }
                    nextUpdate = now + 250;
                }
            }
            checkStopped();
            addResult(recognizer.getFinalResult());
        }
    }

    private synchronized void addResult(String result) throws Exception {
        List<Word> incoming = SubtitleSegmenter.parse(result);
        if (incoming.isEmpty()) return;
        List<Line> tail = document.lines.subList(document.lines.size() - buffered, document.lines.size());
        List<Word> words = new ArrayList<>();
        for (Line line : tail) words.addAll(line.words);
        words.addAll(incoming);
        List<Line> local = SubtitleSegmenter.split(words);
        tail.clear();
        document.lines.addAll(local);
        buffered = local.size();
        submitBuffered(false);
        publish();
    }

    private void submitBuffered(boolean flush) {
        while (buffered > 0 && !stopped) {
            int start = document.lines.size() - buffered;
            List<Line> tail = document.lines.subList(start, document.lines.size());
            int count = translation.batchSize(tail);
            Line last = tail.get(count - 1);
            if (!flush && count == buffered) {
                if (translation.mode == TranslationService.Mode.DEEPSEEK) {
                    if (last.end - tail.get(0).start < 24) return;
                } else if (last.end - last.start < 1) return;
            }
            List<Line> batch = new ArrayList<>(tail.subList(0, count));
            buffered -= count;
            submitted++;
            translations.execute(() -> translateBatch(batch));
        }
    }

    private void translateBatch(List<Line> batch) {
        if (sealed || stopped) return;
        List<Line> result = translation.translate(batch, () -> sealed || stopped, service -> {
            synchronized (this) {
                provider = service;
                translating = TranslationService.sourceText(batch);
                publish();
            }
        });
        synchronized (this) {
            if (sealed || stopped) return;
            document.lines.subList(processed, processed + batch.size()).clear();
            document.lines.addAll(processed, result);
            processed += result.size();
            completed++;
            for (Line line : result) {
                if (line.translated == null) missing++;
                else latestTranslated = line;
            }
            translating = "";
            publish();
        }
    }

    private void publish() {
        if (stopped || sealed) return;
        int count = document.lines.size();
        String current = partial.isEmpty() && count > 0 ? document.lines.get(count - 1).original : partial;
        listener.preview(new SubtitlePreview(recognitionPercent, count, count - processed, missing,
                current, translating, latestTranslated == null ? "" : latestTranslated.original,
                latestTranslated == null ? "" : latestTranslated.translated,
                provider + " · 已处理 " + completed + "/" + submitted + " 批"));
    }

    private void checkStopped() throws IOException {
        if (stopped) throw new IOException("识别已停止");
    }

    void stop() {
        stopped = true;
        translation.cancel();
    }

    private synchronized void finish(String error) {
        if (sealed) return;
        sealed = true;
        document.partial = error != null;
        if (error != null) {
            translation.cancel();
            translations.shutdownNow();
        }
        listener.finished(document, error);
    }
}
