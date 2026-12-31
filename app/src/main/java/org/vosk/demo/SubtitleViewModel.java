package org.vosk.demo;

import android.app.Application;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;

import androidx.lifecycle.AndroidViewModel;
import androidx.lifecycle.MutableLiveData;

import org.vosk.demo.ModelStore.Language;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import org.vosk.demo.SubtitleDocument.Line;
import org.vosk.demo.TranslationService.Mode;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class SubtitleViewModel extends AndroidViewModel {
    enum Prompt { NONE, NAME, CONFLICT, SAVE }

    final MutableLiveData<String> status = new MutableLiveData<>();
    final MutableLiveData<SubtitlePreview> preview = new MutableLiveData<>();
    final ModelStore models;
    final CredentialStore credentials;
    private final SubtitleExport exporter;
    private final File draft;
    private final SharedPreferences preferences;
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());
    private volatile RecognitionJob job;
    private volatile boolean closed;
    private volatile boolean stopping;
    private Uri pendingInput;
    private Mode mode;
    private String translationError;
    private SubtitleDocument document;
    Language selected;
    boolean busy;
    boolean recognizing;
    boolean needsSave;
    boolean pickerOpen;
    Prompt prompt = Prompt.NONE;
    String proposedName;

    public SubtitleViewModel(Application app) {
        super(app);
        models = new ModelStore(app);
        credentials = new CredentialStore(app);
        exporter = new SubtitleExport(app);
        preferences = app.getSharedPreferences("recognition", Context.MODE_PRIVATE);
        selected = "ru".equals(preferences.getString("language", "en")) ? Language.RU : Language.EN;
        draft = new File(app.getFilesDir(), "last-subtitles.json");
        begin("正在准备识别模型…");
        worker.execute(() -> {
            SubtitleDocument previous = SubtitleDocument.loadDraft(draft);
            main.post(() -> {
                document = previous;
                if (selected == Language.EN && !models.isInstalled(selected)) install(selected);
                else idle(models.isInstalled(selected) ? "已就绪" : "请在语言管理中安装识别模型");
            });
        });
    }

    void install(Language language) {
        begin(language.bundled ? "正在从安装包解包英语模型…" : "正在准备俄语模型（约 45 MB）…");
        worker.execute(() -> {
            try {
                models.install(language, percent -> status.postValue(percent < 0
                        ? "模型损坏，正在重新安装…" : "俄语模型下载中 · " + percent + "%"));
                main.post(() -> {
                    selected = language;
                    preferences.edit().putString("language", language.code).apply();
                    idle(language.label + "识别已就绪");
                });
            } catch (Exception | LinkageError failure) {
                main.post(() -> idle(language.label + "模型安装失败，请检查网络和可用空间后重试"));
            }
        });
    }

    void delete(Language language) {
        begin("正在清理模型…");
        worker.execute(() -> {
            try {
                models.delete(language);
                main.post(() -> {
                    if (language == selected && models.isInstalled(Language.EN)) {
                        selected = Language.EN;
                        preferences.edit().putString("language", selected.code).apply();
                    }
                    idle("已删除" + language.label + "模型的本地副本");
                });
            } catch (Exception failure) {
                main.post(() -> idle("删除失败，请重试"));
            }
        });
    }

    void updateKey(String token, Runnable onSaved) {
        begin("正在更新翻译设置…");
        worker.execute(() -> {
            try {
                if (token == null) credentials.clear();
                else credentials.save(token);
                main.post(() -> {
                    idle(token == null ? "已清除密钥" : "已保存 DeepSeek 密钥");
                    if (onSaved != null && !closed) onSaved.run();
                });
            } catch (Exception failure) {
                main.post(() -> idle("无法更新密钥，请检查设备密钥库"));
            }
        });
    }

    private TranslationService service(String language) {
        String token = mode == Mode.DEEPSEEK ? credentials.load() : null;
        if (mode == Mode.DEEPSEEK && token == null) {
            main.post(() -> {
                recognizing = false;
                preview.setValue(null);
                idle("请重新设置 DeepSeek API Key");
            });
            return null;
        }
        return new TranslationService(mode, language, token);
    }

    void choose(Uri uri, Mode selectedMode) {
        mode = selectedMode;
        translationError = null;
        preview.setValue(null);
        pendingInput = uri;
        needsSave = false;
        begin("正在读取文件名…");
        worker.execute(() -> {
            String display = uri == null ? "input.mp4" : SubtitleDocument.displayName(
                    getApplication().getContentResolver(), uri);
            String base = SubtitleDocument.baseName(display);
            String previousName = exporter.previousName(uri == null ? "asset:input.mp4" : uri.toString());
            main.post(() -> {
                proposedName = base.isEmpty() ? "字幕" : base;
                if (previousName != null) start(previousName);
                else if (base.isEmpty() || base.matches("[0-9]+")) {
                    prompt = Prompt.NAME;
                    status.setValue("请确认字幕名称");
                } else start(base);
            });
        });
    }

    void start(String name) {
        prompt = Prompt.NONE;
        Uri input = pendingInput;
        Language language = selected;
        String source = input == null ? "asset:input.mp4" : input.toString();
        SubtitleDocument next = new SubtitleDocument(source, language.code, name);
        recognizing = true;
        stopping = false;
        preview.setValue(new SubtitlePreview(-1, 0, 0, 0, "", "", "", ""));
        begin("正在准备识别…");
        worker.execute(() -> {
            TranslationService translator = service(language.code);
            if (translator == null) return;
            job = new RecognitionJob(getApplication(), models.installed(language), input,
                    next, translator, new RecognitionJob.Listener() {
                @Override public void progress(String label) {
                    main.post(() -> {
                        if (recognizing && !stopping) status.setValue(label);
                    });
                }

                @Override public void preview(SubtitlePreview state) {
                    preview.postValue(state);
                }

                @Override public void finished(SubtitleDocument result, String error) {
                    main.post(() -> {
                        translationError = translator.failure();
                        job = null;
                        recognizing = false;
                        SubtitlePreview previous = preview.getValue();
                        int percent = error == null ? 100 : previous == null ? -1 : previous.percent;
                        preview.setValue(savedPreview(result, percent));
                        if (result.lines.isEmpty()) {
                            idle(error == null ? "未识别到有效语音" : error);
                            return;
                        }
                        document = result;
                        save(null);
                    });
                }
            });
            if (closed || stopping) job.stop();
            job.run();
        });
    }

    boolean canStop() { return recognizing && !stopping; }

    private SubtitlePreview savedPreview(SubtitleDocument result, int percent) {
        int count = result.lines.size();
        int missing = result.missing();
        String original = count == 0 ? "" : result.lines.get(count - 1).original;
        for (int index = count - 1; index >= 0; index--) {
            SubtitleDocument.Line line = result.lines.get(index);
            if (line.translated != null) {
                return new SubtitlePreview(percent, count, 0, missing, original, "",
                        line.original, line.translated);
            }
        }
        return new SubtitlePreview(percent, count, 0, missing, original, "", "", "");
    }

    void stop() {
        stopping = true;
        RecognitionJob active = job;
        if (active != null) active.stop();
        status.setValue("正在停止并保存已有字幕…");
    }

    int missing() { return document == null ? 0 : document.missing(); }

    void retry(Mode selectedMode) {
        mode = selectedMode;
        translationError = null;
        int total = missing();
        if (total == 0) return;
        SubtitlePreview previous = preview.getValue();
        int percent = previous != null ? previous.percent : document.partial ? -1 : 100;
        begin("正在补译缺失的字幕…");
        worker.execute(() -> {
            TranslationService translation = service(document.language);
            if (translation == null) return;
            SubtitlePreview saved = savedPreview(document, percent);
            Line latest = new Line(0, 0, saved.latestOriginal);
            latest.translated = saved.latestTranslation;
            int failed = 0;
            int remaining = total;
            int batches = 0;
            for (int index = 0; index < document.lines.size() && !closed;) {
                Line line = document.lines.get(index);
                if (line.translated != null) {
                    translation.remember(line);
                    index++;
                    continue;
                }
                int count = translation.batchSize(document.lines.subList(index, document.lines.size()));
                List<Line> range = document.lines.subList(index, index + count);
                List<Line> batch = new ArrayList<>(range);
                int pending = remaining;
                int missing = failed;
                int recognized = document.lines.size();
                int number = ++batches;
                Line last = latest;
                List<Line> result = translation.translate(batch, () -> closed, provider ->
                        preview.postValue(new SubtitlePreview(percent, recognized, pending, missing,
                                saved.original, TranslationService.sourceText(batch), last.original, last.translated,
                                provider + " · 补译第 " + number + " 批")));
                if (closed) return;
                range.clear();
                document.lines.addAll(index, result);
                remaining -= count;
                index += result.size();
                for (Line translated : result) {
                    if (translated.translated == null) failed++;
                    else latest = translated;
                }
            }
            SubtitlePreview completed = new SubtitlePreview(percent, document.lines.size(), 0,
                    document.missing(), saved.original, "", latest.original, latest.translated);
            main.post(() -> {
                translationError = translation.failure();
                preview.setValue(completed);
                save(null);
            });
        });
    }

    void save(Uri chosen) {
        prompt = Prompt.NONE;
        needsSave = true;
        begin("正在保存字幕…");
        worker.execute(() -> {
            boolean savedDraft;
            try {
                document.saveDraft(draft);
                savedDraft = true;
            } catch (Exception failure) {
                savedDraft = false;
            }
            try {
                Uri output;
                if (chosen == null) output = exporter.save(document);
                else {
                    try {
                        getApplication().getContentResolver().takePersistableUriPermission(chosen,
                                Intent.FLAG_GRANT_WRITE_URI_PERMISSION | Intent.FLAG_GRANT_READ_URI_PERMISSION);
                    } catch (SecurityException ignored) {}
                    exporter.saveToPicker(document, chosen);
                    output = chosen;
                }
                if (output == null) {
                    requestSaveAs(Prompt.SAVE);
                    return;
                }
                String actual = SubtitleDocument.displayName(getApplication().getContentResolver(), output);
                String message = (document.partial ? "任务中断，已保存部分字幕" : "字幕已保存")
                        + " · " + (actual == null ? document.name + ".ass" : actual)
                        + "\n共 " + document.lines.size() + " 句，缺译 " + missing() + " 句"
                        + (translationError == null ? "" : "\n" + translationError)
                        + (savedDraft ? "" : "\n本地补译草稿保存失败");
                main.post(() -> {
                    needsSave = false;
                    idle(message);
                });
            } catch (SubtitleExport.NameConflict conflict) {
                requestSaveAs(Prompt.CONFLICT);
            } catch (Exception failure) {
                main.post(() -> idle("字幕保存失败，可重新选择保存位置"));
            }
        });
    }

    void requestSaveAs(Prompt type) {
        main.post(() -> {
            prompt = type;
            proposedName = document.name + ".ass";
            begin("请选择字幕保存位置");
        });
    }

    void cancelPrompt() {
        prompt = Prompt.NONE;
        idle(needsSave ? "已取消保存，可重新选择保存位置" : "已取消选择");
    }

    private void begin(String message) {
        busy = true;
        status.setValue(message);
    }

    private void idle(String message) {
        busy = false;
        status.setValue(message);
        if (closed) worker.shutdown();
    }

    @Override protected void onCleared() {
        closed = true;
        RecognitionJob active = job;
        if (active != null) active.stop();
        if (!busy || prompt != Prompt.NONE) worker.shutdown();
    }
}
