package org.vosk.demo;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.vosk.demo.SubtitleDocument.Line;
import org.vosk.demo.SubtitleSegmenter.Word;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/** All request and response indices refer to the original, immutable word sequence. */
final class DeepSeekBatch {
    private static final Pattern INNER_STOP = Pattern.compile("[。！？!?；;][。！？!?；;”’」』）…\\s]*[\\p{L}\\p{N}]");
    private final List<Word> words = new ArrayList<>();
    private List<Line> lines;
    private boolean received;
    private String problem;

    DeepSeekBatch(List<Line> batch) {
        lines = batch;
        for (Line line : batch) words.addAll(line.words);
    }

    private static int length(Line line) {
        // A legacy draft has no word timestamps and is sent one cue at a time.
        return Math.max(1, line.words.size());
    }

    private static boolean needsSplit(Line line) {
        return line.words.size() > 1 && line.translated != null && INNER_STOP.matcher(line.translated).find();
    }

    boolean needsRepair() {
        for (Line line : lines) {
            if (line.translated == null || needsSplit(line)) return true;
        }
        return false;
    }

    String missingReason() {
        for (Line line : lines) {
            if (line.translated == null) return problem == null ? "词号覆盖不完整" : problem;
        }
        return null;
    }

    List<Line> result() {
        return SubtitleSegmenter.joinPhrases(lines);
    }

    JSONObject input(String language, List<Line> history) throws JSONException {
        JSONArray context = new JSONArray();
        for (Line line : history) context.put(new JSONArray().put(line.original).put(line.translated));
        JSONObject source = new JSONObject().put("language", language).put("context", context);
        if (words.isEmpty()) return source.put("legacy", lines.get(0).original);

        JSONArray tokens = new JSONArray();
        JSONArray pauses = new JSONArray();
        JSONArray stops = new JSONArray();
        for (int i = 0; i < words.size(); i++) {
            Word word = words.get(i);
            tokens.put(new JSONArray().put(i).put(word.text).put(Math.round(word.start * 1000))
                    .put(Math.round(word.end * 1000)));
            if (i > 0) {
                Word prev = words.get(i - 1);
                if (SubtitleSegmenter.hardBreak(prev, word)) stops.put(i - 1);
                else if (word.start - prev.end >= 0.34999) pauses.put(i - 1);
            }
        }
        source.put("words", tokens).put("pauseAfter", pauses).put("stopAfter", stops);
        if (received) {
            JSONArray repair = new JSONArray();
            int start = 0;
            for (Line line : lines) {
                int end = start + length(line) - 1;
                if (line.translated == null || needsSplit(line)) {
                    JSONArray span = new JSONArray().put(start).put(end).put(line.original);
                    if (line.translated != null) span.put(line.translated);
                    repair.put(span);
                }
                start = end + 1;
            }
            source.put("repair", repair);
        }
        return source;
    }

    private static int index(Object value, int size) {
        if (value instanceof Number) {
            double number = ((Number) value).doubleValue();
            if (number >= 0 && number < size && number == (int) number) return (int) number;
        } else if (value instanceof String && ((String) value).matches("[0-9]{1,6}")) {
            int number = Integer.parseInt((String) value);
            if (number < size) return number;
        }
        return -1;
    }

    private Line fromRange(int start, int end) {
        if (words.isEmpty()) {
            Line first = lines.get(0);
            return new Line(first.start, first.end, first.original);
        }
        return new Line(words.subList(start, end + 1));
    }

    // Keep independent, unambiguous translations even if a sibling is missing or too long.
    void accept(JSONArray segments) {
        int size = Math.max(1, words.size());
        Line[] candidates = new Line[size];
        int[] coverage = new int[size];
        problem = null;
        for (int i = 0; i < segments.length(); i++) {
            JSONObject item = segments.optJSONObject(i);
            if (item == null) continue;
            int start = index(item.opt("start_word"), size);
            int end = index(item.opt("end_word"), size);
            if (start < 0 || end < start) {
                problem = "返回词号无效";
                continue;
            }
            String zh = item.opt("zh") instanceof String
                    ? item.optString("zh").replaceAll("\\s+", " ").trim() : "";
            if (zh.isEmpty()) {
                problem = "译文为空";
                continue;
            }
            Line line = fromRange(start, end);
            if (!words.isEmpty() && !SubtitleSegmenter.valid(line)) {
                problem = "原文分段过长或跨越长停顿";
                continue;
            }
            if (!words.isEmpty() && !SubtitleSegmenter.fitsChinese(zh)) {
                problem = "译文超长";
                continue;
            }
            line.translated = zh;
            candidates[start] = line;
            for (int k = start; k <= end; k++) coverage[k]++;
        }
        for (int i = 0; i < size; i++) {
            Line line = candidates[i];
            if (line == null) continue;
            for (int k = i; k < i + length(line); k++) {
                if (coverage[k] > 1) {
                    candidates[i] = null;
                    problem = "返回词号重叠";
                    break;
                }
            }
        }

        List<Line> next = new ArrayList<>();
        if (!received) {
            fill(next, candidates, 0, size);
        } else {
            int start = 0;
            for (Line line : lines) {
                int limit = start + length(line);
                if (line.translated == null) {
                    fill(next, candidates, start, limit);
                } else if (needsSplit(line)) {
                    // Replace an already readable cue only with a complete realignment.
                    List<Line> parts = new ArrayList<>();
                    fill(parts, candidates, start, limit);
                    boolean complete = parts.size() > 1;
                    for (Line part : parts) {
                        if (part.translated == null || needsSplit(part)) complete = false;
                    }
                    if (complete) next.addAll(parts);
                    else next.add(line);
                } else {
                    next.add(line);
                }
                start = limit;
            }
        }
        lines = next;
        received = true;
    }

    private void fill(List<Line> result, Line[] candidates, int start, int limit) {
        int gap = start;
        for (int i = start; i < limit; i++) {
            Line line = candidates[i];
            if (line == null || i + length(line) > limit) continue;
            if (gap < i) result.addAll(SubtitleSegmenter.split(words.subList(gap, i)));
            result.add(line);
            gap = i + length(line);
        }
        if (gap < limit) {
            if (words.isEmpty()) result.add(lines.get(0));
            else result.addAll(SubtitleSegmenter.split(words.subList(gap, limit)));
        }
    }
}
