package org.vosk.demo;

import android.content.Context;

import org.vosk.Model;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.concurrent.TimeUnit;
import java.util.function.IntConsumer;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;

final class ModelStore {
    enum Language {
        EN("en", "英语", "vosk-model-small-en-us-0.15", true),
        RU("ru", "俄语", "vosk-model-small-ru-0.22", false);

        final String code;
        final String label;
        final String directory;
        final boolean bundled;

        Language(String code, String label, String directory, boolean bundled) {
            this.code = code;
            this.label = label;
            this.directory = directory;
            this.bundled = bundled;
        }
    }

    private static final long MAX_UNPACKED_BYTES = 200L * 1024 * 1024;
    private static final OkHttpClient HTTP = new OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS)
            .callTimeout(15, TimeUnit.MINUTES).build();
    private final Context context;
    private final File root;

    ModelStore(Context context) {
        this.context = context;
        root = new File(context.getFilesDir(), "speech_models");
    }

    private File local(Language language) {
        return new File(root, language.directory);
    }

    File installed(Language language) {
        File local = local(language);
        if (language == Language.RU && !hasModelFiles(local) && canReuseRussian()) {
            return legacyRussian();
        }
        return local;
    }

    private File legacyRussian() {
        File external = context.getExternalFilesDir(null);
        return external == null ? null : new File(external, "model/" + Language.RU.directory);
    }

    boolean isInstalled(Language language) {
        return hasModelFiles(installed(language));
    }

    boolean canReuseRussian() {
        return hasModelFiles(legacyRussian());
    }

    long size(Language language) {
        return sizeOf(local(language)) + (language == Language.RU ? sizeOf(legacyRussian()) : 0);
    }

    void install(Language language, IntConsumer progress) throws IOException {
        if (isInstalled(language)) {
            try {
                validateModel(installed(language));
                return;
            } catch (IOException | RuntimeException invalidModel) {
                progress.accept(-1);
            }
        }
        makeDirectory(root);
        File staging = new File(root, language.directory + ".installing");
        remove(staging);
        makeDirectory(staging);
        try {
            if (language.bundled) {
                try (InputStream input = context.getAssets().open(language.directory + ".zip")) {
                    unpack(input, staging, language);
                }
            } else {
                download(language, staging, progress);
            }
            validateModel(staging);
            remove(local(language));
            if (!staging.renameTo(local(language))) throw new IOException("无法完成模型安装");
        } finally {
            if (staging.exists()) remove(staging);
        }
    }

    void delete(Language language) throws IOException {
        remove(local(language));
        if (language == Language.RU) remove(legacyRussian());
    }

    private static boolean hasModelFiles(File path) {
        return path != null && new File(path, "am/final.mdl").length() > 0
                && new File(path, "conf/model.conf").length() > 0
                && (new File(path, "graph/HCLG.fst").length() > 0
                    || (new File(path, "graph/HCLr.fst").length() > 0
                        && new File(path, "graph/Gr.fst").length() > 0));
    }

    private static void validateModel(File path) throws IOException {
        if (!hasModelFiles(path)) throw new IOException("模型文件不完整");
        try (Model ignored = new Model(path.getAbsolutePath())) {
        }
    }

    private void download(Language language, File staging, IntConsumer progress) throws IOException {
        File archive = new File(root, language.directory + ".part");
        try {
            Request request = new Request.Builder()
                    .url("https://alphacephei.com/vosk/models/" + language.directory + ".zip").build();
            try (Response response = HTTP.newCall(request).execute()) {
                if (!response.isSuccessful() || response.body() == null) {
                    throw new IOException("模型下载失败，HTTP " + response.code());
                }
                long length = response.body().contentLength();
                try (InputStream input = response.body().byteStream();
                     FileOutputStream output = new FileOutputStream(archive)) {
                    byte[] buffer = new byte[65536];
                    long total = 0;
                    int previous = -1;
                    int count;
                    while ((count = input.read(buffer)) != -1) {
                        total += count;
                        if (total > MAX_UNPACKED_BYTES) throw new IOException("模型下载大小异常");
                        output.write(buffer, 0, count);
                        int percent = length > 0 ? (int) (total * 100 / length) : -1;
                        if (percent != previous) {
                            progress.accept(percent);
                            previous = percent;
                        }
                    }
                    if (length >= 0 && total != length) throw new IOException("模型下载不完整");
                }
            }
            try (InputStream input = new FileInputStream(archive)) {
                unpack(input, staging, language);
            }
        } finally {
            remove(archive);
        }
    }

    private static void unpack(InputStream input, File into, Language language) throws IOException {
        String prefix = language.directory + "/";
        String root = into.getCanonicalPath() + File.separator;
        long total = 0;
        byte[] buffer = new byte[65536];
        try (ZipInputStream zip = new ZipInputStream(input)) {
            ZipEntry entry;
            while ((entry = zip.getNextEntry()) != null) {
                if (!entry.getName().startsWith(prefix)) throw new IOException("无效的模型压缩包");
                if (entry.getName().equals(prefix)) continue;
                File target = new File(into, entry.getName().substring(prefix.length()));
                if (!target.getCanonicalPath().startsWith(root)) throw new IOException("无效的模型路径");
                if (entry.isDirectory()) {
                    makeDirectory(target);
                    continue;
                }
                makeDirectory(target.getParentFile());
                try (FileOutputStream output = new FileOutputStream(target)) {
                    int count;
                    while ((count = zip.read(buffer)) != -1) {
                        total += count;
                        if (total > MAX_UNPACKED_BYTES) throw new IOException("解包后的模型大小异常");
                        output.write(buffer, 0, count);
                    }
                }
            }
        }
    }

    private static void makeDirectory(File dir) throws IOException {
        if (!dir.isDirectory() && !dir.mkdirs()) throw new IOException("无法创建模型目录");
    }

    private static long sizeOf(File path) {
        if (path == null) return 0;
        File[] children = path.listFiles();
        if (children == null) return path.length();
        long total = 0;
        for (File child : children) total += sizeOf(child);
        return total;
    }

    private static void remove(File file) throws IOException {
        if (file == null || !file.exists()) return;
        File[] children = file.listFiles();
        if (children != null) {
            for (File child : children) remove(child);
        }
        if (!file.delete()) throw new IOException("无法清理模型文件");
    }
}
