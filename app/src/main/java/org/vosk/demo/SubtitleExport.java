package org.vosk.demo;

import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;

import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.OutputStream;

final class SubtitleExport {
    static final class NameConflict extends IOException {}

    private final ContentResolver resolver;
    private final SharedPreferences outputs;

    SubtitleExport(Context context) {
        resolver = context.getContentResolver();
        outputs = context.getSharedPreferences("subtitle_outputs", Context.MODE_PRIVATE);
    }

    String previousName(String source) {
        String previous = outputs.getString(source, null);
        if (previous == null) return null;
        String name = SubtitleDocument.displayName(resolver, Uri.parse(previous));
        return name == null ? null : SubtitleDocument.baseName(name);
    }

    Uri save(SubtitleDocument document) throws IOException {
        String previous = outputs.getString(document.source, null);
        if (previous != null) {
            Uri uri = Uri.parse(previous);
            try {
                write(document, uri);
                return uri;
            } catch (FileNotFoundException | SecurityException unavailable) {
                outputs.edit().remove(document.source).apply();
            }
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return null;
        return createDownload(document);
    }

    void saveToPicker(SubtitleDocument document, Uri uri) throws IOException {
        write(document, uri);
        remember(document, uri);
    }

    @androidx.annotation.RequiresApi(29)
    private Uri createDownload(SubtitleDocument document) throws IOException {
        Uri downloads = MediaStore.Downloads.EXTERNAL_CONTENT_URI;
        String name = document.name + ".ass";
        String path = Environment.DIRECTORY_DOWNLOADS + "/";
        try (Cursor cursor = resolver.query(downloads, new String[]{MediaStore.Downloads._ID},
                MediaStore.Downloads.DISPLAY_NAME + "=? AND " + MediaStore.Downloads.RELATIVE_PATH + "=?",
                new String[]{name, path}, null)) {
            if (cursor != null && cursor.moveToFirst()) throw new NameConflict();
        }
        ContentValues values = new ContentValues();
        values.put(MediaStore.Downloads.DISPLAY_NAME, name);
        values.put(MediaStore.Downloads.MIME_TYPE, SubtitleDocument.MIME_TYPE);
        values.put(MediaStore.Downloads.RELATIVE_PATH, path);
        values.put(MediaStore.Downloads.IS_PENDING, 1);
        Uri uri = resolver.insert(downloads, values);
        if (uri == null) throw new IOException("无法创建下载文件");
        boolean published = false;
        try {
            if (!name.equals(SubtitleDocument.displayName(resolver, uri))) throw new NameConflict();
            write(document, uri);
            ContentValues ready = new ContentValues();
            ready.put(MediaStore.Downloads.IS_PENDING, 0);
            if (resolver.update(uri, ready, null, null) != 1) throw new IOException("无法发布字幕");
            published = true;
            remember(document, uri);
            return uri;
        } finally {
            if (!published) resolver.delete(uri, null, null);
        }
    }

    private void write(SubtitleDocument document, Uri uri) throws IOException {
        try (OutputStream output = resolver.openOutputStream(uri, "wt")) {
            if (output == null) throw new IOException("无法打开字幕输出");
            document.writeAss(output);
        }
    }

    private void remember(SubtitleDocument document, Uri uri) {
        outputs.edit().putString(document.source, uri.toString()).apply();
    }
}
