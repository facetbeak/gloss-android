package org.vosk.demo;

import android.content.ContentResolver;
import android.database.Cursor;
import android.net.Uri;
import android.provider.OpenableColumns;
import android.util.AtomicFile;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedWriter;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Collections;
import org.vosk.demo.SubtitleSegmenter.Word;
import java.util.List;
import java.util.Locale;

final class SubtitleDocument {
    static final String MIME_TYPE = "text/x-ssa";
    final String source;
    final String language;
    final List<Line> lines = new ArrayList<>();
    String name;
    boolean partial;

    static final class Line {
        final double start;
        final double end;
        final String original;
        String translated;
        final List<Word> words;

        Line(List<Word> source) {
            words = new ArrayList<>(source);
            start = words.get(0).start;
            end = words.get(words.size() - 1).end;
            StringBuilder text = new StringBuilder();
            for (Word word : words) {
                if (text.length() > 0) text.append(' ');
                text.append(word.text);
            }
            original = text.toString();
        }

        Line(double start, double end, String original) {
            words = Collections.emptyList();
            this.start = start;
            this.end = end;
            this.original = original;
        }
    }

    SubtitleDocument(String source, String language, String name) {
        this.source = source;
        this.language = language;
        this.name = name;
    }

    int missing() {
        int count = 0;
        for (Line line : lines) if (line.translated == null) count++;
        return count;
    }

    static String displayName(ContentResolver resolver, Uri uri) {
        try (Cursor cursor = resolver.query(uri, new String[]{OpenableColumns.DISPLAY_NAME},
                null, null, null)) {
            return cursor != null && cursor.moveToFirst() ? cursor.getString(0) : null;
        } catch (RuntimeException failure) {
            return null;
        }
    }

    static String baseName(String name) {
        if (name == null) return "";
        int extension = name.lastIndexOf('.');
        if (extension > 0) name = name.substring(0, extension);
        return safeName(name);
    }

    static String safeName(String name) {
        return name.replaceAll("[/\\\\:*?\"<>|\\p{Cntrl}]", "_").trim();
    }

    void writeAss(OutputStream output) throws IOException {
        List<Line> ordered = new ArrayList<>(lines);
        ordered.sort(Comparator.comparingDouble(line -> line.start));
        try (BufferedWriter writer = new BufferedWriter(new OutputStreamWriter(output, StandardCharsets.UTF_8))) {
            writer.write("[Script Info]\nTitle: Vosk Bilingual\nScriptType: v4.00+\nCollisions: Normal\n"
                    + "PlayResX: 1920\nPlayResY: 1080\nWrapStyle: 2\n\n[V4+ Styles]\n"
                    + "Format: Name, Fontname, Fontsize, PrimaryColour, SecondaryColour, OutlineColour, "
                    + "BackColour, Bold, Italic, Underline, StrikeOut, ScaleX, ScaleY, Spacing, Angle, "
                    + "BorderStyle, Outline, Shadow, Alignment, MarginL, MarginR, MarginV, Encoding\n"
                    + "Style: Default,Arial,52,&H00FFFFFF,&H000000FF,&H00000000,&H00000000,"
                    + "0,0,0,0,100,100,0,0,1,3,1,2,96,96,60,1\n\n[Events]\n"
                    + "Format: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text\n");
            long previousEnd = 0;
            for (Line line : ordered) {
                long start = Math.max(previousEnd, Math.round(line.start * 100));
                previousEnd = Math.max(start + 1, Math.round(line.end * 100));
                writer.write("Dialogue: 0," + time(start) + "," + time(previousEnd)
                        + ",Default,,0,0,0,," + SubtitleSegmenter.styled(assText(line.original), SubtitleSegmenter.SOURCE_SIZE));
                if (line.translated != null) writer.write("\\N" + SubtitleSegmenter.styled(assText(line.translated), SubtitleSegmenter.TARGET_SIZE));
                writer.write('\n');
            }
        }
    }

    private static String assText(String text) {
        return text.replace("\\", "＼").replace("{", "｛").replace("}", "｝")
                .replaceAll("\\s+", " ").trim();
    }

    private static String time(long ticks) {
        return String.format(Locale.ROOT, "%d:%02d:%02d.%02d",
                ticks / 360000, ticks / 6000 % 60, ticks / 100 % 60, ticks % 100);
    }

    void saveDraft(File file) throws Exception {
        JSONArray entries = new JSONArray();
        for (Line line : lines) {
            JSONArray words = new JSONArray();
            for (Word word : line.words) {
                words.put(new JSONArray().put(word.text).put(word.start).put(word.end).put(word.confidence));
            }
            entries.put(new JSONArray().put(line.start).put(line.end).put(line.original)
                    .put(line.translated == null ? JSONObject.NULL : line.translated).put(words));
        }
        JSONObject data = new JSONObject().put("source", source).put("language", language)
                .put("name", name).put("partial", partial).put("lines", entries);
        AtomicFile atomic = new AtomicFile(file);
        FileOutputStream output = atomic.startWrite();
        try {
            output.write(data.toString().getBytes(StandardCharsets.UTF_8));
            atomic.finishWrite(output);
        } catch (IOException failure) {
            atomic.failWrite(output);
            throw failure;
        }
    }

    static SubtitleDocument loadDraft(File file) {
        try {
            JSONObject data = new JSONObject(new String(new AtomicFile(file).readFully(), StandardCharsets.UTF_8));
            SubtitleDocument document = new SubtitleDocument(data.getString("source"),
                    data.getString("language"), data.getString("name"));
            document.partial = data.getBoolean("partial");
            JSONArray entries = data.getJSONArray("lines");
            for (int i = 0; i < entries.length(); i++) {
                JSONArray item = entries.getJSONArray(i);
                JSONArray timed = item.optJSONArray(4);
                List<Word> words = new ArrayList<>();
                if (timed != null) {
                    for (int index = 0; index < timed.length(); index++) {
                        JSONArray word = timed.getJSONArray(index);
                        words.add(new Word(word.getString(0), word.getDouble(1), word.getDouble(2), word.getDouble(3)));
                    }
                }
                Line line = words.isEmpty() ? new Line(item.getDouble(0), item.getDouble(1), item.getString(2))
                        : new Line(words);
                if (!item.isNull(3)) line.translated = item.getString(3);
                document.lines.add(line);
            }
            return document;
        } catch (Exception failure) {
            return null;
        }
    }
}
