// Copyright 2019 Alpha Cephei Inc.
// SPDX-License-Identifier: Apache-2.0
// Modified for Gloss: media import, language selection and bilingual subtitle preview.
package org.vosk.demo;

import android.os.Bundle;
import android.net.Uri;
import android.text.InputType;
import org.vosk.demo.TranslationService.Mode;
import android.text.format.Formatter;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ProgressBar;
import android.widget.TextView;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.lifecycle.ViewModelProvider;

import org.vosk.demo.ModelStore.Language;
import org.vosk.demo.SubtitleViewModel.Prompt;

import java.io.IOException;
import java.io.InputStream;

public class VoskActivity extends AppCompatActivity {
    private SubtitleViewModel state;
    private AlertDialog activePrompt;
    private final ActivityResultLauncher<String[]> media = registerForActivityResult(
            new ActivityResultContracts.OpenDocument(), uri -> {
                if (uri != null && !state.busy) chooseMode(uri, false);
            });
    private final ActivityResultLauncher<String> output = registerForActivityResult(
            new ActivityResultContracts.CreateDocument(SubtitleDocument.MIME_TYPE), uri -> {
                state.pickerOpen = false;
                if (state.prompt != Prompt.SAVE) return;
                if (uri == null) state.cancelPrompt();
                else state.save(uri);
            });

