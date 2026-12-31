package org.vosk.demo;

import android.graphics.Paint;

import org.json.JSONArray;
import org.json.JSONObject;
import org.vosk.demo.SubtitleDocument.Line;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

final class SubtitleSegmenter {
    static final int SOURCE_SIZE = 52;
    static final int TARGET_SIZE = 62;
    private static final int WIDTH = 1632;
    private static final Set<String> JOIN_NEXT = new HashSet<>(Arrays.asList(
            "a","an","the","my","your","his","its","their","to","of","for","with","at","in","on",
            "from","by","and","or","but","if","because","will","would","could","should","not","very",
            "в","во","на","и","с","со","не","из","к","по","от","для","что","но","или","если","без","под",
            "our","this","these","those","some","any","into","about","between","through","during",
            "у","о","об","за","до","из-за","над","при","через","либо","чтобы","потому","очень"));
    private static final Set<String> SUBJECT = new HashSet<>(Arrays.asList(
            "i","you","he","she","it","we","they","я","ты","он","она","мы","вы","они"));
    private static final Set<String> AUXILIARY = new HashSet<>(Arrays.asList(
            "am","is","are","was","were","be","been","being","can","may","might","must","shall",
            "don't","doesn't","didn't","can't","won't","isn't","aren't","wasn't","wouldn't",
            "буду","будет","будем","будут","был","была","были","можно","нужно","надо"));
    private static final Set<String> CLAUSE = new HashSet<>(Arrays.asList(
            "and","but","or","if","because","when","while","although","however","so","which","that",
            "before","after","unless","until","since","whereas","yet",
            "и","но","а","или","если","когда","потому","хотя","чтобы","что","поэтому","однако"));
    private static final Set<String> TURN = new HashSet<>(Arrays.asList(
            "but","however","although","whereas","yet","но","однако","зато","хотя"));
    private static final Set<String> PAIRS = new HashSet<>(Arrays.asList(
            "going to","have to","had to","has to","get to","got to","as well","such as","new york","each other","of course",
            "want to","need to","used to","able to","a lot","lot of","kind of","sort of","as soon",
            "even though","rather than","look at","find out","right now","for example","as if",
            "потому что","так как","то есть","может быть","для того","всё равно","так что",
            "в том","том числе","в то","то время","как будто","друг друга","тем не","не менее"));
    private static final ThreadLocal<Paint> PAINT = new ThreadLocal<Paint>() {
        @Override protected Paint initialValue() {
            return new Paint(Paint.ANTI_ALIAS_FLAG);
        }
    };

    static final class Word {
        final String text;
        final double start;
        final double end;
        final double confidence;

        Word(String text, double start, double end, double confidence) {
            this.text = text;
            this.start = start;
            this.end = end;
            this.confidence = confidence;
        }
    }

    static List<Word> parse(String json) throws Exception {
        JSONArray words = new JSONObject(json).optJSONArray("result");
        List<Word> result = new ArrayList<>();
        if (words == null) return result;
        for (int index = 0; index < words.length(); index++) {
            JSONObject word = words.getJSONObject(index);
            String text = word.getString("word").trim();
            if (!text.isEmpty()) result.add(new Word(text, word.getDouble("start"),
                    word.getDouble("end"), word.optDouble("conf", 1)));
        }
        return result;
    }

    static float width(String text, int size) {
        Paint paint = PAINT.get();
        paint.setTextSize(size);
        return paint.measureText(text);
    }

    static String styled(String text, int size) {
        float measured = width(text, size);
        int fit = measured <= WIDTH ? size : Math.max(1, (int) (size * WIDTH / measured));
        return "{\\fs" + fit + "}" + text;
    }

    static boolean fitsChinese(String text) {
        return text.codePointCount(0, text.length()) <= 20 && width(text, TARGET_SIZE) <= WIDTH;
    }

    static boolean hardBreak(Word left, Word right) {
        return right.start - left.end >= 0.79999;
    }

    static boolean valid(Line line) {
        if (line.words.size() == 1) return true;
        if (line.end - line.start > 6 || line.original.length() > 42
                || width(line.original, SOURCE_SIZE) > WIDTH) return false;
        for (int index = 1; index < line.words.size(); index++) {
            if (hardBreak(line.words.get(index - 1), line.words.get(index))) return false;
        }
        return true;
    }

    static boolean sentenceEnd(String text) {
        int i = text.length() - 1;
        while (i >= 0 && "”’」』）»\"')".indexOf(text.charAt(i)) >= 0) i--;
        return i >= 0 && "。！？!?；;.".indexOf(text.charAt(i)) >= 0;
    }

    static int breakCost(Word left, Word right) {
        if (hardBreak(left, right)) return 0;
        String before = left.text.toLowerCase(Locale.ROOT);
        String after = right.text.toLowerCase(Locale.ROOT);
        if (sentenceEnd(before)) return -18;
        double gap = right.start - left.end;
        int cost = gap >= 0.55 ? -14 : gap >= 0.34999 ? -10 : gap >= 0.18 ? -4 : 0;
        if (before.endsWith(",") || before.endsWith(":")) cost -= 7;
        if (TURN.contains(after)) cost -= 14;
        else if ("because".equals(after) || "потому".equals(after)) cost -= 15;
        else if (CLAUSE.contains(after)) cost -= 6;
        else if (SUBJECT.contains(after) && !CLAUSE.contains(before)) cost -= 3;
        if (JOIN_NEXT.contains(before) || AUXILIARY.contains(before) || CLAUSE.contains(before)) cost += 10;
        if (SUBJECT.contains(before) && !CLAUSE.contains(after) && !TURN.contains(after) && gap < 0.35) cost += 7;
        if (PAIRS.contains(before + " " + after)
                || (Character.isDigit(before.charAt(0)) && Character.isDigit(after.charAt(0)))
                || (Character.isUpperCase(left.text.charAt(0)) && Character.isUpperCase(right.text.charAt(0)))) {
            cost += 16;
        }
        return cost;
    }

    private static double lineCost(int length, double seconds) {
        return 7 + Math.abs(length - 36) * 0.09 + Math.pow(Math.max(0, 2 - seconds), 2) * 3
                + Math.max(0, seconds - 4) * 4 + Math.max(0, length - seconds * 19) * 0.25
                + Math.max(0, 1 - seconds) * 16;
    }

    static List<Line> split(List<Word> words) {
        int size = words.size();
        double[] best = new double[size + 1];
        int[] next = new int[size];
        for (int start = size - 1; start >= 0; start--) {
            best[start] = Double.POSITIVE_INFINITY;
            StringBuilder text = new StringBuilder();
            for (int end = start; end < size; end++) {
                Word word = words.get(end);
                if (end > start && hardBreak(words.get(end - 1), word)) break;
                if (end > start) text.append(' ');
                text.append(word.text);
                double seconds = word.end - words.get(start).start;
                if (end > start && (seconds > 6 || text.length() > 42
                        || width(text.toString(), SOURCE_SIZE) > WIDTH)) break;
                double cost = lineCost(text.length(), seconds) + best[end + 1];
                if (end + 1 < size) cost += breakCost(word, words.get(end + 1));
                if (cost < best[start]) {
                    best[start] = cost;
                    next[start] = end + 1;
                }
            }
        }
        List<Line> lines = new ArrayList<>();
        for (int start = 0; start < size; start = next[start]) {
            lines.add(new Line(words.subList(start, next[start])));
        }
        return lines;
    }

    // A translated phrase and its source words must move together. Never guess a
    // timestamp by dividing a Chinese string in proportion to its character count.
    static List<Line> joinPhrases(List<Line> phrases) {
        int size = phrases.size();
        double[] best = new double[size + 1];
        int[] next = new int[size];
        Line[] chosen = new Line[size];
        for (int i = size - 1; i >= 0; i--) {
            Line first = phrases.get(i);
            next[i] = i + 1;
            chosen[i] = first;
            best[i] = best[i + 1] + lineCost(first.original.length(), first.end - first.start);
            if (first.translated == null || first.words.isEmpty()) continue;
            List<Word> words = new ArrayList<>(first.words);
            String zh = first.translated;
            double penalty = 0;
            for (int j = i + 1; j < size; j++) {
                Line part = phrases.get(j);
                if (part.translated == null || part.words.isEmpty() || sentenceEnd(zh)) break;
                Word left = words.get(words.size() - 1);
                Word right = part.words.get(0);
                if (hardBreak(left, right)) break;
                if (left.end - first.start >= 1.5 && part.end - part.start >= 1.5) break;
                // Prefer keeping complete clauses apart, especially at an audible pause.
                penalty += 6 - Math.min(0, breakCost(left, right));
                if (zh.endsWith("，") || zh.endsWith("：")) penalty += 5;
                zh += part.translated;
                if (!fitsChinese(zh)) break;
                words.addAll(part.words);
                Line merged = new Line(words);
                if (!valid(merged)) break;
                double score = best[j + 1] + lineCost(merged.original.length(), merged.end - merged.start) + penalty;
                if (score < best[i]) {
                    merged.translated = zh;
                    chosen[i] = merged;
                    next[i] = j + 1;
                    best[i] = score;
                }
            }
        }
        List<Line> lines = new ArrayList<>();
        for (int i = 0; i < size; i = next[i]) lines.add(chosen[i]);
        return lines;
    }

    static int bestCut(List<Word> words) {
        int cut = 1;
        double best = Double.POSITIVE_INFINITY;
        for (int index = 1; index < words.size(); index++) {
            double score = Math.abs(2 * index - words.size()) + breakCost(words.get(index - 1), words.get(index));
            if (score < best) {
                best = score;
                cut = index;
            }
        }
        return cut;
    }
}