    @Override public void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.main);
        state = new ViewModelProvider(this).get(SubtitleViewModel.class);
        findViewById(R.id.models).setOnClickListener(view -> showModels());
        findViewById(R.id.settings).setOnClickListener(view -> showSettings(null));
        findViewById(R.id.media).setOnClickListener(view -> media.launch(new String[]{"audio/*", "video/*"}));
        findViewById(R.id.demo).setOnClickListener(view -> chooseMode(null, false));
        findViewById(R.id.stop).setOnClickListener(view -> state.stop());
        findViewById(R.id.retry).setOnClickListener(view -> chooseMode(null, true));
        findViewById(R.id.save).setOnClickListener(view -> state.requestSaveAs(Prompt.SAVE));
        try (InputStream ignored = getAssets().open("input.mp4")) {
            findViewById(R.id.demo).setVisibility(View.VISIBLE);
        } catch (IOException missingDemo) {
            findViewById(R.id.demo).setVisibility(View.GONE);
        }
        state.status.observe(this, this::render);
        state.preview.observe(this, this::renderPreview);
    }

    private void renderPreview(SubtitlePreview preview) {
        findViewById(R.id.subtitle_panes).setVisibility(preview == null ? View.GONE : View.VISIBLE);
        ProgressBar progress = findViewById(R.id.progress);
        progress.setIndeterminate(preview == null || preview.percent < 0);
        if (preview == null) return;
        if (preview.percent >= 0) progress.setProgress(preview.percent);
        updateText(R.id.provider, preview.service.isEmpty() ? getString(R.string.translation_pane) : preview.service);
        updateText(R.id.recognition_count, preview.percent < 0
                ? getString(R.string.recognition_count, preview.recognized)
                : getString(R.string.recognition_percent, preview.percent, preview.recognized));
        updateText(R.id.translation_count, getString(R.string.translation_count, preview.pending, preview.missing));
        updateText(R.id.recognition_text, preview.original.isEmpty()
                ? getString(R.string.no_recognized_subtitles) : preview.original);
        updateText(R.id.translating_text, preview.translating.isEmpty()
                ? getString(R.string.no_active_translation) : preview.translating);
        updateText(R.id.latest_translation, preview.latestOriginal.isEmpty()
                ? getString(R.string.no_completed_translation)
                : preview.latestOriginal + "\n" + preview.latestTranslation);
    }

    private void updateText(int id, String value) {
        TextView text = findViewById(id);
        if (!value.contentEquals(text.getText())) text.setText(value);
    }

    private void render(String message) {
        TextView result = findViewById(R.id.result_text);
        result.setMaxLines(state.busy ? 3 : Integer.MAX_VALUE);
        result.setText(message);
        Button models = findViewById(R.id.models);
        models.setText(getString(R.string.current_language, state.selected.label));
        models.setEnabled(!state.busy);
        findViewById(R.id.settings).setEnabled(!state.busy);
        boolean ready = !state.busy && state.models.isInstalled(state.selected);
        boolean hasPreview = state.preview.getValue() != null;
        findViewById(R.id.actions).setVisibility(state.busy && hasPreview ? View.GONE : View.VISIBLE);
        findViewById(R.id.media).setEnabled(ready);
        findViewById(R.id.demo).setEnabled(ready);
        View stop = findViewById(R.id.stop);
        stop.setVisibility(state.recognizing ? View.VISIBLE : hasPreview ? View.INVISIBLE : View.GONE);
        stop.setEnabled(state.canStop());
        findViewById(R.id.progress).setVisibility(state.busy ? View.VISIBLE : hasPreview ? View.INVISIBLE : View.GONE);
        findViewById(R.id.save).setVisibility(!state.busy && state.needsSave ? View.VISIBLE : View.GONE);
        Button retry = findViewById(R.id.retry);
        retry.setVisibility(View.GONE);
        if (!state.busy && state.missing() > 0) {
            retry.setText(getString(R.string.retry_count, state.missing()));
            retry.setVisibility(View.VISIBLE);
        }
        if (activePrompt != null && activePrompt.isShowing()) return;
        switch (state.prompt) {
            case NAME:
                askName();
                break;
            case CONFLICT:
                activePrompt = new AlertDialog.Builder(this).setTitle("已有同名字幕")
                        .setMessage(state.proposedName + " 已存在，请另选名称或位置。")
                        .setPositiveButton("另存为", (dialog, which) -> state.requestSaveAs(Prompt.SAVE))
                        .setNegativeButton("取消", (dialog, which) -> state.cancelPrompt())
                        .setOnCancelListener(dialog -> state.cancelPrompt()).show();
                break;
            case SAVE:
                if (!state.pickerOpen) {
                    state.pickerOpen = true;
                    output.launch(state.proposedName);
                }
                break;
            default: break;
        }
    }

    private void askName() {
        EditText name = new EditText(this);
        name.setSingleLine();
        name.setText(state.proposedName);
        name.selectAll();
        activePrompt = new AlertDialog.Builder(this).setTitle("确认字幕文件名")
                .setMessage("文件提供方仅返回编号或空名称。请输入文件名，应用会添加 .ass 后缀。")
                .setView(name).setPositiveButton("开始识别", null)
                .setNegativeButton("取消", (dialog, which) -> state.cancelPrompt())
                .setOnCancelListener(dialog -> state.cancelPrompt()).show();
        activePrompt.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
            String base = SubtitleDocument.safeName(name.getText().toString()).replaceFirst("(?i)\\.ass$", "");
            if (base.isEmpty()) {
                name.setError("请输入文件名");
                return;
            }
            activePrompt.dismiss();
            state.start(base);
        });
    }

    private void showModels() {
        Language[] languages = Language.values();
        String[] items = new String[languages.length];
        for (int index = 0; index < languages.length; index++) {
            Language language = languages[index];
            String status;
            if (state.models.isInstalled(language)) status = "已安装";
            else if (language.bundled) status = "内置，可离线恢复";
            else status = "待下载，约 45 MB";
            items[index] = language.label + " · " + status + "\n本地占用 "
                    + Formatter.formatFileSize(this, state.models.size(language));
        }
        new AlertDialog.Builder(this).setTitle("语言模型").setItems(items,
                (dialog, index) -> manage(languages[index])).setNegativeButton("关闭", null).show();
    }

    private void manage(Language language) {
        boolean installed = state.models.isInstalled(language);
        AlertDialog.Builder dialog = new AlertDialog.Builder(this).setTitle(language.label)
                .setMessage(installed ? "使用此模型识别音视频，或删除本地副本。"
                        : language.bundled ? "从安装包恢复英语模型。" : "优先复用旧模型，必要时下载约 45 MB。")
                .setPositiveButton(installed ? "切换" : "安装并使用", (popup, which) -> state.install(language))
                .setNegativeButton("取消", null);
        if (state.models.size(language) > 0) {
            dialog.setNeutralButton("删除", (popup, which) -> state.delete(language));
        }
        dialog.show();
    }

    private void chooseMode(Uri uri, boolean retry) {
        Runnable useDeepSeek = () -> {
            if (retry) state.retry(Mode.DEEPSEEK);
            else state.choose(uri, Mode.DEEPSEEK);
        };
        new AlertDialog.Builder(this)
                .setTitle(retry ? "选择补译方式" : "单发言者 · 选择翻译方式")
                .setItems(new String[]{"免费翻译 · Google / MyMemory", "DeepSeek · 结合上下文断句和翻译"},
                        (dialog, index) -> {
                            if (index == 0) {
                                if (retry) state.retry(Mode.FREE);
                                else state.choose(uri, Mode.FREE);
                            } else if (state.credentials.hasKeys()) {
                                useDeepSeek.run();
                            } else {
                                showSettings(useDeepSeek);
                            }
                        })
                .setNegativeButton("取消", null).show();
    }

    private void showSettings(Runnable onSaved) {
        boolean configured = state.credentials.hasKeys();
        EditText key = new EditText(this);
        key.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        key.setSingleLine();
        key.setSaveEnabled(false);
        key.setHint(configured ? "已保存，粘贴新密钥可替换" : "粘贴 DeepSeek API Key");
        if (android.os.Build.VERSION.SDK_INT >= 26) {
            key.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        }
        AlertDialog.Builder settings = new AlertDialog.Builder(this).setTitle("DeepSeek 翻译设置")
                .setMessage("识别在本机完成。选择 DeepSeek 时会发送字幕文本、词时间与前文，并使用你的 API 额度。密钥加密保存在本机。")
                .setView(key).setPositiveButton(onSaved == null ? "保存" : "保存并继续", null)
                .setNegativeButton("取消", null);
        if (configured || state.credentials.hasLegacyKey()) {
            settings.setNeutralButton(configured ? "清除密钥" : "清除旧密钥",
                    (dialog, which) -> state.updateKey(null, null));
        }
        AlertDialog dialog = settings.show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
            String token = key.getText().toString().trim();
            if (!token.matches("[!-~]{8,512}")) {
                key.setError("请粘贴完整的 API Key");
                return;
            }
            key.setText("");
            dialog.dismiss();
            state.updateKey(token, onSaved);
        });
    }
}
